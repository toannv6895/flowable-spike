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
 * Plain model-attribute normalization of the model-type compiler
 * (step 7e): the BPMN declared-attribute table and the lexical
 * (boolean/integer/QName/dateTime) plain-attribute step, moved
 * verbatim from the pre-7e ModelTypeTaskCompiler.
 */
final class PlainAttributeNormalization {

    private PlainAttributeNormalization() {
    }

    /**
     * Declared plain attributes per model element, derived
     * from the Flowable 8.0.0 XSD (Semantic.xsd /
     * CMMN11CaseModel.xsd + tDefinitions/tImport, extension
     * chains resolved, local elements included) for
     * MRR-354 / IDREF78: a plain attribute outside the
     * declared set is XSD-invalid (attributeFormDefault
     * unqualified, anyAttribute ##other only), so
     * {@code foo} on a BPMN userTask or CMMN
     * humanTask/stage/task validated clean then deploy
     * 422. Format {@code element=attr attr;element=...}.
     */
    static final String BPMN_DECLARED_ATTRS_SPEC =
            ""
                    + "activationCondition=id;activity=completionQuantity default id isForCompensation name start"
                    + "Quantity;adHocSubProcess=cancelRemainingInstances completionQuantity default id isForCompe"
                    + "nsation name ordering startQuantity triggeredByEvent;artifact=id;assignment=id;association"
                    + "=associationDirection id sourceRef targetRef;auditing=id;baseElement=id;baseElementWithMix"
                    + "edContent=id;boundaryEvent=attachedToRef cancelActivity id name parallelMultiple;businessR"
                    + "uleTask=completionQuantity default id implementation isForCompensation name startQuantity;"
                    + "callActivity=calledElement completionQuantity default id isForCompensation name startQuant"
                    + "ity;callChoreography=calledChoreographyRef id initiatingParticipantRef loopType name;callC"
                    + "onversation=calledCollaborationRef id name;callableElement=id name;cancelEventDefinition=i"
                    + "d;catchEvent=id name parallelMultiple;category=id name;categoryValue=id value;categoryValu"
                    + "eRef=;childLaneSet=id name;choreography=id isClosed name;choreographyActivity=id initiatin"
                    + "gParticipantRef loopType name;choreographyRef=;choreographyTask=id initiatingParticipantRe"
                    + "f loopType name;collaboration=id isClosed name;compensateEventDefinition=activityRef id wa"
                    + "itForCompletion;completionCondition=id;complexBehaviorDefinition=id;complexGateway=default"
                    + " gatewayDirection id name;condition=evaluatesToTypeRef id language;conditionExpression=id;"
                    + "conditionalEventDefinition=id;conversation=id name;conversationAssociation=id innerConvers"
                    + "ationNodeRef outerConversationNodeRef;conversationLink=id name sourceRef targetRef;convers"
                    + "ationNode=id name;correlationKey=id name;correlationProperty=id name type;correlationPrope"
                    + "rtyBinding=correlationPropertyRef id;correlationPropertyRef=;correlationPropertyRetrievalE"
                    + "xpression=id messageRef;correlationSubscription=correlationKeyRef id;dataAssociation=id;da"
                    + "taInput=id isCollection itemSubjectRef name;dataInputAssociation=id;dataInputRefs=;dataObj"
                    + "ect=id isCollection itemSubjectRef name;dataObjectReference=dataObjectRef id itemSubjectRe"
                    + "f name;dataOutput=id isCollection itemSubjectRef name;dataOutputAssociation=id;dataOutputR"
                    + "efs=;dataPath=evaluatesToTypeRef id language;dataState=id name;dataStore=capacity id isUnl"
                    + "imited itemSubjectRef name;dataStoreReference=dataStoreRef id itemSubjectRef name;definiti"
                    + "ons=id name targetNamespace expressionLanguage typeLanguage exporter exporterVersion;docum"
                    + "entation=id textFormat;endEvent=id name;endPoint=id;endPointRef=;error=errorCode id name s"
                    + "tructureRef;errorEventDefinition=errorRef id;errorRef=;escalation=escalationCode id name s"
                    + "tructureRef;escalationEventDefinition=escalationRef id;event=id name;eventBasedGateway=eve"
                    + "ntGatewayType gatewayDirection id instantiate name;eventDefinition=id;eventDefinitionRef=;"
                    + "exclusiveGateway=default gatewayDirection id name;expression=id;extension=definition mustU"
                    + "nderstand;extensionElements=;flowElement=id name;flowNode=id name;flowNodeRef=;formalExpre"
                    + "ssion=evaluatesToTypeRef id language;from=id;gateway=gatewayDirection id name;globalBusine"
                    + "ssRuleTask=id implementation name;globalChoreographyTask=id initiatingParticipantRef isClo"
                    + "sed name;globalConversation=id isClosed name;globalManualTask=id name;globalScriptTask=id "
                    + "name scriptLanguage;globalTask=id name;globalUserTask=id implementation name;group=categor"
                    + "yValueRef id;humanPerformer=id name;implicitThrowEvent=id name;import=namespace location i"
                    + "mportType;inMessageRef=;inclusiveGateway=default gatewayDirection id name;incoming=;innerP"
                    + "articipantRef=;inputDataItem=id isCollection itemSubjectRef name;inputSet=id name;inputSet"
                    + "Refs=;interface=id implementationRef name;interfaceRef=;intermediateCatchEvent=id name par"
                    + "allelMultiple;intermediateThrowEvent=id name;ioBinding=id inputDataRef operationRef output"
                    + "DataRef;ioSpecification=id;itemDefinition=id isCollection itemKind structureRef;lane=id na"
                    + "me partitionElementRef;laneSet=id name;linkEventDefinition=id name;loopCardinality=id;loop"
                    + "Characteristics=id;loopCondition=id;loopDataInputRef=;loopDataOutputRef=;manualTask=comple"
                    + "tionQuantity default id isForCompensation name startQuantity;message=id itemRef name;messa"
                    + "geEventDefinition=id messageRef;messageFlow=id messageRef name sourceRef targetRef;message"
                    + "FlowAssociation=id innerMessageFlowRef outerMessageFlowRef;messageFlowRef=;messagePath=eva"
                    + "luatesToTypeRef id language;monitoring=id;multiInstanceLoopCharacteristics=behavior id isS"
                    + "equential noneBehaviorEventRef oneBehaviorEventRef;operation=id implementationRef name;ope"
                    + "rationRef=;optionalInputRefs=;optionalOutputRefs=;outMessageRef=;outerParticipantRef=;outg"
                    + "oing=;outputDataItem=id isCollection itemSubjectRef name;outputSet=id name;outputSetRefs=;"
                    + "parallelGateway=gatewayDirection id name;participant=id name processRef;participantAssocia"
                    + "tion=id;participantMultiplicity=id maximum minimum;participantRef=;partitionElement=id;par"
                    + "tnerEntity=id name;partnerRole=id name;performer=id name;potentialOwner=id name;process=de"
                    + "finitionalCollaborationRef id isClosed isExecutable name processType;property=id itemSubje"
                    + "ctRef name;receiveTask=completionQuantity default id implementation instantiate isForCompe"
                    + "nsation messageRef name operationRef startQuantity;relationship=direction id type;renderin"
                    + "g=id;resource=id name;resourceAssignmentExpression=id;resourceParameter=id isRequired name"
                    + " type;resourceParameterBinding=id parameterRef;resourceRef=;resourceRole=id name;rootEleme"
                    + "nt=id;script=;scriptTask=completionQuantity default id isForCompensation name scriptFormat"
                    + " startQuantity;sendTask=completionQuantity default id implementation isForCompensation mes"
                    + "sageRef name operationRef startQuantity;sequenceFlow=id isImmediate name skipExpression so"
                    + "urceRef targetRef;serviceTask=completionQuantity default id implementation isForCompensati"
                    + "on name operationRef skipExpression startQuantity;signal=id name structureRef;signalEventD"
                    + "efinition=id signalRef;source=;sourceRef=;standardLoopCharacteristics=id loopMaximum testB"
                    + "efore;startEvent=id isInterrupting name parallelMultiple;subChoreography=id initiatingPart"
                    + "icipantRef loopType name;subConversation=id name;subProcess=completionQuantity default id "
                    + "isForCompensation name startQuantity triggeredByEvent;supportedInterfaceRef=;supports=;tar"
                    + "get=;targetRef=;task=completionQuantity default id isForCompensation name startQuantity;te"
                    + "rminateEventDefinition=id;text=;textAnnotation=id textFormat;throwEvent=id name;timeCycle="
                    + "id;timeDate=id;timeDuration=id;timerEventDefinition=id;to=id;transaction=completionQuantit"
                    + "y default id isForCompensation method name startQuantity triggeredByEvent;transformation=e"
                    + "valuatesToTypeRef id language;userTask=completionQuantity default id implementation isForC"
                    + "ompensation name skipExpression startQuantity;whileExecutingInputRefs=;whileExecutingOutpu"
                    + "tRefs=";

