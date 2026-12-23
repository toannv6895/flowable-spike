package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.XmlDom;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Permanent regression MRR-355 (IDREF79 major assurance):
 * doc/ext sequence tren mixed-content element
 * (tBaseElementWithMixedContent/tCmmnElementWithMixedContent)
 * + definitions placement, plain attr map theo
 * (element, parent/type) cho local name multi-type
 * (CMMN input/output bindingRef, BPMN condition language),
 * plain declared attr lexical boolean/integer. Compiler
 * normalize deploy copy, stored giu nguyen, guard hop le
 * giu (mixed doc/ext strip nhu timer branch vi converter
 * doc expression text lan metadata).
 */
class ModelReferenceRootFixIdref79Test {

    private static String bpmnXml(String inner) {
        return bpmnXml(inner, "", "isExecutable=\"true\"");
    }

    private static String bpmnXml(String inner, String defsInner,
            String processAttrs) {
        return "<definitions "
                + "xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + "id=\"defs\" targetNamespace=\"http://example.org/army\">"
                + defsInner
                + "<process id=\"p79\" " + processAttrs + ">"
                + inner + "</process></definitions>";
    }

    private static final String FLOW =
            "<startEvent id=\"start\"/><userTask id=\"t1\"/>"
            + "<endEvent id=\"end\"/>"
            + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
            + "targetRef=\"t1\"/>"
            + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" "
            + "targetRef=\"end\"/>";

    private static String cmmnXml(String caseInner,
            String defsInner) {
        return "<cmmn:definitions "
                + "xmlns:cmmn=\"http://www.omg.org/spec/CMMN/20151109/MODEL\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:flowable=\"http://flowable.org/cmmn\" "
                + "id=\"Defs\" targetNamespace=\"http://example.org/army\">"
                + defsInner
                + "<cmmn:case id=\"c1\">" + caseInner
                + "</cmmn:case></cmmn:definitions>";
    }

    private static final String PLAN =
            "<cmmn:casePlanModel id=\"plan\">"
            + "<cmmn:planItem id=\"pi_t1\" definitionRef=\"t1\"/>"
            + "<cmmn:humanTask id=\"t1\" name=\"T1\"/>"
            + "</cmmn:casePlanModel>";

    private static String compile(String xml) {
        return new ModelTypeTaskCompiler().compile(xml, "default");
    }

    // ---------- mixed-content doc/ext ----------

