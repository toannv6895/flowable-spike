package com.example.spike.engineshared.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Permanent regression MRR-342 (IDREF68 major assurance):
 * DI attribute/required/type + leaf content theo XSD
 * BPMNDI/CMMNDI11+DI/DC tung type — di:extension trong
 * BPMNDiagram, attr la tren leaf/wrapper khong wildcard,
 * attr dung ns goc wildcard ##other, required attr
 * thieu/sai kieu, MODEL child trong leaf DI deu strip
 * khoi deploy copy; guard editor DI + wildcard hop le +
 * extension dung cho giu nguyen.
 */
class ModelReferenceRootFixIdref68Test {

    private static String bpmnXml(String extra) {
        return "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:bpmndi=\"http://www.omg.org/spec/BPMN/20100524/DI\" "
                + "xmlns:dc=\"http://www.omg.org/spec/DD/20100524/DC\" "
                + "xmlns:di=\"http://www.omg.org/spec/DD/20100524/DI\" "
                + "id=\"defs\" targetNamespace=\"http://example.org/army\">"
                + "<process id=\"idref68Proc\" isExecutable=\"true\">"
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
                + "xmlns:flowable=\"http://flowable.org/cmmn\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:cmmndi=\"http://www.omg.org/spec/CMMN/20151109/CMMNDI\" "
                + "xmlns:cdi=\"http://www.omg.org/spec/CMMN/20151109/DI\" "
                + "xmlns:cdc=\"http://www.omg.org/spec/CMMN/20151109/DC\" "
                + "id=\"Defs\" targetNamespace=\"http://example.org/army\">"
                + "<cmmn:case id=\"c1\"><cmmn:casePlanModel id=\"plan\">"
                + "<cmmn:planItem id=\"pi_t1\" definitionRef=\"t1\"/>"
                + "<cmmn:humanTask id=\"t1\" name=\"T1\"/>"
                + "</cmmn:casePlanModel></cmmn:case>"
                + extra + "</cmmn:definitions>";
    }

    private static String bpmnDiagram(String planeInner) {
        return "<bpmndi:BPMNDiagram id=\"d1\">"
                + "<bpmndi:BPMNPlane id=\"p1\" "
                + "bpmnElement=\"idref68Proc\">" + planeInner
                + "</bpmndi:BPMNPlane></bpmndi:BPMNDiagram>";
    }

    private static String bpmnShape(String id, String attrs,
                                    String inner) {
        return "<bpmndi:BPMNShape id=\"" + id
                + "\" bpmnElement=\"t1\" " + attrs + ">"
                + inner + "</bpmndi:BPMNShape>";
    }

    private static final String BOUNDS =
            "<dc:Bounds x=\"1\" y=\"2\" width=\"3\" "
            + "height=\"4\"/>";

    // ---------- 1: di:extension trong BPMNDiagram ----------

    @Test
    void extensionInBpmnDiagramStrippedGuardKept() {
        String xml = bpmnXml(
                "<bpmndi:BPMNDiagram id=\"d1\">"
                + "<di:extension><vendor:thing/>"
                + "</di:extension>"
                + "<bpmndi:BPMNPlane id=\"p1\" "
                + "bpmnElement=\"idref68Proc\">"
                + bpmnShape("shGuard", "", BOUNDS)
                + "</bpmndi:BPMNPlane></bpmndi:BPMNDiagram>");
        String compiled = new ModelTypeTaskCompiler().compile(xml);
        assertThat(compiled).doesNotContain("extension")
                .doesNotContain("vendor:thing")
                .contains("shGuard").contains("Bounds");
    }

    // ---------- 2: attr la leaf/wrapper BPMN ----------

    @Test
    void bpmnLeafWrapperForeignAttrsStripped() {
        String xml = bpmnXml(
                "<bpmndi:BPMNDiagram id=\"d1\" "
                + "vendor:foo=\"a\" plainFoo=\"b\">"
                + "<bpmndi:BPMNPlane id=\"p1\" "
                + "bpmnElement=\"idref68Proc\">"
                + bpmnShape("sh1", "",
                        "<dc:Bounds x=\"1\" y=\"2\" width=\"3\" "
                        + "height=\"4\" vendor:foo=\"a\" "
                        + "foo=\"b\" bpmn:foo=\"c\"/>")
                + "<bpmndi:BPMNEdge id=\"e1\" "
                + "bpmnElement=\"f1\">"
                + "<di:waypoint x=\"1\" y=\"2\" "
                + "vendor:foo=\"a\"/>"
                + "<di:waypoint x=\"3\" y=\"4\" foo=\"b\"/>"
                + "</bpmndi:BPMNEdge>"
                + "</bpmndi:BPMNPlane>"
                + "<bpmndi:BPMNLabelStyle id=\"ls1\" "
                + "vendor:foo=\"a\">"
                + "<dc:Font name=\"Arial\" size=\"11\" "
                + "vendor:foo=\"a\" foo=\"b\"/>"
                + "</bpmndi:BPMNLabelStyle>"
                + "</bpmndi:BPMNDiagram>");
        String compiled = new ModelTypeTaskCompiler().compile(xml);
        assertThat(compiled).doesNotContain("vendor:foo")
                .doesNotContain("plainFoo")
                .doesNotContain("foo=\"b\"")
                .doesNotContain("bpmn:foo")
                .contains("sh1").contains("Bounds")
                .contains("waypoint").contains("Font")
                .contains("ls1");
    }

