package com.example.spike.bpmn.application;

import com.example.spike.engineshared.application.Step7cDevAFakes;

import com.example.spike.engineshared.api.EngineDefinitionReader;

import com.example.spike.engineshared.api.EngineErrorMessages;
import com.example.spike.engineshared.api.XmlInspector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionRepository;
import com.example.spike.engineshared.domain.ModelingSeedDefinitions;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Wave-2 BPMN dev round 2 regression tests for the voted findings
 * bpmn-regression-runtime-1 (ghost decisionServiceKey validated as
 * valid, deploy failed with a raw engine message) and
 * bpmn-regression-adversarial-1 (content/XML element-type swap on the
 * same id validated as valid).
 */
class BpmnDevWave2Round2Test {

    private final ObjectMapper mapper = new ObjectMapper();

    private static boolean hasError(List<ValidationProblem> problems,
            String id) {
        return problems.stream().anyMatch(problem ->
                id.equals(problem.id()) && problem.isError());
    }

    private JsonNode loanContent() throws Exception {
        return mapper.readTree(ModelingSeedDefinitions.BPMN_CONTENT);
    }

    private String loanXml(String key) {
        return ModelingSeedDefinitions.BPMN_XML.replace("loanApproval", key);
    }

    private ObjectNode addNode(JsonNode content, String id, String type) {
        ArrayNode nodes = (ArrayNode) content.get("nodes");
        ObjectNode node = nodes.addObject();
        node.put("id", id).put("type", type).put("label", id);
        node.putObject("props");
        return node;
    }