    @Test
    void mixedContentDocExtStrippedExpressionKept()
            throws Exception {
        // Validator trich expression tu text truc tiep,
        // khong lan documentation (MRR-355).
        var doc = XmlDom.parse(bpmnXml(FLOW
                + "<sequenceFlow id=\"f3\" sourceRef=\"start\" "
                + "targetRef=\"end\"><conditionExpression>"
                + "<documentation>d79</documentation>${x}"
                + "</conditionExpression></sequenceFlow>"));
        assertThat(XmlDom.childText(
                XmlDom.elements(doc, "sequenceFlow").get(2),
                "conditionExpression")).isEqualTo("${x}");
        // BPMN conditionExpression ext+doc va duplicate
        // extensionElements; guard doc+ext cung strip
        // (converter text), expression giu nguyen.
        String bpmn = compile(bpmnXml(FLOW
                + "<sequenceFlow id=\"f3\" sourceRef=\"start\" "
                + "targetRef=\"end\"><conditionExpression>"
                + "<extensionElements><vendor:a/>"
                + "</extensionElements>"
                + "<documentation>d79</documentation>"
                + "<extensionElements><vendor:b/>"
                + "</extensionElements>${x &gt; 1}"
                + "</conditionExpression></sequenceFlow>"));
        assertThat(bpmn).contains("${x &gt; 1}")
                .doesNotContain("d79")
                .doesNotContain("vendor:a")
                .doesNotContain("vendor:b");
        String guard = compile(bpmnXml(FLOW
                + "<sequenceFlow id=\"f3\" sourceRef=\"start\" "
                + "targetRef=\"end\"><conditionExpression>"
                + "<documentation>gdoc</documentation>"
                + "<extensionElements><vendor:meta/>"
                + "</extensionElements>${y}"
                + "</conditionExpression></sequenceFlow>"));
        assertThat(guard).contains("${y}")
                .doesNotContain("gdoc")
                .doesNotContain("vendor:meta");
        // CMMN condition ext+doc, timerExpression duplicate
        // extensionElements.
        String cmmn = compile(cmmnXml(
                "<cmmn:casePlanModel id=\"plan\">"
                + "<cmmn:planItem id=\"pi_t1\" "
                + "definitionRef=\"t1\">"
                + "<cmmn:entryCriterion id=\"ec1\" "
                + "sentryRef=\"s1\"/></cmmn:planItem>"
                + "<cmmn:sentry id=\"s1\"><cmmn:ifPart id=\"if1\">"
                + "<cmmn:condition>"
                + "<cmmn:extensionElements><vendor:meta/>"
                + "</cmmn:extensionElements>"
                + "<cmmn:documentation>cdoc</cmmn:documentation>"
                + "${x}</cmmn:condition></cmmn:ifPart>"
                + "</cmmn:sentry>"
                + "<cmmn:planItem id=\"pi_e1\" "
                + "definitionRef=\"e1\"/>"
                + "<cmmn:timerEventListener id=\"e1\" name=\"E1\">"
                + "<cmmn:timerExpression>"
                + "<cmmn:extensionElements><vendor:a/>"
                + "</cmmn:extensionElements>"
                + "<cmmn:extensionElements><vendor:b/>"
                + "</cmmn:extensionElements>PT1H"
                + "</cmmn:timerExpression>"
                + "</cmmn:timerEventListener>"
                + "<cmmn:humanTask id=\"t1\" name=\"T1\"/>"
                + "</cmmn:casePlanModel>", ""));
        assertThat(cmmn).contains("${x}").contains("PT1H")
                .doesNotContain("cdoc")
                .doesNotContain("vendor:meta")
                .doesNotContain("vendor:a")
                .doesNotContain("vendor:b");
    }

    // ---------- definitions placement ----------

    @Test
    void definitionsDocExtPlacement() {
        // BPMN definitions documentation + extensionElements
        // khong co trong tDefinitions: strip.
        String bpmn = compile(bpmnXml(FLOW,
                "<documentation>defsDoc</documentation>"
                + "<extensionElements><vendor:meta/>"
                + "</extensionElements>",
                "isExecutable=\"true\""));
        assertThat(bpmn).contains("userTask")
                .doesNotContain("defsDoc")
                .doesNotContain("vendor:meta");
        // CMMN definitions documentation + extensionElements
        // strip ke ca guard sau case (converter NPE live).
        String cmmn = compile(cmmnXml(PLAN,
                "<cmmn:documentation>defsDoc</cmmn:documentation>"
                + "<cmmn:extensionElements><vendor:before/>"
                + "</cmmn:extensionElements>"));
        assertThat(cmmn).doesNotContain("defsDoc")
                .doesNotContain("vendor:before");
        String guard = compile(cmmnXml(PLAN, "")
                .replace("</cmmn:definitions>",
                        "<cmmn:extensionElements><vendor:after/>"
                        + "</cmmn:extensionElements>"
                        + "</cmmn:definitions>"));
        assertThat(guard).doesNotContain("vendor:after")
                .contains("humanTask");
    }

    // ---------- plain attr multi-type ----------

