package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.ModelElementCatalog;
import com.example.spike.engineshared.api.XmlDom;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Diagram-interchange normalization of the model-type compiler
 * (step 7e): DI placement/spec tables and the normalizeDi step
 * family, moved verbatim from the pre-7e ModelTypeTaskCompiler.
 * Package-private: only the engineshared compiler pipeline calls
 * it, so no cross-module import is added.
 */
final class DiNormalization {

    private DiNormalization() {
    }

    /**
     * Diagram-interchange namespaces kept on the deploy copy,
     * exact match only (MRR-335/339 / IDREF63/65 reopen): the
     * previous contains("/BPMN/20100524/DI") / endsWith
     * ("/DI"|"/DC") keep let a lookalike {@code http://evil/DI}
     * element ride the deploy copy, and the CMMN exact set
     * wrongly used {@code CMMN/20151109/DI} for CMMNDiagram —
     * the real CMMN DI namespace is {@code .../CMMNDI} with a
     * {@code CMMNDI} wrapper (XSD CMMNDI11), dc is
     * {@code CMMN/20151109/DC}, and {@code CMMN/20151109/DI}
     * only carries di:waypoint/extension. Namespace is
     * identity (MRR-319); lookalike/wrong-model DI is vendor
     * metadata stripped like any foreign subtree, real DI in
     * XSD placement stays for the diagram.
     */
    static final java.util.Set<String> DI_NAMESPACES =
            java.util.Set.of(
                    "http://www.omg.org/spec/BPMN/20100524/DI",
                    "http://www.omg.org/spec/DD/20100524/DC",
                    "http://www.omg.org/spec/DD/20100524/DI",
                    "http://www.omg.org/spec/CMMN/20151109/CMMNDI",
                    "http://www.omg.org/spec/CMMN/20151109/DC",
                    "http://www.omg.org/spec/CMMN/20151109/DI");

    /**
     * Null-safe DI namespace test (MRR-344 / IDREF68
     * reopen): {@code Set.of(...).contains(null)} throws,
     * so a no-namespace child anywhere in the document
     * (thingNoNs in cdi:extension) NPEd normalizeDi and
     * compile silently returned the stored XML unchanged
     * — validate clean, deploy 422 XSD.
     */
    static boolean isDiNamespace(String ns) {
        return ns != null && DI_NAMESPACES.contains(ns);
    }

    static final String BPMN_DI_NS =
            "http://www.omg.org/spec/BPMN/20100524/DI";

    static final String DD_DC_NS =
            "http://www.omg.org/spec/DD/20100524/DC";

    static final String DD_DI_NS =
            "http://www.omg.org/spec/DD/20100524/DI";

    static final String CMMNDI_NS =
            "http://www.omg.org/spec/CMMN/20151109/CMMNDI";

    static final String CMMN_DC_NS =
            "http://www.omg.org/spec/CMMN/20151109/DC";

    /** Generic CMMN DI: only di:waypoint/extension live here. */
    static final String CMMN_DI_NS =
            "http://www.omg.org/spec/CMMN/20151109/DI";

    static final String XSI_NS =
            "http://www.w3.org/2001/XMLSchema-instance";

    /** Inside extensionElements of the model itself. */
    static boolean insideModelExtension(Element element) {
        Node parent = element.getParentNode();
        while (parent instanceof Element ancestor) {
            if ("extensionElements".equals(
                    ancestor.getLocalName())) {
                String ns = ancestor.getNamespaceURI();
                return ns == null || ns.isBlank()
                        || ModelElementCatalog.BPMN_MODEL_NS.equals(ns)
                        || ModelElementCatalog.CMMN_MODEL_NS.equals(ns);
            }
            parent = ancestor.getParentNode();
        }
        return false;
    }

