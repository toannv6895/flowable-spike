package com.example.spike.modeling.application;

import java.util.List;
import java.util.regex.Pattern;

import com.example.spike.decisionservice.application.DecisionServiceDefinitionService;
import com.example.spike.decisionservice.domain.DecisionServiceConstants;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionRepository;
import com.example.spike.design.infrastructure.persistence.DesignSecurityPolicyRepository;
import com.example.spike.form.application.FormDefinitionService;
import com.example.spike.form.domain.FormDefaults;
import com.example.spike.form.infrastructure.persistence.FormDefinitionRepository;
import com.example.spike.modeling.domain.ModelingDefaults;
import com.example.spike.notification.infrastructure.persistence.NotificationDefinitionRepository;
import com.example.spike.modeling.domain.ModelingTypes;
import com.example.spike.page.infrastructure.persistence.PageDefinitionRepository;
import com.example.spike.sla.application.SlaDefinitionService;
import com.example.spike.sla.domain.SlaDefaults;
import com.example.spike.sla.infrastructure.persistence.SlaDefinitionRepository;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.dmn.api.DmnRepositoryService;
import org.flowable.engine.RepositoryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Tenant-scoped existence checks for the references a CMMN graph can point
 * at: modeling definitions (process/case/decision), form definitions, SLA
 * definitions and pages (case view). Reads the other modules' repositories
 * directly — they do not depend on modeling, so there is no cycle — instead
 * of their services, whose not-found exceptions would have to be caught and
 * translated for what is only a validation warning.
 *
 * <p>Security policies live in the design module's repository; sequence
 * keys have no registry yet and stay format-checked only (known partial).
 */
@Component
public class CmmnReferenceChecker {

    private final ModelingDefinitionService definitionService;
    private final FormDefinitionRepository formRepository;
    private final SlaDefinitionRepository slaRepository;
    private final PageDefinitionRepository pageRepository;
    private final DesignSecurityPolicyRepository securityPolicyRepository;
    private final RepositoryService processRepositoryService;
    private final CmmnRepositoryService caseRepositoryService;
    private final DmnRepositoryService decisionRepositoryService;
    private final DecisionServiceDefinitionRepository decisionServiceRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final NotificationDefinitionRepository notificationRepository;
    private final FormDefinitionService formService;
    private final SlaDefinitionService slaService;

    @Autowired
    public CmmnReferenceChecker(ModelingDefinitionService definitionService,
                                FormDefinitionRepository formRepository,
                                SlaDefinitionRepository slaRepository,
                                PageDefinitionRepository pageRepository,
                                DesignSecurityPolicyRepository securityPolicyRepository,
                                RepositoryService processRepositoryService,
                                CmmnRepositoryService caseRepositoryService,
                                DmnRepositoryService decisionRepositoryService,
                                DecisionServiceDefinitionRepository decisionServiceRepository,
                                NotificationDefinitionRepository notificationRepository,
                                FormDefinitionService formService,
                                SlaDefinitionService slaService) {
        this.definitionService = definitionService;
        this.formRepository = formRepository;
        this.slaRepository = slaRepository;
        this.pageRepository = pageRepository;
        this.securityPolicyRepository = securityPolicyRepository;
        this.processRepositoryService = processRepositoryService;
        this.caseRepositoryService = caseRepositoryService;
        this.decisionRepositoryService = decisionRepositoryService;
        this.decisionServiceRepository = decisionServiceRepository;
        this.notificationRepository = notificationRepository;
        this.formService = formService;
        this.slaService = slaService;
    }

    public CmmnReferenceChecker(ModelingDefinitionService definitionService,
                                FormDefinitionRepository formRepository,
                                SlaDefinitionRepository slaRepository,
                                PageDefinitionRepository pageRepository,
                                DesignSecurityPolicyRepository securityPolicyRepository,
                                RepositoryService processRepositoryService,
                                CmmnRepositoryService caseRepositoryService,
                                DmnRepositoryService decisionRepositoryService,
                                DecisionServiceDefinitionRepository decisionServiceRepository) {
        this(definitionService, formRepository, slaRepository,
                pageRepository, securityPolicyRepository,
                processRepositoryService, caseRepositoryService,
                decisionRepositoryService, decisionServiceRepository,
                null, null, null);
    }

