package com.example.spike.bpmn.application;

import com.example.spike.engineshared.api.XmlInspector;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.example.spike.engineshared.domain.ModelingSeedDefinitions;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Wave-2 BPMN dev round 1 regression tests for the voted findings
 * bpmn-qa-runtime-1/2/3 and bpmn-qa-adversarial-2/4/5: validate must
 * agree with deploy/start (sổ tay §7.1/§7.2).
 */
class BpmnDevWave2Round1Test {

    private final ObjectMapper mapper = new ObjectMapper();
    private final BpmnValidator validator =
            new BpmnValidator(new XmlInspector());

    private List<ValidationProblem> validate(String key, JsonNode content,
            String xml) {
        return validator.validateProblems("default", key, content, xml);
    }

    private JsonNode loanContent() throws Exception {
        return mapper.readTree(ModelingSeedDefinitions.BPMN_CONTENT);
    }

    private static boolean hasError(List<ValidationProblem> problems,
            String id) {
        return problems.stream().anyMatch(problem ->
                id.equals(problem.id()) && problem.isError());
    }

    private static boolean hasWarning(List<ValidationProblem> problems,
            String id) {
        return problems.stream().anyMatch(problem ->
                id.equals(problem.id()) && !problem.isError());
    }

    @Test
    void seedModelStaysValid() throws Exception {
        var problems = validate(ModelingSeedDefinitions.BPMN_KEY,
                loanContent(), ModelingSeedDefinitions.BPMN_XML);
        assertThat(problems.stream().filter(ValidationProblem::isError))
                .isEmpty();
    }

    @Test
    void badGatewayConditionIsValidationError() throws Exception {
        String content = """
                {"nodes":[
                  {"id":"start","type":"startEvent","label":"Start"},
                  {"id":"gw","type":"exclusiveGateway","label":"Gw"},
                  {"id":"endA","type":"endEvent","label":"A"},
                  {"id":"endB","type":"endEvent","label":"B"}],
                 "edges":[
                  {"id":"f1","source":"start","target":"gw"},
                  {"id":"f2","source":"gw","target":"endA",
                   "condition":"${amount >>== }"},
                  {"id":"f3","source":"gw","target":"endB"}]}
                """;
        String xml = """
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                    targetNamespace="http://example.com/spike">
                  <process id="armyBpmnGwBad" isExecutable="true">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="gw"/>
                    <exclusiveGateway id="gw" default="f3"/>
                    <sequenceFlow id="f2" sourceRef="gw" targetRef="endA">
                      <conditionExpression xsi:type="tFormalExpression">\
                ${amount &gt;&gt;== }</conditionExpression>
                    </sequenceFlow>
                    <sequenceFlow id="f3" sourceRef="gw" targetRef="endB"/>
                    <endEvent id="endA"/><endEvent id="endB"/>
                  </process>
                </definitions>
                """;
        var problems = validate("armyBpmnGwBad",
                mapper.readTree(content), xml);
        assertThat(hasError(problems, ProblemIds.BPMN_CONDITION_INVALID))
                .isTrue();
    }

    @Test
    void serviceTaskWithoutImplementationIsValidationError()
            throws Exception {
        ObjectNode content = (ObjectNode) loanContent();
        for (JsonNode node : content.get("nodes")) {
            if ("lookupCustomer".equals(node.get("id").asText())) {
                ObjectNode task = (ObjectNode) node;
                task.remove("delegateExpression");
                task.remove("serviceKey");
                task.remove("operationKey");
            }
        }
        String xml = ModelingSeedDefinitions.BPMN_XML
                .replace("loanApproval", "armyBpmnSvcNoImpl")
                .replace(" flowable:delegateExpression=\"${serviceRegistryTask}\"",
                        "")
                .replace("<sr:service key=\"customerService\" "
                        + "operation=\"lookupCustomer\"/>", "");
        var problems = validate("armyBpmnSvcNoImpl", content, xml);
        assertThat(hasError(problems,
                ProblemIds.BPMN_SERVICE_IMPLEMENTATION_MISSING)).isTrue();
    }

    @Test
    void contentWithoutXmlIsValidationError() throws Exception {
        var problems = validate("armyBpmnNoXml", loanContent(), "");
        assertThat(hasError(problems, ProblemIds.XML_MISSING)).isTrue();
    }

    @Test
    void xmlProcessIdMismatchIsValidationError() throws Exception {
        String xml = ModelingSeedDefinitions.BPMN_XML
                .replace("id=\"loanApproval\"", "id=\"armyBpmnAdvOtherPid\"");
        var problems = validate("army-bpmn-adv-mismatch",
                loanContent(), xml);
        assertThat(hasError(problems, ProblemIds.XML_ID_MISMATCH)).isTrue();
    }

    @Test
    void badTimerAndExpressionsAreValidationErrors() throws Exception {
        ObjectNode content = (ObjectNode) loanContent();
        for (JsonNode node : content.get("nodes")) {
            ObjectNode task = (ObjectNode) node;
            switch (node.get("id").asText()) {
                case "reviewTimer" ->
                        task.put("timerDuration", "NOT-A-DURATION");
                case "reviewApplication" ->
                        task.put("assignee", "${ >>== }");
                case "lookupCustomer" ->
                        task.put("delegateExpression", "${ >>== }");
                default -> {
                }
            }
        }
        String xml = ModelingSeedDefinitions.BPMN_XML
                .replace("loanApproval", "armyBpmnAdvFields");
        var problems = validate("armyBpmnAdvFields", content, xml);
        assertThat(hasError(problems, ProblemIds.BPMN_TIMER_INVALID))
                .isTrue();
        assertThat(hasError(problems, ProblemIds.BPMN_EXPRESSION_INVALID))
                .isTrue();
    }

    @Test
    void orphanUnknownTypeAndDuplicateEdgeIdAreReported()
            throws Exception {
        ObjectNode content = (ObjectNode) loanContent();
        var nodes = (tools.jackson.databind.node.ArrayNode)
                content.get("nodes");
        nodes.addObject().put("id", "orphanTask").put("type", "userTask")
                .put("label", "Orphan");
        nodes.addObject().put("id", "quantum").put("type", "quantumTask")
                .put("label", "Quantum");
        var edges = (tools.jackson.databind.node.ArrayNode)
                content.get("edges");
        edges.addObject().put("id", "flowStart").put("source", "start")
                .put("target", "reviewApplication");
        String xml = ModelingSeedDefinitions.BPMN_XML
                .replace("loanApproval", "armyBpmnAdvGraph");
        var problems = validate("armyBpmnAdvGraph", content, xml);
        assertThat(hasWarning(problems, ProblemIds.BPMN_NODE_UNREACHABLE))
                .isTrue();
        assertThat(hasWarning(problems, ProblemIds.BPMN_NODE_TYPE_UNKNOWN))
                .isTrue();
        assertThat(hasError(problems, ProblemIds.BPMN_EDGE_ID_DUPLICATE))
                .isTrue();
    }

    @Test
    void timerValueShapes() {
        assertThat(BpmnValidator.isValidTimerValue("PT4H")).isTrue();
        assertThat(BpmnValidator.isValidTimerValue("P1DT2H")).isTrue();
        assertThat(BpmnValidator.isValidTimerValue("R3/PT10H")).isTrue();
        assertThat(BpmnValidator.isValidTimerValue("${dueDate}")).isTrue();
        assertThat(BpmnValidator.isValidTimerValue("NOT-A-DURATION"))
                .isFalse();
        assertThat(BpmnValidator.isValidTimerValue("${ >>== }")).isFalse();
    }
}