    static Map<String, java.util.Set<String>>
            declaredAttrs(String spec) {
        Map<String, java.util.Set<String>> map =
                new java.util.HashMap<>();
        for (String entry : spec.split(";")) {
            int eq = entry.indexOf('=');
            String attrs = entry.substring(eq + 1).trim();
            map.put(entry.substring(0, eq), attrs.isEmpty()
                    ? java.util.Set.of()
                    : java.util.Set.of(attrs.split(" ")));
        }
        return map;
    }

    static final Map<String, java.util.Set<String>>
            BPMN_DECLARED_ATTRS =
                    declaredAttrs(BPMN_DECLARED_ATTRS_SPEC);

    /**
     * Plain declared attributes with an xsd:boolean /
     * xsd:integer / xsd:int lexical type in either model
     * (MRR-355 / IDREF79), element-scoped by the declared
     * map: a value outside the lexical space (after
     * whitespace collapse) strips to the XSD default.
     */
    static final java.util.Set<String>
            PLAIN_BOOLEAN_ATTRS = java.util.Set.of(
                    "autoComplete", "cancelActivity",
                    "cancelRemainingInstances", "instantiate",
                    "isBlocking", "isClosed", "isCollection",
                    "isExecutable", "isForCompensation",
                    "isImmediate", "isInterrupting",
                    "isRequired", "isSequential", "isUnlimited",
                    "mustUnderstand", "parallelMultiple",
                    "testBefore", "triggeredByEvent",
                    "waitForCompletion");