    public CmmnReferenceChecker(ModelingDefinitionService definitionService,
                                FormDefinitionRepository formRepository,
                                SlaDefinitionRepository slaRepository,
                                PageDefinitionRepository pageRepository,
                                DecisionServiceDefinitionRepository decisionServiceRepository,
                                NotificationDefinitionRepository notificationRepository) {
        this(definitionService, formRepository, slaRepository,
                pageRepository, null, null, null, null,
                decisionServiceRepository, notificationRepository,
                null, null);
    }

    public CmmnReferenceChecker(ModelingDefinitionService definitionService,
                                FormDefinitionRepository formRepository,
                                SlaDefinitionRepository slaRepository,
                                PageDefinitionRepository pageRepository,
                                DesignSecurityPolicyRepository securityPolicyRepository) {
        this(definitionService, formRepository, slaRepository,
                pageRepository, securityPolicyRepository, null, null, null,
                null, null, null, null);
    }

    /** Convenience for unit tests wiring only some repositories. */
    public CmmnReferenceChecker(ModelingDefinitionService definitionService,
                                FormDefinitionRepository formRepository,
                                SlaDefinitionRepository slaRepository,
                                PageDefinitionRepository pageRepository) {
        this(definitionService, formRepository, slaRepository,
                pageRepository, null, null, null, null, null, null,
                null, null);
    }

    public boolean securityPolicyExists(String tenantId, String key) {
        return securityPolicyRepository == null
                || securityPolicyRepository
                .findFirstByTenantIdAndPolicyKeyOrderByVersionDesc(tenantId, key)
                .isPresent();
    }

    public boolean processExists(String tenantId, String key) {
        return definitionService.exists(tenantId, ModelingTypes.BPMN, key);
    }

    public boolean caseExists(String tenantId, String key) {
        return definitionService.exists(tenantId, ModelingTypes.CMMN, key);
    }

    public boolean decisionExists(String tenantId, String key) {
        return definitionService.exists(tenantId, ModelingTypes.DMN, key);
    }

    /**
     * Deployed in the engine under the tenant a case runs in. Cases
     * deploy under the explicit tenant (including {@code default}), and
     * the engine resolves a process/case/decision task in that tenant
     * with no cross-tenant fallback unless the model opts in with
     * fallbackToDefaultTenant, so the query mirrors it exactly. BPMN
     * and DMN deploy in the default tenant publish both the blank
     * engine tenant (Work/Form/SLA) and an explicit {@code default}
     * copy (CMMN resolution), so a same-tenant reference deployed
     * through the product resolves here; a blank-only definition from
     * before that pairing truthfully reads as not deployed for CMMN
     * until it is redeployed (wave1b cmmn-regression-adversarial-2 —
     * the old blank-tenant exception here turned a start failure into
     * a green validate, §7.1). A null engine service (unit-test
     * wiring) reports deployed rather than inventing a blocker the
     * test did not set up.
     */
    public boolean processDeployed(String tenantId, String key) {
        if (processRepositoryService == null) {
            return true;
        }
        return processRepositoryService
                .createProcessDefinitionQuery()
                .processDefinitionKey(key)
                .processDefinitionTenantId(effectiveTenant(tenantId))
                .count() > 0;
    }

    public boolean caseDeployed(String tenantId, String key) {
        if (caseRepositoryService == null) {
            return true;
        }
        return caseRepositoryService.createCaseDefinitionQuery()
                .caseDefinitionKey(key)
                .caseDefinitionTenantId(effectiveTenant(tenantId))
                .count() > 0;
    }

    public boolean decisionDeployed(String tenantId, String key) {
        if (decisionRepositoryService == null) {
            return true;
        }
        return decisionRepositoryService.createDecisionQuery()
                .decisionKey(key)
                .decisionTenantId(effectiveTenant(tenantId))
                .count() > 0;
    }

    /** One DMN decision a decision service packages. */
    public record PackagedDecision(String decisionKey, String decisionId) {
    }

    /**
     * Decision-service lookup for validate: {@code exists} mirrors the
     * runtime registry read (latest version, soft-delete honoured, the
     * seed service counts as existing before its first use because the
     * runtime seeds it then); {@code packaged} lists the DMN decisions
     * it runs, or null when no registry is wired (unit tests) and the
     * packaged check must be skipped rather than invented.
     */
    public record DecisionServiceReference(boolean exists,
                                           List<PackagedDecision> packaged) {
    }

