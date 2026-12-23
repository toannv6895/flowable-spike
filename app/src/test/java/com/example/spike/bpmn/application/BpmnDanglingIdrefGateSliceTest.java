package com.example.spike.bpmn.application;

import com.example.spike.engineshared.application.ModelTypeTaskCompiler;

import com.example.spike.engineshared.application.Step7cDevAFakes;

import com.example.spike.engineshared.api.EngineDefinitionReader;

import com.example.spike.engineshared.api.XmlInspector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionEntity;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionRepository;
import com.example.spike.notification.infrastructure.persistence.NotificationDefinitionEntity;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.notification.infrastructure.persistence.NotificationDefinitionRepository;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * GEN-W1B-1 gate slice (wave-2 readiness condition 4, §7.1
 * validate ⇔ deployable, error-dictionary ERR-002): a dangling XML
 * IDREF must fail validate, because deploy fails on it. The original
 * sequenceFlow targetRef case is already caught on the wave-2 tree;
 * the same class still slipped through for lane flowNodeRef,
 * message/signal event definitions, dataObjectReference and
 * association refs (live probe 2026-12-21: validate valid=true,
 * deploy 422). Refs the engine tolerates at deploy (incoming,
 * errorRef, escalationRef, dataStoreRef, messageFlow) are NOT
 * blocked here — blocking a deployable model would break §7.1 in
 * the other direction.
 */
class BpmnDanglingIdrefGateSliceTest {

    private final BpmnValidator validator =
            new BpmnValidator(new XmlInspector());
    private final ObjectMapper mapper = new ObjectMapper();

    private static final String FLOWS =
            "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                    + "targetRef=\"review\"/>"
                    + "<sequenceFlow id=\"f2\" sourceRef=\"review\" "
                    + "targetRef=\"end\"/>";
    private static final String NODES =
            "<startEvent id=\"start\"/>"
                    + "<userTask id=\"review\" "
                    + "flowable:assignee=\"olivia\"/>"
                    + "<endEvent id=\"end\"/>";

    private List<ValidationProblem> validateXmlOnly(String key,
            String definitionsExtra, String processInner)
            throws Exception {
        String xml = "<?xml version=\"1.0\"?>"
                + "<definitions "
                + "xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + "xmlns:sr=\"http://example.org/sr\" "
                + "targetNamespace=\"http://example.org/army\">"
                + definitionsExtra
                + "<process id=\"" + key + "\" isExecutable=\"true\">"
                + processInner + "</process></definitions>";
        return validator.validateProblems("default", key,
                mapper.readTree("{\"nodes\":[],\"edges\":[]}"), xml);
    }

    private List<ValidationProblem> validateDefinitions(String key,
            String definitionsExtra, String processes) throws Exception {
        String xml = "<?xml version=\"1.0\"?>"
                + "<definitions "
                + "xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + "xmlns:tns=\"http://example.org/army\" "
                + "targetNamespace=\"http://example.org/army\">"
                + definitionsExtra + processes + "</definitions>";
        return validator.validateProblems("default", key,
                mapper.readTree("{\"nodes\":[],\"edges\":[]}"), xml);
    }

    private static String process(String key, String inner) {
        return "<process id=\"" + key + "\" isExecutable=\"true\">"
                + inner + "</process>";
    }

    private static final String OTHER_PROCESS = process("otherProc",
            "<startEvent id=\"start2\"/>"
                    + "<userTask id=\"otherTask\" "
                    + "flowable:assignee=\"olivia\"/>"
                    + "<endEvent id=\"end2\"/>"
                    + "<sequenceFlow id=\"g1\" sourceRef=\"start2\" "
                    + "targetRef=\"otherTask\"/>"
                    + "<sequenceFlow id=\"g2\" sourceRef=\"otherTask\" "
                    + "targetRef=\"end2\"/>"
                    + "<dataObject id=\"dataB\" name=\"DataB\"/>");

    private static boolean hasError(List<ValidationProblem> problems,
            String id) {
        return problems.stream().anyMatch(problem ->
                id.equals(problem.id()) && problem.isError());
    }

    private static boolean anyError(List<ValidationProblem> problems) {
        return problems.stream().anyMatch(ValidationProblem::isError);
    }

    @Test
    void danglingSequenceFlowTargetRefIsError() throws Exception {
        var problems = validateXmlOnly("gateDanglingTarget", "",
                NODES + FLOWS.replace("targetRef=\"end\"",
                        "targetRef=\"missingEnd\""));
        assertThat(hasError(problems,
                ProblemIds.BPMN_EDGE_TARGET_UNKNOWN)).isTrue();
    }

    @Test
    void danglingSequenceFlowSourceRefIsError() throws Exception {
        var problems = validateXmlOnly("gateDanglingSource", "",
                NODES + FLOWS.replace("sourceRef=\"review\"",
                        "sourceRef=\"missingSrc\""));
        assertThat(hasError(problems,
                ProblemIds.BPMN_EDGE_SOURCE_UNKNOWN)).isTrue();
    }

    @Test
    void danglingLaneFlowNodeRefIsError() throws Exception {
        var problems = validateXmlOnly("gateDanglingLane", "",
                "<laneSet id=\"ls1\"><lane id=\"lane1\">"
                        + "<flowNodeRef>missingNode</flowNodeRef>"
                        + "</lane></laneSet>" + NODES + FLOWS);
        assertThat(hasError(problems,
                ProblemIds.BPMN_REFERENCE_NOT_FOUND)).isTrue();
    }

    @Test
    void danglingMessageRefIsError() throws Exception {
        var problems = validateXmlOnly("gateDanglingMessage", "",
                NODES.replace("<startEvent id=\"start\"/>",
                        "<startEvent id=\"start\">"
                                + "<messageEventDefinition "
                                + "messageRef=\"missingMsg\"/>"
                                + "</startEvent>") + FLOWS);
        assertThat(hasError(problems,
                ProblemIds.BPMN_REFERENCE_NOT_FOUND)).isTrue();
    }

    @Test
    void danglingSignalRefIsError() throws Exception {
        var problems = validateXmlOnly("gateDanglingSignal", "",
                NODES.replace("<startEvent id=\"start\"/>",
                        "<startEvent id=\"start\">"
                                + "<signalEventDefinition "
                                + "signalRef=\"missingSig\"/>"
                                + "</startEvent>") + FLOWS);
        assertThat(hasError(problems,
                ProblemIds.BPMN_REFERENCE_NOT_FOUND)).isTrue();
    }

    @Test
    void danglingDataObjectRefIsError() throws Exception {
        var problems = validateXmlOnly("gateDanglingData", "",
                "<dataObjectReference id=\"dor1\" "
                        + "dataObjectRef=\"missingData\"/>"
                        + NODES + FLOWS);
        assertThat(hasError(problems,
                ProblemIds.BPMN_REFERENCE_NOT_FOUND)).isTrue();
    }

    @Test
    void danglingAssociationTargetRefIsError() throws Exception {
        var problems = validateXmlOnly("gateDanglingAssoc", "",
                "<textAnnotation id=\"ta1\"><text>note</text>"
                        + "</textAnnotation>"
                        + "<association id=\"a1\" sourceRef=\"review\" "
                        + "targetRef=\"missingAnno\"/>"
                        + NODES + FLOWS);
        assertThat(hasError(problems,
                ProblemIds.BPMN_REFERENCE_NOT_FOUND)).isTrue();
    }

    @Test
    void definedReferencesAndValidLaneStayValid() throws Exception {
        var problems = validateXmlOnly("gateDefinedRefs",
                "<message id=\"msg1\" name=\"go\"/>"
                        + "<signal id=\"sig1\" name=\"go\"/>",
                "<laneSet id=\"ls1\"><lane id=\"lane1\">"
                        + "<flowNodeRef>start</flowNodeRef>"
                        + "<flowNodeRef>review</flowNodeRef>"
                        + "<flowNodeRef>end</flowNodeRef>"
                        + "</lane></laneSet>"
                        + "<dataObject id=\"data1\" name=\"data1\"/>"
                        + "<dataObjectReference id=\"dor1\" "
                        + "dataObjectRef=\"data1\"/>"
                        + NODES.replace("<startEvent id=\"start\"/>",
                                "<startEvent id=\"start\">"
                                        + "<messageEventDefinition "
                                        + "messageRef=\"msg1\"/>"
                                        + "</startEvent>")
                        + FLOWS
                        // Artifacts after flow elements: the old
                        // fixture order fails deploy on the engine
                        // XSD (REV-IDREF6 probe 2026-12-22).
                        + "<textAnnotation id=\"ta1\"><text>note</text>"
                        + "</textAnnotation>"
                        + "<association id=\"a1\" sourceRef=\"review\" "
                        + "targetRef=\"ta1\"/>");
        assertThat(anyError(problems))
                .as("defined refs must not be blocked: %s", problems)
                .isFalse();
    }

    @Test
    void plainValidModelStaysValid() throws Exception {
        var problems = validateXmlOnly("gatePlainValid", "",
                NODES + FLOWS);
        assertThat(anyError(problems))
                .as("valid model must stay valid: %s", problems)
                .isFalse();
    }

    // --- IDREF cluster 2026-12-21 (REV-IDREF1/2/3 + DATAOBJ-NAME) ---

    @Test
    void laneListingExistingDataAndAnnotationStaysValid()
            throws Exception {
        // Editor geometry puts data nodes in a lane and emits
        // flowNodeRef to them; the engine deploys/starts that
        // (probe 2026-12-21), so validate must not block an
        // existing element — only a dangling ref is an error.
        var problems = validateXmlOnly("clusterLaneData",
                "<dataStore id=\"store1\" name=\"Kho\"/>",
                "<laneSet id=\"ls1\"><lane id=\"lane1\">"
                        + "<flowNodeRef>start</flowNodeRef>"
                        + "<flowNodeRef>review</flowNodeRef>"
                        + "<flowNodeRef>end</flowNodeRef>"
                        + "<flowNodeRef>docRef</flowNodeRef>"
                        + "<flowNodeRef>storeRef</flowNodeRef>"
                        + "<flowNodeRef>ta1</flowNodeRef>"
                        + "</lane></laneSet>" + NODES + FLOWS
                        + "<dataObject id=\"doc_object\" "
                        + "name=\"Ho so\"/>"
                        + "<dataObjectReference id=\"docRef\" "
                        + "dataObjectRef=\"doc_object\"/>"
                        + "<dataStoreReference id=\"storeRef\" "
                        + "dataStoreRef=\"store1\"/>"
                        + "<textAnnotation id=\"ta1\"><text>note</text>"
                        + "</textAnnotation>");
        assertThat(anyError(problems))
                .as("lane listing existing elements: %s", problems)
                .isFalse();
    }

    @Test
    void dataObjectMissingNameIsError() throws Exception {
        var problems = validateXmlOnly("clusterDataNoName", "",
                NODES + FLOWS
                        + "<dataObject id=\"doc_object\"/>"
                        + "<dataObjectReference id=\"docRef\" "
                        + "dataObjectRef=\"doc_object\"/>");
        assertThat(hasError(problems,
                ProblemIds.BPMN_DATA_OBJECT_NAME_MISSING)).isTrue();
    }

