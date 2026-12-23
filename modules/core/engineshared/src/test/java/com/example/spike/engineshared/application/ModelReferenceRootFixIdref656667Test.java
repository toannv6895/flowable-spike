package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.ModelElementCatalog;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Permanent regression MRR-339..341 (IDREF65 reopen +
 * IDREF66/67 major assurance): CMMN DI exact namespace
 * CMMNDI wrapper shape/edge truc tiep + dc CMMN/DC, strip
 * shape ../DI sai; moi MODEL-namespace attribute tren model
 * element la metadata strip (plain/flowable governing);
 * DI placement/thu tu con/cardinality theo XSD
 * BPMNDI/CMMNDI11 (BPMNLabel sau Bounds/waypoint).
 */
class ModelReferenceRootFixIdref656667Test {

    private static String bpmnXml(String inner, String extra) {
        return "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:bpmndi=\"http://www.omg.org/spec/BPMN/20100524/DI\" "
                + "xmlns:dc=\"http://www.omg.org/spec/DD/20100524/DC\" "
                + "xmlns:di=\"http://www.omg.org/spec/DD/20100524/DI\" "
                + "id=\"defs\" targetNamespace=\"http://example.org/army\">"
                + "<process id=\"rootFix9Proc\" isExecutable=\"true\">"
                + inner + "</process>" + extra + "</definitions>";
    }

    private static String flow(String taskXml) {
        return "<startEvent id=\"start\"/>" + taskXml
                + "<endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "targetRef=\"t1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" "
                + "targetRef=\"end\"/>";
    }

    private static String cmmnXml(String inner, String extra) {
        return "<cmmn:definitions "
                + "xmlns:cmmn=\"http://www.omg.org/spec/CMMN/20151109/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/cmmn\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:cmmndi=\"http://www.omg.org/spec/CMMN/20151109/CMMNDI\" "
                + "xmlns:cdi=\"http://www.omg.org/spec/CMMN/20151109/DI\" "
                + "xmlns:cdc=\"http://www.omg.org/spec/CMMN/20151109/DC\" "
                + "xmlns:dc=\"http://www.omg.org/spec/DD/20100524/DC\" "
                + "id=\"Defs\" targetNamespace=\"http://example.org/army\">"
                + "<cmmn:case id=\"c1\"><cmmn:casePlanModel id=\"plan\">"
                + inner + "</cmmn:casePlanModel></cmmn:case>"
                + extra + "</cmmn:definitions>";
    }

    private static final String CMMN_INNER =
            "<cmmn:planItem id=\"pi_t1\" definitionRef=\"t1\"/>"
            + "<cmmn:humanTask id=\"t1\" name=\"T1\"/>";

    // ---------- IDREF65/67 / MRR-339+341: CMMN DI that ----------

    @Test
    void cmmnEditorDiKept() {
        String xml = cmmnXml(CMMN_INNER,
                "<cmmndi:CMMNDI><cmmndi:CMMNDiagram id=\"cd1\" "
                + "cmmnElementRef=\"plan\">"
                + "<cmmndi:CMMNShape id=\"csh1\" "
                + "cmmnElementRef=\"pi_t1\">"
                + "<cdc:Bounds x=\"1\" y=\"2\" width=\"3\" "
                + "height=\"4\"/>"
                + "<cmmndi:CMMNLabel><cdc:Bounds x=\"1\" y=\"2\" "
                + "width=\"3\" height=\"4\"/></cmmndi:CMMNLabel>"
                + "</cmmndi:CMMNShape>"
                + "<cmmndi:CMMNEdge id=\"ce1\" "
                + "cmmnElementRef=\"pi_t1\">"
                + "<cdi:waypoint x=\"1\" y=\"2\"/>"
                + "<cdi:waypoint x=\"3\" y=\"4\"/>"
                + "<cmmndi:CMMNLabel/></cmmndi:CMMNEdge>"
                + "</cmmndi:CMMNDiagram></cmmndi:CMMNDI>");
        String compiled = new ModelTypeTaskCompiler()
                .compile(xml, "default");
        assertThat(compiled).contains("CMMNDI")
                .contains("CMMNDiagram").contains("CMMNShape")
                .contains("CMMNEdge").contains("CMMNLabel")
                .contains("Bounds").contains("waypoint");
        assertThat(compiled.indexOf("Bounds"))
                .isLessThan(compiled.indexOf("CMMNLabel"));
    }