    // ---------- 3: wildcard ##other BPMN ----------

    @Test
    void bpmnWildcardRootNamespaceStrippedValidKept() {
        String xml = bpmnXml(bpmnDiagram(
                bpmnShape("sh1",
                        "di:foo=\"root\" foo=\"plain\" "
                        + "bpmndi:foo=\"ok1\" vendor:bar=\"ok2\" "
                        + "bpmn:baz=\"ok3\" isExpanded=\"true\"",
                        BOUNDS
                        + "<bpmndi:BPMNLabel id=\"lb1\" "
                        + "di:foo=\"root\" foo=\"plain\" "
                        + "vendor:bar=\"ok4\"/>")));
        String compiled = new ModelTypeTaskCompiler().compile(xml);
        assertThat(compiled).doesNotContain(" di:foo=")
                .doesNotContain("foo=\"plain\"")
                .contains("bpmndi:foo=\"ok1\"")
                .contains("vendor:bar=\"ok2\"")
                .contains("bpmn:baz=\"ok3\"")
                .contains("vendor:bar=\"ok4\"")
                .contains("isExpanded=\"true\"")
                .contains("sh1").contains("lb1");
    }

    // ---------- 4: required/type BPMN ----------

    @Test
    void bpmnRequiredOrBadTypeAttrStripsElementOrAttr() {
        String xml = bpmnXml(
                "<bpmndi:BPMNDiagram id=\"d1\" "
                + "resolution=\"abc\" name=\"D\">"
                + "<bpmndi:BPMNPlane id=\"p1\" "
                + "bpmnElement=\"idref68Proc\">"
                // Bounds thieu height -> shape strip
                + bpmnShape("shNoHeight", "",
                        "<dc:Bounds x=\"1\" y=\"2\" "
                        + "width=\"3\"/>")
                // Bounds x=abc trong label (optional) ->
                // Bounds strip, label/shape giu; attr
                // optional sai kieu strip attr
                + bpmnShape("shGuard",
                        "isExpanded=\"yes\" "
                        + "participantBandKind=\"foo\" "
                        + "isHorizontal=\"1\"",
                        BOUNDS
                        + "<bpmndi:BPMNLabel id=\"lb1\" "
                        + "labelStyle=\"undeclared:ls\">"
                        + "<dc:Bounds x=\"abc\" y=\"2\" "
                        + "width=\"3\" height=\"4\"/>"
                        + "</bpmndi:BPMNLabel>")
                // waypoint thieu y -> con 1 -> edge strip
                + "<bpmndi:BPMNEdge id=\"eBad\" "
                + "bpmnElement=\"f1\" "
                + "messageVisibleKind=\"foo\">"
                + "<di:waypoint x=\"1\"/>"
                + "<di:waypoint x=\"3\" y=\"4\"/>"
                + "</bpmndi:BPMNEdge>"
                + "</bpmndi:BPMNPlane>"
                + "<bpmndi:BPMNLabelStyle id=\"1badStyle\">"
                + "<dc:Font name=\"Arial\" size=\"abc\" "
                + "isBold=\"yes\" isItalic=\"true\"/>"
                + "</bpmndi:BPMNLabelStyle>"
                + "</bpmndi:BPMNDiagram>");
        String compiled = new ModelTypeTaskCompiler().compile(xml);
        assertThat(compiled).doesNotContain("shNoHeight")
                .doesNotContain("eBad")
                .doesNotContain("resolution")
                .doesNotContain("isExpanded")
                .doesNotContain("participantBandKind")
                .doesNotContain("undeclared:ls")
                .doesNotContain("size=\"abc\"")
                .doesNotContain("isBold")
                .doesNotContain("1badStyle")
                .contains("name=\"D\"")
                .contains("isHorizontal=\"1\"")
                .contains("shGuard").contains("lb1")
                .contains("Font").contains("isItalic=\"true\"");
        // Chi Bounds guard con lai (label Bounds strip)
        assertThat(compiled.split("Bounds").length - 1)
                .isEqualTo(1);
    }

    // ---------- 5+6: CMMN attr/wildcard/required ----------