    @Test
    void dataObjectEmptyNameIsError() throws Exception {
        var problems = validateXmlOnly("clusterDataEmptyName", "",
                NODES + FLOWS
                        + "<dataObject id=\"doc_object\" name=\"\"/>"
                        + "<dataObjectReference id=\"docRef\" "
                        + "dataObjectRef=\"doc_object\"/>");
        assertThat(hasError(problems,
                ProblemIds.BPMN_DATA_OBJECT_NAME_MISSING)).isTrue();
    }

    @Test
    void dataObjectSpacesNameStaysValid() throws Exception {
        // Engine deploys/starts name="  " (probe 2026-12-21);
        // blocking it would break §7.1 in the other direction.
        var problems = validateXmlOnly("clusterDataSpacesName", "",
                NODES + FLOWS
                        + "<dataObject id=\"doc_object\" name=\"  \"/>"
                        + "<dataObjectReference id=\"docRef\" "
                        + "dataObjectRef=\"doc_object\"/>");
        assertThat(anyError(problems))
                .as("spaces name is deployable: %s", problems)
                .isFalse();
    }

    @Test
    void crossProcessSequenceFlowTargetIsError() throws Exception {
        var problems = validateDefinitions("clusterXpTarget", "",
                process("clusterXpTarget", NODES + FLOWS.replace(
                        "targetRef=\"end\"",
                        "targetRef=\"otherTask\""))
                        + OTHER_PROCESS);
        assertThat(hasError(problems,
                ProblemIds.BPMN_EDGE_TARGET_UNKNOWN)).isTrue();
    }

    @Test
    void crossProcessSequenceFlowSourceIsError() throws Exception {
        var problems = validateDefinitions("clusterXpSource", "",
                process("clusterXpSource", NODES + FLOWS.replace(
                        "sourceRef=\"review\"",
                        "sourceRef=\"otherTask\""))
                        + OTHER_PROCESS);
        assertThat(hasError(problems,
                ProblemIds.BPMN_EDGE_SOURCE_UNKNOWN)).isTrue();
    }

    @Test
    void toleratedCrossProcessAndErrorEscalationRefsStayValid()
            throws Exception {
        // Live probe 2026-12-21: cross-process lane/dataObjectRef/
        // association/boundary attachedTo and dangling
        // errorRef/escalationRef all deploy+start 200 — guard
        // against a later change blocking a deployable model.
        var problems = validateDefinitions("clusterTolerated", "",
                process("clusterTolerated",
                        "<laneSet id=\"ls1\"><lane id=\"lane1\">"
                                + "<flowNodeRef>start</flowNodeRef>"
                                + "<flowNodeRef>otherTask</flowNodeRef>"
                                + "</lane></laneSet>" + NODES + FLOWS
                                + "<dataObjectReference id=\"docRef\" "
                                + "dataObjectRef=\"dataB\"/>"
                                + "<boundaryEvent id=\"errBnd\" "
                                + "attachedToRef=\"review\">"
                                + "<errorEventDefinition "
                                + "id=\"errBndDef\" "
                                + "errorRef=\"missingError\"/>"
                                + "</boundaryEvent>"
                                + "<boundaryEvent id=\"escBnd\" "
                                + "attachedToRef=\"otherTask\" "
                                + "cancelActivity=\"false\">"
                                + "<escalationEventDefinition "
                                + "id=\"escBndDef\" "
                                + "escalationRef=\"missingEsc\"/>"
                                + "</boundaryEvent>"
                                + "<sequenceFlow id=\"f3\" "
                                + "sourceRef=\"errBnd\" "
                                + "targetRef=\"end\"/>"
                                + "<association id=\"a1\" "
                                + "sourceRef=\"review\" "
                                + "targetRef=\"otherTask\"/>")
                        + OTHER_PROCESS);
        assertThat(anyError(problems))
                .as("engine-tolerated refs: %s", problems)
                .isFalse();
    }

    @Test
    void danglingMessageRefNamesOwnerNodeNotDefinition()
            throws Exception {
        var problems = validateXmlOnly("clusterMsgOwner", "",
                NODES + FLOWS
                        + "<intermediateCatchEvent id=\"waitMsg\">"
                        + "<messageEventDefinition "
                        + "id=\"waitMsg_messageDef\" "
                        + "messageRef=\"missingMsg\"/>"
                        + "</intermediateCatchEvent>");
        assertThat(problems).anySatisfy(problem -> {
            assertThat(problem.id()).isEqualTo(
                    ProblemIds.BPMN_REFERENCE_NOT_FOUND);
            assertThat(problem.message()).contains("'waitMsg'")
                    .doesNotContain("waitMsg_messageDef");
        });
    }

    @Test
    void duplicateDanglingLaneRefsAreDeduped() throws Exception {
        var problems = validateXmlOnly("clusterDedupe", "",
                "<laneSet id=\"ls1\"><lane id=\"lane1\">"
                        + "<flowNodeRef>missingNode</flowNodeRef>"
                        + "<flowNodeRef>missingNode</flowNodeRef>"
                        + "</lane><lane id=\"lane2\">"
                        + "<flowNodeRef>missingNode</flowNodeRef>"
                        + "</lane></laneSet>" + NODES + FLOWS);
        long count = problems.stream().filter(problem ->
                ProblemIds.BPMN_REFERENCE_NOT_FOUND
                        .equals(problem.id())).count();
        assertThat(count).isEqualTo(2);
    }

    @Test
    void emptyFlowNodeRefIsErrorWithoutNullLiteral()
            throws Exception {
        // Engine XSD rejects an empty flowNodeRef, so it stays
        // blocked — but the message must not print literal null.
        var problems = validateXmlOnly("clusterEmptyLaneRef", "",
                "<laneSet id=\"ls1\"><lane id=\"lane1\">"
                        + "<flowNodeRef>start</flowNodeRef>"
                        + "<flowNodeRef></flowNodeRef>"
                        + "</lane></laneSet>" + NODES + FLOWS);
        assertThat(problems).anySatisfy(problem -> {
            assertThat(problem.id()).isEqualTo(
                    ProblemIds.BPMN_REFERENCE_NOT_FOUND);
            assertThat(problem.isError()).isTrue();
            assertThat(problem.message()).contains("'lane1'")
                    .doesNotContain("null");
        });
    }

    @Test
    void qnameMessageRefToDefinedMessageStaysValid()
            throws Exception {
        // Imported XML may carry messageRef="tns:msg1"; the
        // engine deploys/starts it (probe 2026-12-21).
        var problems = validateXmlOnly("clusterQnameMsg",
                "<message id=\"msg1\" name=\"Msg\"/>",
                NODES + FLOWS
                        + "<intermediateCatchEvent id=\"waitMsg\">"
                        + "<messageEventDefinition "
                        + "id=\"waitMsg_messageDef\" "
                        + "messageRef=\"tns:msg1\"/>"
                        + "</intermediateCatchEvent>");
        assertThat(anyError(problems))
                .as("QName ref to defined message: %s", problems)
                .isFalse();
    }

    // --- IDREF4 2026-12-21: sequenceFlow scope = nearest container ---

    private static String subProcess(String innerExtra) {
        return "<subProcess id=\"sub\">"
                + "<startEvent id=\"subStart\"/>"
                + "<userTask id=\"taskIn\" name=\"In\"/>"
                + "<endEvent id=\"subEnd\"/><endEvent id=\"subEndAlt\"/>"
                + "<sequenceFlow id=\"sf1\" sourceRef=\"subStart\" "
                + "targetRef=\"taskIn\"/>"
                + "<sequenceFlow id=\"sf2\" sourceRef=\"taskIn\" "
                + "targetRef=\"subEnd\"/>" + innerExtra + "</subProcess>";
    }

    private static String outerFlow(String outerExtra) {
        return "<startEvent id=\"start\"/>"
                + "<userTask id=\"outsideTask\" name=\"Out\"/>"
                + "<endEvent id=\"end\"/><endEvent id=\"endAlt\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "targetRef=\"sub\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"sub\" "
                + "targetRef=\"outsideTask\"/>"
                + "<sequenceFlow id=\"f3\" sourceRef=\"outsideTask\" "
                + "targetRef=\"end\"/>" + outerExtra;
    }

    @Test
    void crossContainerInToOutDeclaredInsideIsError()
            throws Exception {
        // QA2 probe 4b: valid=true but deploy 422 generic (§7.1).
        var problems = validateXmlOnly("idref4InOutIn", "",
                subProcess("<sequenceFlow id=\"fx\" "
                        + "sourceRef=\"taskIn\" "
                        + "targetRef=\"outsideTask\"/>")
                        + outerFlow(""));
        assertThat(problems).anySatisfy(problem -> {
            assertThat(problem.id()).isEqualTo(
                    ProblemIds.BPMN_EDGE_TARGET_UNKNOWN);
            assertThat(problem.isError()).isTrue();
            assertThat(problem.message()).contains("'fx'")
                    .contains("'outsideTask'")
                    .contains("container")
                    .doesNotContain("null");
        });
    }

    @Test
    void crossContainerOutToInDeclaredInsideIsError()
            throws Exception {
        var problems = validateXmlOnly("idref4OutInIn", "",
                subProcess("<sequenceFlow id=\"fx\" "
                        + "sourceRef=\"outsideTask\" "
                        + "targetRef=\"taskIn\"/>") + outerFlow(""));
        assertThat(hasError(problems,
                ProblemIds.BPMN_EDGE_SOURCE_UNKNOWN)).isTrue();
    }

    @Test
    void crossContainerInToOutDeclaredOutsideIsError()
            throws Exception {
        var problems = validateXmlOnly("idref4InOutOut", "",
                subProcess("") + outerFlow(
                        "<sequenceFlow id=\"fx\" "
                                + "sourceRef=\"taskIn\" "
                                + "targetRef=\"outsideTask\"/>"));
        assertThat(hasError(problems,
                ProblemIds.BPMN_EDGE_SOURCE_UNKNOWN)).isTrue();
    }

    @Test
    void crossContainerOutToInDeclaredOutsideIsError()
            throws Exception {
        var problems = validateXmlOnly("idref4OutInOut", "",
                subProcess("") + outerFlow(
                        "<sequenceFlow id=\"fx\" "
                                + "sourceRef=\"outsideTask\" "
                                + "targetRef=\"taskIn\"/>"));
        assertThat(hasError(problems,
                ProblemIds.BPMN_EDGE_TARGET_UNKNOWN)).isTrue();
    }