    @Test
    void cmmnWrongDiNamespaceAndPlaneStripped() {
        // Shape dev/unit cu (QA3 65e/65e3): ../DI truc tiep
        // definitions, plane bia, thieu wrapper.
        String wrongNs = cmmnXml(CMMN_INNER,
                "<cdi:CMMNDiagram id=\"cd1\"><cdi:CMMNPlane "
                + "id=\"cp1\"><cdi:CMMNShape id=\"csh1\" "
                + "cmmnElementRef=\"pi_t1\">"
                + "<dc:Bounds x=\"1\" y=\"2\" width=\"3\" "
                + "height=\"4\"/></cdi:CMMNShape>"
                + "</cdi:CMMNPlane></cdi:CMMNDiagram>");
        assertThat(new ModelTypeTaskCompiler()
                .compile(wrongNs, "default"))
                .doesNotContain("CMMNDiagram")
                .doesNotContain("CMMNPlane")
                .doesNotContain("CMMNShape")
                .contains("humanTask");
        // Dung ns CMMNDI nhung plane bia / thieu wrapper /
        // dc DD thay CMMN/DC: strip, khong giu XSD-invalid.
        String plane = cmmnXml(CMMN_INNER,
                "<cmmndi:CMMNDI><cmmndi:CMMNDiagram id=\"cd1\">"
                + "<cmmndi:CMMNPlane id=\"cp1\">"
                + "<cmmndi:CMMNShape id=\"csh1\" "
                + "cmmnElementRef=\"pi_t1\">"
                + "<cdc:Bounds x=\"1\" y=\"2\" width=\"3\" "
                + "height=\"4\"/><cmmndi:CMMNLabel/>"
                + "</cmmndi:CMMNShape></cmmndi:CMMNPlane>"
                + "</cmmndi:CMMNDiagram></cmmndi:CMMNDI>");
        assertThat(new ModelTypeTaskCompiler()
                .compile(plane, "default"))
                .doesNotContain("CMMNPlane")
                .doesNotContain("CMMNShape")
                .contains("humanTask");
        String noWrapper = cmmnXml(CMMN_INNER,
                "<cmmndi:CMMNDiagram id=\"cd1\"/>");
        assertThat(new ModelTypeTaskCompiler()
                .compile(noWrapper, "default"))
                .doesNotContain("CMMNDiagram")
                .contains("humanTask");
        String ddBounds = cmmnXml(CMMN_INNER,
                "<cmmndi:CMMNDI><cmmndi:CMMNDiagram id=\"cd1\">"
                + "<cmmndi:CMMNShape id=\"csh1\" "
                + "cmmnElementRef=\"pi_t1\">"
                + "<dc:Bounds x=\"1\" y=\"2\" width=\"3\" "
                + "height=\"4\"/><cmmndi:CMMNLabel/>"
                + "</cmmndi:CMMNShape>"
                + "</cmmndi:CMMNDiagram></cmmndi:CMMNDI>");
        assertThat(new ModelTypeTaskCompiler()
                .compile(ddBounds, "default"))
                .doesNotContain("Bounds")
                .contains("CMMNShape").contains("CMMNLabel");
    }

    // ---------- IDREF66 / MRR-340: MODEL-ns attribute ----------

    @Test
    void modelNamespaceAttributesStrippedPlainFlowableGuard() {
        String xml = bpmnXml(
                "<startEvent id=\"start\"/>"
                + "<userTask id=\"t1\" name=\"T1\" "
                + "bpmn:name=\"Ghost\" bpmn:customThing=\"x\" "
                + "flowable:assignee=\"olivia\"/>"
                + "<endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "bpmn:targetRef=\"ghost\" targetRef=\"t1\" "
                + "bpmn:name=\"GhostFlow\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" "
                + "targetRef=\"end\"/>", "");
        String compiled = new ModelTypeTaskCompiler().compile(xml);
        assertThat(compiled).doesNotContain("bpmn:targetRef")
                .doesNotContain("bpmn:name")
                .doesNotContain("bpmn:customThing")
                .contains("targetRef=\"t1\"")
                .contains("name=\"T1\"")
                .contains("flowable:assignee=\"olivia\"");
        String cmmn = cmmnXml(
                "<cmmn:planItem id=\"pi_t1\" "
                + "definitionRef=\"t1\"/>"
                + "<cmmn:humanTask id=\"t1\" name=\"T1\" "
                + "cmmn:name=\"Ghost\" "
                + "flowable:formKey=\"form1\"/>", "");
        assertThat(new ModelTypeTaskCompiler()
                .compile(cmmn, "default"))
                .doesNotContain("cmmn:name")
                .contains("name=\"T1\"")
                .contains("flowable:formKey=\"form1\"");
    }

