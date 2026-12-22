package com.example.spike.modeling.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.example.spike.modeling.domain.ErrorCodes;
import com.example.spike.modeling.domain.ModelingException;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

/**
 * Compiles đợt-2 model-type task props to delegates at deploy (stored
 * XML keeps the editor form): a task whose sr:reference carries
 * {@code notificationKey} becomes {@code ${notificationTask}}, one
 * with {@code decisionServiceKey} becomes
 * {@code ${decisionServiceTask}} and an audit task
 * ({@code auditTask="true"}) becomes {@code ${auditTask}} — a missing
 * {@code auditType} or a second task kind on the same node is a 422.
 * A decision task referencing a
 * decision service excludes a decision table [observed]: both
 * decisionKey and decisionServiceKey on one node is a 422. The
 * rename targets the element the delegate really runs on in each
 * engine (MRR-283 / IDREF26): CMMN decisionTask becomes the
 * generic cmmn:task, while a BPMN generic task / decisionTask /
 * businessRuleTask / sendTask becomes a serviceTask — a delegate
 * expression on a BPMN generic task is silently ignored by the
 * engine. PlanItem definitionRef and sequence flows keep pointing
 * at the same id.
 */
@Component
public class ModelTypeTaskCompiler {

    private static final String FLOWABLE_BPMN_NS =
            "http://flowable.org/bpmn";
    private static final String FLOWABLE_CMMN_NS =
            "http://flowable.org/cmmn";
    /** Exact OMG model namespaces (MRR-319 / IDREF51). */
    static final String BPMN_MODEL_NS =
            "http://www.omg.org/spec/BPMN/20100524/MODEL";
    static final String CMMN_MODEL_NS =
            "http://www.omg.org/spec/CMMN/20151109/MODEL";
    /**
     * Attributes that govern what the engine runs; a foreign-
     * namespace form on a real model element is vendor metadata
     * the compiler strips (MRR-315 / IDREF47 reopen), because
     * the engine reads the first local-name match in DOM order
     * and a vendor ghost before the real value hijacked start.
     */
    private static final List<String> GOVERNING_ATTRIBUTES =
            List.of("processRef", "caseRef",
                    "fallbackToDefaultTenant", "decisionRef",
                    "decisionTableReferenceKey", "implementation",
                    "type", "delegateExpression", "class",
                    "expression", "calledElement", "formKey",
                    "assignee", "candidateUsers", "candidateGroups",
                    "dueDate", "priority", "resultVariable",
                    "skipExpression", "initiator", "scriptFormat",
                    "async", "exclusive", "isForCompensation",
                    "sourceRef", "targetRef", "attachedToRef",
                    "definitionRef", "sentryRef", "id",
                    "messageRef", "signalRef",
                    "errorRef", "escalationRef", "dataObjectRef",
                    "dataStoreRef", "itemSubjectRef");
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
    private static final java.util.Set<String> DI_NAMESPACES =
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
    private static boolean isDiNamespace(String ns) {
        return ns != null && DI_NAMESPACES.contains(ns);
    }

    /**
     * IDREF attributes that are unqualified (plain-only) in
     * CMMN/BPMN (MRR-337 / IDREF64): the engines read only the
     * plain form, so a flowable/model-namespace form is vendor
     * metadata — scanner reads plain only, compiler strips the
     * non-plain form from the deploy copy, one set for both.
     * Governing set is per attribute: {@code flowable:type} and
     * CMMN {@code flowable:decisionRef} stay governing guards.
     */
    static final java.util.Set<String> PLAIN_ONLY_IDREF_ATTRIBUTES =
            java.util.Set.of("id", "definitionRef", "sentryRef",
                    "sourceRef");
    private static final String BPMN_DI_NS =
            "http://www.omg.org/spec/BPMN/20100524/DI";
    private static final String DD_DC_NS =
            "http://www.omg.org/spec/DD/20100524/DC";
    private static final String DD_DI_NS =
            "http://www.omg.org/spec/DD/20100524/DI";
    private static final String CMMNDI_NS =
            "http://www.omg.org/spec/CMMN/20151109/CMMNDI";
    private static final String CMMN_DC_NS =
            "http://www.omg.org/spec/CMMN/20151109/DC";
    /** Generic CMMN DI: only di:waypoint/extension live here. */
    private static final String CMMN_DI_NS =
            "http://www.omg.org/spec/CMMN/20151109/DI";
    private static final String XSI_NS =
            "http://www.w3.org/2001/XMLSchema-instance";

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
    private static final String BPMN_DECLARED_ATTRS_SPEC =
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
    private static final String CMMN_DECLARED_ATTRS_SPEC =
            ""
                    + "applicabilityRule=contextRef id name;artifact=id;association=associationDirection id sourc"
                    + "eRef targetRef;bindingRefinement=id language;case=id name;caseFile=id;caseFileItem=definit"
                    + "ionRef id multiplicity name sourceRef targetRefs;caseFileItemDefinition=definitionType id "
                    + "importRef name structureRef;caseFileItemOnPart=id name sourceRef;caseFileItemStartTrigger="
                    + "id sourceRef;caseFileModel=id;caseParameter=bindingRef id name;casePlanModel=autoComplete "
                    + "id name;caseRefExpression=id language;caseRoles=id;caseTask=caseRef id isBlocking name;chi"
                    + "ldren=id;condition=id language;decision=externalRef id implementationType name;decisionPar"
                    + "ameter=id name;decisionRefExpression=id language;decisionTask=decisionRef id isBlocking na"
                    + "me;defaultControl=id;definitions=id name targetNamespace expressionLanguage exporter expor"
                    + "terVersion author creationDate;discretionaryItem=applicabilityRuleRefs authorizedRoleRefs "
                    + "definitionRef id name;documentation=id textFormat;entryCriterion=id name sentryRef;eventLi"
                    + "stener=id name;exitCriterion=id name sentryRef;expression=id language;extensionElements=;h"
                    + "umanTask=id isBlocking name performerRef;ifPart=contextRef id;import=namespace location im"
                    + "portType;input=bindingRef id name;itemControl=id;manualActivationRule=contextRef id name;m"
                    + "ilestone=id name;onPart=id name;output=bindingRef id name;parameter=id name;parameterMappi"
                    + "ng=id sourceRef targetRef;planFragment=id name;planItem=definitionRef id name;planItemCont"
                    + "rol=id;planItemDefinition=id name;planItemOnPart=exitCriterionRef id name sourceRef;planIt"
                    + "emStartTrigger=id sourceRef;planningTable=applicabilityRuleRefs authorizedRoleRefs id;proc"
                    + "ess=externalRef id implementationType name;processParameter=id name;processRefExpression=i"
                    + "d language;processTask=id isBlocking name processRef;property=id name type;relationship=di"
                    + "rection id type;repetitionRule=contextRef id name;requiredRule=contextRef id name;role=id "
                    + "name;sentry=id name;source=;stage=autoComplete id name;standardEvent=;tableItem=applicabil"
                    + "ityRuleRefs authorizedRoleRefs id;target=;task=id isBlocking name;text=;textAnnotation=id "
                    + "textFormat;timerEventListener=id name;timerExpression=id language;timerStart=id;transforma"
                    + "tion=id language;userEventListener=authorizedRoleRefs id name";

    private static Map<String, java.util.Set<String>>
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

    private static final Map<String, java.util.Set<String>>
            BPMN_DECLARED_ATTRS =
                    declaredAttrs(BPMN_DECLARED_ATTRS_SPEC);
    private static final Map<String, java.util.Set<String>>
            CMMN_DECLARED_ATTRS =
                    declaredAttrs(CMMN_DECLARED_ATTRS_SPEC);

    /**
     * Elements whose type extends tBaseElement (BPMN) /
     * tCmmnElement (CMMN) in the same XSD derivation: the
     * documentation* -> extensionElements? prefix sequence
     * applies to every one of them (MRR-353 / IDREF77),
     * not only case/caseRoles/role.
     */
    private static final String BPMN_BASE_ELEMENTS_SPEC =
            ""
                    + "activity adHocSubProcess artifact assignment association auditing baseElement boundaryEven"
                    + "t businessRuleTask callActivity callChoreography callConversation callableElement cancelEv"
                    + "entDefinition catchEvent category categoryValue childLaneSet choreography choreographyActi"
                    + "vity choreographyTask collaboration compensateEventDefinition complexBehaviorDefinition co"
                    + "mplexGateway conditionalEventDefinition conversation conversationAssociation conversationL"
                    + "ink conversationNode correlationKey correlationProperty correlationPropertyBinding correla"
                    + "tionPropertyRetrievalExpression correlationSubscription dataAssociation dataInput dataInpu"
                    + "tAssociation dataObject dataObjectReference dataOutput dataOutputAssociation dataState dat"
                    + "aStore dataStoreReference endEvent endPoint error errorEventDefinition escalation escalati"
                    + "onEventDefinition event eventBasedGateway eventDefinition exclusiveGateway flowElement flo"
                    + "wNode gateway globalBusinessRuleTask globalChoreographyTask globalConversation globalManua"
                    + "lTask globalScriptTask globalTask globalUserTask group humanPerformer implicitThrowEvent i"
                    + "nclusiveGateway inputDataItem inputSet interface intermediateCatchEvent intermediateThrowE"
                    + "vent ioBinding ioSpecification itemDefinition lane laneSet linkEventDefinition loopCharact"
                    + "eristics manualTask message messageEventDefinition messageFlow messageFlowAssociation moni"
                    + "toring multiInstanceLoopCharacteristics operation outputDataItem outputSet parallelGateway"
                    + " participant participantAssociation participantMultiplicity partitionElement partnerEntity"
                    + " partnerRole performer potentialOwner process property receiveTask relationship rendering "
                    + "resource resourceAssignmentExpression resourceParameter resourceParameterBinding resourceR"
                    + "ole rootElement scriptTask sendTask sequenceFlow serviceTask signal signalEventDefinition "
                    + "standardLoopCharacteristics startEvent subChoreography subConversation subProcess task ter"
                    + "minateEventDefinition textAnnotation throwEvent timerEventDefinition transaction userTask";
    private static final String CMMN_BASE_ELEMENTS_SPEC =
            ""
                    + "applicabilityRule artifact association case caseFile caseFileItem caseFileItemDefinition c"
                    + "aseFileItemOnPart caseFileItemStartTrigger caseFileModel caseParameter casePlanModel caseR"
                    + "oles caseTask children decision decisionParameter decisionTask defaultControl discretionar"
                    + "yItem entryCriterion eventListener exitCriterion humanTask ifPart input itemControl manual"
                    + "ActivationRule milestone onPart output parameter parameterMapping planFragment planItem pl"
                    + "anItemControl planItemDefinition planItemOnPart planItemStartTrigger planningTable process"
                    + " processParameter processTask property relationship repetitionRule requiredRule role sentr"
                    + "y stage tableItem task textAnnotation timerEventListener timerStart userEventListener";

    private static final java.util.Set<String>
            BPMN_BASE_ELEMENTS = java.util.Set.of(
                    BPMN_BASE_ELEMENTS_SPEC.split(" "));
    private static final java.util.Set<String>
            CMMN_BASE_ELEMENTS = java.util.Set.of(
                    CMMN_BASE_ELEMENTS_SPEC.split(" "));

    /**
     * Mixed-content expression elements whose type extends
     * tBaseElementWithMixedContent (BPMN) /
     * tCmmnElementWithMixedContent (CMMN) in the same XSD
     * derivation (MRR-355 / IDREF79): the documentation* ->
     * extensionElements? sequence applies to them too, but
     * the converter reads the expression text, so doc/ext
     * metadata strips from the deploy copy (timer-branch
     * precedent) instead of reordering into the text.
     */
    private static final java.util.Set<String>
            BPMN_MIXED_ELEMENTS = java.util.Set.of(
                    "activationCondition", "completionCondition",
                    "condition", "conditionExpression", "dataPath",
                    "expression", "formalExpression", "from",
                    "loopCardinality", "loopCondition",
                    "messagePath", "timeCycle", "timeDate",
                    "timeDuration", "to", "transformation",
                    "baseElementWithMixedContent");
    private static final java.util.Set<String>
            CMMN_MIXED_ELEMENTS = java.util.Set.of(
                    "bindingRefinement", "caseRefExpression",
                    "condition", "decisionRefExpression",
                    "expression", "processRefExpression",
                    "timerExpression", "transformation");

    /**
     * Plain declared attributes with an xsd:boolean /
     * xsd:integer / xsd:int lexical type in either model
     * (MRR-355 / IDREF79), element-scoped by the declared
     * map: a value outside the lexical space (after
     * whitespace collapse) strips to the XSD default.
     */
    private static final java.util.Set<String>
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
    private static final java.util.Set<String>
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
    private static final java.util.Set<String>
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
     * Plain governing attributes converted to the flowable
     * form instead of stripped (MRR-354): the editor shape
     * {@code assignee="olivia"} on a userTask is not
     * declared plain, but dropping it would silently lose
     * the assignment the validator judged; the flowable
     * form is anyAttribute ##other and the form the
     * converter reads. Plain-only IDREFs and BPMN plain
     * {@code type} never convert.
     */
    private static final java.util.Set<String>
            PLAIN_GOVERNING_CONVERT = java.util.Set.of(
                    "processRef", "caseRef",
                    "fallbackToDefaultTenant", "decisionRef",
                    "decisionTableReferenceKey",
                    "implementation", "delegateExpression",
                    "class", "expression", "calledElement",
                    "formKey", "assignee", "candidateUsers",
                    "candidateGroups",
                    "candidateStarterUsers",
                    "candidateStarterGroups", "dueDate",
                    "priority", "resultVariable", "initiator",
                    "scriptFormat", "async", "exclusive",
                    "messageRef", "signalRef", "errorRef",
                    "escalationRef", "dataObjectRef",
                    "dataStoreRef", "itemSubjectRef",
                    "attachedToRef", "targetRef", "type");

    /**
     * INT-REV-RUNTIME-3: one source of truth for the CMMN
     * schema gate — a plain attribute is compilable only when
     * the XSD declares it on that element, or it is a plain
     * governing form the compiler converts <em>on an element
     * that governs it</em> (formKey on humanTask, not on
     * planItem; type on task, not on planItem), or a legacy
     * key alias the validator reads on its own task
     * (decisionKey/processKey/caseKey). The old gate kept a
     * name-only whitelist and judged only the first XSD
     * error, so plain formKey was blocked although the
     * compiler converts it, while processRef before bogusAttr
     * let the bogus attribute through silently — the verdict
     * depended on attribute order.
     */
    private static final java.util.Set<String> CMMN_TASK_LIKE =
            java.util.Set.of("task", "humanTask", "processTask",
                    "caseTask", "decisionTask", "stage",
                    "milestone", "eventListener",
                    "userEventListener", "timerEventListener",
                    "planFragment");
    private static final Map<String, java.util.Set<String>>
            CMMN_PLAIN_GOVERNING_OWNERS = Map.ofEntries(
            Map.entry("formKey",
                    java.util.Set.of("humanTask", "task")),
            Map.entry("assignee",
                    java.util.Set.of("humanTask", "task")),
            Map.entry("candidateUsers",
                    java.util.Set.of("humanTask", "task")),
            Map.entry("candidateGroups",
                    java.util.Set.of("humanTask", "task")),
            Map.entry("dueDate",
                    java.util.Set.of("humanTask", "task")),
            Map.entry("priority",
                    java.util.Set.of("humanTask", "task")),
            Map.entry("candidateStarterUsers", java.util.Set.of(
                    "case", "casePlanModel", "stage", "humanTask",
                    "task")),
            Map.entry("candidateStarterGroups", java.util.Set.of(
                    "case", "casePlanModel", "stage", "humanTask",
                    "task")),
            Map.entry("initiator", java.util.Set.of("case",
                    "casePlanModel", "stage", "humanTask", "task")),
            Map.entry("processRef",
                    java.util.Set.of("processTask")),
            Map.entry("caseRef", java.util.Set.of("caseTask")),
            Map.entry("decisionRef",
                    java.util.Set.of("decisionTask")),
            Map.entry("decisionTableReferenceKey",
                    java.util.Set.of("decisionTask")),
            Map.entry("fallbackToDefaultTenant", java.util.Set.of(
                    "processTask", "caseTask", "decisionTask")),
            Map.entry("calledElement", java.util.Set.of(
                    "processTask", "caseTask")),
            Map.entry("implementation", CMMN_TASK_LIKE),
            Map.entry("delegateExpression", CMMN_TASK_LIKE),
            Map.entry("class", CMMN_TASK_LIKE),
            Map.entry("expression", CMMN_TASK_LIKE),
            Map.entry("type", CMMN_TASK_LIKE),
            Map.entry("scriptFormat", CMMN_TASK_LIKE),
            Map.entry("resultVariable", CMMN_TASK_LIKE),
            Map.entry("async", CMMN_TASK_LIKE),
            Map.entry("exclusive", CMMN_TASK_LIKE),
            Map.entry("messageRef", CMMN_TASK_LIKE),
            Map.entry("signalRef", CMMN_TASK_LIKE),
            Map.entry("errorRef", CMMN_TASK_LIKE),
            Map.entry("escalationRef", CMMN_TASK_LIKE),
            Map.entry("dataObjectRef", java.util.Set.of(
                    "caseFileItem", "caseFileItemDefinition",
                    "property", "task", "humanTask")),
            Map.entry("dataStoreRef", java.util.Set.of(
                    "caseFileItem", "caseFileItemDefinition",
                    "property", "task", "humanTask")),
            Map.entry("itemSubjectRef", java.util.Set.of(
                    "caseFileItem", "caseFileItemDefinition",
                    "property", "task", "humanTask")),
            Map.entry("attachedToRef", java.util.Set.of(
                    "association", "entryCriterion",
                    "exitCriterion")),
            Map.entry("targetRef", java.util.Set.of(
                    "association", "caseFileItem",
                    "parameterMapping")),
            // Legacy key aliases the validator/external-ref
            // extractor read on their own task only.
            Map.entry("decisionKey",
                    java.util.Set.of("decisionTask")),
            Map.entry("decisionTableKey",
                    java.util.Set.of("decisionTask")),
            Map.entry("tableKey",
                    java.util.Set.of("decisionTask")),
            Map.entry("processKey",
                    java.util.Set.of("processTask")),
            Map.entry("processDefinitionKey",
                    java.util.Set.of("processTask")),
            Map.entry("caseKey", java.util.Set.of("caseTask")),
            Map.entry("caseDefinitionKey",
                    java.util.Set.of("caseTask")));