    @Test
    void standardSubProcessAndBoundaryOnSubStayValid()
            throws Exception {
        // Boundary on the subProcess lives in the parent container
        // with its outgoing flow — the standard escape route must
        // never be blocked (probe F, deploy+start 200).
        var problems = validateXmlOnly("idref4SubBoundary", "",
                subProcess("") + outerFlow(
                        "<boundaryEvent id=\"bnd\" "
                                + "attachedToRef=\"sub\">"
                                + "<timerEventDefinition id=\"bndDef\">"
                                + "<timeDuration>PT1H</timeDuration>"
                                + "</timerEventDefinition>"
                                + "</boundaryEvent>"
                                + "<sequenceFlow id=\"fx\" "
                                + "sourceRef=\"bnd\" "
                                + "targetRef=\"endAlt\"/>"));
        assertThat(anyError(problems))
                .as("standard subProcess + boundary: %s", problems)
                .isFalse();
    }

    @Test
    void boundaryOnInnerTaskToInsideStaysValid() throws Exception {
        var problems = validateXmlOnly("idref4BndInnerIn", "",
                subProcess("<boundaryEvent id=\"bnd\" "
                        + "attachedToRef=\"taskIn\">"
                        + "<timerEventDefinition id=\"bndDef\">"
                        + "<timeDuration>PT1H</timeDuration>"
                        + "</timerEventDefinition></boundaryEvent>"
                        + "<sequenceFlow id=\"fx\" sourceRef=\"bnd\" "
                        + "targetRef=\"subEndAlt\"/>")
                        + outerFlow(""));
        assertThat(anyError(problems))
                .as("boundary inner->inside: %s", problems).isFalse();
    }

    @Test
    void eventSubProcessInternalFlowStaysValid() throws Exception {
        var problems = validateXmlOnly("idref4EventSub", "",
                "<subProcess id=\"eventSub\" triggeredByEvent=\"true\">"
                        + "<startEvent id=\"evStart\">"
                        + "<timerEventDefinition id=\"evDef\">"
                        + "<timeDuration>PT1H</timeDuration>"
                        + "</timerEventDefinition></startEvent>"
                        + "<userTask id=\"evTask\" name=\"Ev\"/>"
                        + "<endEvent id=\"evEnd\"/>"
                        + "<sequenceFlow id=\"ef1\" sourceRef=\"evStart\" "
                        + "targetRef=\"evTask\"/>"
                        + "<sequenceFlow id=\"ef2\" sourceRef=\"evTask\" "
                        + "targetRef=\"evEnd\"/></subProcess>"
                        + NODES + FLOWS);
        assertThat(anyError(problems))
                .as("event subProcess internal: %s", problems)
                .isFalse();
    }

    @Test
    void eventSubProcessCrossContainerIsError() throws Exception {
        var problems = validateXmlOnly("idref4EventSubCross", "",
                "<subProcess id=\"eventSub\" triggeredByEvent=\"true\">"
                        + "<startEvent id=\"evStart\">"
                        + "<timerEventDefinition id=\"evDef\">"
                        + "<timeDuration>PT1H</timeDuration>"
                        + "</timerEventDefinition></startEvent>"
                        + "<userTask id=\"evTask\" name=\"Ev\"/>"
                        + "<endEvent id=\"evEnd\"/>"
                        + "<sequenceFlow id=\"ef1\" sourceRef=\"evStart\" "
                        + "targetRef=\"evTask\"/>"
                        + "<sequenceFlow id=\"ef2\" sourceRef=\"evTask\" "
                        + "targetRef=\"evEnd\"/>"
                        + "<sequenceFlow id=\"fx\" sourceRef=\"evTask\" "
                        + "targetRef=\"review\"/></subProcess>"
                        + NODES + FLOWS);
        assertThat(hasError(problems,
                ProblemIds.BPMN_EDGE_TARGET_UNKNOWN)).isTrue();
    }

    @Test
    void compensationStandardStaysValid() throws Exception {
        var problems = validateXmlOnly("idref4CompStd", "",
                NODES + FLOWS
                        + "<boundaryEvent id=\"compBnd\" "
                                + "attachedToRef=\"review\">"
                                + "<compensateEventDefinition "
                                + "id=\"compDef\"/></boundaryEvent>"
                                + "<userTask id=\"handler\" name=\"Undo\" "
                                + "isForCompensation=\"true\"/>"
                                + "<association id=\"assoc1\" "
                                + "sourceRef=\"compBnd\" "
                                + "targetRef=\"handler\"/>");
        assertThat(anyError(problems))
                .as("compensation standard: %s", problems).isFalse();
    }

    @Test
    void adHocAndTransactionCrossContainerAreErrors()
            throws Exception {
        var adhoc = validateXmlOnly("idref4AdhocCross", "",
                "<adHocSubProcess id=\"adhoc\">"
                        + "<userTask id=\"taskIn\" name=\"In\"/>"
                        + "<sequenceFlow id=\"fx\" sourceRef=\"taskIn\" "
                        + "targetRef=\"outsideTask\"/>"
                        + "</adHocSubProcess>"
                        + outerFlow("").replace("targetRef=\"sub\"",
                                "targetRef=\"adhoc\"")
                                .replace("sourceRef=\"sub\"",
                                        "sourceRef=\"adhoc\""));
        assertThat(hasError(adhoc,
                ProblemIds.BPMN_EDGE_TARGET_UNKNOWN)).isTrue();
        var tx = validateXmlOnly("idref4TxCross", "",
                "<transaction id=\"tx\">"
                        + "<startEvent id=\"txStart\"/>"
                        + "<userTask id=\"taskIn\" name=\"In\"/>"
                        + "<endEvent id=\"txEnd\"/>"
                        + "<sequenceFlow id=\"tf1\" "
                        + "sourceRef=\"txStart\" targetRef=\"taskIn\"/>"
                        + "<sequenceFlow id=\"tf2\" sourceRef=\"taskIn\" "
                        + "targetRef=\"txEnd\"/>"
                        + "<sequenceFlow id=\"fx\" sourceRef=\"taskIn\" "
                        + "targetRef=\"outsideTask\"/></transaction>"
                        + outerFlow("").replace("targetRef=\"sub\"",
                                "targetRef=\"tx\"")
                                .replace("sourceRef=\"sub\"",
                                        "sourceRef=\"tx\""));
        assertThat(hasError(tx,
                ProblemIds.BPMN_EDGE_TARGET_UNKNOWN)).isTrue();
    }

    @Test
    void nestedSubProcessStandardValidCrossIsError()
            throws Exception {
        String nested = "<subProcess id=\"outerSub\">"
                + "<startEvent id=\"osStart\"/>"
                + "<subProcess id=\"innerSub\">"
                + "<startEvent id=\"isStart\"/>"
                + "<userTask id=\"taskDeep\" name=\"Deep\"/>"
                + "<endEvent id=\"isEnd\"/>"
                + "<sequenceFlow id=\"nf1\" sourceRef=\"isStart\" "
                + "targetRef=\"taskDeep\"/>"
                + "<sequenceFlow id=\"nf2\" sourceRef=\"taskDeep\" "
                + "targetRef=\"isEnd\"/></subProcess>"
                + "<userTask id=\"taskMid\" name=\"Mid\"/>"
                + "<endEvent id=\"osEnd\"/>"
                + "<sequenceFlow id=\"of1\" sourceRef=\"osStart\" "
                + "targetRef=\"innerSub\"/>"
                + "<sequenceFlow id=\"of2\" sourceRef=\"innerSub\" "
                + "targetRef=\"taskMid\"/>"
                + "<sequenceFlow id=\"of3\" sourceRef=\"taskMid\" "
                + "targetRef=\"osEnd\"/>%s</subProcess>"
                + "<startEvent id=\"start\"/><endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "targetRef=\"outerSub\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"outerSub\" "
                + "targetRef=\"end\"/>";
        var ok = validateXmlOnly("idref4NestedOk", "",
                nested.formatted(""));
        assertThat(anyError(ok))
                .as("nested standard: %s", ok).isFalse();
        var cross = validateXmlOnly("idref4NestedCross", "",
                nested.formatted("<sequenceFlow id=\"fx\" "
                        + "sourceRef=\"taskDeep\" "
                        + "targetRef=\"taskMid\"/>"));
        assertThat(hasError(cross,
                ProblemIds.BPMN_EDGE_SOURCE_UNKNOWN)).isTrue();
    }

    @Test
    void laneListingExistingNonFlowIdsStaysValid() throws Exception {
        // IDREF5 guard (rejected finding, QA2 probe 5a-5g deploy+
        // start 200): lane flowNodeRef to any existing id — process,
        // sequenceFlow, lane, laneSet, message, error, dataObject —
        // is engine-tolerated import leniency; do not narrow it
        // while touching the validator for IDREF4.
        var problems = validateXmlOnly("idref5LaneNonFlow",
                "<message id=\"msg1\" name=\"Msg\"/>"
                        + "<error id=\"err1\" name=\"Err\" "
                        + "errorCode=\"E1\"/>",
                "<laneSet id=\"ls1\"><lane id=\"lane1\">"
                        + "<flowNodeRef>start</flowNodeRef>"
                        + "<flowNodeRef>idref5LaneNonFlow</flowNodeRef>"
                        + "<flowNodeRef>f1</flowNodeRef>"
                        + "<flowNodeRef>lane1</flowNodeRef>"
                        + "<flowNodeRef>ls1</flowNodeRef>"
                        + "<flowNodeRef>msg1</flowNodeRef>"
                        + "<flowNodeRef>err1</flowNodeRef>"
                        + "<flowNodeRef>doc_object</flowNodeRef>"
                        + "</lane></laneSet>" + NODES + FLOWS
                        + "<dataObject id=\"doc_object\" "
                        + "name=\"Ho so\"/>");
        assertThat(anyError(problems))
                .as("lane->existing non-flow ids: %s", problems)
                .isFalse();
    }

    @Test
    void boundaryDeclaredOutsideAttachedToInnerStaysValid()
            throws Exception {
        // Probe I (deploy+start 200): the boundary event's
        // container is where it is declared (the process), not
        // its attachedTo node inside the subProcess; its flow
        // to an outside node is same-container and must pass.
        var problems = validateXmlOnly("idref4BndOutAttIn", "",
                subProcess("") + outerFlow(
                        "<boundaryEvent id=\"bnd\" "
                                + "attachedToRef=\"taskIn\">"
                                + "<timerEventDefinition id=\"bndDef\">"
                                + "<timeDuration>PT1H</timeDuration>"
                                + "</timerEventDefinition>"
                                + "</boundaryEvent>"
                                + "<sequenceFlow id=\"fx\" "
                                + "sourceRef=\"bnd\" "
                                + "targetRef=\"endAlt\"/>"));
        assertThat(anyError(problems))
                .as("boundary declared outside, attached inner: %s",
                        problems).isFalse();
    }