    /**
     * Diagram-interchange placement the engines accept,
     * derived from the XSDs (MRR-339/341 / IDREF65 reopen +
     * IDREF67), never inferred BPMN-to-CMMN: BPMN is
     * definitions &gt; BPMNDiagram &gt; BPMNPlane &gt;
     * BPMNShape/BPMNEdge &gt; dc:Bounds/di:waypoint +
     * BPMNLabel, BPMNLabelStyle &gt; dc:Font (DD DC/DI);
     * CMMN is definitions &gt; CMMNDI &gt; CMMNDiagram &gt;
     * CMMNShape/CMMNEdge directly (no plane) &gt;
     * dc:Bounds/di:waypoint + CMMNLabel (CMMN DC/DI), plus
     * CMMNStyle/Size/FillColor family. Anything else — the
     * other model's DI, {@code ../DI:CMMNDiagram}, a shape
     * under definitions, bounds under process — is metadata
     * stripped from the deploy copy.
     */
    static boolean validDiPlacement(Element element,
                                            String documentKind) {
        String ns = element.getNamespaceURI();
        String local = element.getLocalName();
        Node parentNode = element.getParentNode();
        if (!(parentNode instanceof Element parent)) {
            return false;
        }
        String parentNs = parent.getNamespaceURI();
        String parentLocal = parent.getLocalName();
        boolean bpmn = "BPMN".equals(documentKind);
        boolean cmmn = "CMMN".equals(documentKind);
        if (bpmn && BPMN_DI_NS.equals(ns)) {
            return switch (local) {
                case "BPMNDiagram" -> "definitions".equals(parentLocal)
                        && ModelElementCatalog.BPMN_MODEL_NS.equals(parentNs);
                case "BPMNPlane", "BPMNLabelStyle" ->
                        "BPMNDiagram".equals(parentLocal)
                                && BPMN_DI_NS.equals(parentNs);
                case "BPMNShape", "BPMNEdge" ->
                        "BPMNPlane".equals(parentLocal)
                                && BPMN_DI_NS.equals(parentNs);
                case "BPMNLabel" -> ("BPMNShape".equals(parentLocal)
                        || "BPMNEdge".equals(parentLocal))
                        && BPMN_DI_NS.equals(parentNs);
                default -> false;
            };
        }
        if (bpmn && DD_DC_NS.equals(ns)) {
            return ("Bounds".equals(local)
                    && BPMN_DI_NS.equals(parentNs)
                    && ("BPMNShape".equals(parentLocal)
                            || "BPMNLabel".equals(parentLocal)))
                    || ("Font".equals(local)
                            && BPMN_DI_NS.equals(parentNs)
                            && "BPMNLabelStyle".equals(parentLocal));
        }
        if (bpmn && DD_DI_NS.equals(ns)) {
            return ("waypoint".equals(local)
                    && BPMN_DI_NS.equals(parentNs)
                    && "BPMNEdge".equals(parentLocal))
                    || ("extension".equals(local)
                            && BPMN_DI_NS.equals(parentNs)
                            // MRR-342 / IDREF68: BPMNDiagram
                            // extends di:Diagram, not
                            // DiagramElement — no extension
                            // child there (CMMNDiagram does
                            // extend DiagramElement).
                            && java.util.Set.of("BPMNPlane",
                                    "BPMNShape", "BPMNEdge",
                                    "BPMNLabel")
                                    .contains(parentLocal));
        }
        if (cmmn && CMMNDI_NS.equals(ns)) {
            return switch (local) {
                case "CMMNDI" -> "definitions".equals(parentLocal)
                        && ModelElementCatalog.CMMN_MODEL_NS.equals(parentNs);
                case "CMMNDiagram", "CMMNStyle" ->
                        ("CMMNDI".equals(parentLocal)
                                && CMMNDI_NS.equals(parentNs))
                                || ("CMMNStyle".equals(local)
                                        && CMMNDI_NS.equals(parentNs)
                                        && java.util.Set.of(
                                                "CMMNDiagram",
                                                "CMMNShape",
                                                "CMMNEdge",
                                                "CMMNLabel")
                                                .contains(parentLocal));
                case "CMMNShape", "CMMNEdge", "Size" ->
                        "CMMNDiagram".equals(parentLocal)
                                && CMMNDI_NS.equals(parentNs);
                case "CMMNLabel" -> ("CMMNShape".equals(parentLocal)
                        || "CMMNEdge".equals(parentLocal))
                        && CMMNDI_NS.equals(parentNs);
                case "FillColor", "StrokeColor", "FontColor" ->
                        "CMMNStyle".equals(parentLocal)
                                && CMMNDI_NS.equals(parentNs);
                default -> false;
            };
        }
        if (cmmn && CMMN_DC_NS.equals(ns)) {
            return "Bounds".equals(local)
                    && CMMNDI_NS.equals(parentNs)
                    && ("CMMNShape".equals(parentLocal)
                            || "CMMNLabel".equals(parentLocal));
        }
        if (cmmn && CMMN_DI_NS.equals(ns)) {
            return ("waypoint".equals(local)
                    && CMMNDI_NS.equals(parentNs)
                    && "CMMNEdge".equals(parentLocal))
                    || ("extension".equals(local)
                            && CMMNDI_NS.equals(parentNs)
                            && java.util.Set.of("CMMNDiagram",
                                    "CMMNShape", "CMMNEdge",
                                    "CMMNLabel", "CMMNStyle")
                                    .contains(parentLocal));
        }
        return false;
    }

    /** One allowed DI child: XSD sequence rank + cardinality. */
    record DiChild(int rank, int max, int min) {
    }

