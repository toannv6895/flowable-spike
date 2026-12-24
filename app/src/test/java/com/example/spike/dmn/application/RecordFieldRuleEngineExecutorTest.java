package com.example.spike.dmn.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.RecordFieldPort;
import com.example.spike.engineshared.api.RecordPortException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.flowable.common.engine.impl.el.ExpressionManager;
import org.flowable.dmn.api.DecisionExecutionAuditContainer;
import org.flowable.dmn.api.ExecuteDecisionContext;
import org.flowable.dmn.engine.RuleEngineExecutor;
import org.flowable.dmn.engine.impl.hitpolicy.AbstractHitPolicy;
import org.flowable.dmn.model.Decision;
import org.flowable.dmn.model.DecisionTable;
import org.flowable.dmn.model.DmnExtensionAttribute;
import org.flowable.dmn.model.DmnExtensionElement;
import org.flowable.dmn.model.InputClause;
import org.flowable.dmn.model.LiteralExpression;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;

/**
 * Lát C core generic (ADR-0010): executor DMN native nạp
 * sr:recordField theo tenant của execution/case, thắng biến
 * caller, ép decimal chuỗi thành số; thiếu/không tồn tại/tenant
 * khác chặn fail-closed không lộ oracle.
 */
class RecordFieldRuleEngineExecutorTest {

    private static final String SR_NS =
            "http://orchestrate.example/sr";

    private final AtomicBoolean delegateCalled =
            new AtomicBoolean();
    private final AtomicReference<Map<String, Object>> seen =
            new AtomicReference<>();

    private RuleEngineExecutor delegate() {
        return new RuleEngineExecutor() {
            @Override
            public DecisionExecutionAuditContainer execute(
                    Decision decision,
                    ExecuteDecisionContext context) {
                delegateCalled.set(true);
                seen.set(context.getVariables());
                return null;
            }

            @Override
            public Map<String, AbstractHitPolicy>
                    getHitPolicyBehaviors() {
                return Map.of();
            }

            @Override
            public void setHitPolicyBehaviors(
                    Map<String, AbstractHitPolicy> behaviors) {
            }

            @Override
            public ExpressionManager getExpressionManager() {
                return null;
            }

            @Override
            public void setExpressionManager(
                    ExpressionManager expressionManager) {
            }

            @Override
            public ObjectMapper getObjectMapper() {
                return null;
            }

            @Override
            public void setObjectMapper(ObjectMapper mapper) {
            }
        };
    }

    private Decision decision(String namespace,
                              Map<String, String> binding) {
        InputClause input = new InputClause();
        input.setId("in_amount");
        LiteralExpression expression = new LiteralExpression();
        expression.setText("amount");
        expression.setTypeRef("number");
        input.setInputExpression(expression);
        if (binding != null) {
            DmnExtensionElement element =
                    new DmnExtensionElement();
            element.setName("recordField");
            element.setNamespace(namespace);
            binding.forEach((name, value) -> {
                DmnExtensionAttribute attribute =
                        new DmnExtensionAttribute();
                attribute.setName(name);
                attribute.setValue(value);
                element.getAttributes().put(name,
                        List.of(attribute));
            });
            input.addExtensionElement(element);
        }
        DecisionTable table = new DecisionTable();
        table.addInput(input);
        Decision decision = new Decision();
        decision.setId("approve");
        decision.setExpression(table);
        return decision;
    }

    private Decision boundDecision() {
        return decision(SR_NS, Map.of(
                "typeKey", "order",
                "recordIdVariable", "orderId",
                "field", "total"));
    }

    private ExecuteDecisionContext context(String tenant,
                                           Map<String, Object> vars) {
        ExecuteDecisionContext context =
                new ExecuteDecisionContext();
        context.setTenantId(tenant);
        context.setVariables(new LinkedHashMap<>(vars));
        return context;
    }

