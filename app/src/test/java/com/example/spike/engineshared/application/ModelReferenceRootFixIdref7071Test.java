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
 * Permanent regression MRR-346/347 (IDREF70 + IDREF71 major
 * assurance): con khong-namespace/ns MODEL trong model
 * extensionElements strip (guard vendor/flowable); xsi:nil
 * tren model element strip (guard schemaLocation + vendor
 * trong extension); extension lax declared abstract/invalid
 * + id trung sau collapse strip mot co che DI+model
 * extension (guard vendor/declared du attr); enum whitespace
 * model so exact; boundary/timer attr/content theo XSD
 * validator chan (guard extensionElements truoc nhanh +
 * documentation trong nhanh).
 */
class ModelReferenceRootFixIdref7071Test {

    private final BpmnValidator validator =
            new BpmnValidator(new XmlInspector());
    private final ObjectMapper mapper = new ObjectMapper();

    private List<ValidationProblem> validate(String key,
            String processInner) throws Exception {
        String xml = "<?xml version=\"1.0\"?>"
                + "<definitions "
                + "xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<process id=\"" + key + "\" isExecutable=\"true\">"
                + processInner + "</process></definitions>";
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

    private static String bpmnXml(String processInner,
            String extra) {
        return "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" "
                + "xmlns:bpmndi=\"http://www.omg.org/spec/BPMN/20100524/DI\" "
                + "xmlns:dc=\"http://www.omg.org/spec/DD/20100524/DC\" "
                + "xmlns:di=\"http://www.omg.org/spec/DD/20100524/DI\" "
                + "id=\"defs\" targetNamespace=\"http://example.org/army\">"
                + "<process id=\"idref7071Proc\" isExecutable=\"true\">"
                + processInner + "</process>" + extra
                + "</definitions>";
    }

    private static final String FLOW =
            "<startEvent id=\"start\"/>"
            + "<endEvent id=\"end\"/>"
            + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
            + "targetRef=\"t1\"/>"
            + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" "
            + "targetRef=\"end\"/>";

    private static String cmmnXml(String humanInner,
            String extra) {
        return "<cmmn:definitions "
                + "xmlns:cmmn=\"http://www.omg.org/spec/CMMN/20151109/MODEL\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" "
                + "xmlns:cmmndi=\"http://www.omg.org/spec/CMMN/20151109/CMMNDI\" "
                + "xmlns:cdi=\"http://www.omg.org/spec/CMMN/20151109/DI\" "
                + "xmlns:cdc=\"http://www.omg.org/spec/CMMN/20151109/DC\" "
                + "id=\"Defs\" targetNamespace=\"http://example.org/army\">"
                + "<cmmn:case id=\"c1\"><cmmn:casePlanModel id=\"plan\">"
                + "<cmmn:planItem id=\"pi_t1\" definitionRef=\"t1\"/>"
                + "<cmmn:humanTask id=\"t1\" name=\"T1\">"
                + humanInner + "</cmmn:humanTask>"
                + "</cmmn:casePlanModel></cmmn:case>"
                + extra + "</cmmn:definitions>";
    }

    private static final String CB =
            "<cdc:Bounds x=\"1\" y=\"2\" width=\"3\" height=\"4\"/>";

    // ---------- IDREF70 / MRR-346 ----------

    @Test
    void bpmnModelExtensionNoNsAndModelChildStripped() {
        String xml = bpmnXml(
                "<userTask id=\"t1\"><extensionElements>"
                + "<thingNoNs/><thingNoNs2 xmlns=\"\"/>"
                + "<bpmn:thingModel/><bpmn:userTask id=\"nested\"/>"
                + "<vendor:meta/><flowable:field name=\"x\">"
                + "<flowable:string>v</flowable:string>"
                + "</flowable:field>"
                + "</extensionElements></userTask>" + FLOW, "");
        String compiled = new ModelTypeTaskCompiler()
                .compile(xml, "default");
        assertThat(compiled).doesNotContain("thingNoNs")
                .doesNotContain("thingModel")
                .doesNotContain("nested")
                .contains("vendor:meta")
                .contains("flowable:field")
                .contains("userTask");
    }

    @Test
    void cmmnModelExtensionNoNsAndModelChildStripped() {
        String xml = cmmnXml(
                "<cmmn:extensionElements>"
                + "<thingNoNs/><cmmn:thingModel/>"
                + "<vendor:meta/>"
                + "</cmmn:extensionElements>", "");
        String compiled = new ModelTypeTaskCompiler()
                .compile(xml, "default");
        assertThat(compiled).doesNotContain("thingNoNs")
                .doesNotContain("thingModel")
                .contains("vendor:meta")
                .contains("humanTask");
    }

    // ---------- IDREF71 / MRR-347 ----------

    @Test
    void xsiNilOnModelStrippedGuardKept() {
        String bpmn = bpmnXml(
                "<userTask id=\"t1\" xsi:nil=\"false\">"
                + "<extensionElements>"
                + "<vendor:meta xsi:nil=\"true\"/>"
                + "</extensionElements></userTask>"
                + "<boundaryEvent id=\"b1\" attachedToRef=\"t1\" "
                + "xsi:nil=\"true\">"
                + "<timerEventDefinition xsi:nil=\"false\">"
                + "<timeDuration xsi:nil=\"true\">PT1H"
                + "</timeDuration></timerEventDefinition>"
                + "</boundaryEvent>" + FLOW, "")
                .replace("<definitions ",
                        "<definitions xsi:nil=\"false\" "
                        + "xsi:schemaLocation=\"http://example.org/x x.xsd\" ")
                .replace("<process ",
                        "<process xsi:nil=\"true\" ");
        String compiled = new ModelTypeTaskCompiler()
                .compile(bpmn, "default");
        assertThat(compiled)
                .contains("vendor:meta xsi:nil=\"true\"")
                .contains("schemaLocation");
        assertThat(compiled.split("xsi:nil").length - 1)
                .isEqualTo(1);
        String cmmn = cmmnXml("", "")
                .replace("<cmmn:definitions ",
                        "<cmmn:definitions xsi:nil=\"false\" ")
                .replace("<cmmn:humanTask ",
                        "<cmmn:humanTask xsi:nil=\"true\" "
                        + "xsi:schemaLocation=\"http://example.org/y y.xsd\" ");
        String compiledCmmn = new ModelTypeTaskCompiler()
                .compile(cmmn, "default");
        assertThat(compiledCmmn).doesNotContain("xsi:nil")
                .contains("schemaLocation")
                .contains("humanTask");
    }

    @Test
    void extensionLaxAbstractDeclaredAndIdCollapse() {
        // cdi:extension: abstract declared + vendor boc
        // abstract + id trung sau collapse.
        String cmmn = cmmnXml("",
                "<cmmndi:CMMNDI><cmmndi:CMMNDiagram id=\"cd1\">"
                + "<cmmndi:CMMNShape id=\"csh1\" "
                + "cmmnElementRef=\"pi_t1\">"
                + "<cdi:extension>"
                + "<cdi:Style id=\"absStyle\"/>"
                + "<cmmndi:CMMNDiagramElement id=\"absElem\"/>"
                + "<vendor:meta><cdi:Style id=\"absNested\"/>"
                + "</vendor:meta>"
                + "<cmmndi:CMMNShape id=\" csh1 \" "
                + "cmmnElementRef=\"pi_t1\">" + CB
                + "<cmmndi:CMMNLabel/></cmmndi:CMMNShape>"
                + "<vendor:pureMeta/>"
                + "</cdi:extension>" + CB
                + "<cmmndi:CMMNLabel/></cmmndi:CMMNShape>"
                + "</cmmndi:CMMNDiagram></cmmndi:CMMNDI>");
        String compiled = new ModelTypeTaskCompiler()
                .compile(cmmn, "default");
        assertThat(compiled).doesNotContain("absStyle")
                .doesNotContain("absElem")
                .doesNotContain("absNested")
                .doesNotContain("id=\" csh1 \"")
                .contains("vendor:pureMeta")
                .contains("id=\"csh1\"");
        // Model extensionElements BPMN: declared invalid /
        // abstract strip, guard vendor + declared du attr.
        String bpmn = bpmnXml(
                "<userTask id=\"t1\"><extensionElements>"
                + "<bpmndi:BPMNShape id=\"bareBpmnShape\"/>"
                + "<dc:Bounds id=\"badBounds\" x=\"1\" y=\"2\" "
                + "width=\"3\"/>"
                + "<di:DiagramElement id=\"absDi\"/>"
                + "<vendor:meta><dc:Bounds id=\"nestedBad\" "
                + "x=\"1\" y=\"2\" width=\"3\"/></vendor:meta>"
                + "<dc:Bounds id=\"goodBounds\" x=\"1\" y=\"2\" "
                + "width=\"3\" height=\"4\"/>"
                + "<vendor:pureMeta/>"
                + "</extensionElements></userTask>" + FLOW, "");
        assertThat(new ModelTypeTaskCompiler()
                .compile(bpmn, "default"))
                .doesNotContain("bareBpmnShape")
                .doesNotContain("badBounds")
                .doesNotContain("absDi")
                .doesNotContain("nestedBad")
                .contains("dc:Bounds")
                .contains("vendor:pureMeta");
        // Model extensionElements CMMN declared tran.
        String cmmnModel = cmmnXml(
                "<cmmn:extensionElements>"
                + "<cmmndi:CMMNShape id=\"bareCmmnShape\"/>"
                + "<vendor:meta/>"
                + "</cmmn:extensionElements>", "");
        assertThat(new ModelTypeTaskCompiler()
                .compile(cmmnModel, "default"))
                .doesNotContain("bareCmmnShape")
                .contains("vendor:meta");
    }

    @Test
    void modelEnumWhitespaceExact() {
        String xml = bpmnXml(
                "<exclusiveGateway id=\"g1\" "
                + "gatewayDirection=\" Converging \"/>"
                + "<exclusiveGateway id=\"g2\" "
                + "gatewayDirection=\"Diverging\"/>"
                + "<userTask id=\"t1\"/>" + FLOW, "");
        String compiled = new ModelTypeTaskCompiler()
                .compile(xml, "default");
        assertThat(compiled)
                .doesNotContain(" Converging ")
                .contains("gatewayDirection=\"Diverging\"")
                .contains("g1");
        // Documentation trong nhanh timer: XSD hop le
        // nhung converter deploy fail (live 71l3) —
        // compiler strip metadata, giu text nhanh.
        String timer = bpmnXml(
                "<boundaryEvent id=\"b1\" attachedToRef=\"t1\">"
                + "<timerEventDefinition><timeDuration>"
                + "<documentation>note</documentation>PT1H"
                + "</timeDuration></timerEventDefinition>"
                + "</boundaryEvent><userTask id=\"t1\"/>"
                + FLOW, "");
        assertThat(new ModelTypeTaskCompiler()
                .compile(timer, "default"))
                .doesNotContain("documentation")
                .contains("PT1H");
    }

    @Test
    void boundaryAttrXsdBlocked() throws Exception {
        String timer = "<timerEventDefinition>"
                + "<timeDuration>PT1H</timeDuration>"
                + "</timerEventDefinition>";
        assertThat(has(validate("p71a",
                boundary("cancelActivity=\"yes\"", timer)),
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        assertThat(has(validate("p71b",
                boundary("foo=\"bar\"", timer)),
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        // Guard: boolean + vendor attr + parallelMultiple.
        var guard = validate("p71c", boundary(
                "cancelActivity=\"false\" parallelMultiple=\"true\" "
                + "vendor:foo=\"bar\"", timer));
        assertThat(has(guard,
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isFalse();
    }

    @Test
    void timerContentXsdBlockedGuardKept() throws Exception {
        assertThat(has(validate("p71d", boundary("",
                "<timerEventDefinition>"
                + "<timeDuration>PT1H</timeDuration>"
                + "<messageRef>m1</messageRef>"
                + "</timerEventDefinition>")),
                ProblemIds.BPMN_TIMER_INVALID)).isTrue();
        assertThat(has(validate("p71e", boundary("",
                "<timerEventDefinition>"
                + "<timeDuration>PT1H</timeDuration>"
                + "<extensionElements><vendor:meta/>"
                + "</extensionElements>"
                + "</timerEventDefinition>")),
                ProblemIds.BPMN_TIMER_INVALID)).isTrue();
        assertThat(has(validate("p71f", boundary("",
                "<timerEventDefinition>"
                + "<timeDuration>PT1H<userTask id=\"inner\"/>"
                + "</timeDuration></timerEventDefinition>")),
                ProblemIds.BPMN_TIMER_INVALID)).isTrue();
        assertThat(has(validate("p71g", boundary("",
                "<timerEventDefinition>"
                + "<timeDuration foo=\"bar\">PT1H</timeDuration>"
                + "</timerEventDefinition>")),
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        // Guard: extensionElements truoc nhanh +
        // documentation trong nhanh.
        var guard = validate("p71h", boundary("",
                "<timerEventDefinition>"
                + "<extensionElements><vendor:meta/>"
                + "</extensionElements>"
                + "<timeDuration><documentation/>PT1H</timeDuration>"
                + "</timerEventDefinition>"));
        assertThat(has(guard, ProblemIds.BPMN_TIMER_INVALID))
                .isFalse();
        assertThat(has(guard,
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isFalse();
    }
}