    @Test
    void plainAttrMultiTypeByParent() {
        // CMMN process/decision input/output bindingRef +
        // bindingRefinement strip; guard case input +
        // process input khong bindingRef giu.
        String cmmn = compile(cmmnXml(PLAN
                + "<cmmn:input name=\"caseIn\" bindingRef=\"x\"/>",
                "")
                .replace("</cmmn:definitions>",
                        "<cmmn:process id=\"proc1\" name=\"P\">"
                        + "<cmmn:input name=\"in1\" "
                        + "bindingRef=\"x\">"
                        + "<cmmn:bindingRefinement>${r}"
                        + "</cmmn:bindingRefinement></cmmn:input>"
                        + "<cmmn:input name=\"inGuard\"/>"
                        + "</cmmn:process>"
                        + "<cmmn:decision id=\"dec1\" name=\"D\">"
                        + "<cmmn:output name=\"out1\" "
                        + "bindingRef=\"x\"/></cmmn:decision>"
                        + "</cmmn:definitions>"));
        assertThat(cmmn).contains("bindingRef=\"x\"")
                .contains("inGuard").contains("out1")
                .doesNotContain("bindingRefinement");
        // Chi case input con bindingRef (1 lan).
        assertThat(cmmn.split("bindingRef=").length).isEqualTo(2);
        // BPMN conditional condition language strip; guard
        // complexBehavior condition language giu.
        String bpmn = compile(bpmnXml(
                "<startEvent id=\"start\">"
                + "<conditionalEventDefinition id=\"ced1\">"
                + "<condition language=\"http://example.org/lang\" "
                + "evaluatesToTypeRef=\"xsd:boolean\">${x}"
                + "</condition></conditionalEventDefinition>"
                + "</startEvent>"
                // MRR-357 / IDREF81: guard complexBehavior
                // dung parent MI (trong complexGateway la
                // sai parent, bi strip).
                + "<userTask id=\"t2\">"
                + "<multiInstanceLoopCharacteristics>"
                + "<complexBehaviorDefinition>"
                + "<condition language=\"http://example.org/keep\">"
                + "${y}</condition>"
                + "</complexBehaviorDefinition>"
                + "</multiInstanceLoopCharacteristics>"
                + "</userTask>"
                + "<userTask id=\"t1\"/><endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "targetRef=\"t1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" "
                + "targetRef=\"end\"/>"));
        assertThat(bpmn).doesNotContain("example.org/lang")
                .doesNotContain("evaluatesToTypeRef")
                .contains("example.org/keep");
    }

    // ---------- plain declared lexical ----------

    @Test
    void plainDeclaredLexicalBooleanQuantity() {
        // BPMN startQuantity=abc, completionQuantity=1.5,
        // process isExecutable=yes strip ve default; guard
        // quantity hop le + boolean whitespace-collapse giu.
        String bpmn = compile(bpmnXml(
                "<startEvent id=\"start\"/>"
                + "<userTask id=\"t1\" startQuantity=\"abc\" "
                + "completionQuantity=\"1.5\"/>"
                + "<endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "targetRef=\"t1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" "
                + "targetRef=\"end\"/>",
                "", "isExecutable=\"yes\""));
        assertThat(bpmn).doesNotContain("startQuantity")
                .doesNotContain("completionQuantity")
                .doesNotContain("isExecutable");
        String guard = compile(bpmnXml(
                "<startEvent id=\"start\" isInterrupting=\" true \"/>"
                + "<userTask id=\"t1\" startQuantity=\" 2 \" "
                + "completionQuantity=\"+3\"/>"
                + "<endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "targetRef=\"t1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" "
                + "targetRef=\"end\"/>"));
        assertThat(guard).contains("isInterrupting")
                .contains("startQuantity")
                .contains("completionQuantity")
                .contains("isExecutable=\"true\"");
        // CMMN isBlocking=yes, autoComplete=yes strip;
        // guard isBlocking whitespace true giu.
        String cmmn = compile(cmmnXml(
                "<cmmn:casePlanModel id=\"plan\" "
                + "autoComplete=\"yes\">"
                + "<cmmn:planItem id=\"pi_t1\" "
                + "definitionRef=\"t1\"/>"
                + "<cmmn:humanTask id=\"t1\" name=\"T1\" "
                + "isBlocking=\"yes\"/>"
                + "<cmmn:task id=\"t2\" name=\"T2\" "
                + "isBlocking=\" true \"/>"
                + "</cmmn:casePlanModel>", ""));
        assertThat(cmmn).doesNotContain("autoComplete")
                .doesNotContain("isBlocking=\"yes\"")
                .contains("isBlocking=\" true \"");
    }
}