    @Test
    void cmmnForeignWildcardAndRequiredAttrs() {
        String xml = cmmnXml(
                "<cmmndi:CMMNDI vendor:foo=\"a\" foo=\"b\">"
                + "<cmmndi:CMMNDiagram id=\"cd1\" "
                + "cdi:foo=\"root\" cmmndi:foo=\"ok1\" "
                + "resolution=\"96\">"
                + "<cmmndi:Size width=\"100\" "
                + "vendor:foo=\"a\"/>"
                // thieu cmmnElementRef required -> strip
                + "<cmmndi:CMMNShape id=\"cshNoRef\">"
                + "<cdc:Bounds x=\"1\" y=\"2\" width=\"3\" "
                + "height=\"4\"/><cmmndi:CMMNLabel/>"
                + "</cmmndi:CMMNShape>"
                // guard + wildcard sai/guard + Bounds
                // vendor attr + sharedStyle ghost
                + "<cmmndi:CMMNShape id=\"cshGuard\" "
                + "cmmnElementRef=\"pi_t1\" "
                + "cdi:foo=\"root\" foo=\"plain\" "
                + "cmmndi:foo=\"ok2\" vendor:bar=\"ok3\" "
                + "sharedStyle=\"ghostStyle\" "
                + "isCollapsed=\"false\">"
                + "<cdc:Bounds x=\"1\" y=\"2\" width=\"3\" "
                + "height=\"4\" vendor:foo=\"a\"/>"
                + "<cmmndi:CMMNLabel/></cmmndi:CMMNShape>"
                // Edge cmmnElementRef optional: guard
                + "<cmmndi:CMMNEdge id=\"ceGuard\">"
                + "<cdi:waypoint x=\"1\"/>"
                + "<cdi:waypoint x=\"3\" y=\"4\"/>"
                + "<cmmndi:CMMNLabel/></cmmndi:CMMNEdge>"
                + "</cmmndi:CMMNDiagram>"
                + "<cmmndi:CMMNStyle id=\"st1\" "
                + "cdi:foo=\"root\" vendor:bar=\"ok4\" "
                + "fontSize=\"abc\" fontBold=\"true\" "
                + "labelHorizontalAlignement=\"foo\" "
                + "labelVerticalAlignment=\"center\">"
                + "<cmmndi:FillColor red=\"999\" "
                + "green=\"2\" blue=\"3\"/>"
                + "<cmmndi:StrokeColor red=\"1\" green=\"2\" "
                + "blue=\"3\" vendor:foo=\"a\"/>"
                + "</cmmndi:CMMNStyle>"
                + "</cmmndi:CMMNDI>");
        String compiled = new ModelTypeTaskCompiler()
                .compile(xml, "default");
        assertThat(compiled).doesNotContain("vendor:foo")
                .doesNotContain("foo=\"b\"")
                .doesNotContain("cdi:foo")
                .doesNotContain("foo=\"plain\"")
                .doesNotContain("cshNoRef")
                .doesNotContain("Size")
                .doesNotContain("ghostStyle")
                .doesNotContain("fontSize")
                .doesNotContain("labelHorizontalAlignement")
                .doesNotContain("FillColor")
                .contains("cmmndi:foo=\"ok1\"")
                .contains("cmmndi:foo=\"ok2\"")
                .contains("vendor:bar=\"ok3\"")
                .contains("vendor:bar=\"ok4\"")
                .contains("resolution=\"96\"")
                .contains("cshGuard").contains("ceGuard")
                .contains("StrokeColor")
                .contains("fontBold=\"true\"")
                .contains("labelVerticalAlignment=\"center\"")
                .contains("isCollapsed=\"false\"");
        // waypoint thieu y strip, con 1 waypoint guard
        assertThat(compiled.split("waypoint").length - 1)
                .isEqualTo(1);
    }

    // ---------- 7: leaf content ----------

