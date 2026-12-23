package com.example.spike.bpmn.application;

import com.example.spike.engineshared.api.EngineErrorMessages;
import com.example.spike.engineshared.api.XmlInspector;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.example.spike.engineshared.domain.ModelingSeedDefinitions;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Wave-2 BPMN dev round 1 (fresh vote) regression tests:
 * runtime-2 service reference only in the diagram, adversarial-1
 * duplicated XML element id, adversarial-2 audit delegate without
 * auditType. Validate must block all three before deploy/start
 * (sổ tay §7.1), and the seed model must stay clean.
 */
class BpmnDevWave2FreshRound1Test {

    private final ObjectMapper mapper = new ObjectMapper();
    private final BpmnValidator validator =
            new BpmnValidator(new XmlInspector());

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

    @Test
    void seedModelStaysClean() throws Exception {
        var problems = validator.validateProblems("loanApproval", loanContent(),
                loanXml("loanApproval"));
        assertThat(problems.stream()
                .filter(ValidationProblem::isError)).isEmpty();
    }

    @Test
    void serviceKeyOnlyInDiagramIsError() throws Exception {
        String key = "armyBpmnDevServiceGhost";
        // Diagram keeps serviceKey/operationKey; the XML service task
        // loses its sr:service extension (runtime-2 repro).
        String xml = loanXml(key).replaceAll(
                "(?s)<extensionElements>\\s*<sr:service.*?</extensionElements>",
                "");
        var problems = validator.validateProblems(key, loanContent(), xml);
        assertThat(hasError(problems,
                ProblemIds.BPMN_CONTENT_XML_MISMATCH)).isTrue();
        assertThat(problems.stream().anyMatch(problem ->
                problem.message().contains("lookupCustomer")
                        && problem.message().contains("service")))
                .isTrue();
    }

    @Test
    void duplicatedXmlElementIdIsErrorNamingBoth() throws Exception {
        String key = "armyBpmnDevDupId";
        JsonNode content = mapper.readTree("""
                {"nodes":[
                  {"id":"s","type":"startEvent","label":"Start"},
                  {"id":"e","type":"endEvent","label":"End"}],
                 "edges":[{"id":"f","source":"s","target":"e"}]}
                """);
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             targetNamespace="http://example.com/spike">
                  <process id="%s" isExecutable="true">
                    <startEvent id="s"/>
                    <userTask id="s" flowable:assignee="olivia"/>
                    <sequenceFlow id="f" sourceRef="s" targetRef="e"/>
                    <endEvent id="e"/>
                  </process>
                </definitions>
                """.formatted(key);
        var problems = validator.validateProblems(key, content, xml);
        assertThat(hasError(problems,
                ProblemIds.BPMN_NODE_ID_DUPLICATE)).isTrue();
        assertThat(problems.stream().anyMatch(problem ->
                problem.message().contains("'s'")
                        && problem.message().contains("startEvent")
                        && problem.message().contains("userTask")))
                .isTrue();
    }

    @Test
    void auditDelegateWithoutAuditTypeIsError() throws Exception {
        String key = "armyBpmnDevAuditGhost";
        JsonNode content = mapper.readTree("""
                {"nodes":[
                  {"id":"s","type":"startEvent","label":"Start"},
                  {"id":"audit","type":"serviceTask","label":"Audit",
                   "delegateExpression":"${auditTask}"},
                  {"id":"e","type":"endEvent","label":"End"}],
                 "edges":[{"id":"f1","source":"s","target":"audit"},
                          {"id":"f2","source":"audit","target":"e"}]}
                """);
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             xmlns:sr="http://example.com/service-registry"
                             targetNamespace="http://example.com/spike">
                  <process id="%s" isExecutable="true">
                    <startEvent id="s"/>
                    <sequenceFlow id="f1" sourceRef="s" targetRef="audit"/>
                    <serviceTask id="audit"
                        flowable:delegateExpression="${auditTask}"/>
                    <sequenceFlow id="f2" sourceRef="audit" targetRef="e"/>
                    <endEvent id="e"/>
                  </process>
                </definitions>
                """.formatted(key);
        assertThat(hasError(validator.validateProblems(key, content, xml),
                ProblemIds.BPMN_AUDIT_TYPE_MISSING)).isTrue();

        // Same delegate with the audit type configured: no error.
        String configured = xml.replace(
                "flowable:delegateExpression=\"${auditTask}\"/>",
                "flowable:delegateExpression=\"${auditTask}\">"
                        + "<extensionElements>"
                        + "<sr:reference auditTask=\"true\""
                        + " auditType=\"approval\"/>"
                        + "</extensionElements></serviceTask>");
        JsonNode configuredContent = mapper.readTree("""
                {"nodes":[
                  {"id":"s","type":"startEvent","label":"Start"},
                  {"id":"audit","type":"serviceTask","label":"Audit",
                   "delegateExpression":"${auditTask}",
                   "auditType":"approval"},
                  {"id":"e","type":"endEvent","label":"End"}],
                 "edges":[{"id":"f1","source":"s","target":"audit"},
                          {"id":"f2","source":"audit","target":"e"}]}
                """);
        assertThat(hasError(
                validator.validateProblems(key, configuredContent, configured),
                ProblemIds.BPMN_AUDIT_TYPE_MISSING)).isFalse();
    }

    @Test
    void rawDelegateConfigErrorsBecomePlainLanguage() {
        assertThat(EngineErrorMessages.clean(
                "Audit task has no auditType configured", "fallback"))
                .contains("audit type")
                .doesNotContain("auditType");
        assertThat(EngineErrorMessages.clean(
                "Missing sr:service extension element", "fallback"))
                .contains("service")
                .doesNotContain("sr:service");
    }
}