    static final java.util.Set<String>
            PLAIN_INTEGER_ATTRS = java.util.Set.of(
                    "capacity", "completionQuantity",
                    "loopMaximum", "maximum", "minimum",
                    "startQuantity");

    /**
     * Plain declared attributes with an xsd:QName lexical
     * type in either model (MRR-356 / IDREF80), derived
     * from Semantic.xsd / CMMN11CaseModel.xsd and scoped
     * by the declared map: {@code structureRef="123bad"}
     * on an itemDefinition/caseFileItemDefinition or
     * {@code evaluatesToTypeRef="123bad"} on a formal
     * expression validated clean then deploy 422 XSD.
     * {@code sourceRef}/{@code targetRef} are IDREF on the
     * flow elements (validator-governed) and stay out;
     * {@code type} is QName only on correlationProperty /
     * resourceParameter (CMMN property@type is an anyURI
     * union, relationship@type a string — not claimed).
     */
    static final java.util.Set<String>
            PLAIN_QNAME_ATTRS = java.util.Set.of(
                    "activityRef", "attachedToRef",
                    "calledChoreographyRef",
                    "calledCollaborationRef", "caseRef",
                    "categoryValueRef", "correlationKeyRef",
                    "correlationPropertyRef", "dataStoreRef",
                    "decisionRef", "definition",
                    "definitionalCollaborationRef", "errorRef",
                    "escalationRef", "evaluatesToTypeRef",
                    "externalRef", "implementationRef",
                    "importRef", "initiatingParticipantRef",
                    "innerConversationNodeRef",
                    "innerMessageFlowRef", "itemRef",
                    "itemSubjectRef", "messageRef",
                    "noneBehaviorEventRef",
                    "oneBehaviorEventRef", "operationRef",
                    "outerConversationNodeRef",
                    "outerMessageFlowRef", "parameterRef",
                    "partitionElementRef", "processRef",
                    "signalRef", "structureRef");

