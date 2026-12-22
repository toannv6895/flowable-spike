package com.example.spike.modeling.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import com.example.spike.modeling.domain.ModelingSeedDefinitions;
import com.example.spike.modeling.domain.ProblemIds;
import com.example.spike.modeling.domain.ValidationProblem;
import com.example.spike.modeling.infrastructure.persistence.ModelingDefinitionRepository;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Wave-2 BPMN dev round 1 regression tests for the voted findings
 * bpmn-qa-runtime-2 and bpmn-qa-adversarial-7/8/9/10 (deploy gate and
 * audit actor are covered live; validate must agree with deploy).
 */
class BpmnDevWave2VoteRound1Test {

    private final ObjectMapper mapper = new ObjectMapper();
    private final BpmnValidator validator =
            new BpmnValidator(new XmlInspector());

    private List<ValidationProblem> validate(String key, JsonNode content,
            String xml) {
        return validator.validate("default", key, content, xml);
    }

    private JsonNode loanContent() throws Exception {
        return mapper.readTree(ModelingSeedDefinitions.BPMN_CONTENT);
    }

    private String loanXml(String key) {
        return ModelingSeedDefinitions.BPMN_XML.replace("loanApproval", key);
    }

    private static boolean hasError(List<ValidationProblem> problems,
            String id) {
        return problems.stream().anyMatch(problem ->
                id.equals(problem.id()) && problem.isError());
    }

    private ObjectNode addNode(JsonNode content, String id, String type) {
        ArrayNode nodes = (ArrayNode) content.get("nodes");
        ObjectNode node = nodes.addObject();
        node.put("id", id).put("type", type).put("label", id);
        node.putObject("props");
        return node;
    }

    @Test
    void xmlExtraServiceTaskNotInContentIsError() throws Exception {
        String xml = loanXml("armyBpmnAdvExtra").replace("</process>",
                "<serviceTask id=\"sv\"/></process>");
        var problems = validate("armyBpmnAdvExtra", loanContent(), xml);
        assertThat(hasError(problems,
                ProblemIds.BPMN_CONTENT_XML_MISMATCH)).isTrue();
    }

    @Test
    void contentNodeMissingFromXmlIsError() throws Exception {
        String xml = loanXml("armyBpmnAdvMissing")
                .replaceAll("(?s)<userTask id=\"reviewApplication\".*?</userTask>",
                        "");
        var problems = validate("armyBpmnAdvMissing", loanContent(), xml);
        assertThat(hasError(problems,
                ProblemIds.BPMN_CONTENT_XML_MISMATCH)).isTrue();
    }

    @Test
    void seedModelHasNoContentXmlMismatch() throws Exception {
        var problems = validate(ModelingSeedDefinitions.BPMN_KEY,
                loanContent(), ModelingSeedDefinitions.BPMN_XML);
        assertThat(problems.stream().filter(ValidationProblem::isError))
                .isEmpty();
    }

    @Test
    void missingDecisionAndCalledElementAreErrors() throws Exception {
        JsonNode content = loanContent();
        addNode(content, "dmn1", "dmnTask");
        addNode(content, "call1", "callActivity");
        String xml = loanXml("armyBpmnAdvRefs").replace("</process>",
                "<serviceTask id=\"dmn1\" flowable:type=\"dmn\"/>"
                        + "<callActivity id=\"call1\"/></process>");
        var problems = validate("armyBpmnAdvRefs", content, xml);
        assertThat(hasError(problems,
                ProblemIds.BPMN_DMN_DECISION_MISSING)).isTrue();
        assertThat(hasError(problems,
                ProblemIds.BPMN_CALL_ELEMENT_MISSING)).isTrue();
    }

