package com.example.spike.engineshared.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Permanent regression MRR-353/354 (IDREF77/78 major
 * assurance): tCase declared sequence/cardinality/text/
 * plain attr, tCmmnElement/tBaseElement documentation-
 * extensionElements sequence on every element,
 * documentation attr/content + xs:ID value
 * (caseRoles/role/documentation id, definitions xml:id),
 * plain attribute la tren model element theo map attr
 * khai bao XSD (BPMN userTask, CMMN humanTask/stage/task;
 * vendor/flowable/declared giu, plain governing convert
 * flowable form).
 */
class ModelReferenceRootFixIdref7778Test {

    private static String bpmnXml(String inner) {
        return "<definitions "
                + "xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + "id=\"defs\" targetNamespace=\"http://example.org/army\">"
                + "<process id=\"p7778\" isExecutable=\"true\">"
                + inner + "</process></definitions>";
    }

    private static final String FLOW =
            "<startEvent id=\"start\"/><endEvent id=\"end\"/>"
            + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
            + "targetRef=\"t1\"/>"
            + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" "
            + "targetRef=\"end\"/>";

    private static String cmmnCase(String caseAttrs,
            String caseInner) {
        return "<cmmn:definitions "
                + "xmlns:cmmn=\"http://www.omg.org/spec/CMMN/20151109/MODEL\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:flowable=\"http://flowable.org/cmmn\" "
                + "id=\"Defs\" targetNamespace=\"http://example.org/army\">"
                + "<cmmn:case id=\"c1\" " + caseAttrs + ">"
                + caseInner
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

    // ---------- IDREF77 / MRR-353 tCase sequence ----------

    @Test
    void cmmnCaseDeclaredSequenceCardinalityTextAttr() {
        String xml = cmmnCase("foo=\"bar\" vendor:keep=\"1\"",
                "stray"
                + "<cmmn:caseRoles>"
                + "<cmmn:role name=\"reviewer\"/>"
                + "</cmmn:caseRoles>"
                + PLAN
                + "<cmmn:caseRoles>"
                + "<cmmn:role name=\"second\"/>"
                + "</cmmn:caseRoles>"
                + "<cmmn:output name=\"out1\"/>"
                + "<cmmn:input name=\"in1\"/>");
        String compiled = compile(xml);
        assertThat(compiled).contains("reviewer")
                .contains("vendor:keep")
                .doesNotContain(" foo=")
                .doesNotContain("second")
                .doesNotContain("stray");
        // Sequence: casePlanModel < caseRoles < input < output.
        assertThat(compiled.indexOf("casePlanModel"))
                .isLessThan(compiled.indexOf("caseRoles"));
        assertThat(compiled.indexOf("caseRoles"))
                .isLessThan(compiled.indexOf("input"));
        assertThat(compiled.indexOf("input"))
                .isLessThan(compiled.indexOf("output"));
        // Guard: doc + ext + plan + caseRoles > role giu.
        String guard = compile(cmmnCase("",
                "<cmmn:documentation>doc</cmmn:documentation>"
                + "<cmmn:extensionElements><vendor:meta/>"
                + "</cmmn:extensionElements>"
                + PLAN
                + "<cmmn:caseRoles>"
                + "<cmmn:role name=\"reviewer\"/>"
                + "</cmmn:caseRoles>"));
        assertThat(guard).contains("reviewer")
                .contains("vendor:meta");
        assertThat(guard.indexOf("documentation"))
                .isLessThan(guard.indexOf("extensionElements"));
        assertThat(guard.indexOf("casePlanModel"))
                .isLessThan(guard.indexOf("caseRoles"));
    }

    // ---------- IDREF77 / MRR-353 doc/ext sequence ----------

    @Test
    void documentationExtensionSequenceEveryElement() {
        // CMMN humanTask ext + doc; task type=java duplicate
        // extensionElements, field o ban thu hai (merge giu).
        String cmmn = cmmnCase("",
                "<cmmn:casePlanModel id=\"plan\">"
                + "<cmmn:planItem id=\"pi_t1\" "
                + "definitionRef=\"t1\"/>"
                + "<cmmn:humanTask id=\"t1\" name=\"T1\">"
                + "<cmmn:extensionElements><vendor:meta/>"
                + "</cmmn:extensionElements>"
                + "<cmmn:documentation>hdoc</cmmn:documentation>"
                + "</cmmn:humanTask>"
                + "<cmmn:task id=\"t2\" name=\"T2\" "
                + "flowable:type=\"java\">"
                + "<cmmn:extensionElements><vendor:meta2/>"
                + "</cmmn:extensionElements>"
                + "<cmmn:extensionElements>"
                + "<flowable:field name=\"operation\" "
                + "stringValue=\"x\"/>"
                + "</cmmn:extensionElements>"
                + "</cmmn:task>"
                + "</cmmn:casePlanModel>");
        String compiled = compile(cmmn);
        assertThat(compiled).contains("hdoc")
                .contains("vendor:meta")
                .contains("vendor:meta2")
                .contains("flowable:field");
        assertThat(compiled.indexOf("documentation"))
                .isLessThan(compiled.indexOf("extensionElements"));
        // Duplicate extensionElements cua t2 merge con mot.
        assertThat(compiled.split("extensionElements").length)
                .isLessThanOrEqualTo(5);
        // BPMN userTask ext + doc cung lop tBaseElement.
        String bpmn = compile(bpmnXml(
                "<userTask id=\"t1\">"
                + "<extensionElements><vendor:meta/>"
                + "</extensionElements>"
                + "<documentation>udoc</documentation>"
                + "</userTask>" + FLOW));
        assertThat(bpmn).contains("udoc")
                .contains("vendor:meta");
        assertThat(bpmn.indexOf("documentation"))
                .isLessThan(bpmn.indexOf("extensionElements"));
    }

    // ---------- IDREF77 / MRR-353 documentation + xs:ID ---

    @Test
    void documentationAttrContentAndIdValues() {
        String xml = cmmnCase("",
                "<cmmn:documentation foo=\"bar\" "
                + "vendor:drop=\"1\">note"
                + "<cmmn:role name=\"firstChild\"/>"
                + "<cmmn:milestone name=\"secondChild\"/>"
                + "</cmmn:documentation>"
                + PLAN
                + "<cmmn:caseRoles id=\"123\">"
                + "<cmmn:role id=\"456\" name=\"badId\"/>"
                + "<cmmn:role id=\" plan \" name=\"dupId\"/>"
                + "<cmmn:role id=\"role1\" name=\"goodId\"/>"
                + "</cmmn:caseRoles>");
        String compiled = compile(xml);
        assertThat(compiled).contains("note")
                .doesNotContain("firstChild")
                .contains("badId").contains("dupId")
                .contains("goodId").contains("role1")
                .doesNotContain("secondChild")
                .doesNotContain(" foo=")
                .doesNotContain("vendor:drop")
                .doesNotContain("id=\"123\"")
                .doesNotContain("id=\"456\"")
                .doesNotContain("id=\" plan \"");
        // Guard: documentation id/textFormat + text giu.
        String guard = compile(cmmnCase("",
                "<cmmn:documentation id=\"doc1\" "
                + "textFormat=\"text/plain\">note"
                + "</cmmn:documentation>" + PLAN));
        assertThat(guard).contains("doc1")
                .contains("text/plain").contains("note");
    }

    @Test
    void extensionDefinitionsXmlIdDuplicateStripped() {
        String xml = bpmnXml(
                "<userTask id=\"t1\"><extensionElements>"
                + "<vendor:meta>"
                + "<bpmn:definitions "
                + "targetNamespace=\"http://example.org/x\" "
                + "xml:id=\"t1\"/>"
                + "<bpmn:definitions "
                + "targetNamespace=\"http://example.org/y\" "
                + "xml:id=\"uniqueDefs\"/>"
                + "</vendor:meta>"
                + "</extensionElements></userTask>" + FLOW);
        String compiled = compile(xml);
        assertThat(compiled).contains("uniqueDefs")
                .doesNotContain("xml:id=\"t1\"");
    }

    // ---------- IDREF78 / MRR-354 plain attr la ----------

    @Test
    void plainStrangeAttrOnModelElementsStripped() {
        // BPMN userTask foo strip; declared + vendor giu;
        // plain governing assignee convert flowable form.
        String bpmn = compile(bpmnXml(
                "<userTask id=\"t1\" foo=\"bar\" "
                + "vendor:keep=\"1\" "
                + "implementation=\"##unspecified\" "
                + "assignee=\"olivia\"/>" + FLOW));
        assertThat(bpmn).doesNotContain(" foo=")
                .contains("vendor:keep")
                .contains("implementation=")
                .contains("flowable:assignee=\"olivia\"");
        // CMMN humanTask/stage/task foo strip; declared +
        // vendor giu; plain type convert flowable:type.
        String cmmn = compile(cmmnCase("",
                "<cmmn:casePlanModel id=\"plan\">"
                + "<cmmn:planItem id=\"pi_t1\" "
                + "definitionRef=\"t1\"/>"
                + "<cmmn:humanTask id=\"t1\" name=\"T1\" "
                + "foo=\"bar\" vendor:keep=\"1\" "
                + "isBlocking=\"true\"/>"
                + "<cmmn:stage id=\"s1\" name=\"S1\" "
                + "foo=\"bar\" autoComplete=\"true\"/>"
                + "<cmmn:task id=\"t2\" name=\"T2\" "
                + "foo=\"bar\" type=\"java\"/>"
                + "</cmmn:casePlanModel>"));
        assertThat(cmmn).doesNotContain(" foo=")
                .contains("vendor:keep")
                .contains("isBlocking=")
                .contains("autoComplete=")
                .contains("flowable:type=\"java\"");
    }
}
