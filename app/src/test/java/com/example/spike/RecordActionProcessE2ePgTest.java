package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.example.spike.engineshared.api.ModelTaskCompiler;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordDefinitionService;
import com.example.spike.recordmodel.api.RecordModelException;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.api.StateTransition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataActionCommand;
import com.example.spike.recordstore.api.DataActionDefinition;
import com.example.spike.recordstore.api.MovementApi;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.recordstore.application.DataActionDefinitionService;

/**
 * E2E lát D core generic trên PostgreSQL thật: BPMN serviceTask và
 * CMMN service task mang {@code sr:recordAction} chạy executor hành
 * động khai báo (movement + rollup thật), kiểm số dư, đảo ngược,
 * idempotency replay/xung đột, guard chặn nguyên tử và tenant
 * fail-closed. Bỏ qua khi PG_TEST_URL chưa đặt, ví dụ:
 * PG_TEST_URL=jdbc:postgresql://127.0.0.1:18241/coreremaind
 * PG_TEST_USER=postgres PG_TEST_PASSWORD=... mvn -pl app -am
 * -Dtest=RecordActionProcessE2ePgTest test
 *
 * <p>Miền generic (hạn mức + chứng từ + dự án/giờ công), core không
 * khái niệm ERP. XML đi qua compiler deploy thật
 * ({@link ModelTaskCompiler}) rồi deploy engine theo tenant; định
 * nghĩa loại/hành động publish qua service thật, không seed SQL.
 */