    @Test
    void ghostDecisionAndCalledElementAreErrors() throws Exception {
        ModelingDefinitionRepository repository =
                mock(ModelingDefinitionRepository.class);
        when(repository
                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(
                        anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        BpmnValidator withDirectory = new BpmnValidator(new XmlInspector(),
                null, null, null, repository);
        JsonNode content = loanContent();
        addNode(content, "dmn1", "dmnTask")
                .withObject("/props").put("decisionKey", "noSuchDecisionXYZ");
        addNode(content, "call1", "callActivity")
                .withObject("/props")
                .put("calledElement", "noSuchProcessXYZ");
        String xml = loanXml("armyBpmnAdvGhost").replace("</process>",
                "<serviceTask id=\"dmn1\" flowable:type=\"dmn\"/>"
                        + "<callActivity id=\"call1\" "
                        + "calledElement=\"noSuchProcessXYZ\"/></process>");
        var problems = withDirectory.validate("default", "armyBpmnAdvGhost",
                content, xml);
        assertThat(hasError(problems,
                ProblemIds.BPMN_DECISION_REFERENCE_NOT_FOUND)).isTrue();
        assertThat(hasError(problems,
                ProblemIds.BPMN_CALL_REFERENCE_NOT_FOUND)).isTrue();
    }

    @Test
    void auditTaskWithoutTypeIsErrorNotWarning() throws Exception {
        JsonNode content = loanContent();
        addNode(content, "audit1", "auditTask");
        String xml = loanXml("armyBpmnAdvAudit").replace("</process>",
                "<serviceTask id=\"audit1\" "
                        + "flowable:delegateExpression=\"${auditTask}\"/>"
                        + "</process>");
        var problems = validate("armyBpmnAdvAudit", content, xml);
        assertThat(hasError(problems,
                ProblemIds.BPMN_AUDIT_TYPE_MISSING)).isTrue();
    }

    @Test
    void badCronDomainAndGarbageDueDateAreErrors() throws Exception {
        JsonNode content = loanContent();
        ObjectNode timer = addNode(content, "timer1", "intermediateTimer");
        timer.withObject("/props").put("timerCycle", "0 0 25 * * ?");
        for (JsonNode node : content.get("nodes")) {
            if ("reviewApplication".equals(node.get("id").asText())) {
                ((ObjectNode) node).put("dueDate", "not-a-date");
            }
        }
        String xml = loanXml("armyBpmnAdvTimer").replace("</process>",
                "<intermediateCatchEvent id=\"timer1\"/></process>");
        var problems = validate("armyBpmnAdvTimer", content, xml);
        assertThat(hasError(problems, ProblemIds.BPMN_TIMER_INVALID))
                .isTrue();
        assertThat(hasError(problems, ProblemIds.BPMN_DUE_DATE_INVALID))
                .isTrue();
        assertThat(BpmnValidator.isValidTimerValue("0 0 12 * * ?"))
                .isTrue();
        assertThat(BpmnValidator.isValidTimerValue("0 0 25 * * ?"))
                .isFalse();
        assertThat(BpmnValidator.isValidTimerValue("0 15 10 ? * MON-FRI"))
                .isTrue();
        assertThat(BpmnValidator.isValidTimerValue("0 0 12 32 * ?"))
                .isFalse();
    }

    @Test
    void xmlOnlyModelWithEmptyGraphValidatesOnXml() throws Exception {
        JsonNode empty = mapper.readTree("{\"nodes\":[],\"edges\":[]}");
        var problems = validate("loanApproval", empty,
                ModelingSeedDefinitions.BPMN_XML);
        assertThat(problems.stream().filter(ValidationProblem::isError))
                .isEmpty();
        String badXml = ModelingSeedDefinitions.BPMN_XML.replace(
                " flowable:delegateExpression=\"${serviceRegistryTask}\"", "");
        var bad = validate("loanApproval", empty, badXml);
        // sr:service extension still implements it; removing both fails.
        String noImpl = badXml.replace(
                "<sr:service key=\"customerService\" "
                        + "operation=\"lookupCustomer\"/>", "");
        assertThat(hasError(validate("loanApproval", empty, noImpl),
                ProblemIds.BPMN_SERVICE_IMPLEMENTATION_MISSING)).isTrue();
        assertThat(bad).isNotNull();
    }

    @Test
    void malformedXmlMessageHasNoParserInternals() throws Exception {
        var problems = validate("armyBpmnBadXml", loanContent(),
                "<definitions><process id=\"armyBpmnBadXml\">");
        assertThat(hasError(problems, ProblemIds.XML_NOT_WELL_FORMED))
                .isTrue();
        assertThat(problems.stream().map(ValidationProblem::message))
                .noneMatch(message -> message.contains("javax")
                        || message.contains("ParseError")
                        || message.contains("XMLStreamException")
                        || message.contains("TransformerException"));
    }
}
