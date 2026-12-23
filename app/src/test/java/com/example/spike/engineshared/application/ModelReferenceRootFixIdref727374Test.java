package com.example.spike.engineshared.application;

import com.example.spike.bpmn.application.BpmnValidator;
import com.example.spike.engineshared.api.XmlInspector;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * Permanent regression MRR-348/349/350 (IDREF72/73/74 major
 * assurance): boundary content sequence + stray text, timer
 * plain attr + stray text validator chan (guard doc/extension
 * truoc timer, cancelActivity whitespace boolean); extension
 * lax nested vendor bpmn:definitions/import thieu required
 * strip (guard du required giu); flowable:field CMMN owner
 * khong task-like strip (guard cmmn task + BPMN field);
 * extensionElements case sau casePlanModel reorder ve truoc
 * (guard vendor giu).
 */
class ModelReferenceRootFixIdref727374Test {

    private final BpmnValidator validator =
            new BpmnValidator(new XmlInspector());
    private final ObjectMapper mapper = new ObjectMapper();

    private List<ValidationProblem> validate(String key,
            String processInner) throws Exception {
        String xml = bpmnXml(key, processInner);
        return validator.validateProblems("default", key,
                mapper.readTree("{\"nodes\":[],\"edges\":[]}"), xml);
    }

    private static boolean has(List<ValidationProblem> problems,
            String id) {
        return problems.stream().anyMatch(p -> id.equals(p.id())
                && "error".equals(p.severity()));
    }

    private static String boundary(String attrs, String inner) {
        return "<startEvent id=\"start\"/><userTask id=\"t1\"/>"
                + "<boundaryEvent id=\"b1\" attachedToRef=\"t1\" "
                + attrs + ">" + inner + "</boundaryEvent>"
                + "<endEvent id=\"end\"/><endEvent id=\"end2\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "targetRef=\"t1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" "
                + "targetRef=\"end\"/>"
                + "<sequenceFlow id=\"f3\" sourceRef=\"b1\" "
                + "targetRef=\"end2\"/>";
    }

    private static final String TIMER =
            "<timerEventDefinition><timeDuration>PT1H"
            + "</timeDuration></timerEventDefinition>";

    private static String bpmnXml(String key, String inner) {
        return "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + "id=\"defs\" targetNamespace=\"http://example.org/army\">"
                + "<process id=\"" + key + "\" isExecutable=\"true\">"
                + inner + "</process></definitions>";
    }

    private static final String FLOW =
            "<startEvent id=\"start\"/>"
            + "<endEvent id=\"end\"/>"
            + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
            + "targetRef=\"t1\"/>"
            + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" "
            + "targetRef=\"end\"/>";

    private static String cmmnXml(String planInner,
            String caseExtra) {
        return "<cmmn:definitions "
                + "xmlns:cmmn=\"http://www.omg.org/spec/CMMN/20151109/MODEL\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:flowable=\"http://flowable.org/cmmn\" "
                + "id=\"Defs\" targetNamespace=\"http://example.org/army\">"
                + "<cmmn:case id=\"c1\">"
                + "<cmmn:casePlanModel id=\"plan\">"
                + planInner
                + "</cmmn:casePlanModel>"
                + caseExtra
                + "</cmmn:case></cmmn:definitions>";
    }

    private static final String HUMAN =
            "<cmmn:planItem id=\"pi_t1\" definitionRef=\"t1\"/>"
            + "<cmmn:humanTask id=\"t1\" name=\"T1\"/>";

    // ---------- IDREF72 / MRR-348 ----------