    /**
     * True when a plain attribute on a CMMN model element is
     * declared there or a governing form for that element
     * (INT-REV-RUNTIME-3). Elements outside the declared map
     * are not judged here — the XSD check names them.
     */
    static boolean cmmnPlainAttributeGoverning(String element,
                                               String attribute) {
        java.util.Set<String> declared =
                CMMN_DECLARED_ATTRS.get(element);
        if (declared == null) {
            return true;
        }
        if (declared.contains(attribute)) {
            return true;
        }
        java.util.Set<String> owners =
                CMMN_PLAIN_GOVERNING_OWNERS.get(attribute);
        return owners != null && owners.contains(element)
                && (PLAIN_GOVERNING_CONVERT.contains(attribute)
                        || isLegacyKeyAlias(attribute));
    }

    private static boolean isLegacyKeyAlias(String attribute) {
        return switch (attribute) {
            case "decisionKey", "decisionTableKey", "tableKey",
                    "processKey", "processDefinitionKey",
                    "caseKey", "caseDefinitionKey" -> true;
            default -> false;
        };
    }

    private static final List<String> TASK_ELEMENTS = List.of(
            "serviceTask", "task", "decisionTask", "businessRuleTask",
            "sendTask");

    /** Elements the compiler rewrites to a delegate task. */
    static final List<String> SUPPORTED_ELEMENTS = TASK_ELEMENTS;

    /** Compile for the default tenant (legacy callers/tests). */
    public String compile(String xml) {
        return compile(xml, null);
    }

    /**
     * Compile for one tenant: the processTask fallback injection
     * is tenant-aware (MRR-285 / IDREF28), everything else is
     * tenant-independent.
     */
    public String compile(String xml, String tenantId) {
        if (xml == null) {
            return xml;
        }
        // MRR-325 / IDREF53: no keyword gate — a pure dual
        // vendor:type/vendor:implementation XML contains none of
        // the old gate keywords, so the strip (and every other
        // backstop below) never ran and the engine read the
        // vendor governing value first-wins. Compile always
        // parses; unchanged XML returns byte-identical.
        try {
            Document document = XmlDom.parse(xml);
            rejectForeignModelElements(document);
            boolean changed =
                    stripForeignExtensionSubtrees(document);
            java.util.Set<String> extensionIds =
                    extensionSeenIds(document,
                            documentKind(document));
            changed |= normalizeDi(document, extensionIds);
            changed |= normalizeModelExtensions(document,
                    extensionIds);
            changed |= normalizeCaseContent(document);
            changed |= normalizeCaseRolesContent(document);
            changed |= normalizeDocExtSequence(document);
            changed |= normalizeDefinitionsDocExt(document);
            changed |= normalizeDefinitionsSequence(document);
            changed |= normalizeDefinitionsLexical(document);
            changed |= normalizeStandardEvent(document);
            changed |= normalizeRelationshipQNameText(document);
            changed |= stripWrongParentElements(document);
            changed |= normalizeDocumentationContent(document);
            changed |= normalizeMetadataIds(document);
            changed |= stripTimerBranchMetadata(document);
            changed |= stripForeignGoverningAttributes(document);
            changed |= ensureProcessTaskFallback(document,
                    tenantId);
            rejectUnsupportedSrElements(document);
            changed |= rewriteGoverningDecisionTasks(document);
            for (String localName : TASK_ELEMENTS) {
                for (Element element
                        : XmlDom.elements(document, localName)) {
                    if (!isModelElement(element)
                            || hasExtensionAncestor(element)) {
                        continue;
                    }
                    Map<String, String> reference =
                            srReference(element);
                    String notificationKey = blankToNull(
                            reference.get("notificationKey"));
                    String decisionServiceKey = blankToNull(
                            reference.get("decisionServiceKey"));
                    boolean auditTask = "true".equals(
                            reference.get("auditTask"));
                    if (notificationKey == null
                            && decisionServiceKey == null && !auditTask) {
                        continue;
                    }
                    if (auditTask) {
                        String auditType = reference.get("auditType");
                        if (auditType == null || auditType.isBlank()) {
                            throw new ModelingException(
                                    ErrorCodes.DEPLOY_FAILED, 422,
                                    "Audit task '"
                                            + element.getAttribute("id")
                                            + "' has no audit type; "
                                            + "set the audit type before "
                                            + "deploying");
                        }
                        if (notificationKey != null
                                || decisionServiceKey != null) {
                            throw new ModelingException(
                                    ErrorCodes.DEPLOY_FAILED, 422,
                                    "Task '" + element.getAttribute("id")
                                            + "' is both an audit task "
                                            + "and a notification/decision "
                                            + "task; choose one");
                        }
                    }
                    if (notificationKey != null
                            && decisionServiceKey != null) {
                        throw new ModelingException(
                                ErrorCodes.DEPLOY_FAILED, 422,
                                "Task '" + element.getAttribute("id")
                                        + "' is both a notification "
                                        + "task and a decision task; "
                                        + "choose one");
                    }
                    if (decisionServiceKey != null
                            && blankToNull(reference.get(
                                    "decisionKey")) != null) {
                        throw new ModelingException(
                                ErrorCodes.DEPLOY_FAILED, 422,
                                "Task '" + element.getAttribute("id")
                                        + "' references both a decision "
                                        + "table and a decision service; "
                                        + "choose one");
                    }
                    Element target = renameIfNeeded(document, element,
                            localName);
                    boolean cmmn = CMMN_MODEL_NS.equals(
                            target.getNamespaceURI());
                    String namespace = cmmn ? FLOWABLE_CMMN_NS
                            : FLOWABLE_BPMN_NS;
                    if (cmmn) {
                        target.setAttributeNS(namespace, "flowable:type",
                                "java");
                    } else {
                        // BPMN service tasks take the delegate
                        // expression alone; flowable:type="java" is
                        // invalid there (dmn/http types are dropped).
                        target.removeAttributeNS(namespace, "type");
                    }
                    target.setAttributeNS(namespace,
                            "flowable:delegateExpression",
                            auditTask ? "${auditTask}"
                                    : notificationKey != null
                                            ? "${notificationTask}"
                                            : "${decisionServiceTask}");
                    // DMN-task field extensions would confuse the
                    // delegate task; sr:reference stays the config.
                    removeFieldExtensions(target,
                            "decisionTableReferenceKey");
                    changed = true;
                }
            }
            // MRR-354 / IDREF78 after the governing rewrite
            // and conflict checks (dual plain/flowable
            // decision forms still block there), before the
            // field-owner guard so a converted plain
            // type="java" keeps its field.
            changed |= normalizePlainModelAttrs(document);
            changed |= stripCmmnWrongOwnerFields(document);
            return changed ? XmlDom.serialize(document) : xml;
        } catch (ModelingException e) {
            throw e;
        } catch (Exception e) {
            // Deploy will surface the real parse error from the engine.
            return xml;
        }
    }

    /**
     * True for an element in a model namespace the engines run
     * (exact OMG BPMN/CMMN MODEL, or no namespace from
     * editor/import XML) with no foreign-namespace ancestor.
     * A vendor-extension element that merely shares a local
     * name ({@code vendor:serviceTask}), a lookalike namespace
     * containing the MODEL string, and a no-namespace task
     * nested in {@code vendor:extensionElements} are all
     * metadata (MRR-314/319/320, IDREF47/51): the validator
     * already judged vendor elements so
     * ({@code BpmnValidator.isBpmnElement}); extractor, ensurer
     * and compiler share the same rule instead of ensuring or
     * rewriting metadata. Namespace is element identity —
     * {@code contains()} matching is forbidden here.
     */
    static boolean isModelElement(Element element) {
        String ns = element.getNamespaceURI();
        if (ns != null && !ns.isBlank()
                && !BPMN_MODEL_NS.equals(ns)
                && !CMMN_MODEL_NS.equals(ns)) {
            return false;
        }
        return !hasForeignAncestor(element);
    }

    /**
     * True for an element in the namespace of the document's
     * own model (exact OMG ns for {@code documentKind}, or no
     * namespace) outside any foreign-namespace subtree
     * (MRR-327 / IDREF55). Namespace must match the document,
     * not merely be a model namespace: a {@code cmmn:decisionTask}
     * in a BPMN document validated clean (metadata to the BPMN
     * validator) then blocked at deploy, and a
     * {@code bpmn:decisionTask} in CMMN validated as governing
     * while the CMMN engine never runs it.
     */
    static boolean isModelElementFor(Element element,
                                     String documentKind) {
        String ns = element.getNamespaceURI();
        String expected = "CMMN".equals(documentKind)
                ? CMMN_MODEL_NS : BPMN_MODEL_NS;
        return (ns == null || ns.isBlank() || expected.equals(ns))
                && !hasForeignAncestor(element);
    }

    /**
     * Element in the other model's namespace, outside
     * extensionElements and any vendor subtree (MRR-327 /
     * IDREF55): not metadata the engine ignores in place, but
     * a shape this document's engine cannot run — validators
     * block it clearly, the compiler backstops, the ensurer
     * never ensures it. Inside extensionElements or a vendor
     * subtree the same element is metadata (MRR-320/324 guard).
     */
    static boolean foreignModelElement(Element element,
                                       String documentKind) {
        if (documentKind == null) {
            return false;
        }
        String other = "CMMN".equals(documentKind)
                ? BPMN_MODEL_NS : CMMN_MODEL_NS;
        return other.equals(element.getNamespaceURI())
                && !hasForeignAncestor(element)
                && !hasExtensionAncestor(element);
    }

    /**
     * Ancestor extensionElements (any namespace): content
     * there is extension metadata, never a governing step —
     * a decisionTask nested in extensionElements does not run
     * whatever namespace it carries (MRR-320/324/327).
     */
    static boolean hasExtensionAncestor(Element element) {
        Node parent = element.getParentNode();
        while (parent instanceof Element ancestor) {
            if ("extensionElements".equals(
                    ancestor.getLocalName())) {
                return true;
            }
            parent = ancestor.getParentNode();
        }
        return false;
    }

    /** Foreign-namespace ancestor = vendor metadata subtree. */
    static boolean hasForeignAncestor(Element element) {
        Node parent = element.getParentNode();
        while (parent instanceof Element ancestor) {
            String ns = ancestor.getNamespaceURI();
            if (ns != null && !ns.isBlank()
                    && !BPMN_MODEL_NS.equals(ns)
                    && !CMMN_MODEL_NS.equals(ns)
                    && !FLOWABLE_BPMN_NS.equals(ns)
                    && !FLOWABLE_CMMN_NS.equals(ns)) {
                return true;
            }
            parent = ancestor.getParentNode();
        }
        return false;
    }

    /**
     * Attribute form the engines read: plain or flowable
     * (MRR-340 / IDREF66). Every BPMN/CMMN XSD is
     * attributeFormDefault="unqualified" with anyAttribute
     * ##other, so no declared attribute is qualified MODEL —
     * a MODEL-namespace form (bpmn:targetRef, cmmn:name) is
     * metadata the validator/extractor must not govern by
     * and the compiler strips from the deploy copy.
     */
    private static boolean isModelAttribute(Node attr) {
        String ns = attr.getNamespaceURI();
        return ns == null || ns.isBlank()
                || FLOWABLE_BPMN_NS.equals(ns)
                || FLOWABLE_CMMN_NS.equals(ns);
    }

    /**
     * Strip foreign-namespace subtrees outside model
     * extensionElements from the deploy copy (MRR-324 /
     * IDREF51 live): vendor metadata is judged allow, but a
     * {@code vendor:extensionElements} (or vendor task) as a
     * direct child of a real step is XSD-invalid placement
     * the engine rejects — validate clean, deploy 422.
     * Inside model extensionElements foreign content is
     * legal extension data and stays (sr:reference,
     * lookalike metadata guards); diagram-interchange
     * namespaces stay so the deployed copy keeps its DI.
     * Stored XML keeps the vendor metadata.
     */
    private boolean stripForeignExtensionSubtrees(
            Document document) {
        String documentKind = documentKind(document);
        List<Element> drop = new ArrayList<>();
        for (Element element : XmlDom.allElements(document)) {
            String ns = element.getNamespaceURI();
            if (ns == null || ns.isBlank()
                    || BPMN_MODEL_NS.equals(ns)
                    || CMMN_MODEL_NS.equals(ns)) {
                continue;
            }
            if (insideModelExtension(element)) {
                continue;
            }
            // MRR-338 / IDREF65: exact DI/DC namespace is not
            // enough — placement must be the diagram position
            // for this document kind, and a flowable element
            // belongs inside extensionElements. Live probe on
            // the previous jar: BPMNDiagram in process,
            // dc:Bounds under process, CMMNDiagram in a BPMN
            // document / in casePlanModel and flowable:field
            // under process all validated clean then failed
            // engine XSD at deploy (cvc-complex-type). DI is
            // diagram metadata, so wrong placement is stripped
            // from the deploy copy like foreign metadata
            // (IDREF51/63); correct placement stays.
            if (DI_NAMESPACES.contains(ns)
                    && validDiPlacement(element, documentKind)) {
                continue;
            }
            // MRR-342 / IDREF68: content of a valid
            // di:extension is XSD any ##other (lax) vendor
            // metadata and stays; normalizeDi strips only
            // own-DI-namespace / no-namespace children of
            // the extension shell itself.
            if (insideDiExtension(element, documentKind)) {
                continue;
            }
            drop.add(element);
        }
        boolean changed = false;
        for (Element element : drop) {
            Node parent = element.getParentNode();
            if (parent != null) {
                parent.removeChild(element);
                changed = true;
            }
        }
        return changed;
    }

