package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.EngineDefinitionReader;

import com.example.spike.bpmn.application.BpmnValidator;
import com.example.spike.engineshared.api.XmlInspector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionRepository;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.notification.infrastructure.persistence.NotificationDefinitionRepository;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.ObjectMapper;

/**
 * SINH TỰ ĐỘNG từ mechanisms/model-reference-rules.csv bằng
 * gen_model_reference_tests.py (Olivia 2026-12-22: sửa gốc theo bảng quy tắc,
 * không vá biến thể IDREF). Mỗi loại tham chiếu lõi một cặp hợp lệ + vi phạm:
 * hợp lệ không có error, vi phạm phải bị validate chặn (§7.1 hai chiều).
 * Hàng unknown-probe trong bảng KHÔNG có ca ở đây (chưa probe, không bịa):

 * Chạy targeted heap nhỏ: MAVEN_OPTS=-Xmx384m mvn
 * -Dtest=ModelReferenceRulesParameterizedTest test (token ngưỡng 200MB,
 * backend -Xms128m -Xmx256m tối đa 384m). Sửa bảng thì chạy lại generator,
 * không sửa tay file này.
 */
class ModelReferenceRulesParameterizedTest {

    // Directory ghost (IDREF31): repo rỗng ngoài seed loan* — ghost
    // notification/decision/DMN key phải bị validate bắt, không chỉ
    // lỗi cấu trúc. Seed notification/decisionService tự materialise
    // (SrReferenceExistence), loanDecision DMN coi như có trong tenant.
    private final BpmnValidator validator = validatorWithDirectory();

