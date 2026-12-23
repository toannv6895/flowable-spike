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
 * Permanent regression MRR-343..345 (IDREF66 reopen +
 * IDREF68 reopen + IDREF69 major assurance): boundary
 * attachedToRef required plain (MODEL-only = missing) +
 * timerEventDefinition dung mot nhanh cau hinh validator
 * chan nhat quan deploy; con khong-namespace trong
 * cdi:extension strip; CMMN extension lax declared-
 * descendant invalid strip (guard vendor/declared hop le),
 * xsi:type/nil tren DI strip, enum whitespace so exact,
 * leaf whitespace text strip.
 */
class ModelReferenceRootFixIdref666869Test {

    private final BpmnValidator validator =
            new BpmnValidator(new XmlInspector());
    private final ObjectMapper mapper = new ObjectMapper();

    private List<ValidationProblem> validate(String key,
            String processInner) throws Exception {
        String xml = "<?xml version=\"1.0\"?>"
                + "<definitions "
                + "xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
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

    private static String boundary(String attrs, String timer) {
        return "<startEvent id=\"start\"/><userTask id=\"t1\"/>"
                + "<boundaryEvent id=\"b1\" " + attrs + ">"
                + timer + "</boundaryEvent>"
                + "<endEvent id=\"end\"/><endEvent id=\"end2\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "targetRef=\"t1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" "
                + "targetRef=\"end\"/>"
                + "<sequenceFlow id=\"f3\" sourceRef=\"b1\" "
                + "targetRef=\"end2\"/>";
    }

    private static final String TIMER_OK =
            "<timerEventDefinition><timeDuration>PT1H"
            + "</timeDuration></timerEventDefinition>";

    // ---------- IDREF66 / MRR-343 ----------

    @Test
    void boundaryAttachedToRefRequiredPlain() throws Exception {
        assertThat(has(validate("p66a", boundary("", TIMER_OK)),
                ProblemIds.BPMN_BOUNDARY_ATTACHED_TO_MISSING))
                .isTrue();
        assertThat(has(validate("p66b",
                boundary("bpmn:attachedToRef=\"t1\"", TIMER_OK)),
                ProblemIds.BPMN_BOUNDARY_ATTACHED_TO_MISSING))
                .isTrue();
        assertThat(has(validate("p66c",
                boundary("attachedToRef=\"  \"", TIMER_OK)),
                ProblemIds.BPMN_BOUNDARY_ATTACHED_TO_MISSING))
                .isTrue();
        // Guard: plain hop le, dual plain+bpmn ghost metadata.
        assertThat(has(validate("p66d",
                boundary("attachedToRef=\"t1\"", TIMER_OK)),
                ProblemIds.BPMN_BOUNDARY_ATTACHED_TO_MISSING))
                .isFalse();
        var dual = validate("p66e", boundary(
                "attachedToRef=\"t1\" bpmn:attachedToRef=\"ghost\"",
                TIMER_OK));
        assertThat(has(dual,
                ProblemIds.BPMN_BOUNDARY_ATTACHED_TO_MISSING))
                .isFalse();
        assertThat(has(dual,
                ProblemIds.BPMN_BOUNDARY_ATTACHED_TO_UNKNOWN))
                .isFalse();
        assertThat(has(validate("p66f",
                boundary("attachedToRef=\"ghost\"", TIMER_OK)),
                ProblemIds.BPMN_BOUNDARY_ATTACHED_TO_UNKNOWN))
                .isTrue();
    }

    @Test
    void timerEventDefinitionNeedsOneBranch() throws Exception {
        assertThat(has(validate("p66g", boundary(
                "attachedToRef=\"t1\"", "<timerEventDefinition/>")),
                ProblemIds.BPMN_TIMER_INVALID)).isTrue();
        assertThat(has(validate("p66h",
                "<startEvent id=\"start\"><timerEventDefinition/>"
                + "</startEvent><userTask id=\"t1\"/>"
                + "<endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "targetRef=\"t1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" "
                + "targetRef=\"end\"/>"),
                ProblemIds.BPMN_TIMER_INVALID)).isTrue();
        assertThat(has(validate("p66i", boundary(
                "attachedToRef=\"t1\"",
                "<timerEventDefinition>"
                + "<timeDuration>PT1H</timeDuration>"
                + "<timeCycle>R/PT1H</timeCycle>"
                + "</timerEventDefinition>")),
                ProblemIds.BPMN_TIMER_INVALID)).isTrue();
        assertThat(has(validate("p66j", boundary(
                "attachedToRef=\"t1\"",
                "<timerEventDefinition>"
                + "<vendor:timeDuration>PT1H</vendor:timeDuration>"
                + "</timerEventDefinition>")),
                ProblemIds.BPMN_TIMER_INVALID)).isTrue();
        // Guard dung mot nhanh.
        assertThat(has(validate("p66k",
                boundary("attachedToRef=\"t1\"", TIMER_OK)),
                ProblemIds.BPMN_TIMER_INVALID)).isFalse();
    }

    // ---------- compiler helpers ----------

    private static String bpmnXml(String extra) {
        return "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" "
                + "xmlns:bpmndi=\"http://www.omg.org/spec/BPMN/20100524/DI\" "
                + "xmlns:dc=\"http://www.omg.org/spec/DD/20100524/DC\" "
                + "xmlns:di=\"http://www.omg.org/spec/DD/20100524/DI\" "
                + "id=\"defs\" targetNamespace=\"http://example.org/army\">"
                + "<process id=\"idref666869Proc\" isExecutable=\"true\">"
                + "<startEvent id=\"start\"/><userTask id=\"t1\"/>"
                + "<endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "targetRef=\"t1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" "
                + "targetRef=\"end\"/></process>"
                + extra + "</definitions>";
    }

    private static String cmmnXml(String extra) {
        return "<cmmn:definitions "
                + "xmlns:cmmn=\"http://www.omg.org/spec/CMMN/20151109/MODEL\" "
                + "xmlns:mdl=\"http://www.omg.org/spec/CMMN/20151109/MODEL\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" "
                + "xmlns:cmmndi=\"http://www.omg.org/spec/CMMN/20151109/CMMNDI\" "
                + "xmlns:cdi=\"http://www.omg.org/spec/CMMN/20151109/DI\" "
                + "xmlns:cdc=\"http://www.omg.org/spec/CMMN/20151109/DC\" "
                + "xmlns:dc=\"http://www.omg.org/spec/DD/20100524/DC\" "
                + "id=\"Defs\" targetNamespace=\"http://example.org/army\">"
                + "<cmmn:case id=\"c1\"><cmmn:casePlanModel id=\"plan\">"
                + "<cmmn:planItem id=\"pi_t1\" definitionRef=\"t1\"/>"
                + "<cmmn:humanTask id=\"t1\" name=\"T1\"/>"
                + "</cmmn:casePlanModel></cmmn:case>"
                + extra + "</cmmn:definitions>";
    }

    private static final String CB =
            "<cdc:Bounds x=\"1\" y=\"2\" width=\"3\" height=\"4\"/>";
    private static final String BOUNDS =
            "<dc:Bounds x=\"1\" y=\"2\" width=\"3\" height=\"4\"/>";

    private static String cmmnDiagram(String diagramInner,
            String wrapperExtra) {
        return "<cmmndi:CMMNDI>"
                + "<cmmndi:CMMNDiagram id=\"cd1\">" + diagramInner
                + "</cmmndi:CMMNDiagram>" + wrapperExtra
                + "</cmmndi:CMMNDI>";
    }

    private static String cmmnShape(String inner) {
        return "<cmmndi:CMMNShape id=\"csh1\" "
                + "cmmnElementRef=\"pi_t1\">" + inner + CB
                + "<cmmndi:CMMNLabel/></cmmndi:CMMNShape>";
    }

    // ---------- IDREF68 reopen / MRR-344 ----------

    @Test
    void cmmnExtensionNoNamespaceChildStripped() {
        String xml = cmmnXml(cmmnDiagram(
                "<cdi:extension><thingNoNs/>"
                + "<vendor:meta/></cdi:extension>"
                + cmmnShape("<cdi:extension><thingNoNs/>"
                        + "<mdl:thingModel/></cdi:extension>"),
                "<cmmndi:CMMNStyle id=\"st1\">"
                + "<cdi:extension><thingNoNs xmlns=\"\"/>"
                + "<vendor:styleMeta/></cdi:extension>"
                + "<cmmndi:FillColor red=\"1\" green=\"2\" "
                + "blue=\"3\"/></cmmndi:CMMNStyle>"));
        String compiled = new ModelTypeTaskCompiler()
                .compile(xml, "default");
        assertThat(compiled).doesNotContain("thingNoNs")
                .contains("vendor:meta")
                .contains("mdl:thingModel")
                .contains("vendor:styleMeta")
                .contains("CMMNShape").contains("FillColor");
    }

    // ---------- IDREF69 / MRR-345 ----------

    @Test
    void cmmnExtensionDeclaredInvalidStrippedGuardKept() {
        String xml = cmmnXml(cmmnDiagram(cmmnShape(
                "<cdi:extension>"
                + "<cdc:Bounds id=\"badBounds\" x=\"1\" y=\"2\" "
                + "width=\"3\"/>"
                + "<cmmndi:CMMNShape id=\"bareShape\"/>"
                + "<cmmndi:CMMNStyle id=\"badStyle\">"
                + "<cmmndi:FillColor id=\"badFill\" red=\"1\" "
                + "green=\"2\"/></cmmndi:CMMNStyle>"
                + "<vendor:meta><dc:Bounds id=\"nestedBad\" "
                + "x=\"1\" y=\"2\" width=\"3\"/></vendor:meta>"
                + "<vendor:pureMeta/>"
                + "<cmmndi:CMMNShape id=\"goodShape\" "
                + "cmmnElementRef=\"pi_t1\">" + CB
                + "<cmmndi:CMMNLabel/></cmmndi:CMMNShape>"
                + "<mdl:thingModel/>"
                + "</cdi:extension>"), ""));
        String compiled = new ModelTypeTaskCompiler()
                .compile(xml, "default");
        assertThat(compiled).doesNotContain("badBounds")
                .doesNotContain("bareShape")
                .doesNotContain("badFill")
                .doesNotContain("nestedBad")
                .contains("vendor:pureMeta")
                .contains("goodShape")
                .contains("mdl:thingModel")
                .contains("csh1");
    }

    @Test
    void xsiTypeNilStrippedSchemaLocationKept() {
        String bpmn = bpmnXml(
                "<bpmndi:BPMNDiagram id=\"d1\">"
                + "<bpmndi:BPMNPlane id=\"p1\" "
                + "bpmnElement=\"idref666869Proc\">"
                + "<bpmndi:BPMNShape id=\"sh1\" bpmnElement=\"t1\" "
                + "xsi:nil=\"false\" xsi:type=\"vendor:foo\" "
                + "xsi:schemaLocation=\"http://example.org/x x.xsd\" "
                + "xml:lang=\"vi\">" + BOUNDS
                + "</bpmndi:BPMNShape>"
                + "</bpmndi:BPMNPlane></bpmndi:BPMNDiagram>");
        assertThat(new ModelTypeTaskCompiler().compile(bpmn))
                .doesNotContain("xsi:nil")
                .doesNotContain("xsi:type")
                .contains("schemaLocation")
                .contains("xml:lang");
        String cmmn = cmmnXml(cmmnDiagram(
                "<cmmndi:CMMNShape id=\"csh1\" "
                + "cmmnElementRef=\"pi_t1\" xsi:nil=\"true\" "
                + "xsi:type=\"cmmndi:CMMNEdge\">" + CB
                + "<cmmndi:CMMNLabel/></cmmndi:CMMNShape>",
                "<cmmndi:CMMNStyle id=\"st1\" xsi:nil=\"false\" "
                + "xsi:schemaLocation=\"http://example.org/y y.xsd\">"
                + "<cmmndi:FillColor red=\"1\" green=\"2\" "
                + "blue=\"3\"/></cmmndi:CMMNStyle>"));
        assertThat(new ModelTypeTaskCompiler()
                .compile(cmmn, "default"))
                .doesNotContain("xsi:nil")
                .doesNotContain("xsi:type")
                .contains("schemaLocation")
                .contains("FillColor");
    }

    @Test
    void enumWhitespaceExactAndLeafWhitespaceStripped() {
        String bpmn = bpmnXml(
                "<bpmndi:BPMNDiagram id=\"d1\">"
                + "<bpmndi:BPMNPlane id=\"p1\" "
                + "bpmnElement=\"idref666869Proc\">"
                + "<bpmndi:BPMNShape id=\"sh1\" bpmnElement=\"t1\" "
                + "participantBandKind=\" top_initiating \">"
                + "<dc:Bounds x=\"1\" y=\"2\" width=\"3\" "
                + "height=\"4\">   </dc:Bounds>"
                + "</bpmndi:BPMNShape>"
                + "<bpmndi:BPMNShape id=\"sh2\" bpmnElement=\"start\" "
                + "participantBandKind=\"top_initiating\">"
                + BOUNDS + "</bpmndi:BPMNShape>"
                + "<bpmndi:BPMNEdge id=\"e1\" bpmnElement=\"f1\" "
                + "messageVisibleKind=\" initiating\">"
                + "<di:waypoint x=\"1\" y=\"2\">  </di:waypoint>"
                + "<di:waypoint x=\"3\" y=\"4\"/>"
                + "</bpmndi:BPMNEdge>"
                + "</bpmndi:BPMNPlane></bpmndi:BPMNDiagram>");
        String compiled = new ModelTypeTaskCompiler()
                .compile(bpmn);
        assertThat(compiled)
                .doesNotContain(" top_initiating ")
                .doesNotContain(" initiating\"")
                .contains("participantBandKind=\"top_initiating\"")
                .doesNotContain(">   </dc:Bounds>")
                .doesNotContain(">  </di:waypoint>")
                .contains("sh1").contains("e1");
        String cmmn = cmmnXml(cmmnDiagram(
                "<cmmndi:Size width=\"9\" height=\"9\">   "
                + "</cmmndi:Size>" + cmmnShape(""),
                "<cmmndi:CMMNStyle id=\"st1\" "
                + "labelHorizontalAlignement=\" center \">"
                + "<cmmndi:FillColor red=\"1\" green=\"2\" "
                + "blue=\"3\"/></cmmndi:CMMNStyle>"));
        assertThat(new ModelTypeTaskCompiler()
                .compile(cmmn, "default"))
                .doesNotContain(" center ")
                .doesNotContain(">   </cmmndi:Size>")
                .contains("CMMNStyle").contains("Size");
    }
}