    /**
     * Allowed DI children per container, from the XSD
     * sequences (MRR-341 / IDREF67): key "ns|local" of the
     * child. BPMN LabeledShape/Edge put Bounds/waypoint
     * before BPMNLabel; CMMN shape/edge put Bounds/waypoint
     * before the required CMMNLabel; diagram before style.
     */
    static Map<String, DiChild> diChildren(
            Element container, boolean bpmn) {
        String local = container.getLocalName();
        if (bpmn) {
            return switch (local) {
                case "BPMNDiagram" -> Map.of(
                        BPMN_DI_NS + "|BPMNPlane",
                        new DiChild(0, 1, 1),
                        BPMN_DI_NS + "|BPMNLabelStyle",
                        new DiChild(1, Integer.MAX_VALUE, 0));
                case "BPMNPlane" -> Map.of(
                        DD_DI_NS + "|extension",
                        new DiChild(0, 1, 0),
                        BPMN_DI_NS + "|BPMNShape",
                        new DiChild(1, Integer.MAX_VALUE, 0),
                        BPMN_DI_NS + "|BPMNEdge",
                        new DiChild(1, Integer.MAX_VALUE, 0));
                case "BPMNShape" -> Map.of(
                        DD_DI_NS + "|extension",
                        new DiChild(0, 1, 0),
                        DD_DC_NS + "|Bounds",
                        new DiChild(1, 1, 1),
                        BPMN_DI_NS + "|BPMNLabel",
                        new DiChild(2, 1, 0));
                case "BPMNEdge" -> Map.of(
                        DD_DI_NS + "|extension",
                        new DiChild(0, 1, 0),
                        DD_DI_NS + "|waypoint",
                        new DiChild(1, Integer.MAX_VALUE, 2),
                        BPMN_DI_NS + "|BPMNLabel",
                        new DiChild(2, 1, 0));
                case "BPMNLabel" -> Map.of(
                        DD_DI_NS + "|extension",
                        new DiChild(0, 1, 0),
                        DD_DC_NS + "|Bounds",
                        new DiChild(1, 1, 0));
                case "BPMNLabelStyle" -> Map.of(
                        DD_DC_NS + "|Font",
                        new DiChild(0, 1, 1));
                default -> Map.of();
            };
        }
        return switch (local) {
            case "CMMNDI" -> Map.of(
                    CMMNDI_NS + "|CMMNDiagram",
                    new DiChild(0, Integer.MAX_VALUE, 0),
                    CMMNDI_NS + "|CMMNStyle",
                    new DiChild(1, Integer.MAX_VALUE, 0));
            case "CMMNDiagram" -> Map.of(
                    CMMN_DI_NS + "|extension",
                    new DiChild(0, 1, 0),
                    CMMNDI_NS + "|CMMNStyle",
                    new DiChild(1, 1, 0),
                    CMMNDI_NS + "|Size",
                    new DiChild(2, 1, 0),
                    CMMNDI_NS + "|CMMNShape",
                    new DiChild(3, Integer.MAX_VALUE, 0),
                    CMMNDI_NS + "|CMMNEdge",
                    new DiChild(3, Integer.MAX_VALUE, 0));
            case "CMMNShape" -> Map.of(
                    CMMN_DI_NS + "|extension",
                    new DiChild(0, 1, 0),
                    CMMNDI_NS + "|CMMNStyle",
                    new DiChild(1, 1, 0),
                    CMMN_DC_NS + "|Bounds",
                    new DiChild(2, 1, 0),
                    CMMNDI_NS + "|CMMNLabel",
                    new DiChild(3, 1, 1));
            case "CMMNEdge" -> Map.of(
                    CMMN_DI_NS + "|extension",
                    new DiChild(0, 1, 0),
                    CMMNDI_NS + "|CMMNStyle",
                    new DiChild(1, 1, 0),
                    CMMN_DI_NS + "|waypoint",
                    new DiChild(2, Integer.MAX_VALUE, 0),
                    CMMNDI_NS + "|CMMNLabel",
                    new DiChild(3, 1, 1));
            case "CMMNLabel" -> Map.of(
                    CMMN_DI_NS + "|extension",
                    new DiChild(0, 1, 0),
                    CMMNDI_NS + "|CMMNStyle",
                    new DiChild(1, 1, 0),
                    CMMN_DC_NS + "|Bounds",
                    new DiChild(2, 1, 0));
            case "CMMNStyle" -> Map.of(
                    CMMN_DI_NS + "|extension",
                    new DiChild(0, 1, 0),
                    CMMNDI_NS + "|FillColor",
                    new DiChild(1, 1, 0),
                    CMMNDI_NS + "|StrokeColor",
                    new DiChild(2, 1, 0),
                    CMMNDI_NS + "|FontColor",
                    new DiChild(3, 1, 0));
            default -> Map.of();
        };
    }

    /** One declared DI attribute: XSD type + required. */
    record DiAttr(String type, boolean required,
                          java.util.Set<String> values) {
    }