@SpringBootTest(properties = {
        "spring.profiles.active=dev,postgres",
        "flowable.process.async-executor-activate=false",
        "flowable.cmmn.async-executor-activate=false",
        "flowable.eventregistry.async-executor-activate=false"
})
@EnabledIfEnvironmentVariable(named = "PG_TEST_URL", matches = ".+")
class RecordActionProcessE2ePgTest {

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> System.getenv("PG_TEST_URL"));
        registry.add("spring.datasource.username",
                () -> System.getenv().getOrDefault("PG_TEST_USER",
                        "postgres"));
        registry.add("spring.datasource.password",
                () -> System.getenv().getOrDefault("PG_TEST_PASSWORD",
                        ""));
    }

    @Autowired
    private RecordDefinitionService definitions;
    @Autowired
    private DataActionDefinitionService actions;
    @Autowired
    private RecordStore store;
    @Autowired
    private ModelTaskCompiler compiler;
    @Autowired
    private RepositoryService repositoryService;
    @Autowired
    private RuntimeService runtimeService;
    @Autowired
    private HistoryService historyService;
    @Autowired
    private CmmnRepositoryService cmmnRepositoryService;
    @Autowired
    private CmmnRuntimeService cmmnRuntimeService;

    private final String suffix = UUID.randomUUID().toString()
            .substring(0, 8);
    private final String tenantA = "e2e-d-a-" + suffix;
    private final String tenantB = "e2e-d-b-" + suffix;
    private final String allowanceType = "allowance_" + suffix;
    private final String leaveType = "leave_doc_" + suffix;
    private final String projectType = "project_" + suffix;
    private final String entryType = "time_entry_" + suffix;
    private final String approveKey = "leave.approve." + suffix;
    private final String cancelKey = "leave.cancel." + suffix;
    private final String postKey = "entry.post." + suffix;
    private final String voidKey = "entry.void." + suffix;

    private ActorContext admin(String tenant) {
        return new ActorContext(tenant, "admin-" + tenant,
                Set.of("admin", "staff"), ActorContext.Source.API);
    }

    @Test
    void bpmnAndCmmnRecordActionMovementRollupEndToEnd() {
        seedTypes(tenantA);
        seedTypes(tenantB);
        seedActions(tenantA);
        ActorContext adminA = admin(tenantA);
        ActorContext adminB = admin(tenantB);

        RecordView allowance = create(adminA, allowanceType,
                Map.of("employeeCode", "NV-" + suffix));
        store.appendMovements(adminA, List.of(
                MovementApi.AppendCommand.normal(allowanceType,
                        allowance.id(), "remaining",
                        new BigDecimal("12"), null, null)));
        RecordView leave = create(adminA, leaveType, Map.of(
                "allowanceRef", allowance.id().toString(),
                "days", "2.5"));
        RecordView project = create(adminA, projectType,
                Map.of("name", "Dự án " + suffix));
        RecordView entry = create(adminA, entryType, Map.of(
                "projectRef", project.id().toString(),
                "hours", "4"));
        assertBalance(adminA, allowance.id(), "12");
        assertEquals("0", mirror(adminA, projectType, project.id(),
                "totalHours"));

        // ---- BPMN: duyệt chứng từ (movement) + ghi giờ (rollup) ----
        String bpmn = bpmnXml();
        String compiled = compiler.compile(bpmn, tenantA);
        assertTrue(compiled.contains("${recordActionTask}"), compiled);
        deployBpmn(tenantA, compiled);
        Map<String, Object> vars = Map.of(
                "leaveId", leave.id().toString(),
                "entryId", entry.id().toString(),
                "confirm", true,
                "businessRef", "approve-" + suffix);
        String processId = runtimeService
                .startProcessInstanceByKeyAndTenantId(
                        "e2eApprove_" + suffix, vars, tenantA)
                .getId();
        assertBalance(adminA, allowance.id(), "9.5");
        assertEquals("APPROVED", status(adminA, leaveType, leave.id()));
        assertEquals("POSTED", status(adminA, entryType, entry.id()));
        assertEquals("4", mirror(adminA, projectType, project.id(),
                "totalHours"));
        assertEquals("1", mirror(adminA, projectType, project.id(),
                "entryCount"));
        assertEquals(Boolean.FALSE,
                historicResult(processId, "approveResult")
                        .get("replayed"));
        assertEquals(2, movements(adminA, allowance.id()).size());

        // ---- Idempotency: cùng businessRef = replay, không ghi đôi ----
        String replayId = runtimeService
                .startProcessInstanceByKeyAndTenantId(
                        "e2eApprove_" + suffix, vars, tenantA)
                .getId();
        assertEquals(Boolean.TRUE,
                historicResult(replayId, "approveResult")
                        .get("replayed"));
        assertEquals(Boolean.TRUE,
                historicResult(replayId, "postResult").get("replayed"));
        assertBalance(adminA, allowance.id(), "9.5");
        assertEquals(2, movements(adminA, allowance.id()).size());
        assertEquals("4", mirror(adminA, projectType, project.id(),
                "totalHours"));

        // Cùng khoá khác payload = xung đột, số dư nguyên vẹn.
        assertFailsWith("ACTION_IDEMPOTENCY_CONFLICT",
                () -> runtimeService
                .startProcessInstanceByKeyAndTenantId(
                        "e2eApprove_" + suffix,
                        Map.of("leaveId", leave.id().toString(),
                                "entryId", entry.id().toString(),
                                "confirm", false,
                                "businessRef", "approve-" + suffix),
                        tenantA));
        assertBalance(adminA, allowance.id(), "9.5");

        // ---- Guard: vượt số dư chặn nguyên tử, chứng từ còn DRAFT ----
        RecordView greedy = create(adminA, leaveType, Map.of(
                "allowanceRef", allowance.id().toString(),
                "days", "99"));
        assertFailsWith("BALANCE_GUARD_VIOLATED",
                () -> runtimeService
                .startProcessInstanceByKeyAndTenantId(
                        "e2eApprove_" + suffix,
                        Map.of("leaveId", greedy.id().toString(),
                                "entryId", entry.id().toString(),
                                "confirm", true,
                                "businessRef", "greedy-" + suffix),
                        tenantA));
        assertEquals("DRAFT", status(adminA, leaveType, greedy.id()));
        assertBalance(adminA, allowance.id(), "9.5");
        assertEquals(2, movements(adminA, allowance.id()).size());

        // ---- Tenant fail-closed: tenant B không thấy bản ghi/hành
        // động của A, quy trình B chạm đích A bị chặn, A nguyên vẹn ----
        assertTrue(store.get(adminB, allowanceType, allowance.id())
                .isEmpty());
        deployBpmn(tenantB, compiler.compile(bpmn, tenantB));
        assertFailsWith("RECORD_ACTION_NOT_FOUND",
                () -> runtimeService
                .startProcessInstanceByKeyAndTenantId(
                        "e2eApprove_" + suffix,
                        Map.of("leaveId", leave.id().toString(),
                                "entryId", entry.id().toString(),
                                "confirm", true,
                                "businessRef", "cross-" + suffix),
                        tenantB));
        assertBalance(adminA, allowance.id(), "9.5");
        assertEquals("APPROVED", status(adminA, leaveType, leave.id()));

        // ---- CMMN: huỷ chứng từ (đảo movement) + huỷ ghi giờ ----
        String cmmn = cmmnXml();
        String compiledCase = compiler.compile(cmmn, tenantA);
        assertTrue(compiledCase.contains("${recordActionTask}"),
                compiledCase);
        deployCmmn(tenantA, compiledCase);
        Map<String, Object> caseVars = Map.of(
                "leaveId", leave.id().toString(),
                "entryId", entry.id().toString(),
                "businessRef", "cancel-" + suffix);
        startCase(tenantA, caseVars);
        assertBalance(adminA, allowance.id(), "12");
        assertEquals("CANCELLED",
                status(adminA, leaveType, leave.id()));
        assertEquals("VOIDED", status(adminA, entryType, entry.id()));
        assertEquals("0", mirror(adminA, projectType, project.id(),
                "totalHours"));
        assertEquals("0", mirror(adminA, projectType, project.id(),
                "entryCount"));
        List<MovementApi.MovementEntry> entries =
                movements(adminA, allowance.id());
        assertEquals(3, entries.size());
        MovementApi.MovementEntry reversal = entries.stream()
                .filter(e -> e.kind() == MovementApi.Kind.REVERSAL)
                .findFirst().orElseThrow();
        MovementApi.MovementEntry deduction = entries.stream()
                .filter(e -> leave.id().equals(e.sourceRecordId())
                        && e.kind() == MovementApi.Kind.NORMAL)
                .findFirst().orElseThrow();
        assertEquals(0, new BigDecimal("2.5")
                .compareTo(reversal.delta()));
        assertEquals(deduction.movementId(), reversal.reversalOf());
        assertEquals(reversal.movementId(), deduction.reversedBy());
        assertEquals(approveKey, deduction.actionKey());

        // CMMN replay cùng businessRef: không đảo lần hai.
        startCase(tenantA, caseVars);
        assertBalance(adminA, allowance.id(), "12");
        assertEquals(3, movements(adminA, allowance.id()).size());

        // CMMN tenant B chạm đích A: fail-closed.
        deployCmmn(tenantB, compiler.compile(cmmn, tenantB));
        assertFailsWith("RECORD_ACTION_NOT_FOUND",
                () -> startCase(tenantB,
                Map.of("leaveId", leave.id().toString(),
                        "entryId", entry.id().toString(),
                        "businessRef", "cross-case-" + suffix)));
        assertBalance(adminA, allowance.id(), "12");

        // ---- Đối soát số dư/rollup lệch 0 ----
        assertTrue(store.reconcile(adminA,
                MovementApi.ScopeKind.MOVEMENT, allowanceType,
                "remaining").safeFindings().isEmpty());
        assertTrue(store.reconcile(adminA,
                MovementApi.ScopeKind.ROLLUP, projectType,
                "totalHours").safeFindings().isEmpty());
    }


    /** Lỗi phải mang đúng mã nghiệp vụ trong chuỗi cause, không lỗi lạ. */
    private void assertFailsWith(String code,
                                 org.junit.jupiter.api.function
                                         .Executable executable) {
        Exception error = assertThrows(Exception.class, executable);
        StringBuilder chain = new StringBuilder();
        for (Throwable cause = error; cause != null;
             cause = cause.getCause()) {
            chain.append(cause.getClass().getSimpleName())
                    .append(": ").append(cause.getMessage())
                    .append(" | ");
            if (cause instanceof org.flowable.engine.delegate
                    .BpmnError bpmnError) {
                chain.append("errorCode=")
                        .append(bpmnError.getErrorCode())
                        .append(" | ");
            }
            if (cause instanceof com.example.spike.engineshared.api
                    .RecordPortException portError) {
                chain.append("code=").append(portError.code())
                        .append(" | ");
            }
            if (cause instanceof com.example.spike.recordstore.api
                    .RecordStoreException storeError) {
                chain.append("errorCode=")
                        .append(storeError.errorCode())
                        .append(" | ");
            }
        }
        assertTrue(chain.toString().contains(code),
                "expected " + code + " in: " + chain);
    }

    // ---- Seed định nghĩa qua service thật ----

    private void seedTypes(String tenant) {
        List<RecordTypeDefinition> drafts = List.of(
                definition(tenant, allowanceType, "active", List.of(
                        field("employeeCode", "string", true),
                        movementField("remaining")), List.of()),
                definition(tenant, leaveType, "DRAFT", List.of(
                        ref("allowanceRef", allowanceType),
                        field("days", "decimal", true)),
                        List.of(transition("approve", "DRAFT",
                                        "APPROVED"),
                                transition("cancel", "APPROVED",
                                        "CANCELLED"))),
                definition(tenant, projectType, "active", List.of(
                        field("name", "string", true),
                        rollupField("totalHours", "sum", "hours"),
                        rollupField("entryCount", "count", null)),
                        List.of()),
                definition(tenant, entryType, "DRAFT", List.of(
                        ref("projectRef", projectType),
                        field("hours", "decimal", true)),
                        List.of(transition("post", "DRAFT", "POSTED"),
                                transition("void", "POSTED",
                                        "VOIDED"))));
        for (RecordTypeDefinition draft : drafts) {
            definitions.saveDraft(tenant, "designer", draft);
        }
        for (RecordTypeDefinition draft : drafts) {
            try {
                definitions.publish(tenant, "designer",
                        draft.typeKey());
            } catch (RecordModelException e) {
                throw new AssertionError("publish " + draft.typeKey()
                        + " failed: " + e.details(), e);
            }
        }
    }

    private void seedActions(String tenant) {
        ActorContext admin = admin(tenant);
        publishAction(admin, approveKey, leaveType,
                List.of(new DataActionDefinition.InputDef("confirm",
                        true)),
                List.of(new DataActionCommand.Step.AssertStep(
                                "confirm", null,
                                "$input.confirm == true",
                                "GUARD_CONFIRM_REQUIRED", "Chưa xác nhận"),
                        new DataActionCommand.Step.TransitionStep(
                                "approve", null, leaveType, null,
                                "approve"),
                        new DataActionCommand.Step.AppendMovementStep(
                                "deduct", null, "reference",
                                allowanceType, null, "allowanceRef",
                                null, null, null,
                                Map.of("remaining",
                                        new DataActionCommand.FieldValue
                                                .Expression(
                                                "-$record.days")),
                                null, false, null)));
        publishAction(admin, cancelKey, leaveType, List.of(),
                List.of(new DataActionCommand.Step.TransitionStep(
                                "cancel", null, leaveType, null,
                                "cancel"),
                        new DataActionCommand.Step
                                .ReverseMovementsStep("reverse", null,
                                false, null, false)));
        publishAction(admin, postKey, entryType, List.of(),
                List.of(new DataActionCommand.Step.TransitionStep(
                        "post", null, entryType, null, "post")));
        publishAction(admin, voidKey, entryType, List.of(),
                List.of(new DataActionCommand.Step.TransitionStep(
                        "void", null, entryType, null, "void")));
    }

    private void publishAction(ActorContext admin, String actionKey,
                               String targetTypeKey,
                               List<DataActionDefinition.InputDef> inputs,
                               List<DataActionCommand.Step> steps) {
        actions.saveDraft(admin, new DataActionDefinition(
                admin.tenantId(), actionKey, 0,
                DataActionDefinition.Status.DRAFT, Map.of(), List.of(),
                targetTypeKey, inputs, steps, null));
        actions.publish(admin, actionKey);
    }

    private RecordTypeDefinition definition(String tenant,
                                            String typeKey,
                                            String initialStatus,
                                            List<FieldDef> fields,
                                            List<StateTransition> ts) {
        return new RecordTypeDefinition(tenant, typeKey, 0,
                RecordTypeDefinition.DefinitionStatus.DRAFT, null,
                fields, List.of("admin", "staff"), initialStatus,
                null, Map.of(), ts);
    }

    private StateTransition transition(String name, String from,
                                       String to) {
        return new StateTransition(name, List.of(from), to, null,
                Map.of());
    }

    private FieldDef field(String name, String typeRef,
                           boolean required) {
        return new FieldDef(name, typeRef, FieldKind.SCALAR, required,
                false, false, false, false, null, null, null, null,
                null, null, null, null, Map.of(), null, true, false,
                null, null);
    }

    private FieldDef ref(String name, String target) {
        return new FieldDef(name, null, FieldKind.REFERENCE,
                false, false, false, false, false, null, null, null,
                null, null, null,
                new FieldDef.ReferenceDef(target,
                        FieldDef.OnDeleteBehavior.BLOCK),
                null, Map.of(), null, true, false, null, null);
    }

    private FieldDef movementField(String name) {
        return new FieldDef(name, "decimal", FieldKind.SCALAR, false,
                false, false, false, false, null, null, null, null,
                null, null, null, null, Map.of(), null, true, false,
                new FieldDef.MovementDef(1, "0", null,
                        "$balanceAfter >= 0",
                        "Còn {balanceBefore}, biến động {delta} "
                                + "đưa về {balanceAfter}",
                        null, "enforce"),
                null);
    }

    private FieldDef rollupField(String name, String function,
                                 String sourceField) {
        return new FieldDef(name, "decimal", FieldKind.SCALAR, false,
                false, false, false, false, null, null, null, null,
                null, null, null, null, Map.of(), null, true, false,
                null, new FieldDef.RollupDef("inverseReference",
                        entryType, "projectRef", null, null, function,
                        sourceField, "$source.status == 'POSTED'", 2));
    }

    // ---- XML quy trình/hồ sơ ----

    private String bpmnXml() {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                  xmlns:flowable="http://flowable.org/bpmn"
                  xmlns:sr="http://orchestrate.example/sr"
                  id="defs" targetNamespace="http://example.com">
                  <process id="e2eApprove_%s" isExecutable="true">
                    <startEvent id="start"/>
                    <serviceTask id="approveTask" name="Duyệt chứng từ">
                      <extensionElements>
                        <sr:recordAction actionKey="%s"
                          targetVariable="leaveId"
                          inputVariables="confirm"
                          resultVariable="approveResult"
                          idempotency="{var:businessRef}:{activityId}"/>
                      </extensionElements>
                    </serviceTask>
                    <serviceTask id="postTask" name="Ghi giờ">
                      <extensionElements>
                        <sr:recordAction actionKey="%s"
                          targetVariable="entryId"
                          resultVariable="postResult"
                          idempotency="{var:businessRef}:{activityId}"/>
                      </extensionElements>
                    </serviceTask>
                    <endEvent id="end"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="approveTask"/>
                    <sequenceFlow id="f2" sourceRef="approveTask" targetRef="postTask"/>
                    <sequenceFlow id="f3" sourceRef="postTask" targetRef="end"/>
                  </process>
                </definitions>
                """.formatted(suffix, approveKey, postKey);
    }

    private String cmmnXml() {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                  xmlns:flowable="http://flowable.org/cmmn"
                  xmlns:sr="http://orchestrate.example/sr"
                  id="defs" targetNamespace="http://example.com">
                  <case id="e2eCancel_%s">
                    <casePlanModel id="plan" name="Huỷ chứng từ">
                      <planItem id="piCancel" definitionRef="cancelTask"/>
                      <planItem id="piVoid" definitionRef="voidTask"/>
                      <task id="cancelTask" name="Huỷ chứng từ" flowable:type="java">
                        <extensionElements>
                          <sr:recordAction actionKey="%s"
                            targetVariable="leaveId"
                            resultVariable="cancelResult"
                            idempotency="{var:businessRef}:{activityId}"/>
                        </extensionElements>
                      </task>
                      <task id="voidTask" name="Huỷ ghi giờ" flowable:type="java">
                        <extensionElements>
                          <sr:recordAction actionKey="%s"
                            targetVariable="entryId"
                            resultVariable="voidResult"
                            idempotency="{var:businessRef}:{activityId}"/>
                        </extensionElements>
                      </task>
                    </casePlanModel>
                  </case>
                </definitions>
                """.formatted(suffix, cancelKey, voidKey);
    }

    private void deployBpmn(String tenant, String xml) {
        repositoryService.createDeployment()
                .name("e2e-d-" + suffix)
                .tenantId(tenant)
                .addString("e2eApprove_" + suffix + ".bpmn20.xml", xml)
                .deploy();
    }

    private void deployCmmn(String tenant, String xml) {
        cmmnRepositoryService.createDeployment()
                .name("e2e-d-" + suffix)
                .tenantId(tenant)
                .addString("e2eCancel_" + suffix + ".cmmn", xml)
                .deploy();
    }

    private void startCase(String tenant, Map<String, Object> vars) {
        cmmnRuntimeService.createCaseInstanceBuilder()
                .caseDefinitionKey("e2eCancel_" + suffix)
                .tenantId(tenant)
                .variables(vars)
                .start();
    }

    // ---- Đọc trạng thái ----

    private RecordView create(ActorContext actor, String typeKey,
                              Map<String, Object> data) {
        return store.create(actor,
                new RecordCommands.CreateRecordCommand(typeKey, null,
                        null, null, null, data));
    }

    private String status(ActorContext actor, String typeKey, UUID id) {
        return store.get(actor, typeKey, id).orElseThrow().status();
    }

    private String mirror(ActorContext actor, String typeKey, UUID id,
                          String field) {
        Object value = store.get(actor, typeKey, id).orElseThrow()
                .data().get(field);
        return value == null ? null : value.toString();
    }

    private List<MovementApi.MovementEntry> movements(
            ActorContext actor, UUID allowanceId) {
        return store.movements(actor, allowanceType, allowanceId,
                "remaining", null, 50);
    }

    private void assertBalance(ActorContext actor, UUID allowanceId,
                               String expected) {
        MovementApi.BalanceView balance = store
                .balances(actor, allowanceType, allowanceId).stream()
                .filter(b -> b.fieldKey().equals("remaining"))
                .findFirst().orElseThrow();
        assertEquals(0, new BigDecimal(expected)
                .compareTo(balance.balance()),
                "balance=" + balance);
        assertEquals(0, new BigDecimal(expected)
                .compareTo(balance.movementSum()),
                "movementSum=" + balance);
        assertEquals(0, new BigDecimal(expected)
                .compareTo(balance.mirror()), "mirror=" + balance);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> historicResult(String processId,
                                               String variable) {
        Object value = historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(processId)
                .variableName(variable)
                .singleResult()
                .getValue();
        assertTrue(value instanceof Map, String.valueOf(value));
        Map<String, Object> result = (Map<String, Object>) value;
        assertFalse(String.valueOf(result.get("executionId"))
                .isBlank());
        return result;
    }
}