    @Test
    void boundaryContentSequenceBlocked() throws Exception {
        // 72a con model la trong boundary.
        assertThat(has(validate("p72a", boundary("", TIMER
                + "<userTask id=\"inner\"/>")),
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        // 72b extensionElements sau timerEventDefinition.
        assertThat(has(validate("p72b", boundary("", TIMER
                + "<extensionElements><vendor:meta/>"
                + "</extensionElements>")),
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        // 72c stray text trong boundary.
        assertThat(has(validate("p72c", boundary("",
                "hello" + TIMER)),
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        // Guard: documentation + extension truoc timer,
        // cancelActivity whitespace boolean, vendor attr.
        var guard = validate("p72g", boundary(
                "cancelActivity=\" false \" vendor:foo=\"bar\"",
                "<documentation>doc</documentation>"
                + "<extensionElements><vendor:meta/>"
                + "</extensionElements>" + TIMER));
        assertThat(has(guard,
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isFalse();
        assertThat(has(guard, ProblemIds.BPMN_TIMER_INVALID))
                .isFalse();
    }

    @Test
    void timerPlainAttrAndStrayTextBlocked() throws Exception {
        // 72d plain attr la tren timerEventDefinition.
        assertThat(has(validate("p72d", boundary("",
                "<timerEventDefinition foo=\"bar\">"
                + "<timeDuration>PT1H</timeDuration>"
                + "</timerEventDefinition>")),
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        // 72e stray text trong timerEventDefinition.
        assertThat(has(validate("p72e", boundary("",
                "<timerEventDefinition>hello"
                + "<timeDuration>PT1H</timeDuration>"
                + "</timerEventDefinition>")),
                ProblemIds.BPMN_TIMER_INVALID)).isTrue();
        // Guard: id + vendor attr tren timer.
        var guard = validate("p72h", boundary("",
                "<timerEventDefinition id=\"timer1\" "
                + "vendor:foo=\"bar\">"
                + "<timeDuration>PT1H</timeDuration>"
                + "</timerEventDefinition>"));
        assertThat(has(guard,
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isFalse();
        assertThat(has(guard, ProblemIds.BPMN_TIMER_INVALID))
                .isFalse();
    }

    @Test
    void extensionNestedDefinitionsImportDeclared() {
        String xml = bpmnXml("p72f",
                "<userTask id=\"t1\"><extensionElements>"
                + "<vendor:meta>"
                + "<bpmn:definitions id=\"badDefs\"/>"
                + "<bpmn:import id=\"badImport\"/>"
                + "<bpmn:definitions id=\"goodDefs\" "
                + "targetNamespace=\"http://example.org/x\"/>"
                + "<bpmn:import namespace=\"http://example.org/y\" "
                + "location=\"y.xsd\" "
                + "importType=\"http://www.w3.org/2001/XMLSchema\"/>"
                + "</vendor:meta><vendor:pureMeta/>"
                + "</extensionElements></userTask>" + FLOW);
        String compiled = new ModelTypeTaskCompiler()
                .compile(xml, "default");
        assertThat(compiled).doesNotContain("badDefs")
                .doesNotContain("badImport")
                .contains("goodDefs")
                .contains("y.xsd")
                .contains("vendor:pureMeta");
    }

    // ---------- IDREF73 / MRR-349 ----------

    @Test
    void cmmnFlowableFieldWrongElementTypeStripped() {
        String xml = cmmnXml(
                "<cmmn:planItem id=\"pi_t1\" definitionRef=\"t1\"/>"
                + "<cmmn:humanTask id=\"t1\" name=\"T1\">"
                + "<cmmn:extensionElements>"
                + "<flowable:field name=\"y\">"
                + "<flowable:string>w</flowable:string>"
                + "</flowable:field>"
                + "<vendor:meta/>"
                + "</cmmn:extensionElements></cmmn:humanTask>",
                "");
        String compiled = new ModelTypeTaskCompiler()
                .compile(xml, "default");
        assertThat(compiled).doesNotContain("flowable:field")
                .contains("vendor:meta")
                .contains("humanTask");
        // Guard: field tren cmmn:task type=java
        // (ServiceTask, MRR-351 sua guard plain task cu).
        String guard = cmmnXml(
                "<cmmn:planItem id=\"pi_t1\" definitionRef=\"t1\"/>"
                + "<cmmn:task id=\"t1\" name=\"T1\" "
                + "flowable:type=\"java\">"
                + "<cmmn:extensionElements>"
                + "<flowable:field name=\"operation\" "
                + "stringValue=\"x\"/>"
                + "</cmmn:extensionElements></cmmn:task>",
                "");
        assertThat(new ModelTypeTaskCompiler()
                .compile(guard, "default"))
                .contains("flowable:field");
        // Guard: BPMN field giu.
        String bpmn = bpmnXml("p73g",
                "<userTask id=\"t1\"><extensionElements>"
                + "<flowable:field name=\"x\">"
                + "<flowable:string>v</flowable:string>"
                + "</flowable:field>"
                + "</extensionElements></userTask>" + FLOW);
        assertThat(new ModelTypeTaskCompiler()
                .compile(bpmn, "default"))
                .contains("flowable:field");
    }

    // ---------- IDREF74 / MRR-350 ----------

    @Test
    void cmmnCaseExtensionAfterPlanModelReordered() {
        String xml = cmmnXml(HUMAN,
                "<cmmn:extensionElements><vendor:meta/>"
                + "<thingNoNs/></cmmn:extensionElements>");
        String compiled = new ModelTypeTaskCompiler()
                .compile(xml, "default");
        assertThat(compiled).contains("vendor:meta")
                .doesNotContain("thingNoNs");
        assertThat(compiled.indexOf("extensionElements"))
                .isLessThan(compiled.indexOf("casePlanModel"));
        // Rong sau casePlanModel cung reorder.
        String empty = cmmnXml(HUMAN,
                "<cmmn:extensionElements/>");
        String compiledEmpty = new ModelTypeTaskCompiler()
                .compile(empty, "default");
        assertThat(compiledEmpty.indexOf("extensionElements"))
                .isLessThan(compiledEmpty.indexOf("casePlanModel"));
        // Guard: truoc casePlanModel giu nguyen vi tri.
        String guard = cmmnXml(HUMAN, "")
                .replace("<cmmn:casePlanModel",
                        "<cmmn:extensionElements>"
                        + "<vendor:meta/>"
                        + "</cmmn:extensionElements>"
                        + "<cmmn:casePlanModel");
        String compiledGuard = new ModelTypeTaskCompiler()
                .compile(guard, "default");
        assertThat(compiledGuard).contains("vendor:meta");
        assertThat(compiledGuard.indexOf("extensionElements"))
                .isLessThan(compiledGuard.indexOf("casePlanModel"));
    }
}