    /**
     * DI element spec from the XSDs (MRR-342 / IDREF68):
     * declared plain-only attributes, the anyAttribute
     * ##other excluded namespace (null = no wildcard), and
     * empty (leaf) content. BPMNDiagram/BPMNLabelStyle/
     * CMMNDI/leaves/extension have no wildcard; BPMN
     * DiagramElement-derived types exclude DD-DI, CMMN
     * DiagramElement/Style-derived types exclude CMMN-DI —
     * never inferred BPMN-to-CMMN (CMMNStyle has a
     * wildcard, BPMNLabelStyle does not).
     */
    record DiSpec(Map<String, DiAttr> attrs,
                          String wildcardExcludedNs,
                          boolean leaf) {
    }

    static DiSpec diSpec(String wildcardExcludedNs,
                                 boolean leaf,
                                 String... declared) {
        Map<String, DiAttr> attrs = new java.util.HashMap<>();
        for (String entry : declared) {
            String[] parts = entry.split(":", 3);
            boolean required = parts[1].endsWith("!");
            String type = required
                    ? parts[1].substring(0,
                            parts[1].length() - 1)
                    : parts[1];
            java.util.Set<String> values = parts.length > 2
                    ? java.util.Set.of(parts[2].split("\\|"))
                    : java.util.Set.of();
            attrs.put(parts[0],
                    new DiAttr(type, required, values));
        }
        return new DiSpec(attrs, wildcardExcludedNs, leaf);
    }

    static final Map<String, DiSpec> DI_SPECS =
            diSpecs();

    static Map<String, DiSpec> diSpecs() {
        Map<String, DiSpec> specs = new java.util.HashMap<>();
        // BPMN (BPMNDI + DD DI/DC).
        specs.put(BPMN_DI_NS + "|BPMNDiagram", diSpec(null,
                false, "name:STRING", "documentation:STRING",
                "resolution:DOUBLE", "id:ID"));
        specs.put(BPMN_DI_NS + "|BPMNPlane", diSpec(DD_DI_NS,
                false, "id:ID", "bpmnElement:QNAME"));
        specs.put(BPMN_DI_NS + "|BPMNShape", diSpec(DD_DI_NS,
                false, "id:ID", "bpmnElement:QNAME",
                "isHorizontal:BOOLEAN", "isExpanded:BOOLEAN",
                "isMarkerVisible:BOOLEAN",
                "isMessageVisible:BOOLEAN",
                "participantBandKind:ENUM:top_initiating"
                        + "|middle_initiating|bottom_initiating"
                        + "|top_non_initiating"
                        + "|middle_non_initiating"
                        + "|bottom_non_initiating",
                "choreographyActivityShape:QNAME"));
        specs.put(BPMN_DI_NS + "|BPMNEdge", diSpec(DD_DI_NS,
                false, "id:ID", "bpmnElement:QNAME",
                "sourceElement:QNAME", "targetElement:QNAME",
                "messageVisibleKind:ENUM:initiating"
                        + "|non_initiating"));
        specs.put(BPMN_DI_NS + "|BPMNLabel", diSpec(DD_DI_NS,
                false, "id:ID", "labelStyle:QNAME"));
        specs.put(BPMN_DI_NS + "|BPMNLabelStyle", diSpec(null,
                false, "id:ID"));
        specs.put(DD_DC_NS + "|Bounds", diSpec(null, true,
                "x:DOUBLE!", "y:DOUBLE!", "width:DOUBLE!",
                "height:DOUBLE!"));
        specs.put(DD_DC_NS + "|Font", diSpec(null, true,
                "name:STRING", "size:DOUBLE",
                "isBold:BOOLEAN", "isItalic:BOOLEAN",
                "isUnderline:BOOLEAN",
                "isStrikeThrough:BOOLEAN"));
        specs.put(DD_DI_NS + "|waypoint", diSpec(null, true,
                "x:DOUBLE!", "y:DOUBLE!"));
        specs.put(DD_DC_NS + "|Point", diSpec(null, true,
                "x:DOUBLE!", "y:DOUBLE!"));
        specs.put(DD_DI_NS + "|extension", diSpec(null, false));
        // CMMN (CMMNDI11 + CMMN DI/DC).
        specs.put(CMMNDI_NS + "|CMMNDI", diSpec(null, false));
        specs.put(CMMNDI_NS + "|CMMNDiagram",
                diSpec(CMMN_DI_NS, false, "sharedStyle:IDREF",
                        "id:ID", "name:STRING",
                        "documentation:STRING",
                        "resolution:DOUBLE",
                        "cmmnElementRef:QNAME"));
        specs.put(CMMNDI_NS + "|CMMNShape",
                diSpec(CMMN_DI_NS, false, "sharedStyle:IDREF",
                        "id:ID", "cmmnElementRef:QNAME!",
                        "isCollapsed:BOOLEAN",
                        "isPlanningTableCollapsed:BOOLEAN"));
        specs.put(CMMNDI_NS + "|CMMNEdge",
                diSpec(CMMN_DI_NS, false, "sharedStyle:IDREF",
                        "id:ID", "cmmnElementRef:QNAME",
                        "sourceCMMNElementRef:QNAME",
                        "targetCMMNElementRef:QNAME",
                        "isStandardEventVisible:BOOLEAN"));
        specs.put(CMMNDI_NS + "|CMMNLabel",
                diSpec(CMMN_DI_NS, false, "sharedStyle:IDREF",
                        "id:ID"));
        specs.put(CMMNDI_NS + "|CMMNStyle",
                diSpec(CMMN_DI_NS, false, "id:ID",
                        "fontFamily:STRING", "fontSize:DOUBLE",
                        "fontItalic:BOOLEAN",
                        "fontBold:BOOLEAN",
                        "fontUnderline:BOOLEAN",
                        "fontStrikeThrough:BOOLEAN",
                        "labelHorizontalAlignement:ENUM:start"
                                + "|end|center",
                        "labelVerticalAlignment:ENUM:start"
                                + "|end|center"));
        specs.put(CMMNDI_NS + "|Size", diSpec(null, true,
                "width:DOUBLE!", "height:DOUBLE!"));
        for (String color : List.of("FillColor",
                "StrokeColor", "FontColor")) {
            specs.put(CMMNDI_NS + "|" + color, diSpec(null,
                    true, "red:RGB!", "green:RGB!",
                    "blue:RGB!"));
        }
        specs.put(CMMN_DC_NS + "|Bounds", diSpec(null, true,
                "x:DOUBLE!", "y:DOUBLE!", "width:DOUBLE!",
                "height:DOUBLE!"));
        // Declared DC leaves (extension-lax assessment,
        // MRR-345): never valid DI placement, but a lax
        // extension descendant with a declaration is
        // validated by the engine XSD.
        specs.put(CMMN_DC_NS + "|Point", diSpec(null, true,
                "x:DOUBLE!", "y:DOUBLE!"));
        specs.put(CMMN_DC_NS + "|Color", diSpec(null, true,
                "red:RGB!", "green:RGB!", "blue:RGB!"));
        specs.put(CMMN_DC_NS + "|Dimension", diSpec(null,
                true, "width:DOUBLE!", "height:DOUBLE!"));
        specs.put(CMMN_DI_NS + "|waypoint", diSpec(null, true,
                "x:DOUBLE!", "y:DOUBLE!"));
        specs.put(CMMN_DI_NS + "|extension",
                diSpec(null, false));
        return specs;
    }

