package com.example.spike.bpmn.application;

import com.example.spike.dmn.application.DmnValidator;
import com.example.spike.engineshared.api.XmlInspector;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Wave-2 BPMN dev round 1 (first vote) regression tests:
 * bpmn-qa-adversarial-1 script sandbox and bpmn-qa-runtime-2 DMN
 * decision-service deploy blocked by empty placeholder content.
 */
class BpmnDevWave2FirstVoteRound1Test {

    private final ObjectMapper mapper = new ObjectMapper();
    private final BpmnValidator validator =
            new BpmnValidator(new XmlInspector());

    private static boolean hasError(List<ValidationProblem> problems,
            String id) {
        return problems.stream().anyMatch(problem ->
                id.equals(problem.id()) && problem.isError());
    }

    private JsonNode scriptContent(String script) throws Exception {
        String escaped = script.replace("\\", "\\\\")
                .replace("\"", "\\\"");
        return mapper.readTree("""
                {"nodes":[
                  {"id":"start","type":"startEvent","label":"Start",
                   "props":{}},
                  {"id":"calc","type":"scriptTask","label":"Calc",
                   "props":{"scriptFormat":"groovy","script":"%s"}},
                  {"id":"end","type":"endEvent","label":"End","props":{}}],
                 "edges":[
                  {"id":"f1","source":"start","target":"calc"},
                  {"id":"f2","source":"calc","target":"end"}]}
                """.formatted(escaped));
    }

    private String scriptXml(String key, String script) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             targetNamespace="http://example.com/spike">
                  <process id="%s" isExecutable="true">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="calc"/>
                    <scriptTask id="calc" scriptFormat="groovy">
                      <script>%s</script>
                    </scriptTask>
                    <sequenceFlow id="f2" sourceRef="calc" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(key, script);
    }

    @Test
    void fileReadingScriptIsValidationError() throws Exception {
        String script = "new File('/etc/passwd').text";
        var problems = validator.validateProblems("default", "armyBpmnDevEvil",
                scriptContent(script),
                scriptXml("armyBpmnDevEvil", script));
        assertThat(hasError(problems,
                ProblemIds.BPMN_SCRIPT_UNSAFE)).isTrue();
    }

    @Test
    void systemExitScriptIsValidationErrorContentAndXml()
            throws Exception {
        String script = "System.exit(0)";
        var problems = validator.validateProblems("default", "armyBpmnDevSys",
                scriptContent(script),
                scriptXml("armyBpmnDevSys", script));
        assertThat(hasError(problems,
                ProblemIds.BPMN_SCRIPT_UNSAFE)).isTrue();
        // XML-only model (no editor content) is blocked too.
        var xmlOnly = validator.validateProblems("default", "armyBpmnDevSys",
                mapper.readTree("{}"),
                scriptXml("armyBpmnDevSys", script));
        assertThat(hasError(xmlOnly,
                ProblemIds.BPMN_SCRIPT_UNSAFE)).isTrue();
    }

    @Test
    void reflectionAndEngineAccessBypassesAreBlocked() {
        for (String script : List.of(
                "x = ''.class.forName('java.lang.System')",
                "x = amount['class']",
                "execution.getProcessEngineServices()",
                "import java.io.File",
                "x = { it + 1 }",
                "amount.value = 3",
                "x = \"${System.exit(0)}\"",
                "Runtime.getRuntime().exec('id')")) {
            assertThat(ScriptSafetyChecker.problem(script))
                    .as(script).isPresent();
        }
    }

    @Test
    void safeAssignmentScriptsStayValid() throws Exception {
        for (String script : List.of(
                "execution.setVariable('score', salary / 100)",
                "execution.setVariable('calculated', true)",
                "total = amount * 2 + fee",
                "approved = amount > 1000 && score >= 50",
                "label = approved ? 'yes' : 'no'",
                "1")) {
            assertThat(ScriptSafetyChecker.problem(script))
                    .as(script).isEmpty();
        }
        String script = "execution.setVariable('score', salary / 100)";
        var problems = validator.validateProblems("default", "armyBpmnDevSafe",
                scriptContent(script),
                scriptXml("armyBpmnDevSafe", script));
        assertThat(hasError(problems,
                ProblemIds.BPMN_SCRIPT_UNSAFE)).isFalse();
    }

    @Test
    void dmnEmptyPlaceholderContentDoesNotBlockXmlDeploy()
            throws Exception {
        String key = "armyBpmnDevDecision";
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="https://www.omg.org/spec/DMN/20191111/MODEL/"
                             id="definitions_%s" name="E2E"
                             namespace="http://flowable.org/dmn">
                  <inputData id="inputSalary" name="salary">
                    <variable id="inputSalary_var" name="salary"
                              typeRef="number"/>
                  </inputData>
                  <decisionService id="%s_service" name="service">
                    <outputDecision href="#%s"/>
                    <inputData href="#inputSalary"/>
                  </decisionService>
                  <decision id="%s" name="Decision">
                    <informationRequirement id="req1">
                      <requiredInput href="#inputSalary"/>
                    </informationRequirement>
                    <decisionTable id="%sTable" hitPolicy="FIRST">
                      <input id="inSalary" label="Salary">
                        <inputExpression id="inSalaryExpr"
                                         typeRef="number">
                          <text>salary</text>
                        </inputExpression>
                      </input>
                      <output id="outApproved" label="Approved"
                              name="approved" typeRef="boolean"/>
                      <rule id="r1">
                        <inputEntry id="e1"><text>&gt;= 1000</text></inputEntry>
                        <outputEntry id="o1"><text>true</text></outputEntry>
                      </rule>
                      <rule id="r2">
                        <inputEntry id="e2"><text>-</text></inputEntry>
                        <outputEntry id="o2"><text>false</text></outputEntry>
                      </rule>
                    </decisionTable>
                  </decision>
                </definitions>
                """.formatted(key, key, key, key, key);
        JsonNode placeholder = mapper.readTree(
                "{\"hitPolicy\":\"FIRST\",\"inputs\":[],"
                        + "\"outputs\":[],\"rules\":[]}");
        var problems = new DmnValidator(new XmlInspector())
                .validateProblems(key, placeholder, xml);
        assertThat(problems.stream()
                .filter(ValidationProblem::isError).toList()).isEmpty();
    }
}