    @Test
    void boundaryInsideFlowToOutsideIsError() throws Exception {
        // Probes G/H/Y (deploy 422): a boundary declared inside
        // the subProcess may not flow outside it, and a boundary
        // on the subProcess may not flow into it.
        var inside = validateXmlOnly("idref4BndInOut", "",
                subProcess("<boundaryEvent id=\"bnd\" "
                        + "attachedToRef=\"taskIn\">"
                        + "<timerEventDefinition id=\"bndDef\">"
                        + "<timeDuration>PT1H</timeDuration>"
                        + "</timerEventDefinition></boundaryEvent>"
                        + "<sequenceFlow id=\"fx\" sourceRef=\"bnd\" "
                        + "targetRef=\"endAlt\"/>") + outerFlow(""));
        assertThat(hasError(inside,
                ProblemIds.BPMN_EDGE_TARGET_UNKNOWN)).isTrue();
        var onSub = validateXmlOnly("idref4BndSubIn", "",
                subProcess("") + outerFlow(
                        "<boundaryEvent id=\"bnd\" "
                                + "attachedToRef=\"sub\">"
                                + "<timerEventDefinition id=\"bndDef\">"
                                + "<timeDuration>PT1H</timeDuration>"
                                + "</timerEventDefinition>"
                                + "</boundaryEvent>"
                                + "<sequenceFlow id=\"fx\" "
                                + "sourceRef=\"bnd\" "
                                + "targetRef=\"taskIn\"/>"));
        assertThat(hasError(onSub,
                ProblemIds.BPMN_EDGE_TARGET_UNKNOWN)).isTrue();
    }

    @Test
    void flowDeclaredInOtherContainerEndpointsSameStaysValid()
            throws Exception {
        // Probes AA/AB (deploy+start 200): only the endpoints'
        // containers must match; where the sequenceFlow element
        // itself is declared does not matter to the engine.
        var endsIn = validateXmlOnly("idref4EndsInDeclOut", "",
                subProcess("") + outerFlow(
                        "<sequenceFlow id=\"fx\" sourceRef=\"taskIn\" "
                                + "targetRef=\"subEndAlt\"/>"));
        assertThat(anyError(endsIn))
                .as("endpoints in, flow declared out: %s", endsIn)
                .isFalse();
        var endsOut = validateXmlOnly("idref4EndsOutDeclIn", "",
                subProcess("<sequenceFlow id=\"fx\" "
                        + "sourceRef=\"outsideTask\" "
                        + "targetRef=\"endAlt\"/>") + outerFlow(""));
        assertThat(anyError(endsOut))
                .as("endpoints out, flow declared in: %s", endsOut)
                .isFalse();
    }

    @Test
    void sequenceFlowTouchingCompensationHandlerIsError()
            throws Exception {
        // Probes Q/Q2/Q3 (deploy 422, valid=true before): a
        // compensation handler connects by association only; any
        // sequence flow into or out of it fails deploy (§7.1).
        String comp = NODES + FLOWS
                + "<endEvent id=\"endAlt\"/>"
                + "<boundaryEvent id=\"compBnd\" "
                + "attachedToRef=\"review\">"
                + "<compensateEventDefinition id=\"compDef\"/>"
                + "</boundaryEvent>"
                + "<userTask id=\"handler\" name=\"Undo\" "
                + "isForCompensation=\"true\"/>"
                + "<association id=\"assoc1\" sourceRef=\"compBnd\" "
                + "targetRef=\"handler\"/>";
        var into = validateXmlOnly("idref4CompSeqIn", "", comp
                + "<sequenceFlow id=\"fx\" sourceRef=\"review\" "
                + "targetRef=\"handler\"/>");
        assertThat(hasError(into,
                ProblemIds.BPMN_EDGE_TARGET_UNKNOWN)).isTrue();
        var outOf = validateXmlOnly("idref4CompSeqOut", "", comp
                + "<sequenceFlow id=\"fx\" sourceRef=\"handler\" "
                + "targetRef=\"endAlt\"/>");
        assertThat(hasError(outOf,
                ProblemIds.BPMN_EDGE_SOURCE_UNKNOWN)).isTrue();
    }

    // ---- W2-BPMN-REV-IDREF6 (probe live 2026-12-22, §7.1) ----

