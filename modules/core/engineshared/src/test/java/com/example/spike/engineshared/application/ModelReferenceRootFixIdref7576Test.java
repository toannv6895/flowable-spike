package com.example.spike.engineshared.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Permanent regression MRR-351/352 (IDREF75/76 major
 * assurance): flowable:field CMMN chi giu tren owner
 * converter nhan (ServiceTask theo flowable:type
 * java/http/mail/script/send-event, DecisionTask, field
 * trong listener); case documentation/extensionElements
 * sequence reorder ve dau; extension lax bpmn:definitions/
 * import du required normalize attr/text/child invalid
 * (guard sach + vendor attr definitions giu); caseRoles/
 * role content XSD normalize (guard role giu).
 */
class ModelReferenceRootFixIdref7576Test {

    private static String bpmnXml(String inner) {
        return "<definitions "
                + "xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" "
                + "id=\"defs\" targetNamespace=\"http://example.org/army\">"
                + "<process id=\"p7576\" isExecutable=\"true\">"
                + inner + "</process></definitions>";
    }

    private static final String FLOW =
            "<startEvent id=\"start\"/><endEvent id=\"end\"/>"
            + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
            + "targetRef=\"t1\"/>"
            + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" "
            + "targetRef=\"end\"/>";

    private static String cmmnCase(String caseInner) {
        return "<cmmn:definitions "
                + "xmlns:cmmn=\"http://www.omg.org/spec/CMMN/20151109/MODEL\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:flowable=\"http://flowable.org/cmmn\" "
                + "id=\"Defs\" targetNamespace=\"http://example.org/army\">"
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

    private static String taskWithField(String element,
            String attrs) {
        return cmmnCase("<cmmn:casePlanModel id=\"plan\">"
                + "<cmmn:planItem id=\"pi_t1\" definitionRef=\"t1\"/>"
                + "<cmmn:" + element + " id=\"t1\" name=\"T1\" "
                + attrs + ">"
                + "<cmmn:extensionElements>"
                + "<flowable:field name=\"operation\" "
                + "stringValue=\"x\"/><vendor:meta/>"
                + "</cmmn:extensionElements></cmmn:" + element + ">"
                + "</cmmn:casePlanModel>");
    }

    // ---------- IDREF75a / MRR-351 field guard ----------

    @Test
    void cmmnFieldOnlyOnConverterOwners() {
        // Plain task / type la / casePage / external-worker /
        // processTask / caseTask: converter throw, strip.
        for (String xml : new String[] {
                taskWithField("task", ""),
                taskWithField("task",
                        "flowable:type=\"bogus\""),
                taskWithField("task",
                        "flowable:type=\"casePage\""),
                taskWithField("task",
                        "flowable:type=\"external-worker\""),
                taskWithField("processTask",
                        "flowable:processRef=\"p1\""),
                taskWithField("caseTask",
                        "flowable:caseRef=\"c2\"")}) {
            assertThat(compile(xml))
                    .doesNotContain("flowable:field")
                    .contains("vendor:meta");
        }
        // Guard: ServiceTask types + DecisionTask giu field.
        for (String type : new String[] {"java", "http",
                "mail", "script", "send-event"}) {
            assertThat(compile(taskWithField("task",
                    "flowable:type=\"" + type + "\"")))
                    .contains("flowable:field");
        }
        assertThat(compile(taskWithField("decisionTask", "")))
                .contains("flowable:field");
        // Guard: field trong taskListener (FlowableListener)
        // tren humanTask giu.
        String listener = cmmnCase(
                "<cmmn:casePlanModel id=\"plan\">"
                + "<cmmn:planItem id=\"pi_t1\" definitionRef=\"t1\"/>"
                + "<cmmn:humanTask id=\"t1\" name=\"T1\">"
                + "<cmmn:extensionElements>"
                + "<flowable:taskListener event=\"create\" "
                + "class=\"com.example.Listener\">"
                + "<flowable:field name=\"x\" stringValue=\"y\"/>"
                + "</flowable:taskListener>"
                + "</cmmn:extensionElements></cmmn:humanTask>"
                + "</cmmn:casePlanModel>");
        assertThat(compile(listener)).contains("flowable:field");
    }

    // ---------- IDREF75b / MRR-351 case sequence ----------

    @Test
    void cmmnCaseDocumentationSequenceReordered() {
        String ext = "<cmmn:extensionElements>"
                + "<vendor:meta/></cmmn:extensionElements>";
        String doc = "<cmmn:documentation>doc</cmmn:documentation>";
        // ext + doc + plan.
        String a = compile(cmmnCase(ext + doc + PLAN));
        assertThat(a.indexOf("documentation"))
                .isLessThan(a.indexOf("extensionElements"));
        assertThat(a.indexOf("extensionElements"))
                .isLessThan(a.indexOf("casePlanModel"));
        assertThat(a).contains("vendor:meta");
        // doc + ext + doc + plan.
        String b = compile(cmmnCase(doc + ext + doc + PLAN));
        assertThat(b.lastIndexOf("documentation"))
                .isLessThan(b.indexOf("extensionElements"));
        // doc sau plan (khong extension).
        String c = compile(cmmnCase(PLAN + doc));
        assertThat(c.indexOf("documentation"))
                .isLessThan(c.indexOf("casePlanModel"));
        // Guard: doc + ext + plan giu nguyen thu tu.
        String guard = compile(cmmnCase(doc + ext + PLAN));
        assertThat(guard.indexOf("documentation"))
                .isLessThan(guard.indexOf("extensionElements"));
        assertThat(guard).contains("vendor:meta");
    }

    // ---------- IDREF75c / MRR-351 definitions/import ----------

    @Test
    void extensionDefinitionsImportFullNormalize() {
        String xml = bpmnXml(
                "<userTask id=\"t1\"><extensionElements>"
                + "<vendor:meta>"
                + "<bpmn:definitions id=\"goodDefs\" "
                + "targetNamespace=\"http://example.org/x\" "
                + "foo=\"bar\" vendor:keep=\"1\" "
                + "xsi:nil=\"true\">hello"
                + "<vendor:child/>"
                + "<bpmn:import namespace=\"http://example.org/y\" "
                + "location=\"y.xsd\" "
                + "importType=\"http://www.w3.org/2001/XMLSchema\" "
                + "foo=\"bar\" vendor:drop=\"1\">text"
                + "<vendor:inner/></bpmn:import>"
                + "</bpmn:definitions>"
                + "<bpmn:import namespace=\"http://example.org/z\" "
                + "location=\"z.xsd\" "
                + "importType=\"http://www.w3.org/2001/XMLSchema\" "
                + "foo=\"bar\">stray<vendor:inner/></bpmn:import>"
                + "</vendor:meta><vendor:pureMeta/>"
                + "</extensionElements></userTask>" + FLOW);
        String compiled = compile(xml);
        assertThat(compiled).contains("goodDefs")
                .contains("vendor:keep")
                .contains("y.xsd").contains("z.xsd")
                .contains("vendor:pureMeta")
                .doesNotContain("foo=")
                .doesNotContain("vendor:drop")
                .doesNotContain("vendor:child")
                .doesNotContain("vendor:inner")
                .doesNotContain("hello")
                .doesNotContain("stray")
                .doesNotContain("xsi:nil");
    }

    // ---------- IDREF76 / MRR-352 caseRoles ----------

    @Test
    void cmmnCaseRolesContentNormalized() {
        String xml = cmmnCase(PLAN
                + "<cmmn:caseRoles foo=\"bar\" vendor:keep=\"1\">"
                + "<cmmn:role name=\"reviewer\" foo=\"bar\">"
                + "stray<cmmn:documentation>rdoc</cmmn:documentation>"
                + "<vendor:inner/></cmmn:role>"
                + "<cmmn:caseRole name=\"bad\"/>"
                + "<thingNoNs/>hello"
                + "<cmmn:documentation>doc</cmmn:documentation>"
                + "<cmmn:extensionElements><vendor:meta/>"
                + "</cmmn:extensionElements>"
                + "</cmmn:caseRoles>");
        String compiled = compile(xml);
        assertThat(compiled).contains("reviewer")
                .contains("vendor:keep")
                .contains("vendor:meta")
                .doesNotContain(":caseRole ")
                .doesNotContain("thingNoNs")
                .doesNotContain("vendor:inner")
                .doesNotContain("foo=")
                .doesNotContain("hello")
                .doesNotContain("stray");
        // Sequence caseRoles: documentation < extension < role.
        int roles = compiled.indexOf("caseRoles");
        assertThat(compiled.indexOf("documentation", roles))
                .isLessThan(compiled.indexOf(
                        "extensionElements", roles));
        assertThat(compiled.indexOf("extensionElements", roles))
                .isLessThan(compiled.indexOf("role", roles));
        // Guard: caseRoles > role sach giu.
        String guard = compile(cmmnCase(PLAN
                + "<cmmn:caseRoles>"
                + "<cmmn:role name=\"reviewer\"/>"
                + "</cmmn:caseRoles>"));
        assertThat(guard).contains("reviewer");
    }
}