    @Test
    void modelChildAndTextInLeafDiStripped() {
        String xml = bpmnXml(bpmnDiagram(
                bpmnShape("sh1", "",
                        "<dc:Bounds x=\"1\" y=\"2\" width=\"3\" "
                        + "height=\"4\">"
                        + "<bpmn:userTask id=\"leafTask\"/>"
                        + "hello</dc:Bounds>")
                + "<bpmndi:BPMNEdge id=\"e1\" "
                + "bpmnElement=\"f1\">"
                + "<di:waypoint x=\"1\" y=\"2\">"
                + "<vendor:thing/></di:waypoint>"
                + "<di:waypoint x=\"3\" y=\"4\"/>"
                + "</bpmndi:BPMNEdge>"));
        String compiled = new ModelTypeTaskCompiler().compile(xml);
        assertThat(compiled).doesNotContain("leafTask")
                .doesNotContain("hello")
                .doesNotContain("vendor:thing")
                .contains("sh1").contains("Bounds")
                .contains("waypoint").contains("t1");
        String cmmn = cmmnXml(
                "<cmmndi:CMMNDI><cmmndi:CMMNDiagram id=\"cd1\">"
                + "<cmmndi:Size width=\"100\" height=\"80\">"
                + "<cmmn:humanTask id=\"leafHuman\"/>"
                + "</cmmndi:Size>"
                + "<cmmndi:CMMNShape id=\"csh1\" "
                + "cmmnElementRef=\"pi_t1\">"
                + "<cdc:Bounds x=\"1\" y=\"2\" width=\"3\" "
                + "height=\"4\"><cmmn:humanTask "
                + "id=\"leafHuman2\"/></cdc:Bounds>"
                + "<cmmndi:CMMNLabel/></cmmndi:CMMNShape>"
                + "</cmmndi:CMMNDiagram>"
                + "<cmmndi:CMMNStyle id=\"st1\">"
                + "<cmmndi:FillColor red=\"1\" green=\"2\" "
                + "blue=\"3\"><vendor:thing/>"
                + "</cmmndi:FillColor></cmmndi:CMMNStyle>"
                + "</cmmndi:CMMNDI>");
        assertThat(new ModelTypeTaskCompiler()
                .compile(cmmn, "default"))
                .doesNotContain("leafHuman")
                .doesNotContain("vendor:thing")
                .contains("Size").contains("FillColor")
                .contains("csh1");
    }

    // ---------- 8: guard editor DI + extension ----------

    @Test
    void guardEditorDiExtensionAndWildcardKept() {
        String xml = bpmnXml(
                "<bpmndi:BPMNDiagram id=\"d1\" name=\"D\" "
                + "resolution=\"96\">"
                + "<bpmndi:BPMNPlane id=\"p1\" "
                + "bpmnElement=\"idref68Proc\">"
                + "<di:extension><vendor:planeMeta/>"
                + "</di:extension>"
                + bpmnShape("sh1",
                        "isExpanded=\"true\" "
                        + "vendor:bar=\"ok\"",
                        "<di:extension><vendor:shapeMeta/>"
                        + "</di:extension>" + BOUNDS
                        + "<bpmndi:BPMNLabel id=\"lb1\" "
                        + "labelStyle=\"ls1\">" + BOUNDS
                        + "</bpmndi:BPMNLabel>")
                + "</bpmndi:BPMNPlane>"
                + "<bpmndi:BPMNLabelStyle id=\"ls1\">"
                + "<dc:Font name=\"Arial\" size=\"11\" "
                + "isBold=\"true\"/></bpmndi:BPMNLabelStyle>"
                + "</bpmndi:BPMNDiagram>");
        String compiled = new ModelTypeTaskCompiler().compile(xml);
        // BPMN di:extension wildcard strict: vo giu,
        // con vendor khong declaration strip (live 68e)
        assertThat(compiled).contains("di:extension")
                .doesNotContain("vendor:planeMeta")
                .doesNotContain("vendor:shapeMeta")
                .contains("vendor:bar=\"ok\"")
                .contains("labelStyle=\"ls1\"")
                .contains("resolution=\"96\"")
                .contains("Font");
        String cmmn = cmmnXml(
                "<cmmndi:CMMNDI>"
                + "<cmmndi:CMMNDiagram id=\"cd1\" "
                + "cmmnElementRef=\"plan\">"
                + "<cdi:extension><vendor:diagramMeta/>"
                + "</cdi:extension>"
                + "<cmmndi:Size width=\"100\" height=\"80\"/>"
                + "<cmmndi:CMMNShape id=\"csh1\" "
                + "cmmnElementRef=\"pi_t1\" "
                + "sharedStyle=\"st1\">"
                + "<cdi:extension><vendor:shapeMeta/>"
                + "</cdi:extension>"
                + "<cdc:Bounds x=\"1\" y=\"2\" width=\"3\" "
                + "height=\"4\"/>"
                + "<cmmndi:CMMNLabel/></cmmndi:CMMNShape>"
                + "</cmmndi:CMMNDiagram>"
                + "<cmmndi:CMMNStyle id=\"st1\" "
                + "fontFamily=\"Arial\" fontSize=\"11\">"
                + "<cdi:extension><vendor:styleMeta/>"
                + "</cdi:extension>"
                + "<cmmndi:FillColor red=\"1\" green=\"2\" "
                + "blue=\"3\"/></cmmndi:CMMNStyle>"
                + "</cmmndi:CMMNDI>");
        assertThat(new ModelTypeTaskCompiler()
                .compile(cmmn, "default"))
                .contains("vendor:diagramMeta")
                .contains("vendor:shapeMeta")
                .contains("vendor:styleMeta")
                .contains("sharedStyle=\"st1\"")
                .contains("Size").contains("FillColor");
    }
}