    @Test
    void loadsFieldForExecutionTenantAndCoercesDecimal() {
        UUID orderId = UUID.randomUUID();
        RecordFieldPort port = (tenant, typeKey, recordId,
                                field) -> {
            assertEquals("tenant-a", tenant);
            assertEquals("order", typeKey);
            assertEquals(orderId, recordId);
            assertEquals("total", field);
            return "250";
        };
        Map<String, Object> caller = new LinkedHashMap<>(Map.of(
                "orderId", orderId.toString(), "amount", 1));
        ExecuteDecisionContext context =
                context("tenant-a", caller);
        new RecordFieldRuleEngineExecutor(port, delegate())
                .execute(boundDecision(), context);
        assertTrue(delegateCalled.get());
        assertEquals(250.0, seen.get().get("amount"));
        // Giá trị đã nạp không ghi ngược biến caller.
        assertEquals(1, caller.get("amount"));
    }

    @Test
    void blankTenantReadsDefaultTenantRecord() {
        AtomicReference<String> tenant = new AtomicReference<>();
        RecordFieldPort port = (t, typeKey, recordId, field) -> {
            tenant.set(t);
            return 5;
        };
        new RecordFieldRuleEngineExecutor(port, delegate())
                .execute(boundDecision(), context(null, Map.of(
                        "orderId",
                        UUID.randomUUID().toString())));
        assertEquals("default", tenant.get());
    }

    @Test
    void missingRecordIdVariableFailsClosed() {
        RecordFieldRuleEngineExecutor executor =
                new RecordFieldRuleEngineExecutor(
                        (t, k, id, f) -> 1, delegate());
        EngineException error = assertThrows(
                EngineException.class, () -> executor.execute(
                        boundDecision(),
                        context("tenant-a", Map.of("amount", 999))));
        assertEquals(422, error.getStatus());
        assertFalse(delegateCalled.get());
    }

    @Test
    void otherTenantRecordFailsClosedWithoutOracle() {
        UUID orderId = UUID.randomUUID();
        RecordFieldPort port = (t, k, id, f) -> {
            throw new RecordPortException(
                    RecordPortException.RECORD_NOT_FOUND,
                    "Record not found");
        };
        RecordFieldRuleEngineExecutor executor =
                new RecordFieldRuleEngineExecutor(port, delegate());
        EngineException error = assertThrows(
                EngineException.class, () -> executor.execute(
                        boundDecision(), context("tenant-b",
                                Map.of("orderId",
                                        orderId.toString(),
                                        "amount", 999))));
        assertTrue(error.getMessage().contains(
                RecordPortException.RECORD_NOT_FOUND));
        assertFalse(error.getMessage().contains(
                orderId.toString()));
        assertFalse(error.getMessage().contains("tenant-b"));
        assertFalse(delegateCalled.get());
    }

    @Test
    void incompleteBindingAndNullValueFailClosed() {
        Decision incomplete = decision(SR_NS, Map.of(
                "typeKey", "order",
                "recordIdVariable", "orderId"));
        RecordFieldRuleEngineExecutor executor =
                new RecordFieldRuleEngineExecutor(
                        (t, k, id, f) -> 1, delegate());
        assertThrows(EngineException.class, () -> executor
                .execute(incomplete, context("tenant-a", Map.of(
                        "orderId",
                        UUID.randomUUID().toString()))));
        RecordFieldRuleEngineExecutor nullValue =
                new RecordFieldRuleEngineExecutor(
                        (t, k, id, f) -> null, delegate());
        assertThrows(EngineException.class, () -> nullValue
                .execute(boundDecision(),
                        context("tenant-a", Map.of(
                                "orderId",
                                UUID.randomUUID().toString(),
                                "amount", 999))));
        assertFalse(delegateCalled.get());
    }

    @Test
    void vendorNamespaceAndNoBindingPassThrough() {
        AtomicBoolean portCalled = new AtomicBoolean();
        RecordFieldPort port = (t, k, id, f) -> {
            portCalled.set(true);
            return 1;
        };
        RecordFieldRuleEngineExecutor executor =
                new RecordFieldRuleEngineExecutor(port, delegate());
        executor.execute(decision("http://vendor.example/x",
                        Map.of("typeKey", "order",
                                "recordIdVariable", "orderId",
                                "field", "total")),
                context("tenant-a", Map.of("amount", 7)));
        executor.execute(decision(SR_NS, null),
                context("tenant-a", Map.of("amount", 7)));
        assertTrue(delegateCalled.get());
        assertFalse(portCalled.get());
        assertEquals(7, seen.get().get("amount"));
    }
}
