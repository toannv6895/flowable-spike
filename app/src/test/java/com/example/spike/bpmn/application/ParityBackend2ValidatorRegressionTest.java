package com.example.spike.bpmn.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.spike.cmmn.application.CmmnDeployCompiler;
import com.example.spike.cmmn.application.CmmnXmlSchemaChecker;
import com.example.spike.engineshared.application.ModelTypeTaskCompiler;
import org.junit.jupiter.api.Test;

/**
 * Parity ledger backend slice 2 (2026-12-24):
 * INT-REV-RUNTIME-6 (vendor-prefix extension must not count as an
 * sr service implementation) and INT-REV-QA2-1 (schema-gate
 * line/column must skip fake tags inside XML comments).
 */
class ParityBackend2ValidatorRegressionTest {

    private static String bpmnWithExtension(String extension) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    xmlns:flowable="http://flowable.org/bpmn"
                    xmlns:sr="http://orchestrate.example/sr"
                    xmlns:vendor="http://vendor.example/extensions"
                    xmlns:form="http://example.com/form"
                    targetNamespace="http://example.com/parity2">
                  <process id="p1" isExecutable="true">
                    <serviceTask id="svc" name="Svc">
                      <extensionElements>
                        %s
                      </extensionElements>
                    </serviceTask>
                  </process>
                </definitions>
                """.formatted(extension);
    }

    @Test
    void vendorPrefixReferenceIsNotServiceImplementation() {
        String xml = bpmnWithExtension(
                "<vendor:reference decisionServiceKey=\"ghost\"/>");
        assertThat(BpmnGraphRules.xmlServiceImplementationIds(null, xml))
                .as("vendor:reference is not an sr extension")
                .doesNotContain("svc");
    }

    @Test
    void vendorPrefixServiceIsNotServiceImplementation() {
        String xml = bpmnWithExtension(
                "<vendor:service key=\"k\" operation=\"op\"/>");
        assertThat(BpmnGraphRules.xmlServiceImplementationIds(null, xml))
                .doesNotContain("svc");
    }

    @Test
    void formReferenceIsNotServiceImplementation() {
        String xml = bpmnWithExtension(
                "<form:reference key=\"loanApplication\"/>");
        assertThat(BpmnGraphRules.xmlServiceImplementationIds(null, xml))
                .doesNotContain("svc");
    }

    @Test
    void realSrReferenceStillCountsAsImplementation() {
        String xml = bpmnWithExtension(
                "<sr:reference decisionServiceKey=\"decide\"/>");
        assertThat(BpmnGraphRules.xmlServiceImplementationIds(null, xml))
                .contains("svc");
    }

    @Test
    void realSrServiceStillCountsAsImplementation() {
        String xml = bpmnWithExtension(
                "<sr:service key=\"k\" operation=\"op\"/>");
        assertThat(BpmnGraphRules.xmlServiceImplementationIds(null, xml))
                .contains("svc");
    }

    @Test
    void schemaPositionSkipsFakeTagInComment() {
        String xml = """
                <?xml version="1.0"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    targetNamespace="http://example.com/parity2">
                  <case id="c1" name="c1">
                    <casePlanModel id="plan" name="Plan">
                      <!-- <planItem id="pi_fake" definitionRef="main" formKey="fake"/> -->
                      <planItem id="pi_main" definitionRef="main"/>
                      <humanTask id="main" name="M" formKey="f1"/>
                      <planItem id="pi_bad" definitionRef="main" formKey="f2"/>
                    </casePlanModel>
                  </case>
                </definitions>
                """;
        var problem = new CmmnXmlSchemaChecker(
                CmmnDeployCompiler.createDefault(
                        new ModelTypeTaskCompiler()))
                .schemaProblem(xml);
        assertThat(problem).isPresent();
        // formKey sai o dong 10 (planItem pi_bad), khong phai tag gia
        // trong comment dong 7 hay humanTask hop le dong 9.
        assertThat(problem.get()).contains("line 10")
                .contains("'formKey'")
                .contains("'planItem'");
    }

    @Test
    void schemaPositionSkipsFakeTagInCdata() {
        String xml = """
                <?xml version="1.0"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    targetNamespace="http://example.com/parity2">
                  <case id="c1" name="c1">
                    <casePlanModel id="plan" name="Plan">
                      <planItem id="pi_main" definitionRef="main"/>
                      <humanTask id="main" name="M"><documentation><![CDATA[<planItem formKey="fake"/>]]></documentation></humanTask>
                      <planItem id="pi_bad" definitionRef="main" formKey="f2"/>
                    </casePlanModel>
                  </case>
                </definitions>
                """;
        var problem = new CmmnXmlSchemaChecker(
                CmmnDeployCompiler.createDefault(
                        new ModelTypeTaskCompiler()))
                .schemaProblem(xml);
        assertThat(problem).isPresent();
        assertThat(problem.get()).contains("line 9")
                .contains("'formKey'")
                .contains("'planItem'");
    }
}