    @Test
    void sequenceFlowDeclaredOutsideContainerIsError()
            throws Exception {
        // Flow under definitions / laneSet / extensionElements /
        // collaboration: valid=true but deploy 422 (XSD), even
        // with both ends in the same container. AA/AB (declared
        // in another container) stay valid — covered above.
        var defs = validateXmlOnly("idref6FlowDefs",
                "<sequenceFlow id=\"fx\" sourceRef=\"review\" "
                        + "targetRef=\"end\"/>", NODES + FLOWS);
        assertThat(hasError(defs,
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        var laneSet = validateXmlOnly("idref6FlowLaneSet", "",
                "<laneSet id=\"ls1\"><lane id=\"lane1\">"
                        + "<flowNodeRef>start</flowNodeRef></lane>"
                        + "<sequenceFlow id=\"fx\" "
                        + "sourceRef=\"review\" targetRef=\"end\"/>"
                        + "</laneSet>" + NODES + FLOWS);
        assertThat(hasError(laneSet,
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        var ext = validateXmlOnly("idref6FlowExt", "",
                "<extensionElements><sequenceFlow id=\"fx\" "
                        + "sourceRef=\"review\" targetRef=\"end\"/>"
                        + "</extensionElements>" + NODES + FLOWS);
        assertThat(hasError(ext,
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        var collab = validateXmlOnly("idref6FlowCollab",
                "<collaboration id=\"collab\">"
                        + "<sequenceFlow id=\"fx\" "
                        + "sourceRef=\"review\" targetRef=\"end\"/>"
                        + "</collaboration>", NODES + FLOWS);
        assertThat(hasError(collab,
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
    }

    @Test
    void associationDeclaredOutsideContainerIsError()
            throws Exception {
        var defs = validateXmlOnly("idref6AssocDefs",
                "<association id=\"a1\" sourceRef=\"review\" "
                        + "targetRef=\"handler\"/>",
                NODES + FLOWS + "<userTask id=\"handler\"/>");
        assertThat(hasError(defs,
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        var laneSet = validateXmlOnly("idref6AssocLaneSet", "",
                "<laneSet id=\"ls1\"><lane id=\"lane1\">"
                        + "<flowNodeRef>start</flowNodeRef></lane>"
                        + "<association id=\"a1\" "
                        + "sourceRef=\"review\" "
                        + "targetRef=\"handler\"/></laneSet>"
                        + NODES + FLOWS
                        + "<userTask id=\"handler\"/>");
        assertThat(hasError(laneSet,
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        // Association in a collaboration deploys (probe I5).
        var collab = validateXmlOnly("idref6AssocCollab",
                "<collaboration id=\"collab\">"
                        + "<association id=\"a1\" "
                        + "sourceRef=\"review\" "
                        + "targetRef=\"handler\"/></collaboration>",
                NODES + FLOWS + "<userTask id=\"handler\"/>");
        assertThat(anyError(collab))
                .as("association in collaboration: %s", collab)
                .isFalse();
    }

    @Test
    void artifactBeforeFlowElementIsError() throws Exception {
        // The association+sequenceFlow deploy failure is XSD
        // element order: an artifact (association / textAnnotation
        // / group) before a flow element in the same container,
        // whatever it touches.
        var annoFirst = validateXmlOnly("idref6AnnoFirst", "",
                "<textAnnotation id=\"anno\"><text>hi</text>"
                        + "</textAnnotation>" + NODES + FLOWS);
        assertThat(hasError(annoFirst,
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        var assocBeforeFlow = validateXmlOnly(
                "idref6AssocBeforeFlow", "", NODES + FLOWS
                        + "<userTask id=\"handler\"/>"
                        + "<textAnnotation id=\"anno\">"
                        + "<text>hi</text></textAnnotation>"
                        + "<association id=\"a1\" "
                        + "sourceRef=\"review\" targetRef=\"anno\"/>"
                        + "<sequenceFlow id=\"fx\" "
                        + "sourceRef=\"review\" targetRef=\"end\"/>");
        assertThat(hasError(assocBeforeFlow,
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        var groupBefore = validateXmlOnly("idref6GroupBefore", "",
                NODES + "<group id=\"grp\"/>" + FLOWS);
        assertThat(hasError(groupBefore,
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        var annoInSub = validateXmlOnly("idref6AnnoInSub", "",
                "<subProcess id=\"sub\">"
                        + "<startEvent id=\"subStart\"/>"
                        + "<userTask id=\"taskIn\"/>"
                        + "<endEvent id=\"subEnd\"/>"
                        + "<textAnnotation id=\"anno\">"
                        + "<text>hi</text></textAnnotation>"
                        + "<sequenceFlow id=\"sf1\" "
                        + "sourceRef=\"subStart\" "
                        + "targetRef=\"taskIn\"/>"
                        + "<sequenceFlow id=\"sf2\" "
                        + "sourceRef=\"taskIn\" "
                        + "targetRef=\"subEnd\"/></subProcess>"
                        + outerFlow(""));
        assertThat(hasError(annoInSub,
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
    }

    @Test
    void artifactAfterFlowElementsStaysValid() throws Exception {
        // Guard (§7.1 other direction): association + sequence
        // flow touching the same task deploys and starts when the
        // artifact comes after the flow elements (probes E1-E9),
        // including a handler with isForCompensation=1.
        var problems = validateXmlOnly("idref6AssocAfterFlow", "",
                NODES + FLOWS
                        + "<userTask id=\"handler\" "
                        + "isForCompensation=\"1\"/>"
                        + "<sequenceFlow id=\"fx\" "
                        + "sourceRef=\"review\" "
                        + "targetRef=\"handler\"/>"
                        + "<textAnnotation id=\"anno\">"
                        + "<text>hi</text></textAnnotation>"
                        + "<association id=\"a1\" "
                        + "sourceRef=\"anno\" targetRef=\"handler\"/>"
                        + "<association id=\"a2\" "
                        + "sourceRef=\"review\" "
                        + "targetRef=\"handler\"/>");
        assertThat(anyError(problems))
                .as("artifact after flows: %s", problems)
                .isFalse();
    }

    @Test
    void containerChildOrderIsError() throws Exception {
        // laneSet / extensionElements / documentation / property
        // after flow elements fail deploy; in first position they
        // deploy (probes H1-H9).
        String laneSet = "<laneSet id=\"ls1\"><lane id=\"lane1\">"
                + "<flowNodeRef>start</flowNodeRef></lane></laneSet>";
        assertThat(hasError(validateXmlOnly(
                "idref6LaneSetLate", "", NODES + laneSet + FLOWS),
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        assertThat(hasError(validateXmlOnly(
                "idref6ExtLate", "",
                NODES + "<extensionElements/>" + FLOWS),
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        assertThat(hasError(validateXmlOnly(
                "idref6DocLate", "",
                NODES + FLOWS + "<documentation>d</documentation>"),
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        assertThat(hasError(validateXmlOnly(
                "idref6PropLate", "",
                NODES + FLOWS + "<property id=\"p1\" name=\"p\"/>"),
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        var ok = validateXmlOnly("idref6OrderOk", "",
                "<documentation>d</documentation>"
                        + "<extensionElements/>"
                        + "<property id=\"p1\" name=\"p\"/>"
                        + laneSet + NODES + FLOWS
                        + "<textAnnotation id=\"anno\">"
                        + "<text>hi</text></textAnnotation>");
        assertThat(anyError(ok))
                .as("container order standard: %s", ok).isFalse();
    }

    @Test
    void isForCompensationOnNonActivityIsError()
            throws Exception {
        // Engine XSD rejects the attribute on a non-activity
        // whatever the value, with or without a sequence flow;
        // the problem must say so, not "compensation handler".
        var gateway = validateXmlOnly("idref6CompGateway", "",
                "<startEvent id=\"start\"/>"
                        + "<exclusiveGateway id=\"gw\" "
                        + "isForCompensation=\"false\"/>"
                        + "<userTask id=\"review\"/>"
                        + "<endEvent id=\"end\"/>"
                        + "<sequenceFlow id=\"f1\" "
                        + "sourceRef=\"start\" targetRef=\"gw\"/>"
                        + "<sequenceFlow id=\"f2\" sourceRef=\"gw\" "
                        + "targetRef=\"review\"/>"
                        + "<sequenceFlow id=\"f3\" "
                        + "sourceRef=\"review\" targetRef=\"end\"/>");
        assertThat(gateway).anySatisfy(problem -> {
            assertThat(problem.id()).isEqualTo(
                    ProblemIds.BPMN_XML_STRUCTURE_INVALID);
            assertThat(problem.message())
                    .contains("isForCompensation")
                    .contains("'gw'")
                    .contains("exclusiveGateway")
                    .doesNotContain("compensation handler");
        });
        var anno = validateXmlOnly("idref6CompAnno", "",
                NODES + FLOWS
                        + "<textAnnotation id=\"anno\" "
                        + "isForCompensation=\"true\">"
                        + "<text>hi</text></textAnnotation>");
        assertThat(hasError(anno,
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        var lane = validateXmlOnly("idref6CompLane", "",
                "<laneSet id=\"ls1\"><lane id=\"lane1\" "
                        + "isForCompensation=\"1\">"
                        + "<flowNodeRef>start</flowNodeRef>"
                        + "</lane></laneSet>" + NODES + FLOWS);
        assertThat(hasError(lane,
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        // Prefixed attribute is tolerated by the engine (2r).
        var prefixed = validateXmlOnly("idref6CompPrefixed", "",
                "<startEvent id=\"start\"/>"
                        + "<exclusiveGateway id=\"gw\" "
                        + "flowable:isForCompensation=\"true\"/>"
                        + "<userTask id=\"review\"/>"
                        + "<endEvent id=\"end\"/>"
                        + "<sequenceFlow id=\"f1\" "
                        + "sourceRef=\"start\" targetRef=\"gw\"/>"
                        + "<sequenceFlow id=\"f2\" sourceRef=\"gw\" "
                        + "targetRef=\"review\"/>"
                        + "<sequenceFlow id=\"f3\" "
                        + "sourceRef=\"review\" targetRef=\"end\"/>");
        assertThat(anyError(prefixed))
                .as("prefixed isForCompensation: %s", prefixed)
                .isFalse();
    }

    @Test
    void isForCompensationInvalidBooleanOnActivityIsError()
            throws Exception {
        for (String value : List.of("TRUE", "yes", "")) {
            var problems = validateXmlOnly(
                    "idref6CompBad" + value.length() + value, "",
                    NODES + FLOWS + "<userTask id=\"handler\" "
                            + "isForCompensation=\"" + value
                            + "\"/>");
            assertThat(hasError(problems,
                    ProblemIds.BPMN_XML_STRUCTURE_INVALID))
                    .as("value '%s': %s", value, problems).isTrue();
        }
        for (String value : List.of("true", "false", "1", "0",
                " true ")) {
            var problems = validateXmlOnly(
                    "idref6CompOk" + value.trim(), "",
                    NODES + FLOWS + "<userTask id=\"handler\" "
                            + "isForCompensation=\"" + value
                            + "\"/>");
            assertThat(anyError(problems))
                    .as("value '%s': %s", value, problems)
                    .isFalse();
        }
    }

    @Test
    void compensationHandlerExactTrueOnly() throws Exception {
        // Only exact isForCompensation="true" makes a handler the
        // engine refuses sequence flows for; =1 and " true "
        // sequence-flow-only models deploy (probes 3i/3j/D1/D2).
        var exact = validateXmlOnly("idref6HandlerExact", "",
                NODES + FLOWS + "<endEvent id=\"endAlt\"/>"
                        + "<userTask id=\"handler\" "
                        + "isForCompensation=\"true\"/>"
                        + "<sequenceFlow id=\"fx\" "
                        + "sourceRef=\"review\" "
                        + "targetRef=\"handler\"/>");
        assertThat(hasError(exact,
                ProblemIds.BPMN_EDGE_TARGET_UNKNOWN)).isTrue();
        for (String value : List.of("1", " true ")) {
            var problems = validateXmlOnly(
                    "idref6Handler" + value.trim(), "",
                    NODES + FLOWS + "<endEvent id=\"endAlt\"/>"
                            + "<userTask id=\"handler\" "
                            + "isForCompensation=\"" + value
                            + "\"/>"
                            + "<sequenceFlow id=\"fx\" "
                            + "sourceRef=\"review\" "
                            + "targetRef=\"handler\"/>");
            assertThat(anyError(problems))
                    .as("handler value '%s': %s", value, problems)
                    .isFalse();
        }
    }

    // --- IDREF7 2026-12-22: container child ranks per container type ---

    private static String resourceRole(String tag) {
        return "<" + tag + " id=\"rr1\">"
                + "<resourceAssignmentExpression>"
                + "<formalExpression>kermit</formalExpression>"
                + "</resourceAssignmentExpression></" + tag + ">";
    }

    private static String subWithPre(String pre, String innerExtra) {
        return "<subProcess id=\"sub\">" + pre
                + "<startEvent id=\"subStart\"/>"
                + "<userTask id=\"taskIn\"/>"
                + "<endEvent id=\"subEnd\"/>"
                + "<sequenceFlow id=\"sf1\" sourceRef=\"subStart\" "
                + "targetRef=\"taskIn\"/>"
                + "<sequenceFlow id=\"sf2\" sourceRef=\"taskIn\" "
                + "targetRef=\"subEnd\"/>" + innerExtra + "</subProcess>"
                + outerFlow("");
    }

    @Test
    void resourceRoleInActivityContainerBeforeFlowStaysValid()
            throws Exception {
        // XSD tActivity: resourceRole precedes laneSet/flowElements
        // in subProcess/adHoc/transaction; the shared rank table
        // blocked it (FP, probe 7a/7b/7c/7o/7s deployable shape).
        for (String tag : List.of("performer", "potentialOwner",
                "resourceRole", "humanPerformer")) {
            var problems = validateXmlOnly("idref7Sub" + tag, "",
                    subWithPre(resourceRole(tag), ""));
            assertThat(anyError(problems))
                    .as("%s in subProcess: %s", tag, problems)
                    .isFalse();
        }
        var laneAfter = validateXmlOnly("idref7SubLane", "",
                subWithPre(resourceRole("performer")
                        + "<laneSet id=\"ls1\"><lane id=\"lane1\">"
                        + "<flowNodeRef>taskIn</flowNodeRef></lane>"
                        + "</laneSet>", ""));
        assertThat(anyError(laneAfter))
                .as("performer before laneSet: %s", laneAfter)
                .isFalse();
        var adHoc = validateXmlOnly("idref7AdHoc", "",
                "<adHocSubProcess id=\"adhoc\">"
                        + resourceRole("performer")
                        + "<userTask id=\"aTask\"/></adHocSubProcess>"
                        + "<startEvent id=\"start\"/>"
                        + "<endEvent id=\"end\"/>"
                        + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                        + "targetRef=\"adhoc\"/>"
                        + "<sequenceFlow id=\"f2\" sourceRef=\"adhoc\" "
                        + "targetRef=\"end\"/>");
        assertThat(anyError(adHoc))
                .as("performer in adHoc: %s", adHoc).isFalse();
        var tx = validateXmlOnly("idref7Tx", "",
                "<transaction id=\"tx\">" + resourceRole("performer")
                        + "<startEvent id=\"txStart\"/>"
                        + "<userTask id=\"txTask\"/>"
                        + "<endEvent id=\"txEnd\"/>"
                        + "<sequenceFlow id=\"tf1\" "
                        + "sourceRef=\"txStart\" targetRef=\"txTask\"/>"
                        + "<sequenceFlow id=\"tf2\" sourceRef=\"txTask\" "
                        + "targetRef=\"txEnd\"/></transaction>"
                        + "<startEvent id=\"start\"/>"
                        + "<endEvent id=\"end\"/>"
                        + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                        + "targetRef=\"tx\"/>"
                        + "<sequenceFlow id=\"f2\" sourceRef=\"tx\" "
                        + "targetRef=\"end\"/>");
        assertThat(anyError(tx))
                .as("performer in transaction: %s", tx).isFalse();
    }

    @Test
    void misplacedContainerChildrenAreErrors() throws Exception {
        String anno = "<textAnnotation id=\"anno\"><text>x</text>"
                + "</textAnnotation>";
        String corrDefs = "<message id=\"msg1\" name=\"Msg\"/>"
                + "<correlationProperty id=\"cp1\">"
                + "<correlationPropertyRetrievalExpression "
                + "messageRef=\"msg1\"><messagePath>orderId"
                + "</messagePath>"
                + "</correlationPropertyRetrievalExpression>"
                + "</correlationProperty>"
                + "<collaboration id=\"collab\">"
                + "<correlationKey id=\"ck1\">"
                + "<correlationPropertyRef>cp1"
                + "</correlationPropertyRef></correlationKey>"
                + "</collaboration>";
        String corr = "<correlationSubscription id=\"cs1\" "
                + "correlationKeyRef=\"ck1\">"
                + "<correlationPropertyBinding "
                + "correlationPropertyRef=\"cp1\">"
                + "<dataPath>orderId</dataPath>"
                + "</correlationPropertyBinding>"
                + "</correlationSubscription>";
        String completion = "<completionCondition>${true}"
                + "</completionCondition>";
        // performer after artifact/flow in a subProcess: XSD-invalid,
        // previously valid=true deploy 422 (probe 7d/7d2).
        assertThat(hasError(validateXmlOnly("idref7PerfLate", "",
                subWithPre("", anno + resourceRole("performer"))),
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        assertThat(hasError(validateXmlOnly("idref7CorrSub",
                corrDefs, subWithPre("", anno + corr)),
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        assertThat(hasError(validateXmlOnly("idref7CorrSubPre",
                corrDefs, subWithPre(corr, "")),
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        assertThat(hasError(validateXmlOnly("idref7CompProcess", "",
                NODES + FLOWS + anno + completion),
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        assertThat(hasError(validateXmlOnly("idref7CompSub", "",
                subWithPre("", anno + completion)),
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        String iface = "<message id=\"msgOrder\" name=\"Order\"/>"
                + "<interface id=\"iface1\" name=\"Iface\">"
                + "<operation id=\"op1\" name=\"Op\">"
                + "<inMessageRef>msgOrder</inMessageRef>"
                + "</operation></interface>";
        assertThat(hasError(validateXmlOnly("idref7SupportsSub",
                iface, subWithPre("", anno
                        + "<supports>iface1</supports>")),
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        assertThat(hasError(validateXmlOnly(
                "idref7SupportsBeforeCorr", corrDefs + iface,
                NODES + FLOWS + "<supports>iface1</supports>"
                        + corr),
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        assertThat(hasError(validateXmlOnly(
                "idref7CategoryProcess", "",
                "<categoryValueRef>cat1</categoryValueRef>"
                        + NODES + FLOWS),
                ProblemIds.BPMN_XML_STRUCTURE_INVALID)).isTrue();
        // Guards: correct positions deploy (probe 7e/7i/7m/7u9).
        var processOk = validateXmlOnly("idref7ProcessOk",
                corrDefs + iface, NODES + FLOWS + anno
                        + resourceRole("performer") + corr
                        + "<supports>iface1</supports>");
        assertThat(anyError(processOk))
                .as("process tail order: %s", processOk).isFalse();
        var adHocOk = validateXmlOnly("idref7AdHocOk", "",
                "<adHocSubProcess id=\"adhoc\">"
                        + "<userTask id=\"aTask\"/>" + anno
                        + completion + "</adHocSubProcess>"
                        + "<startEvent id=\"start\"/>"
                        + "<endEvent id=\"end\"/>"
                        + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                        + "targetRef=\"adhoc\"/>"
                        + "<sequenceFlow id=\"f2\" sourceRef=\"adhoc\" "
                        + "targetRef=\"end\"/>");
        assertThat(anyError(adHocOk))
                .as("adHoc completion after artifact: %s", adHocOk)
                .isFalse();
    }

    // --- IDREF8 2026-12-22: choreography artifacts / shapes ---

    private static final String CHOREO_PARTS =
            "<participant id=\"pBuyer\" name=\"Buyer\"/>"
                    + "<participant id=\"pSeller\" name=\"Seller\"/>";
    private static final String CHOREO_TASK =
            "<choreographyTask id=\"ct1\" name=\"OrderMsg\" "
                    + "initiatingParticipantRef=\"pBuyer\">"
                    + "<participantRef>pBuyer</participantRef>"
                    + "<participantRef>pSeller</participantRef>"
                    + "</choreographyTask>";

    @Test
    void choreographyArtifactAndFlowShapes() throws Exception {
        // Association in a choreography compiles away (artifact);
        // sequence flow between choreography tasks is a real flow.
        var assoc = validateXmlOnly("idref8AssocChoreo",
                "<choreography id=\"chor1\">" + CHOREO_PARTS
                        + "<association id=\"a1\" sourceRef=\"review\" "
                        + "targetRef=\"handler\"/></choreography>",
                NODES + FLOWS + "<userTask id=\"handler\"/>");
        assertThat(anyError(assoc))
                .as("association in choreography: %s", assoc)
                .isFalse();
        var pure = validateXmlOnly("idref8PureChoreo",
                "<choreography id=\"chor1\">" + CHOREO_PARTS
                        + CHOREO_TASK
                        + "<choreographyTask id=\"ct2\" "
                        + "name=\"ShipMsg\" "
                        + "initiatingParticipantRef=\"pSeller\">"
                        + "<participantRef>pBuyer</participantRef>"
                        + "<participantRef>pSeller</participantRef>"
                        + "</choreographyTask>"
                        + "<sequenceFlow id=\"cfx\" sourceRef=\"ct1\" "
                        + "targetRef=\"ct2\"/></choreography>",
                "");
        assertThat(anyError(pure))
                .as("pure choreography XML-only: %s", pure)
                .isFalse();
        var connected = validateXmlOnly("idref8Connected",
                "<choreography id=\"chor1\">" + CHOREO_PARTS
                        + CHOREO_TASK + "</choreography>",
                "<startEvent id=\"start\"/>"
                        + "<userTask id=\"review\"/>"
                        + "<endEvent id=\"end\"/>"
                        + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                        + "targetRef=\"review\"/>"
                        + "<sequenceFlow id=\"f2\" sourceRef=\"review\" "
                        + "targetRef=\"ct1\"/>");
        assertThat(anyError(connected))
                .as("connected choreography task: %s", connected)
                .isFalse();
    }

    @Test
    void choreographyMissingPiecesAndDisconnectedAreErrors()
            throws Exception {
        var noMessage = validateXmlOnly("idref8NoMessage",
                "<choreography id=\"chor1\">" + CHOREO_PARTS
                        + CHOREO_TASK.replace(" name=\"OrderMsg\"", "")
                        + "</choreography>", NODES + FLOWS);
        assertThat(hasError(noMessage,
                ProblemIds.BPMN_CHOREOGRAPHY_NOT_COMPILABLE))
                .as("no message: %s", noMessage).isTrue();
        var noParticipant = validateXmlOnly("idref8NoParticipant",
                "<choreography id=\"chor1\">"
                        + "<choreographyTask id=\"ct1\" "
                        + "name=\"OrderMsg\"/></choreography>",
                NODES + FLOWS);
        assertThat(hasError(noParticipant,
                ProblemIds.BPMN_CHOREOGRAPHY_NOT_COMPILABLE))
                .as("no participant: %s", noParticipant).isTrue();
        var disconnected = validateXmlOnly("idref8Disconnected",
                "<choreography id=\"chor1\">" + CHOREO_PARTS
                        + CHOREO_TASK + "</choreography>",
                NODES + FLOWS);
        assertThat(disconnected).anySatisfy(problem -> {
            assertThat(problem.id()).isEqualTo(
                    ProblemIds.BPMN_CHOREOGRAPHY_NOT_COMPILABLE);
            assertThat(problem.message()).contains("'ct1'")
                    .contains("not connected");
        });
        var callNoCalled = validateXmlOnly("idref8CallNoCalled",
                "<choreography id=\"chor1\">" + CHOREO_PARTS
                        + "<callChoreography id=\"callc1\" "
                        + "initiatingParticipantRef=\"pBuyer\">"
                        + "<participantRef>pBuyer</participantRef>"
                        + "</callChoreography></choreography>",
                NODES + FLOWS);
        assertThat(hasError(callNoCalled,
                ProblemIds.BPMN_CHOREOGRAPHY_NOT_COMPILABLE))
                .as("call without called: %s", callNoCalled)
                .isTrue();
    }

    // --- IDREF9 2026-12-22: sendTask implementation ---

    private static String sendTask(String attrs, String inner) {
        return "<startEvent id=\"start\"/>"
                + "<sendTask id=\"send1\" name=\"Send\"" + attrs + ">"
                + inner + "</sendTask><endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "targetRef=\"send1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"send1\" "
                + "targetRef=\"end\"/>";
    }

    private static String mailFields(String... names) {
        StringBuilder fields = new StringBuilder(
                "<extensionElements>");
        for (String name : names) {
            fields.append("<flowable:field name=\"").append(name)
                    .append("\"><flowable:string>x")
                    .append("</flowable:string></flowable:field>");
        }
        return fields.append("</extensionElements>").toString();
    }

    @Test
    void sendTaskWithoutValidImplementationIsError()
            throws Exception {
        for (String xml : List.of(
                sendTask("", ""),
                sendTask(" messageRef=\"msgOrder\"", ""),
                sendTask(" flowable:delegateExpression=\"${true}\"",
                        ""),
                sendTask(" flowable:class=\"java.lang.Object\"", ""),
                sendTask(" flowable:type=\"http\"",
                        mailFields("requestUrl")),
                sendTask(" flowable:type=\"bogusType\"", ""),
                sendTask(" implementation=\"##unspecified\"", ""),
                sendTask("", "<extensionElements>"
                        + "<sr:reference "
                        + "customEventKey=\"loanReminder\"/>"
                        + "</extensionElements>"))) {
            var problems = validateXmlOnly("idref9Bad", "", xml);
            assertThat(hasError(problems,
                    ProblemIds.BPMN_SEND_TASK_IMPLEMENTATION_INVALID))
                    .as("sendTask %s -> %s", xml, problems).isTrue();
        }
        // Mail needs a recipient field and a content field.
        for (String inner : List.of(mailFields(),
                mailFields("to"), mailFields("to", "subject"),
                mailFields("subject", "text"),
                mailFields("from", "text"))) {
            var problems = validateXmlOnly("idref9MailBad", "",
                    sendTask(" flowable:type=\"mail\"", inner));
            assertThat(hasError(problems,
                    ProblemIds.BPMN_SEND_TASK_IMPLEMENTATION_INVALID))
                    .as("mail %s -> %s", inner, problems).isTrue();
        }
    }

    @Test
    void sendTaskValidImplementationsStayValid() throws Exception {
        for (String xml : List.of(
                sendTask(" flowable:type=\"mail\"",
                        mailFields("to", "text")),
                sendTask(" flowable:type=\"mail\"",
                        mailFields("cc", "html")),
                sendTask(" implementation=\"##WebService\"", ""),
                sendTask("", "<extensionElements>"
                        + "<sr:reference "
                        + "notificationKey=\"loanTaskNotification\"/>"
                        + "</extensionElements>"))) {
            var problems = validateXmlOnly("idref9Ok", "", xml);
            assertThat(anyError(problems))
                    .as("sendTask %s -> %s", xml, problems)
                    .isFalse();
        }
    }
    @Test
    void standardLoopWithoutConditionOrMaximumIsError()
            throws Exception {
        var problems = validateXmlOnly("idref7LoopEmpty", "",
                subWithPre("<standardLoopCharacteristics "
                        + "id=\"loop1\"/>", ""));
        assertThat(hasError(problems,
                ProblemIds.BPMN_LOOP_CONDITION_MISSING)).isTrue();
        var ok = validateXmlOnly("idref7LoopOk", "",
                subWithPre("<standardLoopCharacteristics "
                        + "id=\"loop1\" loopMaximum=\"3\"/>", ""));
        assertThat(anyError(ok))
                .as("loop with maximum: %s", ok).isFalse();
    }

    // --- IDREF10 2026-12-22: sr:reference auditType / conflicts /
    // --- dangling notification+decision per tenant ---

    private static String srRef(String attrs) {
        return "<extensionElements><sr:reference " + attrs
                + "/></extensionElements>";
    }

    private static String serviceTask(String inner) {
        return "<startEvent id=\"start\"/>"
                + "<serviceTask id=\"svc1\" name=\"Svc\">" + inner
                + "</serviceTask><endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "targetRef=\"svc1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"svc1\" "
                + "targetRef=\"end\"/>";
    }

    @Test
    void srReferenceAuditTypeAndConflictsAreErrors()
            throws Exception {
        // Audit without (or with a blank) auditType: the deploy
        // compiler 422s, on sendTask and serviceTask alike.
        for (String xml : List.of(
                sendTask("", srRef("auditTask=\"true\"")),
                sendTask("", srRef(
                        "auditTask=\"true\" auditType=\" \"")),
                serviceTask(srRef("auditTask=\"true\"")))) {
            var problems = validateXmlOnly("idref10Audit", "", xml);
            assertThat(hasError(problems,
                    ProblemIds.BPMN_AUDIT_TYPE_MISSING))
                    .as("audit %s -> %s", xml, problems).isTrue();
        }
        // Two task kinds on one node, or a blank key: compiler
        // 422 / silently picks one kind / start fails.
        for (String xml : List.of(
                sendTask("", srRef("auditTask=\"true\" "
                        + "auditType=\"loan\" "
                        + "notificationKey=\"loanTaskNotification\"")),
                sendTask("", srRef("auditTask=\"true\" "
                        + "auditType=\"loan\" "
                        + "decisionServiceKey=\"loanDecisionService\"")),
                sendTask("", srRef(
                        "notificationKey=\"loanTaskNotification\" "
                                + "decisionServiceKey="
                                + "\"loanDecisionService\"")),
                serviceTask(srRef(
                        "notificationKey=\"loanTaskNotification\" "
                                + "decisionServiceKey="
                                + "\"loanDecisionService\"")))) {
            var problems = validateXmlOnly("idref10Conflict", "",
                    xml);
            assertThat(hasError(problems,
                    ProblemIds.BPMN_TASK_REFERENCE_CONFLICT))
                    .as("conflict %s -> %s", xml, problems).isTrue();
        }
        // Decision table + service: own conflict code (IDREF23).
        assertThat(hasError(validateXmlOnly("idref23Conflict", "",
                sendTask("", srRef(
                        "decisionServiceKey=\"loanDecisionService\" "
                                + "decisionKey=\"loanDecision\""))),
                ProblemIds.BPMN_DECISION_REFERENCE_CONFLICT))
                .isTrue();
        // Guards: one kind, fully specified, stays valid.
        for (String xml : List.of(
                sendTask("", srRef(
                        "auditTask=\"true\" auditType=\"loan\"")),
                sendTask("", srRef(
                        "notificationKey=\"loanTaskNotification\"")),
                sendTask("", srRef(
                        "decisionServiceKey=\"loanDecisionService\"")),
                sendTask("", srRef("auditTask=\"false\" "
                        + "notificationKey=\"loanTaskNotification\"")))) {
            var problems = validateXmlOnly("idref10Ok", "", xml);
            assertThat(anyError(problems))
                    .as("sr guard %s -> %s", xml, problems).isFalse();
        }
    }

    @Test
    void srReferenceDanglingNotificationAndDecisionAreErrors()
            throws Exception {
        NotificationDefinitionRepository notifications =
                mock(NotificationDefinitionRepository.class);
        when(notifications
                .findByTenantIdAndNotificationKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(List.of());
        when(notifications
                .findByTenantIdAndNotificationKeyOrderByVersionDesc(
                        "default", "realNotification"))
                .thenReturn(List.of(notification("realNotification",
                        false)));
        DecisionServiceDefinitionRepository decisions =
                mock(DecisionServiceDefinitionRepository.class);
        when(decisions
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(List.of());
        when(decisions
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        "default", "realDecisionService"))
                .thenReturn(List.of(decisionService(
                        "realDecisionService", false, "{}")));
        BpmnValidator tenantValidator = new BpmnValidator(
                new XmlInspector(), null, null, null, null, Step7cDevAFakes.decisionCatalog(decisions),
                Step7cDevAFakes.notificationCatalog(notifications));
        String emptyGraph = "{\"nodes\":[],\"edges\":[]}";
        java.util.function.Function<String, String> doc = inner ->
                "<?xml version=\"1.0\"?>"
                        + "<definitions xmlns=\"http://www.omg.org/"
                        + "spec/BPMN/20100524/MODEL\" "
                        + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                        + "xmlns:sr=\"http://example.org/sr\" "
                        + "targetNamespace=\"http://example.org/army\">"
                        + "<process id=\"idref10Tenant\" "
                        + "isExecutable=\"true\">" + inner
                        + "</process></definitions>";
        // Ghost keys fail validate in the tenant (fail-closed,
        // same message whether the key exists elsewhere or not).
        var ghostNotification = tenantValidator.validateProblems("default",
                "idref10Tenant", mapper.readTree(emptyGraph),
                doc.apply(sendTask("", srRef(
                        "notificationKey=\"missingNotification\""))));
        assertThat(hasError(ghostNotification, ProblemIds
                .BPMN_NOTIFICATION_REFERENCE_NOT_FOUND)).isTrue();
        var ghostDecision = tenantValidator.validateProblems("default",
                "idref10Tenant", mapper.readTree(emptyGraph),
                doc.apply(sendTask("", srRef(
                        "decisionServiceKey=\"missingDecision\""))));
        assertThat(hasError(ghostDecision, ProblemIds
                .BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND)).isTrue();
        var ghostServiceTask = tenantValidator.validateProblems("default",
                "idref10Tenant", mapper.readTree(emptyGraph),
                doc.apply(serviceTask(srRef(
                        "notificationKey=\"missingNotification\""))));
        assertThat(hasError(ghostServiceTask, ProblemIds
                .BPMN_NOTIFICATION_REFERENCE_NOT_FOUND)).isTrue();
        // Existing keys and the runtime seeds (ensureSeed creates
        // them per tenant on first use) stay valid even when the
        // repository has not materialised them yet.
        for (String xml : List.of(
                sendTask("", srRef(
                        "notificationKey=\"realNotification\"")),
                sendTask("", srRef(
                        "decisionServiceKey=\"realDecisionService\"")),
                sendTask("", srRef(
                        "notificationKey=\"loanTaskNotification\"")),
                sendTask("", srRef(
                        "decisionServiceKey=\"loanDecisionService\"")))) {
            var problems = tenantValidator.validateProblems("default",
                    "idref10Tenant", mapper.readTree(emptyGraph),
                    doc.apply(xml));
            assertThat(anyError(problems))
                    .as("sr tenant guard %s -> %s", xml, problems)
                    .isFalse();
        }
    }

    @Test
    void modelTypeTaskCompilerRejectsNotificationPlusDecision() {
        String xml = "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/"
                + "BPMN/20100524/MODEL\" "
                + "xmlns:sr=\"http://example.org/sr\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<process id=\"p1\" isExecutable=\"true\">"
                + sendTask("", srRef(
                        "notificationKey=\"loanTaskNotification\" "
                                + "decisionServiceKey="
                                + "\"loanDecisionService\""))
                + "</process></definitions>";
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(xml))
                .isInstanceOf(EngineException.class)
                .hasMessageContaining("both a notification");
        // A blank notification key is no reference at all: the
        // decision kind wins instead of a keyless notification
        // delegate failing at start.
        String blank = xml.replace(
                "notificationKey=\"loanTaskNotification\"",
                "notificationKey=\" \"");
        assertThat(new ModelTypeTaskCompiler().compile(blank))
                .contains("${decisionServiceTask}");
    }

    // --- IDREF11 2026-12-22: correlationKey in choreography ---

    @Test
    void correlationKeyInChoreographyCompilesAway()
            throws Exception {
        String correlationKey = "<correlationKey id=\"ck1\">"
                + "<correlationPropertyRef>cp1"
                + "</correlationPropertyRef></correlationKey>";
        String choreography = "<choreography id=\"chor1\">"
                + CHOREO_PARTS + correlationKey + CHOREO_TASK
                + "</choreography>";
        var problems = validateXmlOnly("idref11Choreo",
                choreography, "");
        assertThat(anyError(problems))
                .as("correlationKey choreography: %s", problems)
                .isFalse();
        String xml = "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/"
                + "BPMN/20100524/MODEL\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<process id=\"idref11Choreo\" "
                + "isExecutable=\"true\"/>" + choreography
                + "</definitions>";
        String compiled = new ChoreographyCompiler().compile(xml,
                "idref11Choreo", null);
        assertThat(compiled).doesNotContain("correlationKey")
                .contains("ct1");
        // Sub/call choreography children compile away too; the
        // choreographyTask/collaboration guards deploy as-is.
        String sub = "<choreography id=\"chor1\">" + CHOREO_PARTS
                + "<subChoreography id=\"subc1\" "
                + "initiatingParticipantRef=\"pBuyer\">"
                + "<participantRef>pBuyer</participantRef>"
                + "<participantRef>pSeller</participantRef>"
                + correlationKey + CHOREO_TASK
                + "</subChoreography></choreography>";
        String subCompiled = new ChoreographyCompiler().compile(
                xml.replace(choreography, sub), "idref11Choreo",
                null);
        assertThat(subCompiled).doesNotContain("correlationKey")
                .contains("subProcess");
        String call = "<choreography id=\"chor1\">" + CHOREO_PARTS
                + "<callChoreography id=\"callc1\" "
                + "calledChoreographyRef=\"chor2\" "
                + "initiatingParticipantRef=\"pBuyer\">"
                + "<participantRef>pBuyer</participantRef>"
                + "<participantRef>pSeller</participantRef>"
                + correlationKey + "</callChoreography>"
                + "</choreography>"
                + "<choreography id=\"chor2\">"
                + "<participant id=\"pCust\" name=\"Customer\"/>"
                + "<participant id=\"pBank\" name=\"Bank\"/>"
                + correlationKey.replace("ck1", "ck2")
                + "<choreographyTask id=\"ct9\" name=\"Confirm\" "
                + "initiatingParticipantRef=\"pCust\">"
                + "<participantRef>pCust</participantRef>"
                + "<participantRef>pBank</participantRef>"
                + "</choreographyTask></choreography>";
        String callCompiled = new ChoreographyCompiler().compile(
                xml.replace(choreography, call), "idref11Choreo",
                null);
        assertThat(callCompiled).doesNotContain("correlationKey")
                .contains("callActivity");
    }

    // --- IDREF13 2026-12-22: supports/interface incomplete ---

    @Test
    void incompleteInterfaceIsErrorDanglingRefsTolerated()
            throws Exception {
        String supports = NODES + FLOWS
                + "<supports>iface1</supports>";
        for (String iface : List.of(
                "<interface id=\"iface1\" name=\"Iface\"/>",
                "<interface id=\"iface1\" name=\"Iface\">"
                        + "<operation id=\"op1\" name=\"Op\"/>"
                        + "</interface>",
                "<interface id=\"iface1\" name=\"Iface\">"
                        + "<operation id=\"op1\" name=\"Op\">"
                        + "<inMessageRef> </inMessageRef>"
                        + "</operation></interface>",
                "<interface id=\"iface1\" name=\"Iface\">"
                        + "<operation id=\"op1\" name=\"Op\">"
                        + "<outMessageRef>msgOrder</outMessageRef>"
                        + "</operation></interface>")) {
            var problems = validateXmlOnly("idref13Bad", iface,
                    supports);
            assertThat(hasError(problems,
                    ProblemIds.BPMN_INTERFACE_INCOMPLETE))
                    .as("interface %s -> %s", iface, problems)
                    .isTrue();
        }
        // Unreferenced incomplete interface still fails deploy.
        var unreferenced = validateXmlOnly("idref13Unref",
                "<interface id=\"iface1\" name=\"Iface\"/>",
                NODES + FLOWS);
        assertThat(hasError(unreferenced,
                ProblemIds.BPMN_INTERFACE_INCOMPLETE)).isTrue();
        // supportedInterfaceRef to an incomplete interface.
        var supportedRef = validateXmlOnly("idref13SupportedRef",
                "<interface id=\"iface1\" name=\"Iface\"/>",
                "<supportedInterfaceRef>iface1"
                        + "</supportedInterfaceRef>" + NODES + FLOWS);
        assertThat(hasError(supportedRef,
                ProblemIds.BPMN_INTERFACE_INCOMPLETE)).isTrue();
        // Guards: complete interface, dangling inMessageRef and
        // dangling supports/supportedInterfaceRef deploy (probe).
        String message = "<message id=\"msgOrder\" "
                + "name=\"OrderMsg\"/>";
        String full = message
                + "<interface id=\"iface1\" name=\"Iface\">"
                + "<operation id=\"op1\" name=\"Op\">"
                + "<inMessageRef>msgOrder</inMessageRef>"
                + "</operation></interface>";
        String danglingIn = "<interface id=\"iface1\" "
                + "name=\"Iface\"><operation id=\"op1\" "
                + "name=\"Op\"><inMessageRef>msgMissing"
                + "</inMessageRef></operation></interface>";
        for (var entry : List.of(
                java.util.Map.entry(full, supports),
                java.util.Map.entry(danglingIn, supports),
                java.util.Map.entry("", NODES + FLOWS
                        + "<supports>ifaceMissing</supports>"),
                java.util.Map.entry("", "<supportedInterfaceRef>"
                        + "ifaceMissing</supportedInterfaceRef>"
                        + NODES + FLOWS))) {
            var problems = validateXmlOnly("idref13Ok",
                    entry.getKey(), entry.getValue());
            assertThat(anyError(problems))
                    .as("interface guard %s -> %s", entry, problems)
                    .isFalse();
        }
    }

    // --- IDREF14/16/17 2026-12-22 ---

    private static NotificationDefinitionEntity notification(
            String key, boolean deleted) {
        var entity = new NotificationDefinitionEntity("id-" + key,
                "default", key, key, 2, "{}",
                java.time.Instant.now());
        entity.setDeleted(deleted);
        return entity;
    }

    private static DecisionServiceDefinitionEntity decisionService(
            String key, boolean deleted, String contentJson) {
        var entity = new DecisionServiceDefinitionEntity("id-" + key,
                "default", key, key, 2, contentJson,
                java.time.Instant.now());
        entity.setDeleted(deleted);
        return entity;
    }

    private BpmnValidator tenantValidator(boolean dmnSeedPresent) {
        NotificationDefinitionRepository notifications =
                mock(NotificationDefinitionRepository.class);
        when(notifications
                .findByTenantIdAndNotificationKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(List.of());
        when(notifications
                .findByTenantIdAndNotificationKeyOrderByVersionDesc(
                        "default", "deletedNotification"))
                .thenReturn(List.of(notification(
                        "deletedNotification", true)));
        when(notifications
                .findByTenantIdAndNotificationKeyOrderByVersionDesc(
                        "default", "aliveNotification"))
                .thenReturn(List.of(notification(
                        "aliveNotification", false)));
        DecisionServiceDefinitionRepository decisions =
                mock(DecisionServiceDefinitionRepository.class);
        when(decisions
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(List.of());
        when(decisions
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        "default", "deletedDecision"))
                .thenReturn(List.of(decisionService(
                        "deletedDecision", true, "{}")));
        EngineDefinitionReader definitions =
                mock(EngineDefinitionReader.class);
        when(definitions
                .latestReferenceRow(
                        anyString(), anyString(), anyString()))
                .thenReturn(dmnSeedPresent
                        ? java.util.Optional.of(
                                new EngineDefinitionReader.ReferenceRow("dmn", "loanDecision", 1, null, null))
                        : java.util.Optional.empty());
        return new BpmnValidator(new XmlInspector(), null, null,
                null, definitions, Step7cDevAFakes.decisionCatalog(decisions),
                Step7cDevAFakes.notificationCatalog(notifications));
    }

    private List<ValidationProblem> validateTenant(
            BpmnValidator tenantValidator, String inner)
            throws Exception {
        String xml = "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/"
                + "BPMN/20100524/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + "xmlns:sr=\"http://example.org/sr\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<process id=\"idref14Tenant\" "
                + "isExecutable=\"true\">" + inner
                + "</process></definitions>";
        return tenantValidator.validateProblems("default", "idref14Tenant",
                mapper.readTree("{\"nodes\":[],\"edges\":[]}"), xml);
    }

    @Test
    void srReferenceSoftDeletedAndSeedSemantics() throws Exception {
        // Soft-deleted latest version: runtime latestRequired
        // throws not-found, so validate must block (IDREF14).
        var noDmn = tenantValidator(false);
        assertThat(hasError(validateTenant(noDmn, sendTask("",
                srRef("notificationKey=\"deletedNotification\""))),
                ProblemIds.BPMN_NOTIFICATION_REFERENCE_NOT_FOUND))
                .isTrue();
        assertThat(hasError(validateTenant(noDmn, serviceTask(
                srRef("decisionServiceKey=\"deletedDecision\""))),
                ProblemIds
                        .BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND))
                .isTrue();
        // Seed decision service in a tenant without the
        // loanDecision DMN: ensureSeed does not seed, start
        // fails, so the exemption must not apply.
        assertThat(hasError(validateTenant(noDmn, serviceTask(
                srRef("decisionServiceKey=\"loanDecisionService\""))),
                ProblemIds
                        .BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND))
                .isTrue();
        // Guards: alive clone, notification seed (unconditional
        // ensureSeed) and decision seed with the DMN present.
        assertThat(anyError(validateTenant(noDmn, sendTask("",
                srRef("notificationKey=\"aliveNotification\"")))))
                .isFalse();
        assertThat(anyError(validateTenant(noDmn, sendTask("",
                srRef("notificationKey=\"loanTaskNotification\"")))))
                .isFalse();
        var withDmn = tenantValidator(true);
        assertThat(anyError(validateTenant(withDmn, serviceTask(
                srRef("decisionServiceKey=\"loanDecisionService\"")))))
                .isFalse();
        // Expression keys stay exempt from existence checks: the
        // delegate evaluates them against the variables.
        assertThat(anyError(validateTenant(noDmn, sendTask("",
                srRef("notificationKey=\"${notifKey}\"")))))
                .isFalse();
    }

    @Test
    void correlationKeyInProcessContainersCompilesAway()
            throws Exception {
        String ck = "<correlationKey id=\"ck1\">"
                + "<correlationPropertyRef>cp1"
                + "</correlationPropertyRef></correlationKey>";
        String head = "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/"
                + "BPMN/20100524/MODEL\" "
                + "targetNamespace=\"http://example.org/army\">";
        String flow = "<startEvent id=\"start\"/>"
                + "<userTask id=\"review\"/>"
                + "<endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "targetRef=\"review\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"review\" "
                + "targetRef=\"end\"/>";
        for (String inner : List.of(
                ck + flow,
                "<startEvent id=\"start\"/><subProcess id=\"sub1\">"
                        + ck + flow + "</subProcess>"
                        + "<endEvent id=\"end\"/>"
                        + "<sequenceFlow id=\"g1\" "
                        + "sourceRef=\"start\" targetRef=\"sub1\"/>"
                        + "<sequenceFlow id=\"g2\" "
                        + "sourceRef=\"sub1\" targetRef=\"end\"/>",
                "<startEvent id=\"start\"/>"
                        + "<callActivity id=\"call1\" "
                        + "calledElement=\"otherProc\">" + ck
                        + "</callActivity><endEvent id=\"end\"/>"
                        + "<sequenceFlow id=\"g1\" "
                        + "sourceRef=\"start\" targetRef=\"call1\"/>"
                        + "<sequenceFlow id=\"g2\" "
                        + "sourceRef=\"call1\" targetRef=\"end\"/>")) {
            String xml = head + "<process id=\"idref16\" "
                    + "isExecutable=\"true\">" + inner
                    + "</process></definitions>";
            String compiled = new ChoreographyCompiler()
                    .compile(xml, "idref16", null);
            assertThat(compiled).doesNotContain("correlationKey");
        }
        // Guard: collaboration correlationKey is standard and
        // deploys as-is, the compiler must keep it.
        String collaboration = head
                + "<collaboration id=\"collab\">" + ck
                + "</collaboration>"
                + "<process id=\"idref16\" isExecutable=\"true\">"
                + flow + "</process></definitions>";
        assertThat(new ChoreographyCompiler().compile(
                collaboration, "idref16", null))
                .contains("correlationKey");
    }

    @Test
    void blankKeyProblemIdAndAuditDedupe() throws Exception {
        // Blank key names the real fix (set the key), not a
        // two-kinds conflict (IDREF17).
        for (String xml : List.of(
                sendTask("", srRef("notificationKey=\" \"")),
                serviceTask(srRef("decisionServiceKey=\"\"")))) {
            var problems = validateXmlOnly("idref17Blank", "", xml);
            assertThat(hasError(problems,
                    ProblemIds.BPMN_TASK_REFERENCE_KEY_BLANK))
                    .as("blank %s -> %s", xml, problems).isTrue();
            assertThat(hasError(problems,
                    ProblemIds.BPMN_TASK_REFERENCE_CONFLICT))
                    .isFalse();
        }
        // Graph + XML sr + delegate audit checks report the
        // missing audit type once, not three times.
        String inner = "<startEvent id=\"start\"/>"
                + "<serviceTask id=\"t1\" "
                + "flowable:delegateExpression=\"${auditTask}\">"
                + srRef("auditTask=\"true\"")
                + "</serviceTask><endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "targetRef=\"t1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" "
                + "targetRef=\"end\"/>";
        String xml = "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/"
                + "BPMN/20100524/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + "xmlns:sr=\"http://example.org/sr\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<process id=\"idref17Audit\" "
                + "isExecutable=\"true\">" + inner
                + "</process></definitions>";
        String graph = "{\"nodes\":["
                + "{\"id\":\"start\",\"type\":\"startEvent\","
                + "\"props\":{}},"
                + "{\"id\":\"t1\",\"type\":\"auditTask\","
                + "\"props\":{}},"
                + "{\"id\":\"end\",\"type\":\"endEvent\","
                + "\"props\":{}}],\"edges\":["
                + "{\"id\":\"f1\",\"source\":\"start\","
                + "\"target\":\"t1\"},"
                + "{\"id\":\"f2\",\"source\":\"t1\","
                + "\"target\":\"end\"}]}";
        var problems = validator.validateProblems("default",
                "idref17Audit", mapper.readTree(graph), xml);
        assertThat(problems.stream().filter(problem ->
                ProblemIds.BPMN_AUDIT_TYPE_MISSING
                        .equals(problem.id())).count())
                .as("audit dedupe: %s", problems).isEqualTo(1);
    }
}