    @Test
    void modelNamespaceOnlyIsNotGoverning() {
        // bpmn:decisionRef-only = bare (metadata), khong
        // governing; dual plain + MODEL ghost khong conflict.
        String only = bpmnXml(flow(
                "<businessRuleTask id=\"t1\" "
                + "bpmn:decisionRef=\"loanDecision\"/>"), "");
        assertThat(ModelElementCatalog.hasBareBusinessRuleTask(only)).isTrue();
        String dual = bpmnXml(flow(
                "<businessRuleTask id=\"t1\" "
                + "decisionRef=\"loanDecision\" "
                + "bpmn:decisionRef=\"ghostDecision\"/>"), "");
        String compiled = new ModelTypeTaskCompiler()
                .compile(dual);
        assertThat(compiled).doesNotContain("bpmn:decisionRef")
                .doesNotContain("ghostDecision")
                .contains("loanDecision");
    }

    // ---------- IDREF67 / MRR-341: thu tu + cardinality ----------

    @Test
    void bpmnLabelOrderNormalizedLabelStyleGuard() {
        String xml = bpmnXml(flow("<userTask id=\"t1\"/>"),
                "<bpmndi:BPMNDiagram id=\"d1\">"
                + "<bpmndi:BPMNLabelStyle id=\"ls1\">"
                + "<dc:Font name=\"Arial\" size=\"11\"/>"
                + "</bpmndi:BPMNLabelStyle>"
                + "<bpmndi:BPMNPlane id=\"p1\" "
                + "bpmnElement=\"rootFix9Proc\">"
                + "<bpmndi:BPMNShape id=\"sh1\" "
                + "bpmnElement=\"t1\">"
                + "<bpmndi:BPMNLabel id=\"lb1\"/>"
                + "<dc:Bounds x=\"1\" y=\"2\" width=\"3\" "
                + "height=\"4\"/></bpmndi:BPMNShape>"
                + "<bpmndi:BPMNEdge id=\"e1\" bpmnElement=\"f1\">"
                + "<bpmndi:BPMNLabel id=\"lb2\"/>"
                + "<di:waypoint x=\"1\" y=\"2\"/>"
                + "<di:waypoint x=\"3\" y=\"4\"/>"
                + "</bpmndi:BPMNEdge>"
                + "</bpmndi:BPMNPlane></bpmndi:BPMNDiagram>");
        String compiled = new ModelTypeTaskCompiler().compile(xml);
        assertThat(compiled).contains("BPMNLabelStyle")
                .contains("Font").contains("BPMNLabel");
        assertThat(compiled.indexOf("BPMNPlane"))
                .isLessThan(compiled.indexOf("BPMNLabelStyle"));
        assertThat(compiled.indexOf("Bounds"))
                .isLessThan(compiled.indexOf("lb1"));
        assertThat(compiled.indexOf("waypoint"))
                .isLessThan(compiled.indexOf("lb2"));
    }

    @Test
    void cmmnLabelOrderNormalizedStyleSizeGuard() {
        String xml = cmmnXml(CMMN_INNER,
                "<cmmndi:CMMNDI>"
                + "<cmmndi:CMMNStyle id=\"st1\">"
                + "<cmmndi:FillColor red=\"1\" green=\"2\" "
                + "blue=\"3\"/></cmmndi:CMMNStyle>"
                + "<cmmndi:CMMNDiagram id=\"cd1\">"
                + "<cmmndi:CMMNShape id=\"csh1\" "
                + "cmmnElementRef=\"pi_t1\">"
                + "<cmmndi:CMMNLabel id=\"clb1\"/>"
                + "<cdc:Bounds x=\"1\" y=\"2\" width=\"3\" "
                + "height=\"4\"/></cmmndi:CMMNShape>"
                + "<cmmndi:Size width=\"100\" height=\"80\"/>"
                + "</cmmndi:CMMNDiagram></cmmndi:CMMNDI>");
        String compiled = new ModelTypeTaskCompiler()
                .compile(xml, "default");
        assertThat(compiled).contains("CMMNStyle")
                .contains("FillColor").contains("Size");
        assertThat(compiled.indexOf("CMMNDiagram"))
                .isLessThan(compiled.indexOf("CMMNStyle"));
        assertThat(compiled.indexOf("Bounds"))
                .isLessThan(compiled.indexOf("clb1"));
        assertThat(compiled.indexOf("Size"))
                .isLessThan(compiled.indexOf("CMMNShape"));
    }