    private static BpmnValidator validatorWithDirectory() {
        EngineDefinitionReader definitions =
                mock(EngineDefinitionReader.class);
        when(definitions
                .latestReferenceRow(
                        anyString(), anyString(), anyString()))
                .thenAnswer(inv -> "loanDecision".equals(
                        inv.getArgument(2))
                        ? Optional.of(new EngineDefinitionReader.ReferenceRow("dmn", "loanDecision", 1, null, null))
                        : Optional.empty());
        DecisionServiceDefinitionRepository decisionServices =
                mock(DecisionServiceDefinitionRepository.class);
        when(decisionServices
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(List.of());
        NotificationDefinitionRepository notifications =
                mock(NotificationDefinitionRepository.class);
        when(notifications
                .findByTenantIdAndNotificationKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(List.of());
        return new BpmnValidator(new XmlInspector(), null, null, null,
                definitions,
                Step7cDevAFakes.decisionCatalog(decisionServices),
                Step7cDevAFakes.notificationCatalog(notifications));
    }

    private final ObjectMapper mapper = new ObjectMapper();

    static Stream<Arguments> referenceCases() {
        return Stream.of(
            Arguments.of("sequenceFlow.targetRef [exists]", "", "<startEvent id=\"start\"/><userTask id=\"review\" flowable:assignee=\"olivia\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", false),
            Arguments.of("sequenceFlow.targetRef [missing]", "", "<startEvent id=\"start\"/><userTask id=\"review\" flowable:assignee=\"olivia\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"ghost\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", true),
            Arguments.of("lane.flowNodeRef [exists]", "", "<laneSet id=\"ls\"><lane id=\"l1\"><flowNodeRef>review</flowNodeRef></lane></laneSet><startEvent id=\"start\"/><userTask id=\"review\" flowable:assignee=\"olivia\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", false),
            Arguments.of("lane.flowNodeRef [missing]", "", "<laneSet id=\"ls\"><lane id=\"l1\"><flowNodeRef>ghost</flowNodeRef></lane></laneSet><startEvent id=\"start\"/><userTask id=\"review\" flowable:assignee=\"olivia\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", true),
            Arguments.of("messageEventDefinition.messageRef [exists]", "<message id=\"m1\" name=\"M\"/>", "<startEvent id=\"start\"><messageEventDefinition messageRef=\"m1\"/></startEvent><userTask id=\"review\" flowable:assignee=\"olivia\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", false),
            Arguments.of("messageEventDefinition.messageRef [missing]", "", "<startEvent id=\"start\"><messageEventDefinition messageRef=\"ghost\"/></startEvent><userTask id=\"review\" flowable:assignee=\"olivia\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", true),
            Arguments.of("signalEventDefinition.signalRef [exists]", "<signal id=\"s1\" name=\"S\"/>", "<startEvent id=\"start\"><signalEventDefinition signalRef=\"s1\"/></startEvent><userTask id=\"review\" flowable:assignee=\"olivia\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", false),
            Arguments.of("signalEventDefinition.signalRef [missing]", "", "<startEvent id=\"start\"><signalEventDefinition signalRef=\"ghost\"/></startEvent><userTask id=\"review\" flowable:assignee=\"olivia\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", true),
            Arguments.of("dataObjectReference.dataObjectRef [exists]", "", "<dataObject id=\"d1\" name=\"D\"/><dataObjectReference id=\"dr1\" dataObjectRef=\"d1\"/><startEvent id=\"start\"/><userTask id=\"review\" flowable:assignee=\"olivia\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", false),
            Arguments.of("dataObjectReference.dataObjectRef [missing]", "", "<dataObjectReference id=\"dr1\" dataObjectRef=\"ghost\"/><startEvent id=\"start\"/><userTask id=\"review\" flowable:assignee=\"olivia\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", true),
            Arguments.of("association.sourceRef/targetRef [exists]", "", "<startEvent id=\"start\"/><userTask id=\"review\" flowable:assignee=\"olivia\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/><textAnnotation id=\"ta1\"><text>x</text></textAnnotation><association id=\"a1\" sourceRef=\"review\" targetRef=\"ta1\"/>", false),
            Arguments.of("association.sourceRef/targetRef [missing]", "", "<startEvent id=\"start\"/><userTask id=\"review\" flowable:assignee=\"olivia\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/><association id=\"a1\" sourceRef=\"review\" targetRef=\"ghost\"/>", true),
            Arguments.of("boundaryEvent.attachedToRef [exists]", "", "<startEvent id=\"start\"/><userTask id=\"review\" flowable:assignee=\"olivia\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/><boundaryEvent id=\"b1\" attachedToRef=\"review\"><timerEventDefinition><timeDuration>PT1H</timeDuration></timerEventDefinition></boundaryEvent><sequenceFlow id=\"f3\" sourceRef=\"b1\" targetRef=\"end\"/>", false),
            Arguments.of("boundaryEvent.attachedToRef [missing]", "", "<startEvent id=\"start\"/><userTask id=\"review\" flowable:assignee=\"olivia\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/><boundaryEvent id=\"b1\" attachedToRef=\"ghost\"><timerEventDefinition><timeDuration>PT1H</timeDuration></timerEventDefinition></boundaryEvent><sequenceFlow id=\"f3\" sourceRef=\"b1\" targetRef=\"end\"/>", true),
            Arguments.of("correlationKey (định nghĩa) [exists]", "<correlationProperty id=\"cp1\"/><collaboration id=\"collab\"><correlationKey id=\"ck1\"><correlationPropertyRef>cp1</correlationPropertyRef></correlationKey></collaboration>", "<startEvent id=\"start\"/><userTask id=\"review\" flowable:assignee=\"olivia\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", false),
            Arguments.of("correlationKey (định nghĩa) [missing]", "<collaboration id=\"collab\"><correlationKey id=\"ck1\"><correlationPropertyRef>ghost</correlationPropertyRef></correlationKey></collaboration>", "<startEvent id=\"start\"/><userTask id=\"review\" flowable:assignee=\"olivia\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", true),
            Arguments.of("businessRuleTask.decisionTableReferenceKey [exists]", "", "<startEvent id=\"start\"/><businessRuleTask id=\"review\" flowable:decisionTableReferenceKey=\"loanDecision\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", false),
            Arguments.of("businessRuleTask.decisionTableReferenceKey [missing]", "", "<startEvent id=\"start\"/><businessRuleTask id=\"review\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", true),
            Arguments.of("sr:reference notification [exists]", "", "<startEvent id=\"start\"/><task id=\"review\"><extensionElements><sr:reference notificationKey=\"loanTaskNotification\"/></extensionElements></task><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", false),
            Arguments.of("sr:reference notification [missing]", "", "<startEvent id=\"start\"/><userTask id=\"review\" flowable:assignee=\"olivia\"><extensionElements><sr:reference notificationKey=\"loanTaskNotification\"/></extensionElements></userTask><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", true),
            Arguments.of("sr:reference decision [exists]", "", "<startEvent id=\"start\"/><decisionTask id=\"review\"><extensionElements><sr:reference decisionServiceKey=\"loanDecisionService\"/></extensionElements></decisionTask><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", false),
            Arguments.of("sr:reference decision [missing]", "", "<startEvent id=\"start\"/><userTask id=\"review\" flowable:assignee=\"olivia\"><extensionElements><sr:reference decisionServiceKey=\"loanDecisionService\"/></extensionElements></userTask><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", true),
            Arguments.of("sr:reference thứ hai trên cùng task [exists]", "", "<startEvent id=\"start\"/><serviceTask id=\"review\"><extensionElements><sr:reference formKey=\"loanForm\"/><sr:reference notificationKey=\"loanTaskNotification\"/></extensionElements></serviceTask><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", false),
            Arguments.of("sr:reference thứ hai trên cùng task [missing]", "", "<startEvent id=\"start\"/><userTask id=\"review\" flowable:assignee=\"olivia\"><extensionElements><sr:reference formKey=\"loanForm\"/><sr:reference notificationKey=\"loanTaskNotification\"/></extensionElements></userTask><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", true),
            Arguments.of("sr:reference trùng attr xung đột [exists]", "", "<startEvent id=\"start\"/><serviceTask id=\"review\"><extensionElements><sr:reference notificationKey=\"loanTaskNotification\"/><sr:reference notificationKey=\"loanTaskNotification\"/></extensionElements></serviceTask><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", false),
            Arguments.of("sr:reference trùng attr xung đột [missing]", "", "<startEvent id=\"start\"/><serviceTask id=\"review\"><extensionElements><sr:reference notificationKey=\"loanTaskNotification\"/><sr:reference notificationKey=\"secondNotification\"/></extensionElements></serviceTask><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", true),
            Arguments.of("XML dmn thiếu field [exists]", "", "<startEvent id=\"start\"/><serviceTask id=\"review\" flowable:type=\"dmn\"><extensionElements><flowable:field name=\"decisionTableReferenceKey\"><flowable:string>loanDecision</flowable:string></flowable:field><sr:reference decisionKey=\"loanDecision\"/></extensionElements></serviceTask><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", false),
            Arguments.of("XML dmn thiếu field [missing]", "", "<startEvent id=\"start\"/><serviceTask id=\"review\" flowable:type=\"dmn\"><extensionElements><sr:reference decisionKey=\"loanDecision\"/></extensionElements></serviceTask><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", true),
            Arguments.of("sr:reference notification [exists]", "", "<startEvent id=\"start\"/><serviceTask id=\"review\"><extensionElements><sr:reference notificationKey=\"loanTaskNotification\"/></extensionElements></serviceTask><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", false),
            Arguments.of("sr:reference notification [missing]", "", "<startEvent id=\"start\"/><serviceTask id=\"review\"><extensionElements><sr:reference notificationKey=\"ghostNotification\"/></extensionElements></serviceTask><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", true),
            Arguments.of("sr:reference decision [exists]", "", "<startEvent id=\"start\"/><serviceTask id=\"review\"><extensionElements><sr:reference decisionServiceKey=\"loanDecisionService\"/></extensionElements></serviceTask><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", false),
            Arguments.of("sr:reference decision [missing]", "", "<startEvent id=\"start\"/><serviceTask id=\"review\"><extensionElements><sr:reference decisionServiceKey=\"ghostDecisionService\"/></extensionElements></serviceTask><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", true),
            Arguments.of("businessRuleTask.decisionTableReferenceKey [exists]", "", "<startEvent id=\"start\"/><businessRuleTask id=\"review\" flowable:decisionTableReferenceKey=\"loanDecision\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", false),
            Arguments.of("businessRuleTask.decisionTableReferenceKey [missing]", "", "<startEvent id=\"start\"/><businessRuleTask id=\"review\" flowable:decisionTableReferenceKey=\"ghostDecision\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", true),
            Arguments.of("decisionKey graph vs XML field khác [exists]", "", "<startEvent id=\"start\"/><serviceTask id=\"review\" flowable:type=\"dmn\"><extensionElements><flowable:field name=\"decisionTableReferenceKey\"><flowable:string>loanDecision</flowable:string></flowable:field></extensionElements></serviceTask><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", false),
            Arguments.of("decisionKey graph vs XML field khác [missing]", "", "<startEvent id=\"start\"/><serviceTask id=\"review\" flowable:type=\"dmn\"><extensionElements><flowable:field name=\"decisionTableReferenceKey\"><flowable:string>ghostDecision</flowable:string></flowable:field></extensionElements></serviceTask><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", true),
            Arguments.of("compensation.activityRef [exists]", "", "<startEvent id=\"start\"/><userTask id=\"review\" flowable:assignee=\"olivia\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/><boundaryEvent id=\"b1\" attachedToRef=\"review\"><compensateEventDefinition activityRef=\"handler\"/></boundaryEvent><userTask id=\"handler\" isForCompensation=\"true\" flowable:assignee=\"olivia\"/>", false),
            Arguments.of("compensation.activityRef [missing]", "", "<startEvent id=\"start\"/><userTask id=\"review\" flowable:assignee=\"olivia\"/><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/><boundaryEvent id=\"b1\" attachedToRef=\"review\"><compensateEventDefinition activityRef=\"ghost\"/></boundaryEvent>", true),
            Arguments.of("ioSpecification.dataInputRefs/dataOutputRefs [exists]", "", "<startEvent id=\"start\"/><userTask id=\"review\" flowable:assignee=\"olivia\"><ioSpecification id=\"io1\"><dataInput id=\"in1\" name=\"in\"/><inputSet id=\"iset1\"><dataInputRefs>in1</dataInputRefs></inputSet><outputSet id=\"oset1\"/></ioSpecification></userTask><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", false),
            Arguments.of("ioSpecification.dataInputRefs/dataOutputRefs [missing]", "", "<startEvent id=\"start\"/><userTask id=\"review\" flowable:assignee=\"olivia\"><ioSpecification id=\"io1\"><dataInput id=\"in1\" name=\"in\"/><inputSet id=\"iset1\"><dataInputRefs>ghost</dataInputRefs></inputSet><outputSet id=\"oset1\"/></ioSpecification></userTask><endEvent id=\"end\"/><sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"review\"/><sequenceFlow id=\"f2\" sourceRef=\"review\" targetRef=\"end\"/>", true));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("referenceCases")
    void validateFollowsReferenceRulesTable(String rule, String definitionsExtra,
            String processInner, boolean expectError) throws Exception {
        Assumptions.assumeTrue(!rule.contains("unknown"), "unknown-probe: chưa chốt kỳ vọng");
        String xml = "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + "xmlns:sr=\"http://example.org/sr\" "
                + "targetNamespace=\"http://example.org/army\">"
                + definitionsExtra
                + "<process id=\"mrrProc\" isExecutable=\"true\">"
                + processInner + "</process></definitions>";
        List<ValidationProblem> problems = validator.validateProblems("default", "mrrProc",
                mapper.readTree("{\"nodes\":[],\"edges\":[]}"), xml);
        boolean hasError = problems.stream().anyMatch(ValidationProblem::isError);
        assertThat(hasError).as(rule + " -> " + problems).isEqualTo(expectError);
    }
}
