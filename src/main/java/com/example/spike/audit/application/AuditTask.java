package com.example.spike.audit.application;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.notification.api.SrReference;
import com.example.spike.notification.api.SrReferenceKeys;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.delegate.DelegatePlanItemInstance;
import org.flowable.cmmn.api.delegate.PlanItemJavaDelegate;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.audit.api.AuditDefaults;

/**
 * Audit task delegate ({@code ${auditTask}}): a BPMN service task or
 * CMMN task whose sr:reference carries {@code auditTask="true"} +
 * {@code auditType} (compiled at deploy by ModelTypeTaskCompiler,
 * which 422s a missing type) writes one scoped business audit entry
 * through {@link AuditTrail#recordScoped} — the same stream
 * the Work audit-trail tab reads. Config: auditType (required),
 * auditSubType, auditContent (template, ${var} resolved, node name
 * when blank), auditCategory (lands in payload.category),
 * auditPayload ("amount=${amount}; status"), auditCreator (variable
 * name or ${var}; falls back to the initiator variable, else the
 * entry is creationType=system). Correlation comes from the
 * correlationId/correlation variable, else the business key.
 * A missing variable never fails the flow (empty/null marker) and
 * secret-looking values are redacted by the audit service.
 */
@Component("auditTask")
public class AuditTask implements JavaDelegate, PlanItemJavaDelegate {

    private final AuditTrail audit;
    private final CmmnRepositoryService cmmnRepositoryService;

    public AuditTask(AuditTrail audit,
                     CmmnRepositoryService cmmnRepositoryService) {
        this.audit = audit;
        this.cmmnRepositoryService = cmmnRepositoryService;
    }

    @Override
    public void execute(DelegateExecution execution) {
        SrReference reference = SrReference.fromBpmn(
                execution.getCurrentFlowElement().getExtensionElements());
        Map<String, Object> variables =
                new LinkedHashMap<>(execution.getVariables());
        record(reference, tenant(execution.getTenantId()), "bpmn",
                execution.getProcessInstanceId(),
                execution.getCurrentActivityId(),
                definitionKey(execution.getProcessDefinitionId()),
                execution.getCurrentFlowElement().getName(), variables,
                execution.getProcessInstanceBusinessKey());
    }

    @Override
    public void execute(DelegatePlanItemInstance planItemInstance) {
        SrReference reference = SrReference.fromCmmn(planItemInstance
                .getPlanItemDefinition().getExtensionElements());
        Map<String, Object> variables =
                new LinkedHashMap<>(planItemInstance.getVariables());
        record(reference, tenant(planItemInstance.getTenantId()), "cmmn",
                planItemInstance.getCaseInstanceId(),
                planItemInstance.getPlanItemDefinitionId(),
                caseDefinitionKey(planItemInstance.getCaseDefinitionId()),
                planItemInstance.getPlanItemDefinition().getName(),
                variables, text(variables.get("businessKey")));
    }

    private void record(SrReference reference, String tenant,
                        String scopeType, String scopeId,
                        String subScopeId, String scopeDefinitionId,
                        String nodeName, Map<String, Object> variables,
                        String businessKey) {
        String type = reference == null ? null
                : reference.get(SrReferenceKeys.AUDIT_TYPE);
        if (type == null) {
            // Deploy compile 422s this; a hand-deployed XML without
            // the compiler still fails clearly instead of writing
            // a typeless entry.
            throw new IllegalStateException(
                    "Audit task has no auditType configured");
        }
        String content = reference.get(SrReferenceKeys.AUDIT_CONTENT);
        Map<String, Object> payload = AuditTaskTemplate.payload(
                reference.get(SrReferenceKeys.AUDIT_PAYLOAD), variables);
        String category = reference.get(SrReferenceKeys.AUDIT_CATEGORY);
        if (category != null) {
            payload.putIfAbsent("category",
                    AuditTaskTemplate.resolve(category, variables));
        }
        String creator = creator(reference, variables);
        audit.recordScoped(AuditTrail.scopedBuilder()
                .tenantId(tenant)
                .scopeType(scopeType)
                .scopeId(scopeId)
                .subScopeId(subScopeId)
                .scopeDefinitionId(scopeDefinitionId)
                .type(AuditTaskTemplate.resolve(type, variables))
                .subType(resolveOrNull(
                        reference.get(SrReferenceKeys.AUDIT_SUB_TYPE),
                        variables))
                .content(content != null
                        ? AuditTaskTemplate.resolve(content, variables)
                        : nodeName)
                .creationType(creator != null
                        ? AuditDefaults.CREATION_USER
                        : AuditDefaults.CREATION_SYSTEM)
                .creatorId(creator)
                .payload(payload.isEmpty() ? null : payload)
                .correlationId(correlation(variables, businessKey)));
    }

    /** auditCreator var/${var}, else initiator variable, else null. */
    private String creator(SrReference reference,
                           Map<String, Object> variables) {
        String configured = reference.get(SrReferenceKeys.AUDIT_CREATOR);
        if (configured != null) {
            String resolved = configured.contains("${")
                    ? AuditTaskTemplate.resolve(configured, variables)
                    : text(AuditTaskTemplate.lookup(configured, variables));
            if (resolved != null && !resolved.isBlank()) {
                return resolved.trim();
            }
        }
        String initiator = text(variables.get("initiator"));
        return initiator == null || initiator.isBlank()
                ? null : initiator.trim();
    }

    private String correlation(Map<String, Object> variables,
                               String businessKey) {
        String correlation = text(variables.get("correlationId"));
        if (correlation == null || correlation.isBlank()) {
            correlation = text(variables.get("correlation"));
        }
        if (correlation == null || correlation.isBlank()) {
            correlation = text(variables.get("businessKey"));
        }
        if (correlation == null || correlation.isBlank()) {
            correlation = businessKey;
        }
        return correlation == null || correlation.isBlank()
                ? null : correlation.trim();
    }

    private String resolveOrNull(String value,
                                 Map<String, Object> variables) {
        if (value == null) {
            return null;
        }
        String resolved = AuditTaskTemplate.resolve(value, variables);
        return resolved == null || resolved.isBlank() ? null : resolved;
    }

    /**
     * CMMN definition ids are bare uuids (no key prefix), so the key
     * is looked up; BPMN ids carry "key:version:uuid" and parse.
     */
    private String caseDefinitionKey(String caseDefinitionId) {
        if (caseDefinitionId == null || caseDefinitionId.isBlank()) {
            return null;
        }
        try {
            var definition = cmmnRepositoryService
                    .getCaseDefinition(caseDefinitionId);
            if (definition != null && definition.getKey() != null) {
                return definition.getKey();
            }
        } catch (RuntimeException e) {
            // Fall through to the id itself; audit must not break flow.
        }
        return definitionKey(caseDefinitionId);
    }

    /** Engine definition id "key:version:uuid" -> definition key. */
    private String definitionKey(String definitionId) {
        if (definitionId == null || definitionId.isBlank()) {
            return null;
        }
        int colon = definitionId.indexOf(':');
        return colon > 0 ? definitionId.substring(0, colon) : definitionId;
    }

    private String tenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? "default" : tenantId;
    }

    private String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