    @Test
    void incompleteOrDuplicateDiStrippedGuardKept() {
        String xml = bpmnXml(flow("<userTask id=\"t1\"/>"),
                "<bpmndi:BPMNDiagram id=\"dNoPlane\"/>"
                + "<bpmndi:BPMNDiagram id=\"d1\">"
                + "<bpmndi:BPMNPlane id=\"p1\" "
                + "bpmnElement=\"rootFix9Proc\">"
                + "<bpmndi:BPMNShape id=\"shNoBounds\" "
                + "bpmnElement=\"t1\"/>"
                + "<bpmndi:BPMNShape id=\"shDup\" "
                + "bpmnElement=\"t1\">"
                + "<dc:Bounds x=\"1\" y=\"2\" width=\"3\" "
                + "height=\"4\"/>"
                + "<dc:Bounds x=\"5\" y=\"6\" width=\"3\" "
                + "height=\"4\"/></bpmndi:BPMNShape>"
                + "<bpmndi:BPMNEdge id=\"eOneWaypoint\" "
                + "bpmnElement=\"f1\">"
                + "<di:waypoint x=\"1\" y=\"2\"/>"
                + "</bpmndi:BPMNEdge>"
                + "<bpmndi:BPMNShape id=\"shGuard\" "
                + "bpmnElement=\"t1\">"
                + "<dc:Bounds x=\"1\" y=\"2\" width=\"3\" "
                + "height=\"4\"/></bpmndi:BPMNShape>"
                + "</bpmndi:BPMNPlane>"
                + "<bpmndi:BPMNLabelStyle id=\"lsNoFont\"/>"
                + "</bpmndi:BPMNDiagram>");
        String compiled = new ModelTypeTaskCompiler().compile(xml);
        assertThat(compiled).doesNotContain("dNoPlane")
                .doesNotContain("shNoBounds")
                .doesNotContain("eOneWaypoint")
                .doesNotContain("lsNoFont")
                .contains("shGuard").contains("shDup");
        assertThat(compiled.split("Bounds").length - 1)
                .isEqualTo(2);
        String cmmn = cmmnXml(CMMN_INNER,
                "<cmmndi:CMMNDI><cmmndi:CMMNDiagram id=\"cd1\">"
                + "<cmmndi:CMMNShape id=\"cshNoLabel\" "
                + "cmmnElementRef=\"pi_t1\">"
                + "<cdc:Bounds x=\"1\" y=\"2\" width=\"3\" "
                + "height=\"4\"/></cmmndi:CMMNShape>"
                + "</cmmndi:CMMNDiagram></cmmndi:CMMNDI>"
                + "<cmmndi:CMMNDI><cmmndi:CMMNDiagram "
                + "id=\"cdDup\"/></cmmndi:CMMNDI>");
        assertThat(new ModelTypeTaskCompiler()
                .compile(cmmn, "default"))
                .doesNotContain("cshNoLabel")
                .doesNotContain("cdDup")
                .contains("cd1").contains("humanTask");
    }

    @Test
    void extensionMetadataAndFlowableGuard() {
        String xml = bpmnXml(flow(
                "<userTask id=\"t1\"><extensionElements>"
                + "<vendor:thing bpmn:name=\"meta\"/>"
                + "<bpmndi:BPMNDiagram id=\"metaDiagram\"/>"
                + "</extensionElements></userTask>"), "");
        // MRR-347 / IDREF71 supersede guard metaDiagram:
        // declared-invalid trong extension lax strip,
        // vendor metadata giu.
        assertThat(new ModelTypeTaskCompiler().compile(xml))
                .doesNotContain("metaDiagram")
                .contains("vendor:thing");
        String cmmn = cmmnXml(
                "<cmmn:planItem id=\"pi_t1\" "
                + "definitionRef=\"t1\"/>"
                + "<cmmn:decisionTask id=\"t1\" "
                + "flowable:decisionRef=\"loanDecision\"/>", "");
        // INT-REV-RUNTIME-1 reopen: nhu tren — governing
        // flowable:decisionRef dich sang engine shape.
        assertThat(new ModelTypeTaskCompiler()
                .compile(cmmn, "default"))
                .contains("decisionRef=\"loanDecision\"")
                .contains("externalRef=\"loanDecision\"")
                .doesNotContain("flowable:decisionRef");
    }
}