    /**
     * Plain attribute la tren model element (MRR-354 /
     * IDREF78): foo on a BPMN userTask or CMMN
     * humanTask/stage/task validated clean then deploy
     * 422 XSD (no declared attribute, no plain wildcard).
     * One XSD-derived declared-attribute map per model:
     * strip plain attributes outside the declared set,
     * convert a plain governing attribute to its flowable
     * form when no flowable form exists (assignee, type
     * on CMMN, processRef...), strip the plain surplus
     * when the flowable form already governs. Declared
     * plain and vendor/flowable attributes stay; elements
     * outside the map, DI and extension/vendor metadata
     * are untouched. Stored XML keeps the editor form.
     */
    static boolean normalizePlainModelAttrs(
            Document document) {
        String documentKind = ModelElementCatalog.documentKind(document);
        if (documentKind == null) {
            return false;
        }
        boolean cmmn = "CMMN".equals(documentKind);
        Map<String, java.util.Set<String>> declared = cmmn
                ? ModelElementCatalog.CMMN_DECLARED_ATTRS : BPMN_DECLARED_ATTRS;
        String flowableNs = cmmn ? ModelElementCatalog.FLOWABLE_CMMN_NS
                : ModelElementCatalog.FLOWABLE_BPMN_NS;
        boolean changed = false;
        for (Element element : XmlDom.allElements(document)) {
            if (!ModelElementCatalog.isModelElementFor(element, documentKind)
                    || ModelElementCatalog.hasExtensionAncestor(element)) {
                continue;
            }
            java.util.Set<String> allowed = declared.get(
                    element.getLocalName());
            if (allowed == null) {
                continue;
            }
            // MRR-355 / IDREF79: the map is keyed by local
            // name, but input/output (CMMN) and condition
            // (BPMN) carry a different type by position —
            // tProcessParameter/tDecisionParameter declare
            // only id/name (no bindingRef/bindingRefinement,
            // unlike tCaseParameter under case/task) and
            // tExpression under conditionalEventDefinition
            // declares only id (no language/
            // evaluatesToTypeRef, unlike tFormalExpression
            // under complexBehaviorDefinition).
            String parentLocal = element.getParentNode()
                    instanceof Element parent
                            ? parent.getLocalName() : null;
            boolean parameterWithoutBinding = cmmn
                    && ("input".equals(element.getLocalName())
                            || "output".equals(
                                    element.getLocalName()))
                    && ("process".equals(parentLocal)
                            || "decision".equals(parentLocal));
            if (parameterWithoutBinding) {
                allowed = new java.util.HashSet<>(allowed);
                allowed.remove("bindingRef");
                for (Element child : XmlDom.children(element,
                        null)) {
                    String childNs = child.getNamespaceURI();
                    if ((childNs == null || childNs.isBlank()
                            || ModelElementCatalog.CMMN_MODEL_NS.equals(childNs))
                            && "bindingRefinement".equals(
                                    child.getLocalName())) {
                        element.removeChild(child);
                        changed = true;
                    }
                }
            } else if (!cmmn
                    && "condition".equals(element.getLocalName())
                    && "conditionalEventDefinition".equals(
                            parentLocal)) {
                allowed = java.util.Set.of("id");
            }
            List<Node> plain = new ArrayList<>();
            var attrs = element.getAttributes();
            for (int i = 0; i < attrs.getLength(); i++) {
                Node attr = attrs.item(i);
                String attrNs = attr.getNamespaceURI();
                if (attrNs == null || attrNs.isBlank()) {
                    plain.add(attr);
                }
            }
            for (Node attr : plain) {
                String local = attr.getLocalName() == null
                        ? attr.getNodeName()
                        : attr.getLocalName();
                if ("xmlns".equals(local)) {
                    continue;
                }
                if (allowed.contains(local)) {
                    // MRR-355 / IDREF79: declared name is not
                    // enough — a plain boolean/integer value
                    // outside its lexical space (isBlocking=
                    // "yes", startQuantity="abc") validated
                    // clean then deploy 422 XSD. Strip to
                    // the XSD default; whitespace-collapse
                    // valid values (" true ", " 2 ") stay.
                    String collapsed = attr.getNodeValue()
                            == null ? ""
                                    : attr.getNodeValue().trim();
                    boolean lexicalInvalid =
                            (PLAIN_BOOLEAN_ATTRS.contains(local)
                                    && !java.util.Set.of("true",
                                            "false", "1", "0")
                                            .contains(collapsed))
                            || (PLAIN_INTEGER_ATTRS
                                    .contains(local)
                                    && !isIntLexical(collapsed))
                            // MRR-356 / IDREF80: plain
                            // declared QName outside its
                            // lexical space strips like
                            // boolean/integer; governing
                            // QName refs the validator
                            // judged ghost still block
                            // there, this is deploy copy.
                            || ((PLAIN_QNAME_ATTRS
                                            .contains(local)
                                    || ("type".equals(local)
                                            && java.util.Set.of(
                                                    "correlationProperty",
                                                    "resourceParameter")
                                                    .contains(element
                                                            .getLocalName())))
                                    && !isQNameLexical(element,
                                            collapsed));
                    if (lexicalInvalid) {
                        element.removeAttribute(
                                attr.getNodeName());
                        changed = true;
                    }
                    continue;
                }
                String value = attr.getNodeValue();
                element.removeAttribute(attr.getNodeName());
                changed = true;
                boolean convert = ModelElementCatalog.PLAIN_GOVERNING_CONVERT
                        .contains(local)
                        && !ModelElementCatalog.PLAIN_ONLY_IDREF_ATTRIBUTES
                                .contains(local)
                        && (cmmn || !"type".equals(local))
                        && !element.hasAttributeNS(flowableNs,
                                local);
                if (convert) {
                    element.setAttributeNS(flowableNs,
                            "flowable:" + local, value);
                }
            }
        }
        return changed;
    }