    /** Validator whose directories know no decision/service at all. */
    private BpmnValidator ghostDirectoryValidator() {
        EngineDefinitionReader definitions =
                mock(EngineDefinitionReader.class);
        when(definitions
                .latestReferenceRow(
                        anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        DecisionServiceDefinitionRepository services =
                mock(DecisionServiceDefinitionRepository.class);
        when(services
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(java.util.List.of());
        return new BpmnValidator(new XmlInspector(), null, null, null,
                definitions, Step7cDevAFakes.decisionCatalog(services));
    }

    @Test
    void ghostDecisionServiceKeyIsErrorEvenWhenXmlCarriesTableKey()
            throws Exception {
        JsonNode content = loanContent();
        addNode(content, "dmn1", "dmnTask").withObject("/props")
                .put("decisionServiceKey", "noSuchDecisionServiceXYZ");
        // QA repro shape: XML carries the ghost key as a
        // decisionTableReferenceKey instead of an sr:reference.
        String xml = loanXml("armyBpmnGhostSvc").replace("</process>",
                "<serviceTask id=\"dmn1\" flowable:type=\"dmn\" "
                        + "flowable:decisionTableReferenceKey="
                        + "\"noSuchDecisionServiceXYZ\"/></process>");
        var problems = ghostDirectoryValidator().validateProblems("default",
                "armyBpmnGhostSvc", content, xml);
        assertThat(hasError(problems,
                ProblemIds.BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND))
                .isTrue();
        assertThat(hasError(problems,
                ProblemIds.BPMN_CONTENT_XML_MISMATCH)).isTrue();
    }

    @Test
    void existingDecisionServiceWithSrReferenceIsNotBlocked()
            throws Exception {
        DecisionServiceDefinitionRepository services =
                mock(DecisionServiceDefinitionRepository.class);
        when(services
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        "default", "creditService"))
                .thenReturn(java.util.List.of(
                        new com.example.spike.decisionservice
                                .infrastructure.persistence
                                .DecisionServiceDefinitionEntity(
                                "id-credit", "default",
                                "creditService", "Credit", 1, "{}",
                                java.time.Instant.now())));
        BpmnValidator validator = new BpmnValidator(new XmlInspector(),
                null, null, null, null, Step7cDevAFakes.decisionCatalog(services));
        JsonNode content = loanContent();
        addNode(content, "dmn1", "dmnTask").withObject("/props")
                .put("decisionServiceKey", "creditService");
        String xml = loanXml("armyBpmnRealSvc").replace("</process>",
                "<serviceTask id=\"dmn1\" flowable:type=\"dmn\">"
                        + "<extensionElements>"
                        + "<sr:reference decisionServiceKey="
                        + "\"creditService\"/>"
                        + "</extensionElements></serviceTask></process>");
        var problems = validator.validateProblems("default", "armyBpmnRealSvc",
                content, xml);
        assertThat(hasError(problems,
                ProblemIds.BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND))
                .isFalse();
        assertThat(hasError(problems,
                ProblemIds.BPMN_CONTENT_XML_MISMATCH)).isFalse();
    }

    @Test
    void xmlOnlyGhostDecisionServiceAndTableAreErrors() throws Exception {
        JsonNode empty = mapper.readTree("{\"nodes\":[],\"edges\":[]}");
        String head = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\""
                + " xmlns:flowable=\"http://flowable.org/bpmn\""
                + " xmlns:sr=\"http://orchestrate.example/sr\""
                + " id=\"Defs\" targetNamespace=\"http://example\">"
                + "<process id=\"armyBpmnXmlOnly\" isExecutable=\"true\">"
                + "<startEvent id=\"start\"/>";
        String tail = "<endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"dmn1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"dmn1\" targetRef=\"end\"/>"
                + "</process></definitions>";
        BpmnValidator validator = ghostDirectoryValidator();

        String ghostService = head
                + "<serviceTask id=\"dmn1\" flowable:type=\"dmn\">"
                + "<extensionElements><sr:reference decisionServiceKey="
                + "\"noSuchDecisionServiceXYZ\"/></extensionElements>"
                + "</serviceTask>" + tail;
        assertThat(hasError(validator.validateProblems("default",
                "armyBpmnXmlOnly", empty, ghostService),
                ProblemIds.BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND))
                .isTrue();

        String ghostTable = head
                + "<serviceTask id=\"dmn1\" flowable:type=\"dmn\">"
                + "<extensionElements>"
                + "<flowable:field name=\"decisionTableReferenceKey\">"
                + "<flowable:string>noSuchDecisionXYZ</flowable:string>"
                + "</flowable:field></extensionElements>"
                + "</serviceTask>" + tail;
        assertThat(hasError(validator.validateProblems("default",
                "armyBpmnXmlOnly", empty, ghostTable),
                ProblemIds.BPMN_DECISION_REFERENCE_NOT_FOUND)).isTrue();

        String noReference = head
                + "<serviceTask id=\"dmn1\" flowable:type=\"dmn\"/>" + tail;
        assertThat(hasError(validator.validateProblems("default",
                "armyBpmnXmlOnly", empty, noReference),
                ProblemIds.BPMN_DMN_DECISION_MISSING)).isTrue();
    }

    @Test
    void contentXmlTypeSwapSameIdIsError() throws Exception {
        // Diagram shows a user task, XML runs a service task.
        String xml = loanXml("armyBpmnTypeSwap").replaceAll(
                "(?s)<userTask id=\"reviewApplication\".*?</userTask>",
                "<serviceTask id=\"reviewApplication\" "
                        + "flowable:delegateExpression=\"\\${noop}\"/>");
        var problems = new BpmnValidator(new XmlInspector()).validateProblems(
                "default", "armyBpmnTypeSwap", loanContent(), xml);
        assertThat(hasError(problems,
                ProblemIds.BPMN_CONTENT_XML_MISMATCH)).isTrue();
        assertThat(problems.stream().map(ValidationProblem::message))
                .anyMatch(message -> message.contains("reviewApplication")
                        && message.contains("usertask")
                        && message.contains("servicetask"));
    }

    @Test
    void specialisedEditorTypesStillMatchGenericXmlElements()
            throws Exception {
        // Seed model (boundaryEvent/exclusiveGateway/userTask/
        // serviceTask) and a dmnTask carried by a serviceTask must
        // not be flagged as type mismatches.
        var seed = new BpmnValidator(new XmlInspector()).validateProblems(
                "default", ModelingSeedDefinitions.BPMN_KEY,
                loanContent(), ModelingSeedDefinitions.BPMN_XML);
        assertThat(seed.stream().filter(ValidationProblem::isError))
                .isEmpty();

        JsonNode content = loanContent();
        addNode(content, "dmn1", "dmnTask").withObject("/props")
                .put("decisionKey", "loanDecision");
        addNode(content, "audit1", "auditTask").withObject("/props")
                .put("auditType", "review");
        addNode(content, "timerStart1", "timerStart");
        String xml = loanXml("armyBpmnFamilies").replace("</process>",
                // Editor dmnTask shape carries the field too
                // (MRR-293: graph decisionKey vs bare XML dmn
                // task is a mismatch, not a family match).
                "<serviceTask id=\"dmn1\" flowable:type=\"dmn\">"
                        + "<extensionElements>"
                        + "<flowable:field "
                        + "name=\"decisionTableReferenceKey\">"
                        + "<flowable:string>loanDecision"
                        + "</flowable:string></flowable:field>"
                        + "<sr:reference "
                        + "decisionKey=\"loanDecision\"/>"
                        + "</extensionElements></serviceTask>"
                        + "<serviceTask id=\"audit1\" "
                        + "flowable:delegateExpression=\"${auditTask}\">"
                        + "<extensionElements>"
                        + "<sr:reference auditTask=\"true\" "
                        + "auditType=\"review\"/>"
                        + "</extensionElements></serviceTask>"
                        + "<startEvent id=\"timerStart1\"/></process>");
        var problems = new BpmnValidator(new XmlInspector()).validateProblems(
                "default", "armyBpmnFamilies", content, xml);
        assertThat(hasError(problems,
                ProblemIds.BPMN_CONTENT_XML_MISMATCH)).isFalse();
    }

    @Test
    void engineValidationDumpBecomesHumanMessage() {
        String raw = "Errors while parsing: [Validation set: "
                + "'flowable-executable-process' | Problem: "
                + "'flowable-dmntask-no-decision-table-key'] : "
                + "dmn task has no decision table key";
        String cleaned = EngineErrorMessages.clean(raw,
                "the model could not be deployed");
        assertThat(cleaned).doesNotContain("flowable-")
                .doesNotContain("Validation set")
                .doesNotContain("Errors while parsing");
        assertThat(cleaned).contains("decision");

        String other = EngineErrorMessages.clean(
                "Errors while parsing: [Validation set: "
                        + "'flowable-executable-process' | Problem: "
                        + "'flowable-some-other-code']",
                "the model could not be deployed; check the diagram");
        assertThat(other)
                .isEqualTo("the model could not be deployed; "
                        + "check the diagram");
    }
}