    public DecisionServiceReference decisionService(String tenantId,
                                                    String key) {
        if (decisionServiceRepository == null) {
            return new DecisionServiceReference(true, null);
        }
        var versions = decisionServiceRepository
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        effectiveTenant(tenantId), key);
        if (versions.isEmpty()) {
            // Runtime seeds the loan decision service on first read,
            // so referencing it in a fresh tenant is not dangling —
            // its packaged DMN may still be missing, checked below.
            return DecisionServiceConstants.SEED_KEY.equals(key)
                    ? new DecisionServiceReference(true, List.of(
                            new PackagedDecision(
                                    DecisionServiceConstants
                                            .SEED_DECISION_KEY, null)))
                    : new DecisionServiceReference(false, List.of());
        }
        var latest = versions.get(0);
        if (latest.isDeleted()) {
            return new DecisionServiceReference(false, List.of());
        }
        try {
            var content = objectMapper.readTree(latest.getContentJson());
            List<PackagedDecision> packaged =
                    DecisionServiceDefinitionService.entries(content)
                            .stream()
                            .map(entry -> new PackagedDecision(
                                    entry.decisionKey(),
                                    entry.decisionId()))
                            .toList();
            return new DecisionServiceReference(true, packaged);
        } catch (RuntimeException e) {
            // Unreadable stored content fails at runtime too; report
            // as a service with no runnable decisions.
            return new DecisionServiceReference(true, List.of());
        }
    }

    /**
     * Whether the DMN model declares the named (sub-)decision. The
     * runtime auto-deploys an existing DMN model on evaluate, so
     * existence of the model plus the decision id in its XML is the
     * startability bar, not a prior deploy.
     */
    public boolean decisionTableHasDecision(String tenantId, String dmnKey,
                                            String decisionId) {
        if (definitionService == null || decisionId == null) {
            return true;
        }
        return definitionService
                .findLatest(effectiveTenant(tenantId), ModelingTypes.DMN,
                        dmnKey)
                .map(definition -> definition.xml() != null
                        && Pattern.compile("<(?:[A-Za-z0-9_]+:)?decision\\s"
                                        + "[^>]*\\bid=\""
                                        + Pattern.quote(decisionId) + "\"")
                                .matcher(definition.xml()).find())
                .orElse(false);
    }

    private static String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? ModelingDefaults.DEFAULT_TENANT : tenantId;
    }

    public boolean formExists(String tenantId, String key) {
        // EXP-W5-5: seed form materialises lazily per tenant.
        if (formService != null
                && FormDefaults.SEED_FORM_KEY.equals(key)) {
            formService.ensureSeed(tenantId);
        }
        return formRepository
                .findFirstByTenantIdAndFormKeyOrderByVersionDesc(tenantId, key)
                .isPresent();
    }

    public boolean slaExists(String tenantId, String key) {
        if (slaService != null
                && SlaDefaults.SEED_SLA_KEY.equals(key)) {
            slaService.ensureSeed(tenantId);
        }
        return slaRepository
                .findFirstByTenantIdAndSlaKeyOrderByVersionDesc(tenantId, key)
                .isPresent();
    }

    /** sr:reference notification key resolves at runtime in the
     *  tenant (latest version live, seed semantics included). */
    public boolean notificationResolvable(String tenantId,
                                          String key) {
        return SrReferenceExistence.notificationResolvable(
                notificationRepository, tenantId, key);
    }

    /** sr:reference decision service key resolves at runtime in
     *  the tenant (latest version live, seed only where its DMN
     *  exists). */
    public boolean decisionServiceResolvable(String tenantId,
                                             String key) {
        Boolean seedDmnPresent = definitionService == null ? null
                : definitionService.exists(tenantId,
                        ModelingTypes.DMN,
                        DecisionServiceConstants.SEED_DMN_KEY);
        return SrReferenceExistence.decisionServiceResolvable(
                decisionServiceRepository, tenantId, key,
                seedDmnPresent);
    }

    public boolean pageExists(String tenantId, String key) {
        return pageRepository
                .findFirstByTenantIdAndPageKeyOrderByVersionDesc(tenantId, key)
                .isPresent();
    }
}