    /** Inside extensionElements of the model itself. */
    private static boolean insideModelExtension(Element element) {
        Node parent = element.getParentNode();
        while (parent instanceof Element ancestor) {
            if ("extensionElements".equals(
                    ancestor.getLocalName())) {
                String ns = ancestor.getNamespaceURI();
                return ns == null || ns.isBlank()
                        || BPMN_MODEL_NS.equals(ns)
                        || CMMN_MODEL_NS.equals(ns);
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
    private static boolean validDiPlacement(Element element,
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
                        && BPMN_MODEL_NS.equals(parentNs);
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
                        && CMMN_MODEL_NS.equals(parentNs);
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
    private record DiChild(int rank, int max, int min) {
    }

    /**
     * Allowed DI children per container, from the XSD
     * sequences (MRR-341 / IDREF67): key "ns|local" of the
     * child. BPMN LabeledShape/Edge put Bounds/waypoint
     * before BPMNLabel; CMMN shape/edge put Bounds/waypoint
     * before the required CMMNLabel; diagram before style.
     */
    private static Map<String, DiChild> diChildren(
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
    private record DiAttr(String type, boolean required,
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
    private record DiSpec(Map<String, DiAttr> attrs,
                          String wildcardExcludedNs,
                          boolean leaf) {
    }

    private static DiSpec diSpec(String wildcardExcludedNs,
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

    private static final Map<String, DiSpec> DI_SPECS =
            diSpecs();

    private static Map<String, DiSpec> diSpecs() {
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
    private static boolean insideDiExtension(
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

    private static boolean isNcName(String value) {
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
    private static boolean validDiAttrValue(Element element,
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

    private static void removeAttr(Element element, Node attr) {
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
    private boolean normalizeDi(Document document,
            java.util.Set<String> extensionIds) {
        String documentKind = documentKind(document);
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
    private static java.util.Set<String> documentIds(
            Document document) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (Element element : XmlDom.allElements(document)) {
            boolean di = isDiNamespace(
                    element.getNamespaceURI());
            if (!di && !isModelElement(element)) {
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
    private boolean stripDuplicateDiIds(Document document,
                                        List<Element> di) {
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Element element : XmlDom.allElements(document)) {
            if (!isDiNamespace(
                    element.getNamespaceURI())
                    && isModelElement(element)) {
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
    private boolean stripDanglingSharedStyles(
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

    private boolean normalizeDiElement(Element element,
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
    private boolean normalizeDiContent(Element element,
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
                changed |= normalizeExtensionDescendant(
                        child, "CMMN", extensionIds);
            }
        }
        return changed;
    }

    /** CMMN MODEL element names with an XSD declaration. */
    private static final java.util.Set<String>
            CMMN_DECLARED_ELEMENTS = java.util.Set.of(
                    "applicabilityRule", "artifact",
                    "association", "bindingRefinement",
                    "case", "caseFile", "caseFileItem",
                    "caseFileItemDefinition",
                    "caseFileItemOnPart",
                    "caseFileItemStartTrigger",
                    "caseFileModel", "caseParameter",
                    "casePlanModel", "caseRefExpression",
                    "caseRoles", "caseTask", "children",
                    "condition", "decision",
                    "decisionParameter",
                    "decisionRefExpression", "decisionTask",
                    "defaultControl", "definitions",
                    "discretionaryItem", "documentation",
                    "entryCriterion", "eventListener",
                    "exitCriterion", "expression",
                    "extensionElements", "humanTask",
                    "ifPart", "import", "input",
                    "itemControl", "manualActivationRule",
                    "milestone", "onPart", "output",
                    "parameter", "parameterMapping",
                    "planFragment", "planItem",
                    "planItemControl", "planItemDefinition",
                    "planItemOnPart", "planItemStartTrigger",
                    "planningTable", "process",
                    "processParameter",
                    "processRefExpression", "processTask",
                    "property", "relationship",
                    "repetitionRule", "requiredRule", "role",
                    "sentry", "source", "stage",
                    "standardEvent", "tableItem", "target",
                    "task", "text", "textAnnotation",
                    "timerEventListener", "timerExpression",
                    "timerStart", "transformation",
                    "userEventListener");

    /**
     * Declared DI elements whose type is abstract
     * (MRR-347 / IDREF71): cdi:Style and
     * cmmndi:CMMNDiagramElement in a CMMN extension, the
     * DD di:DiagramElement family in a BPMN extension —
     * lax still validates a declared element, and an
     * abstract type can never instantiate, wherever it
     * sits (direct or vendor-wrapped).
     */
    private static final java.util.Set<String>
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

    /** BPMN MODEL element names with an XSD declaration. */
    private static final java.util.Set<String>
            BPMN_DECLARED_ELEMENTS = java.util.Set.of(
                    "activationCondition", "activity",
                    "adHocSubProcess", "artifact", "assignment",
                    "association", "auditing", "baseElement",
                    "baseElementWithMixedContent",
                    "boundaryEvent", "businessRuleTask",
                    "callActivity", "callChoreography",
                    "callConversation", "callableElement",
                    "cancelEventDefinition", "catchEvent",
                    "category", "categoryValue",
                    "categoryValueRef", "childLaneSet",
                    "choreography", "choreographyActivity",
                    "choreographyRef", "choreographyTask",
                    "collaboration", "compensateEventDefinition",
                    "completionCondition",
                    "complexBehaviorDefinition", "complexGateway",
                    "condition", "conditionalEventDefinition",
                    "conversation", "conversationAssociation",
                    "conversationLink", "conversationNode",
                    "correlationKey", "correlationProperty",
                    "correlationPropertyBinding",
                    "correlationPropertyRef",
                    "correlationPropertyRetrievalExpression",
                    "correlationSubscription", "dataAssociation",
                    "dataInput", "dataInputAssociation",
                    "dataInputRefs", "dataObject",
                    "dataObjectReference", "dataOutput",
                    "dataOutputAssociation", "dataOutputRefs",
                    "dataPath", "dataState", "dataStore",
                    "dataStoreReference", "documentation",
                    "endEvent", "endPoint", "endPointRef",
                    "error", "errorEventDefinition", "errorRef",
                    "escalation", "escalationEventDefinition",
                    "event", "eventBasedGateway",
                    "eventDefinition", "eventDefinitionRef",
                    "exclusiveGateway", "expression", "extension",
                    "extensionElements", "flowElement",
                    "flowNode", "flowNodeRef", "formalExpression",
                    "from", "gateway", "globalBusinessRuleTask",
                    "globalChoreographyTask",
                    "globalConversation", "globalManualTask",
                    "globalScriptTask", "globalTask",
                    "globalUserTask", "group", "humanPerformer",
                    "implicitThrowEvent", "inMessageRef",
                    "inclusiveGateway", "incoming",
                    "innerParticipantRef", "inputDataItem",
                    "inputSet", "inputSetRefs", "interface",
                    "interfaceRef", "intermediateCatchEvent",
                    "intermediateThrowEvent", "ioBinding",
                    "ioSpecification", "itemDefinition", "lane",
                    "laneSet", "linkEventDefinition",
                    "loopCardinality", "loopCharacteristics",
                    "loopCondition", "loopDataInputRef",
                    "loopDataOutputRef", "manualTask", "message",
                    "messageEventDefinition", "messageFlow",
                    "messageFlowAssociation", "messageFlowRef",
                    "messagePath", "monitoring",
                    "multiInstanceLoopCharacteristics",
                    "operation", "operationRef", "optionalInputRefs",
                    "optionalOutputRefs", "outMessageRef",
                    "outerParticipantRef", "outgoing",
                    "outputDataItem", "outputSet", "outputSetRefs",
                    "parallelGateway", "participant",
                    "participantAssociation",
                    "participantMultiplicity", "participantRef",
                    "partitionElement", "partnerEntity",
                    "partnerRole", "performer", "potentialOwner",
                    "process", "property", "receiveTask",
                    "relationship", "rendering", "resource",
                    "resourceAssignmentExpression",
                    "resourceParameter", "resourceParameterBinding",
                    "resourceRef", "resourceRole", "rootElement",
                    "script", "scriptTask", "sendTask",
                    "sequenceFlow", "serviceTask", "signal",
                    "signalEventDefinition", "source", "sourceRef",
                    "standardLoopCharacteristics", "startEvent",
                    "subChoreography", "subConversation",
                    "subProcess", "supportedInterfaceRef",
                    "supports", "target", "targetRef", "task",
                    "terminateEventDefinition", "text",
                    "textAnnotation", "throwEvent", "timeCycle",
                    "timeDate", "timeDuration",
                    "timerEventDefinition", "to", "transaction",
                    "transformation", "userTask",
                    "whileExecutingInputRefs",
                    "whileExecutingOutputRefs");

    /**
     * ID space outside any extension (MRR-347): a declared
     * DI descendant inside a lax extension whose id —
     * after xsd:ID whitespace collapse, {@code id=" csh1 "}
     * — duplicates one of these (or an earlier extension
     * id) fails deploy; the duplicate id attribute is
     * stripped, the metadata element stays.
     */
    private static java.util.Set<String> extensionSeenIds(
            Document document, String documentKind) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (Element element : XmlDom.allElements(document)) {
            if (insideModelExtension(element)
                    || insideDiExtension(element,
                            documentKind)) {
                continue;
            }
            if (!isDiNamespace(element.getNamespaceURI())
                    && !isModelElement(element)) {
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
     * Timer branch metadata (MRR-347 live): documentation
     * inside timeDate/timeDuration/timeCycle is XSD-valid
     * (tExpression) but the BPMN converter fails the whole
     * deploy on it; strip documentation/extensionElements
     * children from the deploy copy, the branch text the
     * engine runs stays. Stored XML keeps the note.
     */
    private boolean stripTimerBranchMetadata(
            Document document) {
        boolean changed = false;
        for (Element element : XmlDom.allElements(document)) {
            String local = element.getLocalName();
            if (!java.util.Set.of("timeDate", "timeDuration",
                    "timeCycle").contains(local)
                    || !isModelElement(element)
                    || hasExtensionAncestor(element)) {
                continue;
            }
            Node parent = element.getParentNode();
            if (!(parent instanceof Element parentElement)
                    || !"timerEventDefinition".equals(
                            parentElement.getLocalName())) {
                continue;
            }
            for (Element child : XmlDom.children(element,
                    null)) {
                String childNs = child.getNamespaceURI();
                if ((childNs == null || childNs.isBlank()
                        || BPMN_MODEL_NS.equals(childNs))
                        && java.util.Set.of("documentation",
                                "extensionElements").contains(
                                        child.getLocalName())) {
                    element.removeChild(child);
                    changed = true;
                }
            }
        }
        return changed;
    }

    /**
     * flowable:field wrong element-type CMMN (MRR-349 /
     * IDREF73): the converter rejects field on a
     * PlanItemDefinition that is not task-like (humanTask:
     * field added to unknown element), so strip it from
     * the deploy copy; guard field on cmmn
     * ServiceTask (task + flowable:type java/http/mail/
     * script/send-event, MRR-351) / decisionTask and every
     * BPMN field. Runs after the governing rewrite and
     * conflict checks so a decision field on a wrong-model
     * businessRuleTask still blocks as a conflict instead
     * of being silently stripped first.
     */
    private boolean stripCmmnWrongOwnerFields(
            Document document) {
        if (!"CMMN".equals(documentKind(document))) {
            return false;
        }
        boolean changed = false;
        for (Element element : XmlDom.allElements(document)) {
            if (!"extensionElements".equals(
                    element.getLocalName())) {
                continue;
            }
            String ns = element.getNamespaceURI();
            if (ns != null && !ns.isBlank()
                    && !CMMN_MODEL_NS.equals(ns)) {
                continue;
            }
            if (hasForeignAncestor(element)
                    || hasExtensionAncestor(element)) {
                continue;
            }
            Node ownerNode = element.getParentNode();
            Element ownerElement = ownerNode instanceof Element
                    oe ? oe : null;
            String owner = ownerElement == null ? null
                    : ownerElement.getLocalName();
            // MRR-351 / IDREF75: converter readFieldExtension
            // chi nhan ServiceTask/DecisionTask/
            // FlowableListener. cmmn:task chi la ServiceTask
            // khi flowable:type (ns cmmn) thuoc tap duoi;
            // plain task/type la/casePage/external-worker va
            // processTask/caseTask giu field thi deploy
            // converter throw. Field trong listener khong
            // phai con truc tiep extensionElements nen giu.
            boolean converterOwner = "decisionTask".equals(owner)
                    || ("task".equals(owner)
                            && java.util.Set.of("java", "http",
                                    "mail", "script",
                                    "send-event").contains(
                                            ownerElement
                                                    .getAttributeNS(
                                                            FLOWABLE_CMMN_NS,
                                                            "type")));
            if (converterOwner) {
                continue;
            }
            for (Element child : XmlDom.children(element,
                    null)) {
                String childNs = child.getNamespaceURI();
                if ("field".equals(child.getLocalName())
                        && (FLOWABLE_CMMN_NS.equals(childNs)
                                || FLOWABLE_BPMN_NS
                                        .equals(childNs))) {
                    element.removeChild(child);
                    changed = true;
                }
            }
        }
        return changed;
    }

    /**
     * Case content (MRR-350/351/353, IDREF74/75/77):
     * tCmmnElement documentation* -> extensionElements?
     * then the tCase sequence caseFileModel? ->
     * casePlanModel? -> caseRoles? -> input* -> output*.
     * An extensionElements or documentation after
     * casePlanModel, caseRoles before the plan, a
     * duplicate maxOccurs-1 child, stray text or a plain
     * attribute outside id/name all validated clean then
     * deploy 422 XSD. Metadata reorder/strip is
     * semantics-free: reorder to the XSD sequence in the
     * deploy copy (duplicate max1 keeps the first, strips
     * the rest; unknown model child strips), guard
     * doc+ext+plan+caseRoles and vendor attributes stay,
     * stored XML keeps its order.
     */
    private boolean normalizeCaseContent(Document document) {
        if (!"CMMN".equals(documentKind(document))) {
            return false;
        }
        boolean changed = false;
        for (Element caseElement : XmlDom.elements(document,
                "case")) {
            String caseNs = caseElement.getNamespaceURI();
            if (caseNs != null && !caseNs.isBlank()
                    && !CMMN_MODEL_NS.equals(caseNs)) {
                continue;
            }
            if (hasExtensionAncestor(caseElement)
                    || hasForeignAncestor(caseElement)) {
                continue;
            }
            changed |= stripNonDeclaredAttrs(caseElement,
                    java.util.Set.of("id", "name"),
                    CMMN_MODEL_NS, true);
            changed |= stripStrayText(caseElement);
            Map<String, List<Element>> groups =
                    new java.util.LinkedHashMap<>();
            for (String group : List.of("documentation",
                    "extensionElements", "caseFileModel",
                    "casePlanModel", "caseRoles", "input",
                    "output")) {
                groups.put(group, new ArrayList<>());
            }
            for (Element child : XmlDom.children(caseElement,
                    null)) {
                String childNs = child.getNamespaceURI();
                boolean cmmnChild = childNs == null
                        || childNs.isBlank()
                        || CMMN_MODEL_NS.equals(childNs);
                List<Element> group = cmmnChild
                        ? groups.get(child.getLocalName())
                        : null;
                if (group == null) {
                    caseElement.removeChild(child);
                    changed = true;
                } else {
                    group.add(child);
                }
            }
            // maxOccurs 1: extensionElements (merge, field
            // guard) / caseFileModel / casePlanModel /
            // caseRoles keep the first, strip the rest.
            changed |= mergeDuplicateExtensions(caseElement,
                    groups.get("extensionElements"));
            for (String single : List.of("caseFileModel",
                    "casePlanModel", "caseRoles")) {
                List<Element> group = groups.get(single);
                while (group.size() > 1) {
                    caseElement.removeChild(
                            group.remove(group.size() - 1));
                    changed = true;
                }
            }
            List<Element> ordered = new ArrayList<>();
            groups.values().forEach(ordered::addAll);
            if (!XmlDom.children(caseElement, null)
                    .equals(ordered)) {
                for (Element element : ordered) {
                    caseElement.appendChild(element);
                }
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Duplicate extensionElements (maxOccurs 1 in
     * tCmmnElement/tBaseElement): merge the later shells'
     * children into the first instead of stripping them,
     * so a flowable:field in the second shell of a
     * type="java" task (MRR-353 / IDREF77) survives the
     * field-owner guard. The group list is reduced to
     * the first shell.
     */
    private boolean mergeDuplicateExtensions(Element owner,
            List<Element> extensions) {
        if (extensions.size() <= 1) {
            return false;
        }
        Element first = extensions.get(0);
        for (int i = 1; i < extensions.size(); i++) {
            Element duplicate = extensions.get(i);
            while (duplicate.getFirstChild() != null) {
                first.appendChild(duplicate.getFirstChild());
            }
            owner.removeChild(duplicate);
        }
        extensions.subList(1, extensions.size()).clear();
        return true;
    }

    /**
     * Documentation/extensionElements prefix sequence on
     * every tCmmnElement/tBaseElement element (MRR-353 /
     * IDREF77): humanTask ext+doc, a duplicate
     * extensionElements on a task, a BPMN userTask
     * ext+doc all validated clean then deploy 422 XSD
     * sequence; the compiler only normalized case/
     * caseRoles/role. One map (the XSD base-element sets)
     * reorders documentation* before the single
     * extensionElements at the front of every model
     * element outside extension/vendor metadata, merging
     * duplicate extension shells. Guard doc+ext order
     * and vendor content stay, stored XML unchanged.
     */
    private boolean normalizeDocExtSequence(
            Document document) {
        String documentKind = documentKind(document);
        if (documentKind == null) {
            return false;
        }
        boolean cmmn = "CMMN".equals(documentKind);
        String ownNs = cmmn ? CMMN_MODEL_NS : BPMN_MODEL_NS;
        java.util.Set<String> baseElements = cmmn
                ? CMMN_BASE_ELEMENTS : BPMN_BASE_ELEMENTS;
        java.util.Set<String> mixedElements = cmmn
                ? CMMN_MIXED_ELEMENTS : BPMN_MIXED_ELEMENTS;
        boolean changed = false;
        for (Element element : XmlDom.allElements(document)) {
            if (!isModelElementFor(element, documentKind)
                    || hasExtensionAncestor(element)) {
                continue;
            }
            if (mixedElements.contains(element.getLocalName())) {
                // MRR-355 / IDREF79: mixed-content expression
                // (conditionExpression, CMMN condition,
                // timerExpression...) carries the same
                // documentation* -> extensionElements?
                // sequence, but reordering metadata into the
                // expression text would change what the
                // converter reads; strip doc/ext like the
                // timer branch, expression text untouched.
                for (Element child : XmlDom.children(element,
                        null)) {
                    String childNs = child.getNamespaceURI();
                    boolean ownChild = childNs == null
                            || childNs.isBlank()
                            || ownNs.equals(childNs);
                    if (ownChild && ("documentation".equals(
                                    child.getLocalName())
                            || "extensionElements".equals(
                                    child.getLocalName()))) {
                        element.removeChild(child);
                        changed = true;
                    }
                }
                continue;
            }
            if (!baseElements.contains(element.getLocalName())) {
                continue;
            }
            List<Element> documentation = new ArrayList<>();
            List<Element> extensions = new ArrayList<>();
            Element firstOther = null;
            for (Element child : XmlDom.children(element,
                    null)) {
                String childNs = child.getNamespaceURI();
                boolean ownChild = childNs == null
                        || childNs.isBlank()
                        || ownNs.equals(childNs);
                if (ownChild && "documentation".equals(
                        child.getLocalName())) {
                    documentation.add(child);
                } else if (ownChild
                        && "extensionElements".equals(
                                child.getLocalName())) {
                    extensions.add(child);
                } else if (firstOther == null) {
                    firstOther = child;
                }
            }
            if (documentation.isEmpty()
                    && extensions.size() <= 1) {
                // Single extensionElements still belongs to
                // the prefix: after a non-doc/ext child it
                // is out of sequence (MRR-350 case shape).
                if (extensions.isEmpty() || firstOther == null
                        || XmlDom.children(element, null)
                                .indexOf(extensions.get(0))
                                < XmlDom.children(element, null)
                                        .indexOf(firstOther)) {
                    continue;
                }
            }
            changed |= mergeDuplicateExtensions(element,
                    extensions);
            List<Element> prefix =
                    new ArrayList<>(documentation);
            prefix.addAll(extensions);
            List<Element> children = XmlDom.children(element,
                    null);
            boolean ordered = children.size() >= prefix.size()
                    && children.subList(0, prefix.size())
                            .equals(prefix);
            if (!ordered) {
                for (Element prefixElement : prefix) {
                    element.removeChild(prefixElement);
                }
                for (Element prefixElement : prefix) {
                    if (firstOther == null) {
                        element.appendChild(prefixElement);
                    } else {
                        element.insertBefore(prefixElement,
                                firstOther);
                    }
                }
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Definitions placement (MRR-355 / IDREF79): BPMN
     * tDefinitions has no documentation/extensionElements
     * child at all and CMMN tDefinitions has no
     * documentation; CMMN allows one extensionElements
     * after case/process/decision in the XSD, but the
     * converter NPEs on it even in that guard position
     * (getCurrentCmmnElement null, live 79f/79g). Strip
     * definitions documentation/extensionElements from
     * the deploy copy in both models, stored XML
     * unchanged. Nested definitions in extension lax is
     * the extension mechanism's, not this root rule.
     */
    private boolean normalizeDefinitionsDocExt(
            Document document) {
        String documentKind = documentKind(document);
        Element root = document.getDocumentElement();
        if (documentKind == null || root == null
                || !"definitions".equals(root.getLocalName())
                || !isModelElementFor(root, documentKind)) {
            return false;
        }
        String ownNs = "CMMN".equals(documentKind)
                ? CMMN_MODEL_NS : BPMN_MODEL_NS;
        boolean changed = false;
        for (Element child : XmlDom.children(root, null)) {
            String childNs = child.getNamespaceURI();
            boolean ownChild = childNs == null
                    || childNs.isBlank()
                    || ownNs.equals(childNs);
            if (ownChild && ("documentation".equals(
                            child.getLocalName())
                    || "extensionElements".equals(
                            child.getLocalName()))) {
                root.removeChild(child);
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Definitions child sequence outside doc/ext/DI
     * (MRR-356 / IDREF80): BPMN tDefinitions is import*
     * -> extension* -> rootElement* -> BPMNDiagram* ->
     * relationship*, CMMN is import* ->
     * caseFileItemDefinition* -> case* -> process* ->
     * decision* -> extensionElements? -> relationship*
     * -> artifact* -> CMMNDI?. An import after the
     * process, a relationship before it, a CMMN decision
     * or artifact before the case validated clean then
     * deploy 422 XSD. Stably reorder the root children
     * to the XSD sequence in the deploy copy (DI rank
     * included so this composes with
     * normalizeDefinitionsDi); guard order stays,
     * stored XML unchanged.
     */
    private boolean normalizeDefinitionsSequence(
            Document document) {
        String documentKind = documentKind(document);
        Element root = document.getDocumentElement();
        if (documentKind == null || root == null
                || !"definitions".equals(root.getLocalName())
                || !isModelElementFor(root, documentKind)) {
            return false;
        }
        boolean cmmn = "CMMN".equals(documentKind);
        // MRR-359 / IDREF83: a direct own/no-namespace
        // child outside the tDefinitions sequence at all
        // (BPMN laneSet/ioSpecification, CMMN
        // caseRoles/sentry) fell into the default rank and
        // stayed XSD-invalid. Strip it from the deploy
        // copy; sequence members (incl. rootElement /
        // artifact substitution) and foreign/vendor
        // children stay, guard order unchanged.
        boolean changed = false;
        java.util.Set<String> allowed = cmmn
                ? java.util.Set.of("import",
                        "caseFileItemDefinition", "case",
                        "process", "decision",
                        "extensionElements", "relationship",
                        // MRR-360 / IDREF84: artifact is the
                        // abstract substitution head, not a
                        // concrete child — literal strips.
                        "association",
                        "textAnnotation")
                : java.util.Set.of("import", "extension",
                        "relationship", "category",
                        "collaboration", "choreography",
                        "correlationProperty", "dataStore",
                        "endPoint", "error", "escalation",
                        // MRR-360 / IDREF84: eventDefinition
                        // is abstract; only its concrete
                        // subtypes below are valid children.
                        "cancelEventDefinition",
                        "compensateEventDefinition",
                        "conditionalEventDefinition",
                        "errorEventDefinition",
                        "escalationEventDefinition",
                        "linkEventDefinition",
                        "messageEventDefinition",
                        "signalEventDefinition",
                        "terminateEventDefinition",
                        "timerEventDefinition",
                        "globalBusinessRuleTask",
                        "globalManualTask",
                        "globalScriptTask", "globalTask",
                        "globalUserTask", "interface",
                        "itemDefinition", "message",
                        "partnerEntity", "partnerRole",
                        "process", "resource", "signal");
        String ownNs = cmmn ? CMMN_MODEL_NS : BPMN_MODEL_NS;
        for (Element child : XmlDom.children(root, null)) {
            String childNs = child.getNamespaceURI();
            boolean ownChild = childNs == null
                    || childNs.isBlank()
                    || ownNs.equals(childNs);
            if (ownChild && !allowed.contains(
                    child.getLocalName())) {
                root.removeChild(child);
                changed = true;
            }
        }
        List<Element> children = XmlDom.children(root, null);
        List<Element> ordered = new ArrayList<>(children);
        ordered.sort(java.util.Comparator.comparingInt(
                child -> definitionsChildRank(child, cmmn)));
        if (ordered.equals(children)) {
            return changed;
        }
        for (Element child : ordered) {
            root.appendChild(child);
        }
        return true;
    }

    private static int definitionsChildRank(Element child,
            boolean cmmn) {
        String ns = child.getNamespaceURI();
        String local = child.getLocalName();
        if (cmmn) {
            if (CMMNDI_NS.equals(ns)
                    && "CMMNDI".equals(local)) {
                return 8;
            }
            boolean own = ns == null || ns.isBlank()
                    || CMMN_MODEL_NS.equals(ns);
            if (!own) {
                return 7;
            }
            return switch (local) {
                case "import" -> 0;
                case "caseFileItemDefinition" -> 1;
                case "case" -> 2;
                case "process" -> 3;
                case "decision" -> 4;
                case "extensionElements" -> 5;
                case "relationship" -> 6;
                default -> 7;
            };
        }
        if (BPMN_DI_NS.equals(ns)
                && "BPMNDiagram".equals(local)) {
            return 3;
        }
        boolean own = ns == null || ns.isBlank()
                || BPMN_MODEL_NS.equals(ns);
        if (!own) {
            return 2;
        }
        return switch (local) {
            case "import" -> 0;
            case "extension" -> 1;
            case "relationship" -> 4;
            default -> 2;
        };
    }

    /**
     * Definitions root lexical (MRR-356 / IDREF80):
     * definitions id is xsd:ID — {@code id="123defs"}
     * or an id duplicating another element validated
     * clean then deploy 422 XSD (the metadata-id strip
     * covered documentation/caseRoles/role only); CMMN
     * creationDate is xsd:dateTime. Strip the invalid
     * root attribute from the deploy copy, guard
     * NCName id / valid dateTime stays.
     */
    private boolean normalizeDefinitionsLexical(
            Document document) {
        String documentKind = documentKind(document);
        Element root = document.getDocumentElement();
        if (documentKind == null || root == null
                || !"definitions".equals(root.getLocalName())
                || !isModelElementFor(root, documentKind)) {
            return false;
        }
        boolean changed = false;
        if (root.hasAttribute("id")) {
            String id = root.getAttribute("id").trim();
            boolean duplicate = false;
            if (isNcName(id)) {
                for (Element element
                        : XmlDom.allElements(document)) {
                    if (element == root
                            || hasExtensionAncestor(element)
                            || hasForeignAncestor(element)) {
                        continue;
                    }
                    if (id.equals(element.getAttribute("id")
                            .trim())) {
                        duplicate = true;
                        break;
                    }
                }
            }
            if (!isNcName(id) || duplicate) {
                root.removeAttribute("id");
                changed = true;
            }
        }
        if ("CMMN".equals(documentKind)
                && root.hasAttribute("creationDate")
                && !isDateTimeLexical(root
                        .getAttribute("creationDate").trim())) {
            root.removeAttribute("creationDate");
            changed = true;
        }
        return changed;
    }

    /**
     * standardEvent text enum by parent (MRR-356 /
     * IDREF80): the same local name is PlanItemTransition
     * under planItemOnPart/planItemStartTrigger and
     * CaseFileItemTransition under
     * caseFileItemOnPart/caseFileItemStartTrigger, so
     * {@code planItemOnPart>standardEvent=addChild} and
     * {@code caseFileItemOnPart>standardEvent=complete}
     * validated clean then deploy 422. Strip a
     * standardEvent whose collapsed text is outside its
     * parent enum (the element is optional in both
     * types); guard complete/create stays.
     */
    private boolean normalizeStandardEvent(
            Document document) {
        if (!"CMMN".equals(documentKind(document))) {
            return false;
        }
        java.util.Set<String> planItemTransitions =
                java.util.Set.of("close", "complete",
                        "create", "disable", "enable", "exit",
                        "fault", "manualStart", "occur",
                        "parentResume", "parentSuspend",
                        "reactivate", "reenable", "resume",
                        "start", "suspend", "terminate");
        java.util.Set<String> caseFileItemTransitions =
                java.util.Set.of("addChild", "addReference",
                        "create", "delete", "removeChild",
                        "removeReference", "replace",
                        "update");
        boolean changed = false;
        for (Element element : XmlDom.elements(document,
                "standardEvent")) {
            if (!isModelElementFor(element, "CMMN")
                    || hasExtensionAncestor(element)
                    || !(element.getParentNode()
                            instanceof Element parent)) {
                continue;
            }
            java.util.Set<String> allowed =
                    switch (parent.getLocalName()) {
                        case "planItemOnPart",
                                "planItemStartTrigger" ->
                            planItemTransitions;
                        case "caseFileItemOnPart",
                                "caseFileItemStartTrigger" ->
                            caseFileItemTransitions;
                        default -> null;
                    };
            if (allowed == null) {
                // MRR-359 / IDREF83: standardEvent under
                // any other parent (casePlanModel) is
                // XSD-invalid wrong-parent, strip it like
                // the BPMN wrong-parent elements.
                parent.removeChild(element);
                changed = true;
                continue;
            }
            String text = XmlDom.directText(element)
                    .replaceAll("\\s+", " ").trim();
            if (!allowed.contains(text)
                    || !XmlDom.children(element, null)
                            .isEmpty()) {
                parent.removeChild(element);
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Relationship source/target QName text (MRR-359 /
     * IDREF83): tRelationship source/target are xsd:QName
     * element text in both models, outside the plain-attr
     * QName map — {@code <source>123bad</source>}
     * validated clean then deploy 422 XSD. Source and
     * target are both minOccurs 1, so a relationship with
     * an invalid (or missing) source/target strips whole
     * from the deploy copy; guard QName text (incl.
     * bound prefix) stays.
     */
    private boolean normalizeRelationshipQNameText(
            Document document) {
        String documentKind = documentKind(document);
        if (documentKind == null) {
            return false;
        }
        boolean changed = false;
        for (Element relationship : XmlDom.elements(document,
                "relationship")) {
            if (!isModelElementFor(relationship, documentKind)
                    || hasExtensionAncestor(relationship)
                    || !(relationship.getParentNode()
                            instanceof Element parent)) {
                continue;
            }
            boolean valid = true;
            boolean hasSource = false;
            boolean hasTarget = false;
            String ownNs = "CMMN".equals(documentKind)
                    ? CMMN_MODEL_NS : BPMN_MODEL_NS;
            // MRR-360 / IDREF84: tRelationship sequence is
            // extensionElements? -> source -> target.
            // target before source, an unknown own child
            // (documentation) or a duplicate source/target
            // stayed XSD-invalid; strip unknown/duplicate
            // own children and reorder the rest.
            java.util.List<Element> ordered =
                    new java.util.ArrayList<>();
            for (Element child : XmlDom.children(
                    relationship, null)) {
                String local = child.getLocalName();
                String childNs = child.getNamespaceURI();
                boolean ownChild = childNs == null
                        || childNs.isBlank()
                        || ownNs.equals(childNs);
                if (!ownChild) {
                    ordered.add(child);
                    continue;
                }
                if ("extensionElements".equals(local)) {
                    ordered.add(0, child);
                    continue;
                }
                if (!"source".equals(local)
                        && !"target".equals(local)) {
                    relationship.removeChild(child);
                    changed = true;
                    continue;
                }
                if (("source".equals(local) && hasSource)
                        || ("target".equals(local)
                                && hasTarget)) {
                    relationship.removeChild(child);
                    changed = true;
                    continue;
                }
                if ("source".equals(local)) {
                    hasSource = true;
                } else {
                    hasTarget = true;
                }
                ordered.add(child);
                String text = XmlDom.directText(child)
                        .replaceAll("\\s+", " ").trim();
                if (!XmlDom.children(child, null).isEmpty()
                        || !isQNameLexical(child, text)) {
                    valid = false;
                }
            }
            if (!valid || !hasSource || !hasTarget) {
                parent.removeChild(relationship);
                changed = true;
                continue;
            }
            ordered.sort(java.util.Comparator.comparingInt(
                    child -> switch (child.getLocalName()) {
                        case "extensionElements" -> 0;
                        case "source" -> 1;
                        case "target" -> 2;
                        default -> 1;
                    }));
            if (!ordered.equals(XmlDom.children(
                    relationship, null))) {
                for (Element child : ordered) {
                    relationship.appendChild(child);
                }
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Element under the wrong parent (MRR-357 /
     * IDREF81): loopCondition belongs only in
     * standardLoopCharacteristics and
     * complexBehaviorDefinition only in
     * multiInstanceLoopCharacteristics — the same names
     * inside MI / a complexGateway validated clean then
     * deploy 422 XSD. Strip them from the deploy copy
     * under any other parent (extension lax untouched);
     * guard correct parent stays and runs.
     */
    private boolean stripWrongParentElements(
            Document document) {
        String documentKind = documentKind(document);
        if (documentKind == null) {
            return false;
        }
        boolean changed = false;
        for (Element element : XmlDom.allElements(document)) {
            // MRR-361 / IDREF85: tSentry holds only
            // documentation/extensionElements/onPart/
            // ifPart — a planItemStartTrigger /
            // caseFileItemStartTrigger inside sentry
            // validated clean then deploy 422 XSD.
            if ("CMMN".equals(documentKind)) {
                if (("planItemStartTrigger".equals(
                                element.getLocalName())
                        || "caseFileItemStartTrigger".equals(
                                element.getLocalName()))
                        && isModelElementFor(element, "CMMN")
                        && !hasExtensionAncestor(element)
                        && element.getParentNode()
                                instanceof Element sentryParent
                        && "sentry".equals(
                                sentryParent.getLocalName())) {
                    sentryParent.removeChild(element);
                    changed = true;
                }
                continue;
            }
            // MRR-359 / IDREF83: same wrong-parent class
            // beyond the original two names —
            // loopCardinality/completionCondition belong
            // only in MI, timer branches only in
            // timerEventDefinition (process>timeDuration,
            // userTask>loopCardinality validated clean
            // then deploy 422).
            String requiredParent =
                    switch (element.getLocalName()) {
                        case "loopCondition" ->
                            "standardLoopCharacteristics";
                        case "complexBehaviorDefinition",
                                "loopCardinality",
                                "completionCondition" ->
                            "multiInstanceLoopCharacteristics";
                        case "timeDuration", "timeDate",
                                "timeCycle" ->
                            "timerEventDefinition";
                        default -> null;
                    };
            if (requiredParent == null
                    || !isModelElementFor(element, "BPMN")
                    || hasExtensionAncestor(element)
                    || !(element.getParentNode()
                            instanceof Element parent)
                    || requiredParent.equals(
                            parent.getLocalName())) {
                continue;
            }
            parent.removeChild(element);
            changed = true;
        }
        return changed;
    }

    /**
     * Documentation content (MRR-353 / IDREF77):
     * tDocumentation has only id/textFormat, no
     * anyAttribute, and mixed content with any maxOccurs
     * 1 — a plain/vendor attribute or a second element
     * child validated clean then deploy 422 XSD, and even
     * one element child fails the converter ("Error
     * reading documentation element", live 77e). Strip
     * attributes outside id/textFormat and every element
     * child in the deploy copy; guard text +
     * id/textFormat stays.
     */
    private boolean normalizeDocumentationContent(
            Document document) {
        String documentKind = documentKind(document);
        if (documentKind == null) {
            return false;
        }
        boolean changed = false;
        for (Element documentation : XmlDom.elements(document,
                "documentation")) {
            if (!isModelElementFor(documentation, documentKind)
                    || hasExtensionAncestor(documentation)) {
                continue;
            }
            changed |= stripNonDeclaredAttrs(documentation,
                    java.util.Set.of("id", "textFormat"),
                    "CMMN".equals(documentKind)
                            ? CMMN_MODEL_NS : BPMN_MODEL_NS,
                    false);
            for (Element child : XmlDom.children(
                    documentation, null)) {
                documentation.removeChild(child);
                changed = true;
            }
        }
        return changed;
    }

    /**
     * xs:ID value on metadata elements (MRR-353 /
     * IDREF77): caseRoles/role/documentation id="123"
     * (not an NCName) or id=" plan " duplicating the plan
     * id after whitespace collapse validated clean then
     * deploy 422 XSD. Strip the metadata id attribute
     * when it is not an NCName or duplicates any other
     * id in the document; governing element ids are
     * never stripped here (the validators block true
     * duplicates), guard unique role/documentation id
     * stays.
     */
    private boolean normalizeMetadataIds(Document document) {
        String documentKind = documentKind(document);
        if (documentKind == null) {
            return false;
        }
        java.util.Set<String> metadataNames = java.util.Set.of(
                "documentation", "caseRoles", "role");
        java.util.Set<String> taken = new java.util.HashSet<>();
        List<Element> metadata = new ArrayList<>();
        for (Element element : XmlDom.allElements(document)) {
            if (hasExtensionAncestor(element)
                    || hasForeignAncestor(element)) {
                continue;
            }
            boolean isMetadata = metadataNames.contains(
                    element.getLocalName())
                    && isModelElementFor(element, documentKind);
            if (isMetadata) {
                metadata.add(element);
                continue;
            }
            String id = element.getAttribute("id");
            if (id != null && isNcName(id.trim())) {
                taken.add(id.trim());
            }
            String xmlId = element.getAttributeNS(
                    "http://www.w3.org/XML/1998/namespace",
                    "id");
            if (xmlId != null && isNcName(xmlId.trim())) {
                taken.add(xmlId.trim());
            }
        }
        boolean changed = false;
        for (Element element : metadata) {
            if (!element.hasAttribute("id")) {
                continue;
            }
            String id = element.getAttribute("id").trim();
            if (!isNcName(id) || !taken.add(id)) {
                element.removeAttribute("id");
                changed = true;
            }
        }
        return changed;
    }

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
    private boolean normalizePlainModelAttrs(
            Document document) {
        String documentKind = documentKind(document);
        if (documentKind == null) {
            return false;
        }
        boolean cmmn = "CMMN".equals(documentKind);
        Map<String, java.util.Set<String>> declared = cmmn
                ? CMMN_DECLARED_ATTRS : BPMN_DECLARED_ATTRS;
        String flowableNs = cmmn ? FLOWABLE_CMMN_NS
                : FLOWABLE_BPMN_NS;
        boolean changed = false;
        for (Element element : XmlDom.allElements(document)) {
            if (!isModelElementFor(element, documentKind)
                    || hasExtensionAncestor(element)) {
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
                            || CMMN_MODEL_NS.equals(childNs))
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
                boolean convert = PLAIN_GOVERNING_CONVERT
                        .contains(local)
                        && !PLAIN_ONLY_IDREF_ATTRIBUTES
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
    private static boolean isQNameLexical(Element element,
            String collapsed) {
        int colon = collapsed.indexOf(':');
        if (colon < 0) {
            return isNcName(collapsed);
        }
        String prefix = collapsed.substring(0, colon);
        String local = collapsed.substring(colon + 1);
        return isNcName(prefix) && isNcName(local)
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
    private static boolean isDateTimeLexical(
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

    private static boolean isIntLexical(String collapsed) {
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

    /**
     * CaseRoles content (MRR-352 / IDREF76): tCaseRoles la
     * documentation* -> extensionElements? -> role*, tRole
     * la documentation* -> extensionElements?; ca hai chi
     * id (role them name) + anyAttribute ##other. Con sai
     * (caseRole/no-ns/vendor), stray text, plain/MODEL attr
     * la va extension trung strip/reorder trong deploy
     * copy, guard role + vendor attr giu, stored nguyen.
     */
    private boolean normalizeCaseRolesContent(
            Document document) {
        if (!"CMMN".equals(documentKind(document))) {
            return false;
        }
        boolean changed = false;
        for (Element caseRoles : XmlDom.elements(document,
                "caseRoles")) {
            String ns = caseRoles.getNamespaceURI();
            if (ns != null && !ns.isBlank()
                    && !CMMN_MODEL_NS.equals(ns)) {
                continue;
            }
            if (hasExtensionAncestor(caseRoles)
                    || hasForeignAncestor(caseRoles)) {
                continue;
            }
            changed |= stripNonDeclaredAttrs(caseRoles,
                    java.util.Set.of("id"), CMMN_MODEL_NS, true);
            changed |= stripStrayText(caseRoles);
            List<Element> documentation = new ArrayList<>();
            List<Element> roles = new ArrayList<>();
            Element extension = null;
            for (Element child : XmlDom.children(caseRoles,
                    null)) {
                String childNs = child.getNamespaceURI();
                boolean cmmnChild = childNs == null
                        || childNs.isBlank()
                        || CMMN_MODEL_NS.equals(childNs);
                if (cmmnChild && "documentation".equals(
                        child.getLocalName())) {
                    documentation.add(child);
                } else if (cmmnChild
                        && "extensionElements".equals(
                                child.getLocalName())) {
                    if (extension == null) {
                        extension = child;
                    } else {
                        caseRoles.removeChild(child);
                        changed = true;
                    }
                } else if (cmmnChild && "role".equals(
                        child.getLocalName())) {
                    roles.add(child);
                    changed |= normalizeRoleContent(child);
                } else {
                    caseRoles.removeChild(child);
                    changed = true;
                }
            }
            List<Element> ordered = new ArrayList<>(documentation);
            if (extension != null) {
                ordered.add(extension);
            }
            ordered.addAll(roles);
            if (!XmlDom.children(caseRoles, null)
                    .equals(ordered)) {
                for (Element element : ordered) {
                    caseRoles.appendChild(element);
                }
                changed = true;
            }
        }
        return changed;
    }

    private boolean normalizeRoleContent(Element role) {
        boolean changed = stripNonDeclaredAttrs(role,
                java.util.Set.of("id", "name"),
                CMMN_MODEL_NS, true);
        changed |= stripStrayText(role);
        List<Element> documentation = new ArrayList<>();
        Element extension = null;
        for (Element child : XmlDom.children(role, null)) {
            String childNs = child.getNamespaceURI();
            boolean cmmnChild = childNs == null
                    || childNs.isBlank()
                    || CMMN_MODEL_NS.equals(childNs);
            if (cmmnChild && "documentation".equals(
                    child.getLocalName())) {
                documentation.add(child);
            } else if (cmmnChild && "extensionElements".equals(
                    child.getLocalName())) {
                if (extension == null) {
                    extension = child;
                } else {
                    role.removeChild(child);
                    changed = true;
                }
            } else {
                role.removeChild(child);
                changed = true;
            }
        }
        List<Element> ordered = new ArrayList<>(documentation);
        if (extension != null) {
            ordered.add(extension);
        }
        if (!XmlDom.children(role, null).equals(ordered)) {
            for (Element element : ordered) {
                role.appendChild(element);
            }
            changed = true;
        }
        return changed;
    }

    /**
     * Strip attribute khong khai bao XSD: plain attr ngoai
     * declared set, attr ns MODEL (attributeFormDefault
     * unqualified) va xsi:type/nil strip; attr ns khac
     * (vendor/flowable) chi giu khi type co anyAttribute
     * ##other ({@code otherNsAllowed}).
     */
    private boolean stripNonDeclaredAttrs(Element element,
            java.util.Set<String> declaredPlain, String modelNs,
            boolean otherNsAllowed) {
        List<Node> drop = new ArrayList<>();
        var attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String attrNs = attr.getNamespaceURI();
            String local = attr.getLocalName() == null
                    ? attr.getNodeName() : attr.getLocalName();
            if (attrNs == null || attrNs.isBlank()) {
                if (!declaredPlain.contains(local)
                        && !"xmlns".equals(local)) {
                    drop.add(attr);
                }
            } else if ("http://www.w3.org/2000/xmlns/"
                            .equals(attrNs)) {
                continue;
            } else if (modelNs.equals(attrNs)
                    || (XSI_NS.equals(attrNs)
                            && ("type".equals(local)
                                    || "nil".equals(local)))
                    || !otherNsAllowed) {
                drop.add(attr);
            }
        }
        for (Node attr : drop) {
            removeAttr(element, attr);
        }
        return !drop.isEmpty();
    }

    /** Stray text/CDATA trong element-only content strip. */
    private boolean stripStrayText(Element element) {
        List<Node> drop = new ArrayList<>();
        var nodes = element.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node node = nodes.item(i);
            if (node.getNodeType() == Node.TEXT_NODE
                    || node.getNodeType()
                            == Node.CDATA_SECTION_NODE) {
                drop.add(node);
            }
        }
        for (Node node : drop) {
            element.removeChild(node);
        }
        return !drop.isEmpty();
    }

    /**
     * Model extensionElements (MRR-346/347, IDREF70/71):
     * the wildcard is any ##other lax in both models, so
     * a direct no-namespace or own-MODEL-namespace child
     * is XSD-invalid however harmless (validate clean,
     * deploy 422 WC[##other]) and strips from the deploy
     * copy; every other child goes through the same lax
     * descendant mechanism as a CMMN di:extension —
     * declared DI/abstract/model content normalizes or
     * strips, pure vendor/flowable/sr content stays.
     * Stored XML keeps the metadata.
     */
    private boolean normalizeModelExtensions(
            Document document,
            java.util.Set<String> extensionIds) {
        String documentKind = documentKind(document);
        if (documentKind == null) {
            return false;
        }
        String ownNs = "CMMN".equals(documentKind)
                ? CMMN_MODEL_NS : BPMN_MODEL_NS;
        boolean changed = false;
        for (Element element : XmlDom.allElements(document)) {
            if (!"extensionElements".equals(
                    element.getLocalName())) {
                continue;
            }
            String ns = element.getNamespaceURI();
            if (ns != null && !ns.isBlank()
                    && !ownNs.equals(ns)) {
                continue;
            }
            if (hasForeignAncestor(element)
                    || hasExtensionAncestor(element)
                    || insideDiExtension(element,
                            documentKind)) {
                continue;
            }
            for (Element child : XmlDom.children(element,
                    null)) {
                String childNs = child.getNamespaceURI();
                if (childNs == null || childNs.isBlank()
                        || ownNs.equals(childNs)) {
                    element.removeChild(child);
                    changed = true;
                } else {
                    changed |= normalizeExtensionDescendant(
                            child, documentKind,
                            extensionIds);
                }
            }
        }
        return changed;
    }

    /**
     * One descendant of a CMMN di:extension (MRR-345):
     * declared DI elements normalize by DI_SPECS and the
     * XSD child map (invalid required attribute/child
     * strips the element, bad optional attribute strips
     * the attribute), a declared CMMN MODEL element is
     * metadata stripped whole, xsi:type/nil strips
     * everywhere; undeclared vendor/model content stays,
     * recursing into it for declared descendants.
     */
    private boolean normalizeExtensionDescendant(
            Element element, String documentKind,
            java.util.Set<String> extensionIds) {
        if (element.getParentNode() == null) {
            return false;
        }
        String ns = element.getNamespaceURI();
        String local = element.getLocalName();
        // MRR-353 / IDREF77: xml:id is xs:ID wherever it
        // sits, lax extension included — a definitions
        // xml:id duplicating a model id (or not an NCName)
        // validated clean then deploy 422. Strip the
        // attribute, guard unique xml:id stays and joins
        // the extension id space.
        boolean xmlIdChanged = false;
        String xmlId = element.getAttributeNS(
                "http://www.w3.org/XML/1998/namespace", "id");
        if (xmlId != null && !xmlId.isEmpty()) {
            String collapsed = xmlId.trim();
            String plainId = element.getAttribute("id");
            if (!isNcName(collapsed)
                    || collapsed.equals(
                            plainId == null ? null
                                    : plainId.trim())
                    || !extensionIds.add(collapsed)) {
                element.removeAttributeNS(
                        "http://www.w3.org/XML/1998/namespace",
                        "id");
                xmlIdChanged = true;
            }
        }
        // MRR-348/351, IDREF72/75: bpmn:definitions/import
        // la global declaration ngoai BPMN_DECLARED_ELEMENTS,
        // vendor-wrapped trong lax extension van validate
        // toan bo XSD: thieu required strip ca element; du
        // required thi normalize attr/text/child invalid
        // (definitions: declared plain + anyAttribute
        // ##other, con import/extension/rootElement/
        // BPMNDiagram/relationship dung sequence; import:
        // chi 3 attr required, khong con/text/anyAttribute),
        // guard sach giu.
        if ("BPMN".equals(documentKind)
                && BPMN_MODEL_NS.equals(ns)
                && ("definitions".equals(local)
                        || "import".equals(local))) {
            boolean valid = "definitions".equals(local)
                    ? element.hasAttribute("targetNamespace")
                    : element.hasAttribute("namespace")
                            && element.hasAttribute("location")
                            && element.hasAttribute(
                                    "importType");
            if (!valid) {
                element.getParentNode().removeChild(element);
                return true;
            }
            boolean changed = stripStrayText(element);
            if ("import".equals(local)) {
                changed |= stripNonDeclaredAttrs(element,
                        java.util.Set.of("namespace", "location",
                                "importType"),
                        BPMN_MODEL_NS, false);
                for (Element child : XmlDom.children(element,
                        null)) {
                    element.removeChild(child);
                    changed = true;
                }
                return changed || xmlIdChanged;
            }
            changed |= stripNonDeclaredAttrs(element,
                    java.util.Set.of("id", "name",
                            "targetNamespace",
                            "expressionLanguage", "typeLanguage",
                            "exporter", "exporterVersion"),
                    BPMN_MODEL_NS, true);
            if (element.hasAttribute("id")) {
                String id = element.getAttribute("id").trim();
                if (!isNcName(id)
                        || !extensionIds.add(id)) {
                    element.removeAttribute("id");
                    changed = true;
                }
            }
            List<Element> imports = new ArrayList<>();
            List<Element> diagrams = new ArrayList<>();
            for (Element child : XmlDom.children(element,
                    null)) {
                String childNs = child.getNamespaceURI();
                String childLocal = child.getLocalName();
                if (BPMN_MODEL_NS.equals(childNs)
                        && "import".equals(childLocal)) {
                    boolean childChanged =
                            normalizeExtensionDescendant(child,
                                    documentKind, extensionIds);
                    if (child.getParentNode() == element) {
                        imports.add(child);
                    }
                    changed |= childChanged;
                } else if (BPMN_DI_NS.equals(childNs)
                        && "BPMNDiagram".equals(childLocal)) {
                    changed |= normalizeExtensionDescendant(
                            child, documentKind, extensionIds);
                    if (child.getParentNode() == element) {
                        diagrams.add(child);
                    }
                } else {
                    // Con vendor/no-ns/model-la XSD-invalid;
                    // declared extension/rootElement/
                    // relationship metadata strip nhu truoc
                    // (MRR-347 declared trong extension).
                    element.removeChild(child);
                    changed = true;
                }
            }
            List<Element> ordered = new ArrayList<>(imports);
            ordered.addAll(diagrams);
            if (!XmlDom.children(element, null)
                    .equals(ordered)) {
                for (Element child : ordered) {
                    element.appendChild(child);
                }
                changed = true;
            }
            return changed || xmlIdChanged;
        }
        // Own-model declared only: the other model's
        // element in extensionElements is metadata guard
        // (MRR-320/324, IDREF51/55), its XSD is not
        // imported here so lax leaves it alone.
        if (ABSTRACT_DI_ELEMENTS.contains(ns + "|" + local)
                || ("CMMN".equals(documentKind)
                        && CMMN_MODEL_NS.equals(ns)
                        && CMMN_DECLARED_ELEMENTS
                                .contains(local))
                || ("BPMN".equals(documentKind)
                        && BPMN_MODEL_NS.equals(ns)
                        && BPMN_DECLARED_ELEMENTS
                                .contains(local))) {
            element.getParentNode().removeChild(element);
            return true;
        }
        boolean declaredDi = DI_SPECS.containsKey(
                ns + "|" + local);
        boolean changed = false;
        if (declaredDi) {
            // xsi:type/nil on a declared element is XSD
            // identity (MRR-345); on undeclared vendor
            // content it is lax metadata and stays
            // (MRR-347 guard vendor xsi:nil).
            List<Node> dropAttrs = new ArrayList<>();
            var attrs = element.getAttributes();
            for (int i = 0; i < attrs.getLength(); i++) {
                Node attr = attrs.item(i);
                if (XSI_NS.equals(attr.getNamespaceURI())
                        && ("type".equals(attr.getLocalName())
                                || "nil".equals(
                                        attr.getLocalName()))) {
                    dropAttrs.add(attr);
                }
            }
            for (Node attr : dropAttrs) {
                removeAttr(element, attr);
                changed = true;
            }
        }
        if (declaredDi && element.hasAttribute("id")) {
            String id = element.getAttribute("id").trim();
            if (isNcName(id)
                    && !extensionIds.add(id)) {
                // Strip the metadata element whole, not
                // just the id: a CMMNShape without id
                // inside an extension NPEs the CMMN
                // converter (live 71c4), though XSD-valid.
                element.getParentNode().removeChild(element);
                return true;
            }
        }
        for (Element child : XmlDom.children(element, null)) {
            changed |= normalizeExtensionDescendant(child,
                    documentKind, extensionIds);
        }
        if (declaredDi
                && element.getParentNode() != null) {
            boolean bpmnFamily = BPMN_DI_NS.equals(ns)
                    || DD_DC_NS.equals(ns)
                    || DD_DI_NS.equals(ns);
            changed |= normalizeDiElement(element,
                    bpmnFamily, extensionIds);
        }
        return changed || xmlIdChanged;
    }

    private static int depth(Element element) {
        int depth = 0;
        Node parent = element.getParentNode();
        while (parent instanceof Element ancestor) {
            depth++;
            parent = ancestor.getParentNode();
        }
        return depth;
    }

    private boolean normalizeDiContainer(Element container,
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
    private boolean normalizeDefinitionsDi(Document document,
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
                            && BPMN_MODEL_NS.equals(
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

    /**
     * A businessRuleTask with no governing decision reference
     * and no delegate kind cannot run (no Drools) — the deploy
     * gate backstop (MRR-336 / IDREF56 reopen). Judged per
     * element by the same extractor as validator/compiler/
     * ensurer, never by substring: the old contains() gate
     * missed {@code decisionRef} (and delegate notification),
     * so a decisionRef-only task validated clean, compiled to
     * a DMN serviceTask, yet deploy blocked modeling-only.
     * Ghost/conflict shapes pass this gate and block with
     * their own clear errors in validator/compiler.
     */
    static boolean hasBareBusinessRuleTask(String xml) {
        try {
            Document document = XmlDom.parse(xml);
            for (Element element : XmlDom.elements(document,
                    "businessRuleTask")) {
                if (!isModelElement(element)
                        || hasExtensionAncestor(element)) {
                    continue;
                }
                DecisionReference reference =
                        decisionReference(element);
                if (reference.governingTableKey() == null
                        && !reference.conflict()
                        && !delegateKind(element)) {
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Model enum attributes with a string-restriction XSD
     * type (MRR-347 / IDREF71), element-scoped: exact
     * value only, whitespace around it is XSD-invalid.
     */
    private static final Map<String, java.util.Set<String>>
            MODEL_ENUM_ATTRIBUTES = Map.of(
                    "gatewayDirection", java.util.Set.of(
                            "Unspecified", "Converging",
                            "Diverging", "Mixed"),
                    "eventGatewayType", java.util.Set.of(
                            "Exclusive", "Parallel"),
                    "associationDirection", java.util.Set.of(
                            "None", "One", "Both"),
                    "itemKind", java.util.Set.of(
                            "Information", "Physical"),
                    "loopType", java.util.Set.of("None",
                            "Standard",
                            "MultiInstanceSequential",
                            "MultiInstanceParallel"),
                    "ordering", java.util.Set.of("Parallel",
                            "Sequential"),
                    "behavior", java.util.Set.of("None", "One",
                            "All", "Complex"),
                    "processType", java.util.Set.of("None",
                            "Public", "Private"),
                    "direction", java.util.Set.of("None",
                            "Forward", "Backward", "Both"),
                    // MRR-359 / IDREF83: MultiplicityEnum
                    // string restriction preserve; Unknown
                    // is XSD-valid (own-decision block in
                    // CaseFileCompiler), Bogus/whitespace
                    // strips to the Unspecified default.
                    "multiplicity", java.util.Set.of(
                            "ZeroOrOne", "ZeroOrMore",
                            "ExactlyOne", "OneOrMore",
                            "Unspecified", "Unknown"));
    private static final Map<String, java.util.Set<String>>
            MODEL_ENUM_ELEMENTS = Map.of(
                    "gatewayDirection", java.util.Set.of(
                            "exclusiveGateway",
                            "inclusiveGateway",
                            "parallelGateway", "complexGateway",
                            "eventBasedGateway"),
                    "eventGatewayType", java.util.Set.of(
                            "eventBasedGateway"),
                    "associationDirection", java.util.Set.of(
                            "association"),
                    "itemKind", java.util.Set.of(
                            "itemDefinition"),
                    "loopType", java.util.Set.of(
                            "choreographyTask",
                            "subChoreography",
                            "callChoreography"),
                    "ordering", java.util.Set.of(
                            "adHocSubProcess"),
                    "behavior", java.util.Set.of(
                            "multiInstanceLoopCharacteristics"),
                    "processType", java.util.Set.of("process"),
                    "direction", java.util.Set.of(
                            "relationship"),
                    "multiplicity", java.util.Set.of(
                            "caseFileItem"));

    /**
     * Strip foreign-namespace governing attributes from real
     * model elements (MRR-315 / IDREF47 reopen): the validator
     * and extractor judge only the model/flowable form, but
     * the engine reads the first local-name match, so
     * {@code vendor:processRef="ghost"} before
     * {@code flowable:processRef="child"} validated clean,
     * deployed, then failed start on the ghost — governing
     * depended on DOM order. Vendor attributes are metadata
     * (MRR-314); removing them from the deploy copy makes the
     * judged governing value the one that runs, in either
     * order. Stored XML keeps the vendor metadata.
     */
    private boolean stripForeignGoverningAttributes(
            Document document) {
        boolean changed = false;
        for (Element element : XmlDom.allElements(document)) {
            if (!isModelElement(element)
                    || hasExtensionAncestor(element)) {
                continue;
            }
            List<Node> drop = new ArrayList<>();
            var attrs = element.getAttributes();
            for (int i = 0; i < attrs.getLength(); i++) {
                Node attr = attrs.item(i);
                String local = attr.getLocalName() == null
                        ? attr.getNodeName() : attr.getLocalName();
                // MRR-337 / IDREF64: a plain-only IDREF in any
                // namespace form is metadata the engine never
                // reads; strip it so DOM order/prefix cannot
                // decide governing.
                boolean plainOnlyForm =
                        PLAIN_ONLY_IDREF_ATTRIBUTES.contains(local)
                                && attr.getNamespaceURI() != null
                                && !attr.getNamespaceURI().isBlank();
                // MRR-340 / IDREF66: every MODEL-namespace
                // attribute on a model element is XSD-invalid
                // (attributeFormDefault unqualified, anyAttribute
                // ##other), whatever its local name — strip the
                // whole form, not a governing-name list. Plain
                // and flowable forms stay governing guards.
                boolean modelNamespaceForm =
                        BPMN_MODEL_NS.equals(attr.getNamespaceURI())
                                || CMMN_MODEL_NS.equals(
                                        attr.getNamespaceURI());
                // MRR-347 / IDREF71: xsi:nil (and a leftover
                // xsi:type) on a model element — no model
                // element is nillable, so nil true or false
                // fails deploy; xsi:schemaLocation and
                // xml:lang stay, vendor xsi:nil inside
                // extensionElements is lax metadata (this
                // loop already skips extension ancestry).
                boolean xsiForm = XSI_NS.equals(
                        attr.getNamespaceURI())
                        && ("nil".equals(local)
                                || "type".equals(local));
                // MRR-347: model enum attributes whose XSD
                // type is a string restriction keep
                // whiteSpace preserve — " Converging " is
                // invalid, trimming would keep it; strip a
                // non-exact value, the XSD default applies.
                boolean enumForm = (attr.getNamespaceURI()
                        == null
                        || attr.getNamespaceURI().isBlank())
                        && MODEL_ENUM_ATTRIBUTES
                                .containsKey(local)
                        && MODEL_ENUM_ELEMENTS.get(local)
                                .contains(element
                                        .getLocalName())
                        && !MODEL_ENUM_ATTRIBUTES.get(local)
                                .contains(attr.getNodeValue());
                if (xsiForm || enumForm || modelNamespaceForm
                        || (GOVERNING_ATTRIBUTES.contains(local)
                                && (!isModelAttribute(attr)
                                        || plainOnlyForm))) {
                    drop.add(attr);
                }
            }
            for (Node attr : drop) {
                element.removeAttributeNS(attr.getNamespaceURI(),
                        attr.getLocalName());
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Deploy backstop behind the validators (MRR-327 /
     * IDREF55): an element in the other model's namespace
     * outside extension/vendor metadata cannot run in this
     * document's engine, so deploy rejects it clearly instead
     * of rewriting it into a shape nothing executes.
     */
    private void rejectForeignModelElements(Document document) {
        String documentKind = documentKind(document);
        if (documentKind == null) {
            return;
        }
        for (Element element : XmlDom.allElements(document)) {
            if (foreignModelElement(element, documentKind)) {
                throw new ModelingException(
                        ErrorCodes.DEPLOY_FAILED, 422,
                        "Element '" + element.getAttribute("id")
                                + "' (" + element.getLocalName()
                                + ") is in the "
                                + ("BPMN".equals(documentKind)
                                        ? "CMMN" : "BPMN")
                                + " namespace and cannot run in a "
                                + documentKind + " model; use the "
                                + documentKind
                                + " element for this step, or "
                                + "remove it before deploying");
            }
        }
    }

    /**
     * Which model a document is, from the root namespace (or
     * the process/case element when the root carries none);
     * null when neither proves it. Governing decision shapes
     * are only valid in their own model (MRR-321/322 /
     * IDREF52).
     */
    static String documentKind(Document document) {
        Element root = document.getDocumentElement();
        if (root != null) {
            if (BPMN_MODEL_NS.equals(root.getNamespaceURI())) {
                return "BPMN";
            }
            if (CMMN_MODEL_NS.equals(root.getNamespaceURI())) {
                return "CMMN";
            }
        }
        for (Element element : XmlDom.elements(document,
                "process")) {
            if (isModelElement(element)) {
                return "BPMN";
            }
        }
        for (Element element : XmlDom.elements(document, "case")) {
            if (isModelElement(element)) {
                return "CMMN";
            }
        }
        return null;
    }

    /**
     * Task runs a delegate (notification / decision service /
     * audit sr kind) instead of its governing decision table
     * (MRR-332/334, IDREF60/62): one definition for the
     * validators, compiler and ensurer — the wrong-model
     * exemption, the compiler rewrite and the ensurer's
     * no-promote rule must agree on which tasks are delegate
     * tasks, or validate/deploy/ensure judge different
     * governing references for the same element.
     */
    static boolean delegateKind(Element element) {
        Map<String, String> sr = srReference(element);
        return blankToNull(sr.get("decisionServiceKey")) != null
                || blankToNull(sr.get("notificationKey")) != null
                || "true".equals(sr.get("auditTask"));
    }

    /**
     * Governing decision shape in the wrong model (MRR-321/322
     * / IDREF52): a BPMN decisionTask naming a table, or a
     * CMMN businessRuleTask / serviceTask type=dmn. The engine
     * of that model cannot run the shape, so validator blocks
     * clearly, compiler backstops, ensurer never ensures it.
     * Delegate sr kinds (notification/decisionService/audit)
     * keep their rewrite (IDREF26) and are not wrong-model.
     */
    static boolean wrongModelDecision(String documentKind,
            DecisionReference reference, boolean delegateKind) {
        if (documentKind == null || delegateKind) {
            return false;
        }
        boolean governing = reference.governingTableKey() != null
                || reference.conflict()
                || reference.srDecisionKey() != null;
        if ("BPMN".equals(documentKind)) {
            return "decisionTask".equals(reference.elementName())
                    && governing;
        }
        return ("businessRuleTask".equals(
                        reference.elementName()) && governing)
                || ("serviceTask".equals(reference.elementName())
                        && "dmn".equals(reference.type()));
    }

    /**
     * Governing decision shapes the engine cannot run as stored,
     * rewritten to the DMN serviceTask it does run (MRR-307/310,
     * IDREF41/48, coordinator decision): a businessRuleTask
     * editor shape (implementation and/or sr decisionKey naming
     * a decision table — the engine has no Drools) becomes
     * {@code serviceTask flowable:type="dmn"} carrying the
     * governing key in the decisionTableReferenceKey field, and
     * a {@code serviceTask type="dmn"} naming its table only in
     * the attribute gets the same field written from the
     * attribute (precedence field&gt;attr MRR-301 is executed,
     * not just declared). A decisionServiceKey / notification /
     * audit reference keeps the delegate rewrite below; a
     * conflicting dual-form attribute (MRR-309 / IDREF43)
     * blocks here as the deploy backstop behind the validators.
     * Stored XML keeps the editor form.
     */
    private boolean rewriteGoverningDecisionTasks(
            Document document) {
        boolean changed = false;
        String documentKind = documentKind(document);
        for (String localName : List.of("serviceTask",
                "businessRuleTask", "decisionTask")) {
            for (Element element : XmlDom.elements(document,
                    localName)) {
                if (!isModelElement(element)) {
                    continue;
                }
                DecisionReference reference =
                        decisionReference(element);
                boolean delegateKind = delegateKind(element);
                // MRR-321/322 / IDREF52: governing shape in the
                // wrong model blocks clearly at deploy too (the
                // validators name it first); rewriting it into
                // the other engine's shape silently ran nothing.
                if (wrongModelDecision(documentKind, reference,
                        delegateKind)) {
                    throw new ModelingException(
                            ErrorCodes.DEPLOY_FAILED, 422,
                            "Task '" + element.getAttribute("id")
                                    + "' (" + localName
                                    + ") carries a decision "
                                    + "reference that cannot run "
                                    + "in a " + documentKind
                                    + " model; use "
                                    + ("BPMN".equals(documentKind)
                                            ? "a business rule or "
                                                    + "DMN task"
                                            : "a decision task")
                                    + " for a decision table, or "
                                    + "remove the reference");
                }
                if (reference.conflict()) {
                    throw new ModelingException(
                            ErrorCodes.DEPLOY_FAILED, 422,
                            "Task '" + element.getAttribute("id")
                                    + "' carries conflicting "
                                    + "decision reference values "
                                    + "(attribute forms or "
                                    + "governing attributes "
                                    + "disagree); keep one "
                                    + "decision value before "
                                    + "deploying");
                }
                if (delegateKind) {
                    continue;
                }
                String governing = reference.governingTableKey();
                if (governing == null) {
                    continue;
                }
                boolean business = "businessRuleTask"
                        .equals(localName);
                boolean dmnService = "serviceTask".equals(localName)
                        && "dmn".equals(reference.type());
                if ("decisionTask".equals(localName)) {
                    // INT-REV-RUNTIME-1 reopen (QA1/QA2): the
                    // engine converter reads only the plain
                    // decisionRef attribute pointing at a
                    // <decision externalRef=key> declaration, or
                    // a decisionRefExpression child it evaluates
                    // to the key. flowable:decisionRef /
                    // decisionTableReferenceKey are editor forms
                    // it ignores (decisionKey null at start).
                    // Translate the governing key to the engine
                    // shape on the deploy copy; stored XML keeps
                    // the editor form.
                    changed |= rewriteDecisionTask(document, element,
                            governing);
                    continue;
                }
                if (!business && !dmnService) {
                    continue;
                }
                Element target = business
                        ? renameIfNeeded(document, element,
                                localName)
                        : element;
                // Live IDREF43 guard: plain type="dmn" is not
                // allowed on a BPMN serviceTask (engine XSD);
                // keep exactly one flowable:type form.
                removeAttributeForms(target, "type");
                target.setAttributeNS(FLOWABLE_BPMN_NS,
                        "flowable:type", "dmn");
                // MRR-328 / IDREF56: exactly one governing
                // value survives on the deploy copy — surplus
                // implementation/decisionRef forms (same value
                // guard included) must not ride along for the
                // engine or diagram to read differently.
                removeAttributeForms(target, "implementation");
                removeAttributeForms(target, "decisionRef");
                removeAttributeForms(target,
                        "decisionTableReferenceKey");
                ensureDecisionField(document, target, governing);
                changed = true;
            }
        }
        return changed;
    }

    /**
     * One CMMN decisionTask to the shape the engine runs
     * (INT-REV-RUNTIME-1 reopen): a plain governing key becomes
     * plain {@code decisionRef} pointing at a
     * {@code <decision externalRef=key>} declaration the
     * compiler ensures under definitions (the editor writes
     * that declaration itself; API/import shapes without it
     * started with decisionKey null); an expression governing
     * key becomes the {@code decisionRefExpression} child the
     * engine evaluates, and the editor's
     * {@code <decision id="${...}">} declaration — invalid
     * NCName, deploy 422 — is dropped from the deploy copy.
     * Surplus governing attribute forms never ride along
     * (MRR-328).
     */
    private boolean rewriteDecisionTask(Document document,
            Element element, String governing) {
        boolean changed = false;
        boolean expression =
                SrReferenceKeySyntax.isExpression(governing);
        for (String attr : List.of("decisionRef", "implementation",
                "decisionTableReferenceKey")) {
            if (hasAttributeForm(element, attr)) {
                removeAttributeForms(element, attr);
                changed = true;
            }
        }
        List<Element> refExpressions = XmlDom.children(element,
                "decisionRefExpression");
        if (expression) {
            // Drop the editor declaration for this expression:
            // id/externalRef carry the literal ${...}, which is
            // not a valid NCName and blocks deploy.
            Element root = document.getDocumentElement();
            if (root != null) {
                for (Element declaration : XmlDom.children(root,
                        "decision")) {
                    if (isModelElement(declaration)
                            && (governing.equals(declaration
                                            .getAttribute("id"))
                                    || governing.equals(declaration
                                            .getAttribute(
                                                    "externalRef")))) {
                        root.removeChild(declaration);
                        changed = true;
                    }
                }
            }
            boolean keep = refExpressions.size() == 1
                    && governing.equals(blankToNull(XmlDom.directText(
                            refExpressions.get(0))) == null ? null
                            : XmlDom.directText(
                                    refExpressions.get(0)).trim());
            if (!keep) {
                for (Element child : refExpressions) {
                    element.removeChild(child);
                }
                String prefix = element.getPrefix();
                String qualified = prefix == null || prefix.isBlank()
                        ? "decisionRefExpression"
                        : prefix + ":decisionRefExpression";
                Element expressionElement = document
                        .createElementNS(element.getNamespaceURI(),
                                qualified);
                expressionElement.setTextContent(governing);
                element.appendChild(expressionElement);
                changed = true;
            }
            return changed;
        }
        for (Element child : refExpressions) {
            element.removeChild(child);
            changed = true;
        }
        String declarationId = ensureDecisionDeclaration(document,
                element, governing);
        element.setAttribute("decisionRef", declarationId);
        return true;
    }

    private static boolean hasAttributeForm(Element element,
            String localName) {
        var attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String local = attr.getLocalName() == null
                    ? attr.getNodeName() : attr.getLocalName();
            if (localName.equals(local) && isModelAttribute(attr)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Id of a {@code <decision externalRef=key>} declaration
     * under definitions, creating it at the tDefinitions
     * sequence position (after case/process, before
     * extensionElements/relationship) when absent. An existing
     * declaration is reused only when id and externalRef both
     * name the key; a colliding id (another element, or a
     * declaration for a different key) gets a derived id so
     * the deploy copy stays xs:ID-unique and no user
     * declaration is overwritten.
     */
    private String ensureDecisionDeclaration(Document document,
            Element task, String key) {
        Element root = document.getDocumentElement();
        java.util.Set<String> takenIds = new java.util.HashSet<>();
        for (Element element : XmlDom.allElements(document)) {
            String id = element.getAttribute("id");
            if (id != null && !id.isBlank()) {
                takenIds.add(id);
            }
        }
        if (root != null) {
            for (Element declaration : XmlDom.children(root,
                    "decision")) {
                if (isModelElement(declaration)
                        && key.equals(declaration
                                .getAttribute("externalRef"))
                        && isNcName(declaration.getAttribute("id"))) {
                    return declaration.getAttribute("id");
                }
            }
        }
        String id = key;
        if (!isNcName(id) || takenIds.contains(id)) {
            id = key.replaceAll("[^A-Za-z0-9_.-]", "_")
                    + "Decision";
            if (!isNcName(id)) {
                id = "decision" + id;
            }
            int suffix = 2;
            String candidate = id;
            while (takenIds.contains(candidate)) {
                candidate = id + suffix++;
            }
            id = candidate;
        }
        String prefix = task.getPrefix();
        String qualified = prefix == null || prefix.isBlank()
                ? "decision" : prefix + ":decision";
        Element declaration = document.createElementNS(
                task.getNamespaceURI(), qualified);
        declaration.setAttribute("id", id);
        declaration.setAttribute("name", key);
        declaration.setAttribute("externalRef", key);
        if (root == null) {
            return id;
        }
        Element before = null;
        for (Element child : XmlDom.children(root, null)) {
            String local = child.getLocalName();
            boolean own = child.getNamespaceURI() == null
                    || child.getNamespaceURI().isBlank()
                    || CMMN_MODEL_NS.equals(child.getNamespaceURI());
            if (!own || !java.util.Set.of("import",
                    "caseFileItemDefinition", "case", "process",
                    "decision", "documentation").contains(local)) {
                before = child;
                break;
            }
        }
        if (before == null) {
            root.appendChild(declaration);
        } else {
            root.insertBefore(declaration, before);
        }
        return id;
    }

    /** Drop every plain/flowable form of one attribute. */
    private static void removeAttributeForms(Element element,
                                             String localName) {
        List<Node> drop = new ArrayList<>();
        var attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String local = attr.getLocalName() == null
                    ? attr.getNodeName() : attr.getLocalName();
            if (localName.equals(local) && isModelAttribute(attr)) {
                drop.add(attr);
            }
        }
        for (Node attr : drop) {
            if (attr.getNamespaceURI() != null) {
                element.removeAttributeNS(attr.getNamespaceURI(),
                        attr.getLocalName());
            } else {
                element.removeAttribute(attr.getNodeName());
            }
        }
    }

    /**
     * The decisionTableReferenceKey field the DMN serviceTask
     * engine reads, written once with the governing key; other
     * extension elements (sr:reference) stay untouched.
     */
    private void ensureDecisionField(Document document,
                                     Element target, String key) {
        Element extensions = null;
        for (Element child : XmlDom.children(target,
                "extensionElements")) {
            if (isModelElement(child)) {
                extensions = child;
                break;
            }
        }
        if (extensions == null) {
            String prefix = target.getPrefix();
            String qualified = prefix == null || prefix.isBlank()
                    ? "extensionElements"
                    : prefix + ":extensionElements";
            extensions = document.createElementNS(
                    target.getNamespaceURI(), qualified);
            target.insertBefore(extensions,
                    target.getFirstChild());
        }
        removeFieldExtensions(target, "decisionTableReferenceKey");
        Element field = document.createElementNS(FLOWABLE_BPMN_NS,
                "flowable:field");
        field.setAttribute("name", "decisionTableReferenceKey");
        Element string = document.createElementNS(FLOWABLE_BPMN_NS,
                "flowable:string");
        string.setTextContent(key);
        field.appendChild(string);
        extensions.appendChild(field);
    }

    /**
     * CMMN processTask fallback, tenant-aware (MRR-285 /
     * IDREF28, security): the editor always writes
     * {@code flowable:fallbackToDefaultTenant="true"} so a child
     * process deployed in the blank tenant resolves from a case
     * running under the explicit "default" tenant (IDREF24).
     * Outside the default tenant that same flag would let a case
     * run a child process that only exists in the default tenant
     * — a cross-tenant leak (§7.4 fail-closed) — so injection
     * happens only for the default tenant, and an explicit
     * {@code true} (namespaced, prefixed or unqualified) in any
     * other tenant is normalised to {@code false}: the child
     * must resolve in the case's own tenant, and the validator
     * blocks the deploy clearly when it does not exist there.
     * An explicit {@code false} is the modeller's choice and is
     * recognised in every attribute form, including unqualified.
     */
    private boolean ensureProcessTaskFallback(Document document,
                                              String tenantId) {
        boolean defaultTenant = tenantId == null
                || tenantId.isBlank()
                || com.example.spike.modeling.domain.ModelingDefaults
                        .DEFAULT_TENANT.equals(tenantId);
        boolean changed = false;
        for (Element element
                : XmlDom.elements(document, "processTask")) {
            if (!isModelElement(element)
                    || hasExtensionAncestor(element)) {
                continue;
            }
            changed |= rewriteProcessRefExpression(document, element);
            String existing = fallbackValue(element);
            if (defaultTenant) {
                if (existing == null) {
                    element.setAttributeNS(FLOWABLE_CMMN_NS,
                            "flowable:fallbackToDefaultTenant",
                            "true");
                    changed = true;
                }
            } else if ("true".equalsIgnoreCase(
                    existing == null ? "" : existing.trim())) {
                // Fail closed: drop every form, write one false.
                element.removeAttributeNS(FLOWABLE_CMMN_NS,
                        "fallbackToDefaultTenant");
                element.removeAttribute(
                        "flowable:fallbackToDefaultTenant");
                element.removeAttribute("fallbackToDefaultTenant");
                element.setAttributeNS(FLOWABLE_CMMN_NS,
                        "flowable:fallbackToDefaultTenant",
                        "false");
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Process reference one processTask carries, every shape
     * (MRR-298/299 / IDREF34): {@code processRef} attribute in any
     * form (plain, prefixed, namespaced) and/or the standard
     * engine/import {@code processRefExpression} child. One
     * extractor for validator and compiler so the governing value
     * judged at validate is the one deploy runs: the child when
     * present, else the attribute; two shapes (or two attribute
     * forms, or two children) naming different values are a
     * conflict, never first/last-wins by DOM order.
     */
    record ProcessReference(String governing, boolean conflict,
                            boolean hasAttribute, boolean hasChild) {
    }

    static ProcessReference processReference(Element element) {
        java.util.Set<String> attrValues = new java.util.LinkedHashSet<>();
        var attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String local = attr.getLocalName() == null
                    ? attr.getNodeName() : attr.getLocalName();
            // MRR-314 / IDREF47: a foreign-namespace processRef
            // is vendor metadata, not the governing reference.
            if ("processRef".equals(local)
                    && isModelAttribute(attr)) {
                String value = blankToNull(attr.getNodeValue());
                if (value != null) {
                    attrValues.add(value.trim());
                }
            }
        }
        java.util.Set<String> childValues =
                new java.util.LinkedHashSet<>();
        for (Element child : XmlDom.children(element,
                "processRefExpression")) {
            if (!isModelElement(child)) {
                continue;
            }
            // MRR-356 / IDREF80: processRefExpression is
            // mixed-content; documentation text is not
            // part of the governing key the validator
            // judges or the compiler keeps.
            String value = blankToNull(
                    XmlDom.directText(child));
            if (value != null) {
                childValues.add(value.trim());
            }
        }
        java.util.Set<String> all = new java.util.LinkedHashSet<>();
        all.addAll(attrValues);
        all.addAll(childValues);
        String governing = childValues.size() == 1
                ? childValues.iterator().next()
                : attrValues.size() == 1
                        ? attrValues.iterator().next() : null;
        return new ProcessReference(governing, all.size() > 1,
                !attrValues.isEmpty(), !childValues.isEmpty());
    }

    /**
     * A processRef expression (MRR-290/298/299 / IDREF30/34): the
     * editor and API carry {@code processRef="${childKey}"}, but
     * the CMMN engine looks that up as a literal process key — the
     * shape it evaluates is the {@code processRefExpression}
     * child element (mutually exclusive with processRef). Rewrite
     * at deploy like the sr task kinds; stored XML keeps the
     * editor form. A native child needs no rewrite; attr + child
     * naming the same value drops the redundant shape the engine
     * does not read; conflicting shapes block clearly instead of
     * deploying whichever the engine happens to pick.
     */
    private boolean rewriteProcessRefExpression(Document document,
            Element element) {
        ProcessReference reference = processReference(element);
        if (reference.conflict()) {
            throw new ModelingException(ErrorCodes.DEPLOY_FAILED, 422,
                    "Process task '" + element.getAttribute("id")
                            + "' carries conflicting processRef "
                            + "values (attribute and/or "
                            + "processRefExpression child); keep one "
                            + "process reference before deploying");
        }
        String processRef = reference.governing();
        if (processRef == null) {
            return false;
        }
        boolean expression =
                SrReferenceKeySyntax.isExpression(processRef);
        if (reference.hasAttribute() && reference.hasChild()) {
            // Same value in both shapes: keep the one the engine
            // reads (child for an expression, attribute for a
            // plain key), drop the other.
            if (expression) {
                removeProcessRefAttributes(element);
            } else {
                for (Element child : XmlDom.children(element,
                        "processRefExpression")) {
                    element.removeChild(child);
                }
            }
            return true;
        }
        if (!expression || reference.hasChild()) {
            return false;
        }
        removeProcessRefAttributes(element);
        String prefix = element.getPrefix();
        String qualified = prefix == null || prefix.isBlank()
                ? "processRefExpression"
                : prefix + ":processRefExpression";
        Element expressionElement = document.createElementNS(
                element.getNamespaceURI(), qualified);
        expressionElement.setTextContent(processRef);
        element.appendChild(expressionElement);
        return true;
    }

    private static void removeProcessRefAttributes(Element element) {
        removeAttributeForms(element, "processRef");
    }

    /** fallbackToDefaultTenant in any attribute form, or null. */
    private static String fallbackValue(Element element) {
        if (element.hasAttributeNS(FLOWABLE_CMMN_NS,
                "fallbackToDefaultTenant")) {
            return element.getAttributeNS(FLOWABLE_CMMN_NS,
                    "fallbackToDefaultTenant");
        }
        if (element.hasAttribute(
                "flowable:fallbackToDefaultTenant")) {
            return element.getAttribute(
                    "flowable:fallbackToDefaultTenant");
        }
        if (element.hasAttribute("fallbackToDefaultTenant")) {
            return element.getAttribute("fallbackToDefaultTenant");
        }
        return null;
    }

    /**
     * Defense behind the validators (W2-BPMN-REV-IDREF22): an
     * sr notification/decision/audit reference on an element the
     * compiler does not rewrite would deploy and silently never
     * run, so deploy rejects it clearly instead. Other
     * sr:reference attributes (formKey, slaKey, ...) on those
     * elements are editor metadata and stay valid.
     */
    private void rejectUnsupportedSrElements(Document document) {
        for (Element element : XmlDom.allElements(document)) {
            if (!isModelElement(element)
                    || hasExtensionAncestor(element)) {
                continue;
            }
            // MRR-289 / IDREF29: conflicting duplicate sr:reference
            // attributes must never resolve first-wins at deploy.
            List<String> conflicts = srReferenceConflicts(element);
            if (!conflicts.isEmpty()) {
                throw new ModelingException(ErrorCodes.DEPLOY_FAILED,
                        422, "Task '" + element.getAttribute("id")
                                + "' carries conflicting sr:reference"
                                + " values for '"
                                + String.join("', '", conflicts)
                                + "'; keep one value per attribute"
                                + " before deploying");
            }
            String localName = element.getLocalName();
            if (localName == null
                    || TASK_ELEMENTS.contains(localName)) {
                continue;
            }
            Map<String, String> reference = srReference(element);
            if (blankToNull(reference.get("notificationKey")) == null
                    && blankToNull(reference.get(
                            "decisionServiceKey")) == null
                    && !"true".equals(reference.get("auditTask"))) {
                continue;
            }
            throw new ModelingException(ErrorCodes.DEPLOY_FAILED,
                    422, "Task '" + element.getAttribute("id")
                            + "' (" + localName + ") carries a "
                            + "notification/decision/audit reference "
                            + "that cannot run on this element; move "
                            + "the reference to a service, send, "
                            + "decision or audit task, or remove it");
        }
    }

    private Element renameIfNeeded(Document document, Element element,
                                   String localName) {
        boolean cmmn = isCmmn(document, element);
        String renamed = switch (localName) {
            // IDREF26: a delegate on a BPMN generic task never
            // runs, so BPMN task/decisionTask rewrite to the
            // serviceTask the engine executes; CMMN runs the
            // delegate on its generic task.
            case "task" -> cmmn ? null : "serviceTask";
            case "decisionTask" -> cmmn ? "task" : "serviceTask";
            case "businessRuleTask", "sendTask" -> "serviceTask";
            default -> null;
        };
        if (renamed == null) {
            return element;
        }
        String prefix = element.getPrefix();
        String qualified = prefix == null || prefix.isBlank()
                ? renamed : prefix + ":" + renamed;
        Element copy = document.createElementNS(
                element.getNamespaceURI(), qualified);
        NamedNodeMap attributes = element.getAttributes();
        for (int i = 0; i < attributes.getLength(); i++) {
            Node attribute = attributes.item(i);
            if (attribute.getNamespaceURI() != null) {
                copy.setAttributeNS(attribute.getNamespaceURI(),
                        attribute.getNodeName(),
                        attribute.getNodeValue());
            } else {
                copy.setAttribute(attribute.getNodeName(),
                        attribute.getNodeValue());
            }
        }
        // Decision-task-only attrs do not belong on a generic task.
        copy.removeAttribute("decisionRef");
        copy.removeAttributeNS(FLOWABLE_CMMN_NS,
                "decisionTableReferenceKey");
        copy.removeAttribute("implementation");
        while (element.hasChildNodes()) {
            copy.appendChild(element.getFirstChild());
        }
        element.getParentNode().replaceChild(copy, element);
        return copy;
    }

    private static boolean isCmmn(Document document,
                                  Element element) {
        String namespace = element.getNamespaceURI();
        if (namespace == null && document.getDocumentElement() != null) {
            namespace = document.getDocumentElement()
                    .getNamespaceURI();
        }
        return CMMN_MODEL_NS.equals(namespace);
    }

    private void removeFieldExtensions(Element element, String field) {
        // MRR-320 / IDREF51: only the model extensionElements
        // and model/flowable fields are the engine's; a field
        // in vendor extensionElements is metadata to keep.
        for (Element extensions
                : XmlDom.children(element, "extensionElements")) {
            if (!isModelElement(extensions)) {
                continue;
            }
            for (Element child
                    : XmlDom.children(extensions, "field")) {
                if (!isModelElement(child)
                        && !FLOWABLE_BPMN_NS.equals(
                                child.getNamespaceURI())
                        && !FLOWABLE_CMMN_NS.equals(
                                child.getNamespaceURI())) {
                    continue;
                }
                if (field.equals(child.getAttribute("name"))) {
                    extensions.removeChild(child);
                }
            }
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /**
     * sr:reference attributes of one element, merged across every
     * sr:reference the element carries (MRR-288 / IDREF29): the
     * editor writes one reference, but imported XML may split the
     * attributes over several — first-wins silently dropped the
     * second reference's notification/decision/audit kind in the
     * validator, compiler, ensurer and runtime alike. This parser
     * is the one shared source for validator/compiler/ensurer;
     * the runtime mirror is {@code SrReference.fromBpmn/fromCmmn}.
     * A blank duplicate never overrides a real value; the same
     * attribute with two different non-blank values is a conflict
     * ({@link #srReferenceConflicts}) the validators and compiler
     * block clearly instead of picking a winner.
     */
    static Map<String, String> srReference(Element element) {
        return parseSrReferences(element).attributes();
    }

    /** Attributes carrying conflicting non-blank duplicate values. */
    static List<String> srReferenceConflicts(Element element) {
        return parseSrReferences(element).conflicts();
    }

    private record ParsedSrReference(Map<String, String> attributes,
                                     List<String> conflicts) {
    }

    private static ParsedSrReference parseSrReferences(
            Element element) {
        Map<String, String> attributes =
                new java.util.LinkedHashMap<>();
        List<String> conflicts = new ArrayList<>();
        for (Element extensions
                : XmlDom.children(element, "extensionElements")) {
            // MRR-320 / IDREF51: sr:reference inside vendor
            // extensionElements is metadata, not governing.
            if (!isModelElement(extensions)) {
                continue;
            }
            for (Element child : XmlDom.children(extensions, null)) {
                if (!"reference".equals(child.getLocalName())) {
                    continue;
                }
                String prefix = child.getPrefix();
                String namespace = child.getNamespaceURI();
                if (!"sr".equals(prefix) && (namespace == null
                        || !(namespace.endsWith("/sr")
                        || namespace.endsWith(":sr")
                        || namespace.endsWith("/service-registry")))) {
                    continue;
                }
                NamedNodeMap attrs = child.getAttributes();
                for (int i = 0; i < attrs.getLength(); i++) {
                    Node attr = attrs.item(i);
                    // MRR-305 / IDREF39: a namespace declaration
                    // (xmlns:sr="...") is not a reference
                    // attribute — two references declaring xmlns:sr
                    // with different URIs are both valid and must
                    // not conflict on the name 'sr'. Values are
                    // trimmed so a padded key merges with its
                    // plain twin at every layer (runtime mirror
                    // SrReference does the same).
                    if ("http://www.w3.org/2000/xmlns/"
                            .equals(attr.getNamespaceURI())
                            || "xmlns".equals(attr.getNodeName())
                            || attr.getNodeName()
                                    .startsWith("xmlns:")) {
                        continue;
                    }
                    String name = attr.getLocalName() == null
                            ? attr.getNodeName() : attr.getLocalName();
                    String value = attr.getNodeValue() == null
                            ? null : attr.getNodeValue().trim();
                    String existing = attributes.get(name);
                    if (existing == null
                            || (existing.isBlank()
                                    && value != null
                                    && !value.isBlank())) {
                        attributes.put(name, value);
                    } else if (value != null && !value.isBlank()
                            && !existing.isBlank()
                            && !existing.equals(value)
                            && !conflicts.contains(name)) {
                        conflicts.add(name);
                    }
                }
            }
        }
        return new ParsedSrReference(attributes, conflicts);
    }

    /**
     * Decision reference one XML element carries, with the
     * governing table key decided by the XML element the engine
     * runs — never by the graph type (MRR-300/301/302 /
     * IDREF35/36). One extractor for validator and ensurer, one
     * precedence: a {@code serviceTask flowable:type="dmn"} is
     * governed by its decisionTableReferenceKey field, then the
     * attribute (a stale/ghost attribute never blocks a real
     * field); a {@code businessRuleTask} by field, attribute,
     * implementation, then sr decisionKey (the editor shape);
     * a CMMN {@code decisionTask} by decisionRef /
     * decisionTableReferenceKey. An sr decisionKey on a plain
     * serviceTask (or any other element) is metadata, not a
     * governing reference. Duplicate fields naming different
     * tables conflict instead of first/last-wins.
     */
    record DecisionReference(String elementName, String type,
                             String governingTableKey,
                             String srDecisionKey,
                             String decisionServiceKey,
                             boolean fieldConflict,
                             boolean conflict) {

        /** Element whose decision reference the engine runs. */
        boolean governingElement() {
            return governingTableKey != null || conflict;
        }
    }

    static DecisionReference decisionReference(Element element) {
        String elementName = element.getLocalName();
        if (!isModelElement(element)
                || hasExtensionAncestor(element)) {
            // MRR-314/320 / IDREF47/51: vendor-extension element
            // sharing a task local name, and any task nested in
            // extensionElements, is metadata — no governing
            // key, no sr keys for ensurer/compiler to act on.
            return new DecisionReference(elementName, null, null,
                    null, null, false, false);
        }
        Map<String, String> sr = srReference(element);
        String srDecisionKey = blankToNull(sr.get("decisionKey"));
        String serviceKey = blankToNull(sr.get("decisionServiceKey"));
        // MRR-309 / IDREF43: every plain/flowable form of one
        // attribute must agree — two forms naming different
        // values conflict instead of last-wins by DOM order
        // (the engine reads its namespaced form, so validate
        // could judge a different key than the one that runs).
        // Foreign-namespace attributes are vendor metadata.
        Map<String, java.util.Set<String>> attrValues =
                new java.util.HashMap<>();
        var attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String local = attr.getLocalName() == null
                    ? attr.getNodeName() : attr.getLocalName();
            String value = blankToNull(attr.getNodeValue());
            if (value == null || !isModelAttribute(attr)) {
                continue;
            }
            switch (local) {
                case "type", "decisionTableReferenceKey",
                        "implementation", "decisionRef" ->
                        attrValues.computeIfAbsent(local,
                                k -> new java.util.LinkedHashSet<>())
                                .add(value.trim());
                default -> {
                }
            }
        }
        boolean attrConflict = attrValues.values().stream()
                .anyMatch(values -> values.size() > 1);
        java.util.function.Function<String, String> single =
                name -> {
                    var values = attrValues.get(name);
                    return values != null && values.size() == 1
                            ? values.iterator().next() : null;
                };
        String type = single.apply("type");
        String tableAttr = single.apply("decisionTableReferenceKey");
        String implementation = single.apply("implementation");
        String decisionRef = single.apply("decisionRef");
        java.util.Set<String> fieldValues =
                new java.util.LinkedHashSet<>();
        for (Element extensions : XmlDom.children(element,
                "extensionElements")) {
            if (!isModelElement(extensions)) {
                continue;
            }
            for (Element field : XmlDom.children(extensions,
                    "field")) {
                if (!isModelElement(field)
                        && !FLOWABLE_BPMN_NS.equals(
                                field.getNamespaceURI())
                        && !FLOWABLE_CMMN_NS.equals(
                                field.getNamespaceURI())) {
                    continue;
                }
                if ("decisionTableReferenceKey".equals(
                        field.getAttribute("name"))) {
                    String value = blankToNull(
                            XmlDom.childText(field, "string"));
                    if (value != null) {
                        fieldValues.add(value.trim());
                    }
                }
            }
        }
        boolean fieldConflict = fieldValues.size() > 1;
        String fieldKey = fieldValues.size() == 1
                ? fieldValues.iterator().next() : null;
        // INT-REV-RUNTIME-1 reopen (QA1/QA2): the CMMN engine
        // reads only the plain decisionRef attribute, and its
        // value is the id of a <decision> declaration whose
        // externalRef is the DMN key it executes
        // (DecisionTaskActivityBehavior: decisionKey =
        // decision.externalRef, else the decisionRefExpression
        // child value). flowable:decisionRef and the
        // decisionTableReferenceKey attribute are editor forms
        // the converter ignores — normalising to them started
        // every direct decisionTask with decisionKey null.
        // Governing key therefore resolves decisionRef through
        // the declaration when one exists, and a native
        // decisionRefExpression child governs like
        // processRefExpression (MRR-298).
        String effectiveDecisionRef = decisionRef;
        String refExpression = null;
        boolean refExpressionConflict = false;
        if ("decisionTask".equals(elementName)) {
            if (decisionRef != null) {
                String externalRef = decisionDeclarationExternalRef(
                        element, decisionRef);
                if (externalRef != null) {
                    effectiveDecisionRef = externalRef;
                }
            }
            java.util.Set<String> childValues =
                    new java.util.LinkedHashSet<>();
            for (Element child : XmlDom.children(element,
                    "decisionRefExpression")) {
                if (!isModelElement(child)) {
                    continue;
                }
                String value = blankToNull(
                        XmlDom.directText(child));
                if (value != null) {
                    childValues.add(value.trim());
                }
            }
            refExpressionConflict = childValues.size() > 1;
            refExpression = childValues.size() == 1
                    ? childValues.iterator().next() : null;
        }
        // MRR-317/318 / IDREF50: governing attributes of
        // different names naming different tables conflict —
        // silent precedence ran a different decision than the
        // diagram/graph showed. Field>attr of the same local
        // name keeps its declared precedence (MRR-301, guard
        // attr-ghost-with-real-field), so the field/attr pair
        // enters as one value; implementation, decisionRef,
        // table attribute and sr decisionKey must all agree
        // with it when present.
        String fieldOrAttr = fieldKey != null ? fieldKey
                : tableAttr;
        // MRR-328 / IDREF56: every governing attribute present
        // on a decision element enters the cross-check,
        // whatever the element — serviceTask type=dmn field vs
        // implementation and businessRuleTask decisionRef vs
        // implementation previously resolved by silent
        // precedence. A plain serviceTask keeps sr decisionKey
        // as metadata (MRR-302), so only the dmn shape (and
        // business/decision tasks) cross-check.
        boolean decisionElement = "businessRuleTask"
                        .equals(elementName)
                || "decisionTask".equals(elementName)
                || ("serviceTask".equals(elementName)
                        && "dmn".equals(type));
        java.util.Set<String> crossValues =
                new java.util.LinkedHashSet<>();
        if (decisionElement) {
            addIfPresent(crossValues, fieldOrAttr);
            addIfPresent(crossValues, effectiveDecisionRef);
            addIfPresent(crossValues, implementation);
            addIfPresent(crossValues, refExpression);
            addIfPresent(crossValues, srDecisionKey);
        }
        boolean crossConflict = crossValues.size() > 1
                || refExpressionConflict;
        String governing = null;
        if (!attrConflict && !fieldConflict && !crossConflict
                && decisionElement) {
            // All present forms agree (cross-check above), so
            // any one is the governing key — including an
            // implementation-only or decisionRef-only shape.
            // sr decisionKey alone governs only the
            // businessRuleTask editor shape (MRR-307); a
            // serviceTask type=dmn / decisionTask naming its
            // table only in sr is still missing its field /
            // decisionRef (MRR-295/323, REG-RUNTIME2).
            governing = fieldOrAttr != null ? fieldOrAttr
                    : effectiveDecisionRef != null
                            ? effectiveDecisionRef
                            : implementation != null
                                    ? implementation
                                    : refExpression != null
                                            ? refExpression
                                            : "businessRuleTask".equals(
                                                    elementName)
                                                    ? srDecisionKey
                                                    : null;
        }
        return new DecisionReference(elementName, type, governing,
                srDecisionKey == null ? null : srDecisionKey.trim(),
                serviceKey == null ? null : serviceKey.trim(),
                fieldConflict,
                fieldConflict || attrConflict || crossConflict);
    }

    /**
     * externalRef of the {@code <decision id=decisionRef>}
     * declaration under definitions, or null when there is no
     * such declaration / it carries no externalRef (the editor
     * shape without a declaration, which the compiler completes
     * on the deploy copy). Only a model-element declaration
     * directly under definitions counts — that is where the
     * converter registers decisions.
     */
    private static String decisionDeclarationExternalRef(
            Element element, String decisionRef) {
        Element declaration = decisionDeclaration(
                element.getOwnerDocument(), decisionRef);
        if (declaration == null) {
            return null;
        }
        String externalRef = blankToNull(
                declaration.getAttribute("externalRef"));
        return externalRef == null ? null : externalRef.trim();
    }

    private static Element decisionDeclaration(Document document,
            String id) {
        if (document == null || id == null) {
            return null;
        }
        Element root = document.getDocumentElement();
        if (root == null) {
            return null;
        }
        for (Element child : XmlDom.children(root, "decision")) {
            if (isModelElement(child)
                    && id.equals(child.getAttribute("id"))) {
                return child;
            }
        }
        return null;
    }

    private static void addIfPresent(java.util.Set<String> values,
                                     String value) {
        if (value != null && !value.isBlank()) {
            values.add(value.trim());
        }
    }
}