    /**
     * xsd:integer/xsd:int lexical space after collapse
     * (MRR-355 / IDREF79): optional sign + digits, inside
     * the int range the converter parses.
     */
    /**
     * xsd:QName lexical space after collapse (MRR-356 /
     * IDREF80): an NCName, or prefix:NCName with the
     * prefix bound in scope (an unbound prefix is
     * XSD-invalid, same rule as the DI QName check).
     */
    static boolean isQNameLexical(Element element,
            String collapsed) {
        int colon = collapsed.indexOf(':');
        if (colon < 0) {
            return DiNormalization.isNcName(collapsed);
        }
        String prefix = collapsed.substring(0, colon);
        String local = collapsed.substring(colon + 1);
        return DiNormalization.isNcName(prefix) && DiNormalization.isNcName(local)
                && !"xmlns".equals(prefix)
                && element.lookupNamespaceURI(prefix) != null;
    }

    /**
     * xsd:dateTime lexical space after collapse
     * (MRR-356 / IDREF80): optional minus, year of at
     * least four digits, month/day/hour/minute/second in
     * range (second 60 is the leap second XSD allows),
     * optional fractional seconds and timezone.
     */
    static boolean isDateTimeLexical(
            String collapsed) {
        var matcher = java.util.regex.Pattern.compile(
                "-?(\\d{4,})-(\\d{2})-(\\d{2})T(\\d{2}):"
                        + "(\\d{2}):(\\d{2})(\\.\\d+)?"
                        + "(Z|[+-]\\d{2}:\\d{2})?")
                .matcher(collapsed);
        if (!matcher.matches()) {
            return false;
        }
        // MRR-360 / IDREF84: year 0000 is XSD-invalid and
        // an overflowing year threw NumberFormatException,
        // which compile() caught and returned the original
        // XML unnormalized. Both strip like any other
        // invalid dateTime.
        String yearText = matcher.group(1);
        if (yearText.length() > 9) {
            return false;
        }
        long year = Long.parseLong(yearText);
        if (year == 0) {
            return false;
        }
        int month = Integer.parseInt(matcher.group(2));
        int day = Integer.parseInt(matcher.group(3));
        int hour = Integer.parseInt(matcher.group(4));
        int minute = Integer.parseInt(matcher.group(5));
        int second = Integer.parseInt(matcher.group(6));
        // MRR-359 / IDREF83: calendar-real dateTime —
        // day within its month (leap years), 24:00:00
        // only with no non-zero fraction, timezone at
        // most 14:00. 2026-02-30 / +24:00 / 24:00:00.5
        // passed the range-only check and stayed
        // XSD-invalid.
        if (month < 1 || month > 12 || day < 1
                || hour > 24 || minute > 59 || second > 60) {
            return false;
        }
        boolean leap = year % 4 == 0
                && (year % 100 != 0 || year % 400 == 0);
        int daysInMonth = switch (month) {
            case 2 -> leap ? 29 : 28;
            case 4, 6, 9, 11 -> 30;
            default -> 31;
        };
        if (day > daysInMonth) {
            return false;
        }
        String fraction = matcher.group(7);
        if (hour == 24 && (minute != 0 || second != 0
                || (fraction != null && !fraction.substring(1)
                        .chars().allMatch(c -> c == '0')))) {
            return false;
        }
        String timezone = matcher.group(8);
        if (timezone != null && !"Z".equals(timezone)) {
            int tzHour = Integer.parseInt(
                    timezone.substring(1, 3));
            int tzMinute = Integer.parseInt(
                    timezone.substring(4, 6));
            if (tzHour > 14 || tzMinute > 59
                    || (tzHour == 14 && tzMinute != 0)) {
                return false;
            }
        }
        return true;
    }

    static boolean isIntLexical(String collapsed) {
        if (!collapsed.matches("[+-]?[0-9]+")) {
            return false;
        }
        try {
            long value = Long.parseLong(collapsed);
            return value >= Integer.MIN_VALUE
                    && value <= Integer.MAX_VALUE;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
