package com.example.spike.engineshared.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.RecordActionPort;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.flowable.bpmn.model.ExtensionAttribute;
import org.flowable.bpmn.model.ExtensionElement;
import org.flowable.bpmn.model.ServiceTask;
import org.flowable.engine.delegate.DelegateExecution;
import org.junit.jupiter.api.Test;

/**
 * Lát B2 field-first: compiler gắn delegate cho sr:recordAction
 * trên serviceTask BPMN/CMMN, tranh chấp/cấu hình sai chặn deploy,
 * delegate gọi port với tenant/đích/đầu vào/idempotency đúng.
 */
class RecordActionFieldTest {

    private static final String BPMN = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
              xmlns:flowable="http://flowable.org/bpmn"
              xmlns:sr="http://orchestrate.example/sr"
              id="defs" targetNamespace="http://example.com">
              <process id="p1" isExecutable="true">
                <startEvent id="start"/>
                <serviceTask id="act" name="Ghi biến động"
                  flowable:delegateExpression="${serviceRegistryTask}">
                  <extensionElements>
                    <sr:recordAction actionKey="stock.issue"
                      targetVariable="orderId"
                      inputVariables="quantity"
                      resultVariable="issueResult"
                      idempotency="{processInstanceId}:{activityId}:{var:quantity}"/>
                  </extensionElements>
                </serviceTask>
                <endEvent id="end"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="act"/>
                <sequenceFlow id="f2" sourceRef="act" targetRef="end"/>
              </process>
            </definitions>
            """;

    private static final String CMMN = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
              xmlns:flowable="http://flowable.org/cmmn"
              xmlns:sr="http://orchestrate.example/sr"
              id="defs" targetNamespace="http://example.com">
              <case id="c1">
                <casePlanModel id="plan" name="Hồ sơ">
                  <planItem id="piAct" definitionRef="act"/>
                  <task id="act" name="Ghi biến động" flowable:type="java">
                    <extensionElements>
                      <sr:recordAction actionKey="stock.issue"
                        targetVariable="orderId"/>
                    </extensionElements>
                  </task>
                </casePlanModel>
              </case>
            </definitions>
            """;

    @Test
    void bpmnServiceTaskCompilesToRecordActionDelegate() {
        String compiled = new ModelTypeTaskCompiler().compile(BPMN);
        assertTrue(compiled.contains("${recordActionTask}"),
                compiled);
        assertTrue(compiled.contains("recordAction"), compiled);
        assertTrue(compiled.contains("stock.issue"), compiled);
    }

    @Test
    void cmmnServiceTaskCompilesToRecordActionDelegate() {
        String compiled = new ModelTypeTaskCompiler().compile(CMMN);
        assertTrue(compiled.contains("${recordActionTask}"),
                compiled);
        assertTrue(compiled.contains("stock.issue"), compiled);
    }

    @Test
    void conflictingServiceReferenceBlocksDeploy() {
        String xml = BPMN.replace("</extensionElements>",
                "<sr:reference serviceKey=\"svc\"/>"
                        + "</extensionElements>");
        EngineException error = assertThrows(EngineException.class,
                () -> new ModelTypeTaskCompiler().compile(xml));
        assertTrue(error.getMessage().contains("serviceKey"),
                error.getMessage());
    }

    @Test
    void invalidActionKeyBlocksDeploy() {
        String xml = BPMN.replace("stock.issue", "9 bad key");
        assertThrows(EngineException.class,
                () -> new ModelTypeTaskCompiler().compile(xml));
    }

    @Test
    void delegateExecutesThroughPortWithTenantAndIdempotency() {
        UUID orderId = UUID.randomUUID();
        Map<String, Object> variables = new HashMap<>(Map.of(
                "orderId", orderId.toString(),
                "quantity", 3));
        RecordActionPort.Command[] captured =
                new RecordActionPort.Command[1];
        RecordActionTask task = new RecordActionTask(command -> {
            captured[0] = command;
            return new RecordActionPort.Result("exec-1",
                    command.actionKey(), 2, false, "order",
                    String.valueOf(command.targetRecordId()),
                    List.of(), List.of("m1"), List.of());
        });
        task.execute(execution(variables));
        assertEquals("tenant-a", captured[0].tenantId());
        assertEquals("stock.issue", captured[0].actionKey());
        assertEquals(orderId, captured[0].targetRecordId());
        assertEquals(3, captured[0].input().get("quantity"));
        assertEquals("proc-1:act:3",
                captured[0].idempotencyKey());
        Object result = variables.get("issueResult");
        assertTrue(result instanceof Map, String.valueOf(result));
        assertEquals("exec-1",
                ((Map<?, ?>) result).get("executionId"));
    }

    private DelegateExecution execution(
            Map<String, Object> variables) {
        ServiceTask flowElement = new ServiceTask();
        flowElement.setId("act");
        ExtensionElement extension = new ExtensionElement();
        extension.setName("recordAction");
        for (String[] attribute : new String[][]{
                {"actionKey", "stock.issue"},
                {"targetVariable", "orderId"},
                {"inputVariables", "quantity"},
                {"resultVariable", "issueResult"},
                {"idempotency",
                        "{processInstanceId}:{activityId}"
                                + ":{var:quantity}"}}) {
            ExtensionAttribute attr = new ExtensionAttribute();
            attr.setName(attribute[0]);
            attr.setValue(attribute[1]);
            extension.addAttribute(attr);
        }
        flowElement.addExtensionElement(extension);
        return (DelegateExecution) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{DelegateExecution.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getCurrentFlowElement" -> flowElement;
                    case "getTenantId" -> "tenant-a";
                    case "getProcessInstanceId" -> "proc-1";
                    case "getCurrentActivityId" -> "act";
                    case "getId" -> "exec-9";
                    case "getVariable" -> variables.get(
                            (String) args[0]);
                    case "setVariable" -> {
                        variables.put((String) args[0], args[1]);
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException(
                            method.getName());
                });
    }
}
