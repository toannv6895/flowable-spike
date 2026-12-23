package com.example.spike.bpmn.application;

import com.example.spike.bpmn.api.BpmnValidation;
import com.example.spike.engineshared.api.EngineDefinitionReader;
import com.example.spike.engineshared.api.JsonNodes;
import com.example.spike.engineshared.api.ReferenceCatalogPort;
import com.example.spike.engineshared.api.ServiceReferencePort;
import com.example.spike.engineshared.api.SlaReferencePort;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.engineshared.api.XmlInspector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Validates BPMN editor content
 * {@code {nodes:[{id,type,label,...}], edges:[{id,source,target,condition}]}}
 * plus XML well-formedness / process-id agreement when XML is supplied.
 * Node types are matched leniently ({@code startEvent}, {@code bpmn:StartEvent}
 * and {@code start} all count as a start event) so the editor's type naming
 * does not have to be frozen for validation to work.
 *
 * <p>Step 7f: this class is the orchestrator only. The rules live in
 * the {@code Bpmn*Rules} family classes, run in the exact pre-split
 * order from {@link BpmnValidationRegistry} over one explicit
 * {@link BpmnValidationContext}; problem order, message and severity
 * are behaviour and unchanged.
 */
@Component
public class BpmnValidator implements BpmnValidation {

    /** See {@link BpmnGraphExtendedRules#MODELING_ONLY_TYPES}. */
    static final Set<String> MODELING_ONLY_TYPES =
            BpmnGraphExtendedRules.MODELING_ONLY_TYPES;

    /** See {@link BpmnGraphExtendedRules#ENGINE_UNSUPPORTED_TYPES}. */
    static final Set<String> ENGINE_UNSUPPORTED_TYPES =
            BpmnGraphExtendedRules.ENGINE_UNSUPPORTED_TYPES;

    /** Types compiled away at deploy; graph/XML must agree on them. */
    static final Set<String> COMPILABLE_TYPES =
            BpmnGraphExtendedRules.COMPILABLE_TYPES;

    private final XmlInspector xmlInspector;
    private final SlaReferencePort slaReferencePort;
    private final ReferenceCatalogPort formCatalog;
    private final ServiceReferencePort serviceReferencePort;
    private final EngineDefinitionReader definitionReader;
    private final ReferenceCatalogPort decisionCatalog;
    private final ReferenceCatalogPort notificationCatalog;

    /** Structural-only validation (unit tests without a directory). */
    public BpmnValidator(XmlInspector xmlInspector) {
        this(xmlInspector, null, null, null, null, null, null);
    }

    public BpmnValidator(XmlInspector xmlInspector,
            SlaReferencePort slaReferencePort,
            ReferenceCatalogPort formCatalog,
            ServiceReferencePort serviceReferencePort,
            EngineDefinitionReader definitionReader) {
        this(xmlInspector, slaReferencePort, formCatalog,
                serviceReferencePort, definitionReader, null, null);
    }

    public BpmnValidator(XmlInspector xmlInspector,
            SlaReferencePort slaReferencePort,
            ReferenceCatalogPort formCatalog,
            ServiceReferencePort serviceReferencePort,
            EngineDefinitionReader definitionReader,
            ReferenceCatalogPort decisionCatalog) {
        this(xmlInspector, slaReferencePort, formCatalog,
                serviceReferencePort, definitionReader,
                decisionCatalog, null);
    }

    @Autowired
    public BpmnValidator(XmlInspector xmlInspector,
            SlaReferencePort slaReferencePort,
            @Qualifier("formReferenceCatalog")
            ReferenceCatalogPort formCatalog,
            ServiceReferencePort serviceReferencePort,
            EngineDefinitionReader definitionReader,
            @Qualifier("decisionServiceReferenceCatalog")
            ReferenceCatalogPort decisionCatalog,
            @Qualifier("notificationReferenceCatalog")
            ReferenceCatalogPort notificationCatalog) {
        this.xmlInspector = xmlInspector;
        this.slaReferencePort = slaReferencePort;
        this.formCatalog = formCatalog;
        this.serviceReferencePort = serviceReferencePort;
        this.definitionReader = definitionReader;
        this.decisionCatalog = decisionCatalog;
        this.notificationCatalog = notificationCatalog;
    }

    public List<ValidationProblem> validateProblems(String key, JsonNode content, String xml) {
        return validateProblems(null, key, content, xml);
    }

    @Override
    public ValidationProblem.ValidationResult validate(
            String tenantId, String key, JsonNode content, String xml) {
        var problems = validateProblems(tenantId, key, content, xml);
        return new ValidationProblem.ValidationResult(
                problems.stream().noneMatch(ValidationProblem::isError),
                problems);
    }

    /**
     * Tenant-aware: a node {@code slaKey} (compiled by the editor to the
     * {@code sla:reference} extension the SLA runtime reads) that names no
     * SLA definition in the tenant is an error: validate must block
     * deploy of a dangling reference instead of warning and letting
     * it through (sổ tay §7.1 validate ⇔ deployable).
     */
    public List<ValidationProblem> validateProblems(String tenantId, String key, JsonNode content,
                                            String xml) {
        List<ValidationProblem> problems = new ArrayList<>();
        boolean xmlOnly = xml != null && !xml.isBlank()
                && xmlInspector.wellFormednessProblem(xml).isEmpty()
                && (!JsonNodes.isObject(content)
                        || JsonNodes.size(JsonNodes.array(content, "nodes")) == 0)
                && (!xmlInspector.elementIdsByLocalNameInModel(xml, "BPMN", "startEvent")
                        .isEmpty()
                        || !xmlInspector.elementIdsByLocalNameInModel(xml,
                                "BPMN", "choreographyTask").isEmpty()
                        || !xmlInspector.elementIdsByLocalNameInModel(xml,
                                "BPMN", "subChoreography").isEmpty()
                        || !xmlInspector.elementIdsByLocalNameInModel(xml,
                                "BPMN", "callChoreography").isEmpty());
        var ctx = new BpmnValidationContext(xmlInspector, slaReferencePort,
                formCatalog, serviceReferencePort, definitionReader,
                decisionCatalog, notificationCatalog, tenantId, key,
                content, xml, xmlOnly, problems);
        for (var rule : BpmnValidationRegistry.RULES) {
            if (rule.applies().test(ctx)) {
                rule.run().accept(ctx);
                if (rule.terminal()) {
                    break;
                }
            }
        }
        return dedupeProblems(problems);
    }

    /** One line per distinct problem (id + message): overlapping
     *  graph/XML/delegate checks must not bury the modeller in
     *  duplicate rows (W2-BPMN-REV-IDREF17, mirroring
     *  CmmnValidator). */
    private static List<ValidationProblem> dedupeProblems(
            List<ValidationProblem> problems) {
        List<ValidationProblem> deduped = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ValidationProblem problem : problems) {
            if (seen.add(problem.id() + "\n" + problem.message())) {
                deduped.add(problem);
            }
        }
        return deduped;
    }

    /** Timer lexical check, kept on the validator surface for tests. */
    public static boolean isValidTimerValue(String value) {
        return BpmnTimerRules.isValidTimerValue(value);
    }
}