    /** Inside a valid di:extension (any ##other content). */
    static boolean insideDiExtension(
            Element element, String documentKind) {
        Node parent = element.getParentNode();
        while (parent instanceof Element ancestor) {
            String ns = ancestor.getNamespaceURI();
            if ("extension".equals(ancestor.getLocalName())
                    && (DD_DI_NS.equals(ns)
                            || CMMN_DI_NS.equals(ns))
                    && validDiPlacement(ancestor,
                            documentKind)) {
                return true;
            }
            parent = ancestor.getParentNode();
        }
        return false;
    }

    static boolean isNcName(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        char first = value.charAt(0);
        if (!Character.isLetter(first) && first != '_') {
            return false;
        }
        for (int i = 1; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '_'
                    && c != '-' && c != '.') {
                return false;
            }
        }
        return true;
    }

    /** XSD lexical check for one declared DI attribute. */
    static boolean validDiAttrValue(Element element,
                                            DiAttr attr,
                                            String raw) {
        // MRR-345 / IDREF69: enum base xsd:string keeps
        // whiteSpace preserve — " top_initiating " is
        // XSD-invalid, trimming kept it. Other types
        // collapse whitespace, trim stays correct there.
        if ("ENUM".equals(attr.type())) {
            return raw != null && attr.values().contains(raw);
        }
        String value = raw == null ? "" : raw.trim();
        return switch (attr.type()) {
            case "STRING" -> true;
            case "DOUBLE" -> value.matches(
                    "[+-]?(\\d+(\\.\\d*)?|\\.\\d+)"
                            + "([eE][+-]?\\d+)?")
                    || value.equals("INF")
                    || value.equals("-INF")
                    || value.equals("NaN");
            case "BOOLEAN" -> value.equals("true")
                    || value.equals("false")
                    || value.equals("1") || value.equals("0");
            case "ID", "IDREF" -> isNcName(value);
            case "RGB" -> {
                if (!value.matches("[+-]?\\d+")) {
                    yield false;
                }
                try {
                    int rgb = Integer.parseInt(value);
                    yield rgb >= 0 && rgb <= 255;
                } catch (NumberFormatException e) {
                    yield false;
                }
            }
            case "ENUM" -> attr.values().contains(value);
            case "QNAME" -> {
                int colon = value.indexOf(':');
                if (colon < 0) {
                    yield isNcName(value);
                }
                String prefix = value.substring(0, colon);
                String local = value.substring(colon + 1);
                yield isNcName(prefix) && isNcName(local)
                        && !"xmlns".equals(prefix)
                        && element.lookupNamespaceURI(prefix)
                                != null;
            }
            default -> false;
        };
    }

    static void removeAttr(Element element, Node attr) {
        String ns = attr.getNamespaceURI();
        if (ns == null || ns.isBlank()) {
            element.removeAttribute(attr.getNodeName());
        } else {
            element.removeAttributeNS(ns, attr.getLocalName());
        }
    }

    /**
     * Normalize kept DI to the XSD sequence/cardinality
     * (MRR-341 / IDREF67) and attribute/required/leaf
     * rules (MRR-342 / IDREF68): correct parent placement
     * is not enough — BPMNLabel before Bounds, a shape
     * without Bounds, di:extension in BPMNDiagram, a
     * vendor attribute on dc:Bounds, Bounds without height
     * or a MODEL child in a leaf all validated clean then
     * failed engine XSD. DI is diagram metadata: child
     * order is stably reordered to the XSD sequence
     * (diagram kept), unknown/wrong-wildcard attributes
     * and bad optional values are stripped, elements
     * missing a required attribute (or required child)
     * are stripped with cascade, stored XML unchanged.
     * Editor DI, legal wildcard attributes and di:extension
     * ##other content stay.
     */
    static boolean normalizeDi(Document document,
            java.util.Set<String> extensionIds) {
        String documentKind = ModelElementCatalog.documentKind(document);
        if (documentKind == null) {
            return false;
        }
        boolean bpmn = "BPMN".equals(documentKind);
        boolean changed = normalizeDefinitionsDi(document, bpmn);
        List<Element> elements = new ArrayList<>();
        for (Element element : XmlDom.allElements(document)) {
            if (isDiNamespace(element.getNamespaceURI())
                    && validDiPlacement(element, documentKind)
                    && !insideModelExtension(element)
                    && !insideDiExtension(element,
                            documentKind)) {
                elements.add(element);
            }
        }
        changed |= stripDuplicateDiIds(document, elements);
        // Deepest first: stripping an incomplete child can
        // make its parent incomplete in the same pass.
        elements.sort((a, b) -> Integer.compare(
                depth(b), depth(a)));
        for (Element element : elements) {
            if (element.getParentNode() == null) {
                continue;
            }
            changed |= normalizeDiElement(element, bpmn,
                    extensionIds);
        }
        changed |= stripDanglingSharedStyles(document);
        return changed;
    }

    /** ID space: plain id of model + kept DI elements. */
    static java.util.Set<String> documentIds(
            Document document) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (Element element : XmlDom.allElements(document)) {
            boolean di = isDiNamespace(
                    element.getNamespaceURI());
            if (!di && !ModelElementCatalog.isModelElement(element)) {
                continue;
            }
            String id = element.getAttribute("id");
            if (id != null && isNcName(id.trim())) {
                ids.add(id.trim());
            }
        }
        return ids;
    }

    /**
     * xsd:ID uniqueness: a DI id duplicating a model id or
     * an earlier DI id is stripped (metadata), the element
     * stays.
     */
    static boolean stripDuplicateDiIds(Document document,
                                        List<Element> di) {
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Element element : XmlDom.allElements(document)) {
            if (!isDiNamespace(
                    element.getNamespaceURI())
                    && ModelElementCatalog.isModelElement(element)) {
                String id = element.getAttribute("id");
                if (id != null && isNcName(id.trim())) {
                    seen.add(id.trim());
                }
            }
        }
        boolean changed = false;
        for (Element element : di) {
            String id = element.getAttribute("id");
            if (id == null || id.isBlank()) {
                continue;
            }
            if (!seen.add(id.trim())) {
                element.removeAttribute("id");
                changed = true;
            }
        }
        return changed;
    }

    /** sharedStyle IDREF must resolve after all stripping. */
    static boolean stripDanglingSharedStyles(
            Document document) {
        java.util.Set<String> ids = documentIds(document);
        boolean changed = false;
        for (Element element : XmlDom.allElements(document)) {
            if (!isDiNamespace(
                    element.getNamespaceURI())
                    || !element.hasAttribute("sharedStyle")) {
                continue;
            }
            if (!ids.contains(element
                    .getAttribute("sharedStyle").trim())) {
                element.removeAttribute("sharedStyle");
                changed = true;
            }
        }
        return changed;
    }

    static boolean normalizeDiElement(Element element,
                                       boolean bpmn,
                                       java.util.Set<String> extensionIds) {
        DiSpec spec = DI_SPECS.get(element.getNamespaceURI()
                + "|" + element.getLocalName());
        if (spec == null) {
            return false;
        }
        boolean changed = false;
        boolean invalid = false;
        List<Node> dropAttrs = new ArrayList<>();
        var attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String ns = attr.getNamespaceURI();
            String local = attr.getLocalName() == null
                    ? attr.getNodeName() : attr.getLocalName();
            if ("xmlns".equals(attr.getNodeName())
                    || attr.getNodeName().startsWith("xmlns:")
                    || "http://www.w3.org/2000/xmlns/"
                            .equals(ns)) {
                continue;
            }
            if (XSI_NS.equals(ns) && ("type".equals(local)
                    || "nil".equals(local))) {
                // MRR-345 / IDREF69: xsi:type/nil is XSD
                // identity, not a wildcard attribute — nil
                // on a non-nillable DI element and an
                // unresolvable/wrong type fail deploy.
                // schemaLocation/xml:lang stay (guard).
                dropAttrs.add(attr);
                continue;
            }
            DiAttr declared = ns == null || ns.isBlank()
                    ? spec.attrs().get(local) : null;
            if (declared != null) {
                if (!validDiAttrValue(element, declared,
                        attr.getNodeValue())) {
                    if (declared.required()) {
                        invalid = true;
                    } else {
                        dropAttrs.add(attr);
                    }
                }
            } else if (spec.wildcardExcludedNs() == null
                    || ns == null || ns.isBlank()
                    || spec.wildcardExcludedNs().equals(ns)) {
                // No wildcard, plain unknown (##other
                // excludes absent namespace), or the
                // wildcard's own root namespace.
                dropAttrs.add(attr);
            }
        }
        for (Node attr : dropAttrs) {
            removeAttr(element, attr);
            changed = true;
        }
        for (Map.Entry<String, DiAttr> entry
                : spec.attrs().entrySet()) {
            if (entry.getValue().required()
                    && !element.hasAttribute(entry.getKey())) {
                invalid = true;
            }
        }
        changed |= normalizeDiContent(element, spec, bpmn,
                extensionIds);
        if (invalid) {
            Node parent = element.getParentNode();
            if (parent != null) {
                parent.removeChild(element);
            }
            return true;
        }
        if (!diChildren(element, bpmn).isEmpty()) {
            changed |= normalizeDiContainer(element, bpmn);
        }
        return changed;
    }

    /**
     * Leaf content is empty, container content is
     * element-only, di:extension content is any ##other:
     * strip MODEL/vendor/plain children and text from
     * leaves, stray text from containers, and own-DI /
     * no-namespace children from extension. The BPMN DD
     * extension wildcard is strict (no processContents),
     * so an undeclared vendor child fails engine XSD —
     * strip extension children, keep the shell; the CMMN
     * extension wildcard is lax, so ##other children stay.
     */
    static boolean normalizeDiContent(Element element,
                                       DiSpec spec,
                                       boolean bpmn,
                                       java.util.Set<String> extensionIds) {
        boolean extension = "extension".equals(
                element.getLocalName());
        String ownNs = bpmn ? DD_DI_NS : CMMN_DI_NS;
        boolean changed = false;
        List<Node> drop = new ArrayList<>();
        var children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child instanceof Element childElement) {
                if (spec.leaf()) {
                    drop.add(child);
                } else if (extension) {
                    String ns = childElement
                            .getNamespaceURI();
                    if (bpmn || ns == null || ns.isBlank()
                            || ownNs.equals(ns)) {
                        drop.add(child);
                    }
                }
            } else if ((child.getNodeType() == Node.TEXT_NODE
                    || child.getNodeType()
                            == Node.CDATA_SECTION_NODE)
                    && child.getNodeValue() != null
                    // MRR-345 / IDREF69: leaf empty content
                    // allows no character content at all,
                    // whitespace included; container and
                    // extension whitespace stays (guard).
                    && (spec.leaf()
                            || !child.getNodeValue().isBlank())) {
                drop.add(child);
            }
        }
        for (Node child : drop) {
            element.removeChild(child);
            changed = true;
        }
        if (extension && !bpmn) {
            // MRR-345 / IDREF69: CMMN extension wildcard
            // is lax — a descendant with an XSD
            // declaration is still validated (dc:Bounds
            // without height, bare CMMNShape, vendor
            // wrapping a declared invalid element), so
            // normalize declared descendants by the same
            // DI map; pure vendor and valid declared
            // content stay.
            for (Element child : XmlDom.children(element,
                    null)) {
                changed |= ExtensionNormalization.normalizeExtensionDescendant(
                        child, "CMMN", extensionIds);
            }
        }
        return changed;
    }

    /**
     * Declared DI elements whose type is abstract
     * (MRR-347 / IDREF71): cdi:Style and
     * cmmndi:CMMNDiagramElement in a CMMN extension, the
     * DD di:DiagramElement family in a BPMN extension —
     * lax still validates a declared element, and an
     * abstract type can never instantiate, wherever it
     * sits (direct or vendor-wrapped).
     */
    static final java.util.Set<String>
            ABSTRACT_DI_ELEMENTS = java.util.Set.of(
                    CMMN_DI_NS + "|Style",
                    CMMNDI_NS + "|CMMNDiagramElement",
                    DD_DI_NS + "|DiagramElement",
                    DD_DI_NS + "|Diagram",
                    DD_DI_NS + "|Style",
                    DD_DI_NS + "|Node",
                    DD_DI_NS + "|Edge",
                    DD_DI_NS + "|LabeledEdge",
                    DD_DI_NS + "|Shape",
                    DD_DI_NS + "|LabeledShape",
                    DD_DI_NS + "|Label",
                    DD_DI_NS + "|Plane");

    static int depth(Element element) {
        int depth = 0;
        Node parent = element.getParentNode();
        while (parent instanceof Element ancestor) {
            depth++;
            parent = ancestor.getParentNode();
        }
        return depth;
    }

    static boolean normalizeDiContainer(Element container,
                                         boolean bpmn) {
        Map<String, DiChild> allowed = diChildren(container, bpmn);
        boolean changed = false;
        List<Element> kept = new ArrayList<>();
        Map<String, Integer> counts = new java.util.HashMap<>();
        for (Element child : XmlDom.children(container, null)) {
            String key = child.getNamespaceURI() + "|"
                    + child.getLocalName();
            DiChild rule = allowed.get(key);
            int count = counts.getOrDefault(key, 0);
            if (rule == null || count >= rule.max()) {
                container.removeChild(child);
                changed = true;
                continue;
            }
            counts.put(key, count + 1);
            kept.add(child);
        }
        for (Map.Entry<String, DiChild> entry
                : allowed.entrySet()) {
            if (counts.getOrDefault(entry.getKey(), 0)
                    < entry.getValue().min()) {
                Node parent = container.getParentNode();
                if (parent != null) {
                    parent.removeChild(container);
                }
                return true;
            }
        }
        List<Element> ordered = new ArrayList<>(kept);
        ordered.sort(java.util.Comparator.comparingInt(child ->
                allowed.get(child.getNamespaceURI() + "|"
                        + child.getLocalName()).rank()));
        if (!ordered.equals(kept)) {
            for (Element child : ordered) {
                container.appendChild(child);
            }
            changed = true;
        }
        return changed;
    }

    /**
     * Definitions-level DI position: BPMNDiagram follows the
     * root elements (before relationship), CMMNDI is the
     * last definitions child and occurs once (XSD
     * tDefinitions both models). Reorder metadata instead
     * of keeping an XSD-invalid sequence; duplicate CMMNDI
     * wrappers past the first are stripped.
     */
    static boolean normalizeDefinitionsDi(Document document,
                                           boolean bpmn) {
        Element root = document.getDocumentElement();
        if (root == null || !"definitions".equals(
                root.getLocalName())) {
            return false;
        }
        boolean changed = false;
        List<Element> children = XmlDom.children(root, null);
        if (bpmn) {
            Element relationship = children.stream()
                    .filter(child -> "relationship".equals(
                            child.getLocalName())
                            && ModelElementCatalog.BPMN_MODEL_NS.equals(
                                    child.getNamespaceURI()))
                    .findFirst().orElse(null);
            for (Element child : children) {
                if (!BPMN_DI_NS.equals(child.getNamespaceURI())
                        || !"BPMNDiagram".equals(
                                child.getLocalName())) {
                    continue;
                }
                boolean misplaced = children.stream()
                        .skip(children.indexOf(child) + 1)
                        .anyMatch(sibling -> sibling != relationship
                                && !(BPMN_DI_NS.equals(
                                        sibling.getNamespaceURI())
                                        && "BPMNDiagram".equals(
                                                sibling.getLocalName())));
                if (misplaced) {
                    root.removeChild(child);
                    if (relationship != null) {
                        root.insertBefore(child, relationship);
                    } else {
                        root.appendChild(child);
                    }
                    changed = true;
                }
            }
            return changed;
        }
        List<Element> wrappers = children.stream()
                .filter(child -> CMMNDI_NS.equals(
                        child.getNamespaceURI())
                        && "CMMNDI".equals(child.getLocalName()))
                .toList();
        for (int i = 1; i < wrappers.size(); i++) {
            root.removeChild(wrappers.get(i));
            changed = true;
        }
        if (!wrappers.isEmpty()) {
            Element wrapper = wrappers.get(0);
            List<Element> remaining = XmlDom.children(root, null);
            if (remaining.get(remaining.size() - 1) != wrapper) {
                root.removeChild(wrapper);
                root.appendChild(wrapper);
                changed = true;
            }
        }
        return changed;
    }
}
