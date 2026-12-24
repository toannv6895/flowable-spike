package com.example.spike.recordstore.application;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.spike.expression.api.CostLimits;
import com.example.spike.expression.api.EvalContext;
import com.example.spike.expression.api.Evaluator;
import com.example.spike.expression.api.ExpressionParser;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataActionCommand;
import com.example.spike.recordstore.api.DataActionExecutor;
import com.example.spike.recordstore.api.DataActionResult;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.recordstore.domain.DefinitionSnapshot;
import com.example.spike.recordstore.domain.ExecutionBinding;
import com.example.spike.recordstore.domain.RecordIds;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Executor hành động khai báo trên PostgreSQL (ADR-0003): mở một
 * giao dịch Spring, chèn hàng execution {@code running} trước
 * (unique tenant+action+key là cơ chế idempotency đồng thời), chạy
 * bước qua {@link RecordStore} tham gia cùng giao dịch (R0), đóng
 * execution {@code succeeded} + kết quả trong cùng giao dịch.
 * Assert/guard/quyền hỏng = rollback toàn bộ, khoá không bị tiêu.
 */
@Service
@Profile("postgres")
public class JdbcDataActionExecutor implements DataActionExecutor {

    private static final Logger LOG =
            LoggerFactory.getLogger(JdbcDataActionExecutor.class);
    private static final String STORE_ERROR = "RECORD_STORE_ERROR";
    private static final int TX_TIMEOUT_SECONDS = 10;
    private static final int RETENTION_DAYS = 90;
    private static final Set<String> NUMERIC_REFS = Set.of(
            "integer", "long", "decimal", "double", "float", "number",
            "money", "quantity");

    private final DataSource dataSource;
    private final RecordStore store;
    private final ObjectProvider<ExpressionParser> parser;
    private final ObjectProvider<Evaluator> evaluator;
    private final TransactionTemplate tx;
    private final ObjectMapper mapper = new ObjectMapper();

    public JdbcDataActionExecutor(DataSource dataSource, RecordStore store,
                                  ObjectProvider<ExpressionParser> parser,
                                  ObjectProvider<Evaluator> evaluator) {
        this.dataSource = dataSource;
        this.store = store;
        this.parser = parser;
        this.evaluator = evaluator;
        this.tx = new TransactionTemplate(
                new DataSourceTransactionManager(dataSource));
        this.tx.setTimeout(TX_TIMEOUT_SECONDS);
    }

    /** Trùng khoá idempotency: giao dịch này đã rollback, đọc bản đã commit. */
    private static final class IdempotencyRace extends RuntimeException {
    }

    @Override
    public DataActionResult execute(ActorContext actor,
                                    DataActionCommand command) {
        DataActionPayloads.validate(command);
        requireCaller(actor, command);
        String payloadHash = DataActionPayloads.payloadHash(actor, command);
        try {
            return tx.execute(status -> runInTx(actor, command, payloadHash));
        } catch (IdempotencyRace race) {
            return replayOrConflict(actor, command, payloadHash);
        }
    }

    @Override
    public DataActionResult dryRun(ActorContext actor,
                                   DataActionCommand command) {
        // Khoá tổng hợp riêng: dry-run không tiêu khoá của bề mặt,
        // id bản ghi tạo dự báo không trùng id lần chạy thật.
        DataActionCommand probe = new DataActionCommand(
                command.actionKey(), command.actionVersion(),
                command.callerGroups(), command.targetTypeKey(),
                command.targetId(), command.expectedRowVersion(),
                command.input(), command.steps(),
                "dry-run-" + RecordIds.newUuidV7(),
                command.correlationId());
        DataActionPayloads.validate(probe);
        requireCaller(actor, probe);
        return tx.execute(status -> {
            status.setRollbackOnly();
            UUID executionId = RecordIds.newUuidV7();
            Instant startedAt = Instant.now();
            UUID previousBinding = ExecutionBinding.bind(executionId);
            try {
                Run run = new Run(actor, probe, startedAt);
                run.lockTarget();
                for (DataActionCommand.Step step : probe.safeSteps()) {
                    run.step(step);
                }
                return run.result(executionId, Instant.now(),
                        DataActionResult.Status.DRY_RUN, true);
            } finally {
                ExecutionBinding.restore(previousBinding);
            }
        });
    }

    private void requireCaller(ActorContext actor,
                               DataActionCommand command) {
        if (actor.groups().contains(DefinitionSnapshot.ADMIN_GROUP)) {
            return;
        }
        boolean allowed = command.safeCallerGroups().stream()
                .anyMatch(actor.groups()::contains);
        if (!allowed) {
            // Ngoài quyền gọi = không tìm thấy thống nhất (ADR-0003).
            throw new RecordStoreException(ErrorCodes.NOT_FOUND,
                    "Không tìm thấy hành động");
        }
    }

    private DataActionResult runInTx(ActorContext actor,
                                     DataActionCommand command,
                                     String payloadHash) {
        UUID executionId = RecordIds.newUuidV7();
        Instant startedAt = Instant.now();
        UUID previousBinding = ExecutionBinding.bind(executionId);
        try {
            insertExecution(actor, command, payloadHash, executionId,
                    startedAt);
            Run run = new Run(actor, command, startedAt);
            run.lockTarget();
            for (DataActionCommand.Step step : command.safeSteps()) {
                run.step(step);
            }
            Instant finishedAt = Instant.now();
            DataActionResult result = run.result(executionId, finishedAt,
                    DataActionResult.Status.SUCCEEDED, false);
            closeExecution(executionId, result, finishedAt);
            return result;
        } finally {
            ExecutionBinding.restore(previousBinding);
        }
    }

    private void insertExecution(ActorContext actor,
                                 DataActionCommand command,
                                 String payloadHash, UUID executionId,
                                 Instant startedAt) {
        Connection conn = DataSourceUtils.getConnection(dataSource);
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO data_action_execution (id, tenant_id, "
                        + "action_key, action_version, idempotency_key, "
                        + "payload_hash, actor_id, source, "
                        + "target_type_key, target_id, status, "
                        + "correlation_id, started_at, expires_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'running', "
                        + "?, ?, ?)")) {
            ps.setObject(1, executionId);
            ps.setString(2, actor.tenantId());
            ps.setString(3, command.actionKey());
            ps.setInt(4, command.actionVersion());
            ps.setString(5, command.idempotencyKey());
            ps.setString(6, payloadHash);
            ps.setString(7, actor.userId());
            ps.setString(8, actor.source().name().toLowerCase());
            ps.setString(9, command.targetTypeKey());
            ps.setObject(10, command.targetId());
            ps.setString(11, command.correlationId());
            ps.setObject(12, OffsetDateTime.ofInstant(startedAt,
                    ZoneOffset.UTC));
            ps.setObject(13, OffsetDateTime.ofInstant(
                    startedAt.plus(RETENTION_DAYS, ChronoUnit.DAYS),
                    ZoneOffset.UTC));
            ps.executeUpdate();
        } catch (SQLException e) {
            if ("23505".equals(e.getSQLState()) && e.getMessage() != null
                    && e.getMessage()
                            .contains("uq_data_action_execution_idem")) {
                throw new IdempotencyRace();
            }
            throw storeError(e);
        } finally {
            DataSourceUtils.releaseConnection(conn, dataSource);
        }
    }

    private void closeExecution(UUID executionId, DataActionResult result,
                                Instant finishedAt) {
        Connection conn = DataSourceUtils.getConnection(dataSource);
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE data_action_execution SET status = 'succeeded', "
                        + "result_json = ?::jsonb, finished_at = ? "
                        + "WHERE id = ?")) {
            ps.setString(1, mapper.writeValueAsString(resultNode(result)));
            ps.setObject(2, OffsetDateTime.ofInstant(finishedAt,
                    ZoneOffset.UTC));
            ps.setObject(3, executionId);
            if (ps.executeUpdate() != 1) {
                throw new RecordStoreException(STORE_ERROR,
                        "Không đóng được execution");
            }
        } catch (SQLException e) {
            throw storeError(e);
        } finally {
            DataSourceUtils.releaseConnection(conn, dataSource);
        }
    }

    private DataActionResult replayOrConflict(ActorContext actor,
                                              DataActionCommand command,
                                              String payloadHash) {
        Optional<StoredExecution> stored = findByKey(actor,
                command.actionKey(), command.idempotencyKey());
        if (stored.isEmpty()) {
            // Giao dịch thắng đã rollback sau khi ta chờ unique index
            // nhưng trước khi đọc: thử chạy thật một lần nữa.
            return tx.execute(status -> runInTx(actor, command,
                    payloadHash));
        }
        StoredExecution execution = stored.get();
        if (!execution.payloadHash().equals(payloadHash)) {
            throw new RecordStoreException(
                    ErrorCodes.ACTION_IDEMPOTENCY_CONFLICT,
                    "Khoá idempotency đã dùng cho payload khác");
        }
        if (execution.result() == null) {
            throw new RecordStoreException(
                    ErrorCodes.ACTION_IDEMPOTENCY_CONFLICT,
                    "Execution cùng khoá chưa hoàn tất, tra cứu lại sau");
        }
        return execution.result().asReplayed();
    }

    @Override
    public Optional<DataActionResult> execution(ActorContext actor,
                                                UUID executionId) {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT actor_id, payload_hash, result_json::text "
                             + "FROM data_action_execution "
                             + "WHERE tenant_id = ? AND id = ?")) {
            ps.setString(1, actor.tenantId());
            ps.setObject(2, executionId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                boolean own = actor.userId().equals(rs.getString(1));
                boolean admin = actor.groups()
                        .contains(DefinitionSnapshot.ADMIN_GROUP);
                if (!own && !admin) {
                    return Optional.empty();
                }
                String json = rs.getString(3);
                return json == null ? Optional.empty()
                        : Optional.of(parseResult(json));
            }
        } catch (SQLException e) {
            throw storeError(e);
        }
    }

    private record StoredExecution(String payloadHash,
                                   DataActionResult result) {
    }

    private Optional<StoredExecution> findByKey(ActorContext actor,
                                                String actionKey,
                                                String idempotencyKey) {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT payload_hash, result_json::text "
                             + "FROM data_action_execution "
                             + "WHERE tenant_id = ? AND action_key = ? "
                             + "AND idempotency_key = ?")) {
            ps.setString(1, actor.tenantId());
            ps.setString(2, actionKey);
            ps.setString(3, idempotencyKey);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                String json = rs.getString(2);
                return Optional.of(new StoredExecution(rs.getString(1),
                        json == null ? null : parseResult(json)));
            }
        } catch (SQLException e) {
            throw storeError(e);
        }
    }

    private RecordStoreException storeError(SQLException e) {
        LOG.warn("executor lỗi SQL {}: {}", e.getSQLState(),
                e.getMessage());
        return new RecordStoreException(STORE_ERROR,
                "Kho bản ghi gặp lỗi, thử lại sau");
    }

    // ---- Một lần chạy ----

    private final class Run {
        private final ActorContext actor;
        private final DataActionCommand command;
        private final Instant now;
        private final Map<String, RecordView> createdByStep =
                new LinkedHashMap<>();
        private final List<DataActionResult.RecordRef> created =
                new ArrayList<>();
        private final List<DataActionResult.RecordRef> updated =
                new ArrayList<>();
        private final List<DataActionResult.RecordRef> deleted =
                new ArrayList<>();
        private final List<DataActionResult.TransitionRef> transitions =
                new ArrayList<>();
        private final List<DataActionResult.StepTrace> trace =
                new ArrayList<>();
        private RecordView target;

        Run(ActorContext actor, DataActionCommand command, Instant now) {
            this.actor = actor;
            this.command = command;
            this.now = now;
        }

        void lockTarget() {
            if (command.targetId() == null) {
                return;
            }
            target = store.getForUpdate(actor, command.targetTypeKey(),
                    command.targetId()).orElseThrow(() ->
                    new RecordStoreException(ErrorCodes.NOT_FOUND,
                            "Không tìm thấy bản ghi đích"));
            if (command.expectedRowVersion() != null
                    && command.expectedRowVersion() != target.rowVersion()) {
                throw new RecordStoreException(ErrorCodes.VERSION_CONFLICT,
                        "Bản ghi đích đã thay đổi (phiên bản hiện tại "
                                + target.rowVersion()
                                + "), nạp lại rồi thử lại");
            }
        }

        void step(DataActionCommand.Step step) {
            if (step.when() != null && !step.when().isBlank()
                    && !evaluateBoolean(step.when())) {
                trace.add(new DataActionResult.StepTrace(step.stepId(),
                        kind(step), "SKIPPED", null));
                return;
            }
            switch (step) {
                case DataActionCommand.Step.AssertStep s -> assertStep(s);
                case DataActionCommand.Step.CreateStep s -> createStep(s);
                case DataActionCommand.Step.UpdateStep s -> updateStep(s);
                case DataActionCommand.Step.DeleteStep s -> deleteStep(s);
                case DataActionCommand.Step.TransitionStep s ->
                        transitionStep(s);
            }
        }

        private String kind(DataActionCommand.Step step) {
            return switch (step) {
                case DataActionCommand.Step.AssertStep s -> "assert";
                case DataActionCommand.Step.CreateStep s -> "create";
                case DataActionCommand.Step.UpdateStep s -> "update";
                case DataActionCommand.Step.DeleteStep s -> "delete";
                case DataActionCommand.Step.TransitionStep s ->
                        "transition";
            };
        }

        private void assertStep(DataActionCommand.Step.AssertStep step) {
            if (!evaluateBoolean(step.expression())) {
                throw new RecordStoreException(
                        ErrorCodes.ACTION_GUARD_BLOCKED,
                        step.message() == null || step.message().isBlank()
                                ? "Điều kiện chặn của hành động không thoả"
                                : step.message());
            }
            trace.add(new DataActionResult.StepTrace(step.stepId(),
                    "assert", "APPLIED",
                    target == null ? null : target.id()));
        }

        private void createStep(DataActionCommand.Step.CreateStep step) {
            UUID parentId = step.parentStepId() != null
                    ? createdByStep.get(step.parentStepId()).id()
                    : step.parentId();
            RecordView view = store.create(actor,
                    new RecordCommands.CreateRecordCommand(step.typeKey(),
                            DataActionPayloads.deterministicCreateId(actor,
                                    command, step.stepId()),
                            parentId, step.businessKey(), step.externalId(),
                            resolveValues(step.fieldValues())));
            createdByStep.put(step.stepId(), view);
            created.add(ref(view));
            trace.add(new DataActionResult.StepTrace(step.stepId(),
                    "create", "APPLIED", view.id()));
        }

        private void updateStep(DataActionCommand.Step.UpdateStep step) {
            RecordView current = requireTarget(step.typeKey(),
                    step.targetId());
            Map<String, Object> data = new LinkedHashMap<>(current.data());
            data.putAll(resolveValues(step.fieldValues()));
            RecordView view = store.update(actor,
                    new RecordCommands.UpdateRecordCommand(current.id(),
                            current.rowVersion(), data));
            updated.add(ref(view));
            refreshTarget(view);
            trace.add(new DataActionResult.StepTrace(step.stepId(),
                    "update", "APPLIED", view.id()));
        }

        private void deleteStep(DataActionCommand.Step.DeleteStep step) {
            RecordView current = requireTarget(step.typeKey(),
                    step.targetId());
            RecordView view = store.delete(actor,
                    new RecordCommands.DeleteRecordCommand(current.id(),
                            current.rowVersion()));
            deleted.add(ref(view));
            refreshTarget(view);
            trace.add(new DataActionResult.StepTrace(step.stepId(),
                    "delete", "APPLIED", view.id()));
        }

        private void transitionStep(
                DataActionCommand.Step.TransitionStep step) {
            RecordView current = requireTarget(step.typeKey(),
                    step.targetId());
            RecordView view = store.transition(actor,
                    new RecordCommands.TransitionRecordCommand(current.id(),
                            current.rowVersion(), step.transitionName()));
            transitions.add(new DataActionResult.TransitionRef(
                    view.typeKey(), view.id(), current.status(),
                    view.status()));
            refreshTarget(view);
            trace.add(new DataActionResult.StepTrace(step.stepId(),
                    "transition", "APPLIED", view.id()));
        }

        private RecordView requireTarget(String typeKey, UUID targetId) {
            if (targetId == null) {
                if (target == null) {
                    throw new RecordStoreException(
                            ErrorCodes.ACTION_INPUT_INVALID,
                            "Bước thiếu đích và lệnh không có đích chính");
                }
                // Nạp lại trong giao dịch: rowVersion mới nhất sau
                // các bước trước, hàng đã khoá từ lockTarget/bước trước.
                return store.getForUpdate(actor, target.typeKey(),
                        target.id()).orElseThrow(() ->
                        new RecordStoreException(ErrorCodes.NOT_FOUND,
                                "Không tìm thấy bản ghi đích"));
            }
            return store.getForUpdate(actor, typeKey, targetId)
                    .orElseThrow(() -> new RecordStoreException(
                            ErrorCodes.NOT_FOUND,
                            "Không tìm thấy bản ghi đích"));
        }

        private void refreshTarget(RecordView view) {
            if (target != null && target.id().equals(view.id())) {
                target = view;
            }
        }

        private Map<String, Object> resolveValues(
                Map<String, DataActionCommand.FieldValue> fieldValues) {
            Map<String, Object> out = new LinkedHashMap<>();
            if (fieldValues == null) {
                return out;
            }
            for (Map.Entry<String, DataActionCommand.FieldValue> entry
                    : fieldValues.entrySet()) {
                Object value = switch (entry.getValue()) {
                    case DataActionCommand.FieldValue.Literal v ->
                            v.value();
                    case DataActionCommand.FieldValue.InputRef v -> {
                        if (!command.safeInput().containsKey(v.inputName())) {
                            throw new RecordStoreException(
                                    ErrorCodes.ACTION_INPUT_INVALID,
                                    "Thiếu đầu vào " + v.inputName());
                        }
                        yield command.safeInput().get(v.inputName());
                    }
                    case DataActionCommand.FieldValue.Expression v ->
                            normalizeValue(evaluate(v.expression()));
                    case DataActionCommand.FieldValue.StepRef v ->
                            createdByStep.get(v.stepId()).id().toString();
                };
                out.put(entry.getKey(), value);
            }
            return out;
        }

        private Object normalizeValue(Object value) {
            return switch (value) {
                case null -> null;
                case BigDecimal decimal ->
                        decimal.stripTrailingZeros().toPlainString();
                case Instant instant -> instant.toString();
                default -> value;
            };
        }

        private boolean evaluateBoolean(String expression) {
            return Boolean.TRUE.equals(evaluate(expression));
        }

        private Object evaluate(String expression) {
            if (parser.getIfAvailable() == null
                    || evaluator.getIfAvailable() == null) {
                throw new RecordStoreException(
                        "RECORD_EXPRESSION_ENGINE_UNAVAILABLE",
                        "Hành động có biểu thức nhưng bộ máy biểu thức "
                                + "chưa sẵn sàng");
            }
            EvalContext context = new EvalContext(recordContext(),
                    command.safeInput(), actor.userId(), now,
                    ZoneId.of("Asia/Ho_Chi_Minh"), Map.of());
            return evaluator.getObject().evaluate(
                    parser.getObject().parse(expression,
                            CostLimits.DEFAULT),
                    context, CostLimits.DEFAULT);
        }

        /** $record: dữ liệu đích chính (decimal đã ép kiểu) + hệ thống. */
        private Map<String, Object> recordContext() {
            if (target == null) {
                return Map.of();
            }
            RecordView current = store.get(actor, target.typeKey(),
                    target.id()).orElse(target);
            Map<String, Object> record = new LinkedHashMap<>();
            RecordTypeDefinition definition = store.definition(actor,
                    current.typeKey()).orElse(null);
            for (Map.Entry<String, Object> entry
                    : current.data().entrySet()) {
                Object value = entry.getValue();
                FieldDef field = definition == null ? null
                        : definition.field(entry.getKey());
                if (field != null && value instanceof String text
                        && field.typeRef() != null && NUMERIC_REFS.contains(
                                field.typeRef().trim().toLowerCase())) {
                    try {
                        value = new BigDecimal(text);
                    } catch (NumberFormatException ignored) {
                        value = text;
                    }
                }
                record.put(entry.getKey(), value);
            }
            record.put("status", current.status());
            record.put("createdBy", current.createdBy());
            record.put("updatedBy", current.updatedBy());
            record.put("createdAt", current.createdAt());
            record.put("updatedAt", current.updatedAt());
            record.put("rowVersion",
                    BigDecimal.valueOf(current.rowVersion()));
            record.put("id", current.id().toString());
            return record;
        }

        DataActionResult result(UUID executionId, Instant finishedAt,
                                DataActionResult.Status status,
                                boolean dryRun) {
            return new DataActionResult(executionId, command.actionKey(),
                    command.actionVersion(), status, false, dryRun,
                    target == null ? null : ref(target),
                    List.copyOf(created), List.copyOf(updated),
                    List.copyOf(deleted), List.copyOf(transitions),
                    List.copyOf(trace), now, finishedAt);
        }

        private DataActionResult.RecordRef ref(RecordView view) {
            return new DataActionResult.RecordRef(view.typeKey(), view.id(),
                    view.status(), view.rowVersion());
        }
    }

    // ---- result_json: hình dạng allowlist, parse thủ công ----

    private Map<String, Object> resultNode(DataActionResult result) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("executionId", result.executionId().toString());
        node.put("actionKey", result.actionKey());
        node.put("actionVersion", result.actionVersion());
        node.put("status", result.status().name());
        node.put("dryRun", result.dryRun());
        node.put("target", refNode(result.target()));
        node.put("created", result.created().stream()
                .map(this::refNode).toList());
        node.put("updated", result.updated().stream()
                .map(this::refNode).toList());
        node.put("deleted", result.deleted().stream()
                .map(this::refNode).toList());
        node.put("transitions", result.transitions().stream().map(t -> {
            Map<String, Object> n = new LinkedHashMap<>();
            n.put("typeKey", t.typeKey());
            n.put("id", t.id().toString());
            n.put("fromStatus", t.fromStatus());
            n.put("toStatus", t.toStatus());
            return n;
        }).toList());
        node.put("trace", result.trace().stream().map(t -> {
            Map<String, Object> n = new LinkedHashMap<>();
            n.put("stepId", t.stepId());
            n.put("kind", t.kind());
            n.put("outcome", t.outcome());
            n.put("recordId",
                    t.recordId() == null ? null : t.recordId().toString());
            return n;
        }).toList());
        node.put("startedAt", result.startedAt().toString());
        node.put("finishedAt", result.finishedAt().toString());
        return node;
    }

    private Map<String, Object> refNode(DataActionResult.RecordRef ref) {
        if (ref == null) {
            return null;
        }
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("typeKey", ref.typeKey());
        node.put("id", ref.id().toString());
        node.put("status", ref.status());
        node.put("rowVersion", ref.rowVersion());
        return node;
    }

    private DataActionResult parseResult(String json) {
        JsonNode node = mapper.readTree(json);
        return new DataActionResult(
                UUID.fromString(node.get("executionId").asText()),
                node.get("actionKey").asText(),
                node.get("actionVersion").asInt(),
                DataActionResult.Status.valueOf(
                        node.get("status").asText()),
                false,
                node.has("dryRun") && node.get("dryRun").asBoolean(),
                parseRef(node.get("target")),
                parseRefs(node.get("created")),
                parseRefs(node.get("updated")),
                parseRefs(node.get("deleted")),
                stream(node.get("transitions")).map(t ->
                        new DataActionResult.TransitionRef(
                                t.get("typeKey").asText(),
                                UUID.fromString(t.get("id").asText()),
                                textOrNull(t.get("fromStatus")),
                                textOrNull(t.get("toStatus")))).toList(),
                stream(node.get("trace")).map(t ->
                        new DataActionResult.StepTrace(
                                t.get("stepId").asText(),
                                t.get("kind").asText(),
                                t.get("outcome").asText(),
                                t.get("recordId") == null
                                        || t.get("recordId").isNull()
                                        ? null
                                        : UUID.fromString(t.get("recordId")
                                                .asText()))).toList(),
                Instant.parse(node.get("startedAt").asText()),
                Instant.parse(node.get("finishedAt").asText()));
    }

    private List<DataActionResult.RecordRef> parseRefs(JsonNode array) {
        return stream(array).map(this::parseRef).toList();
    }

    private DataActionResult.RecordRef parseRef(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        return new DataActionResult.RecordRef(node.get("typeKey").asText(),
                UUID.fromString(node.get("id").asText()),
                textOrNull(node.get("status")),
                node.get("rowVersion").asLong());
    }

    private java.util.stream.Stream<JsonNode> stream(JsonNode array) {
        if (array == null || !array.isArray()) {
            return java.util.stream.Stream.empty();
        }
        return java.util.stream.StreamSupport.stream(
                array.spliterator(), false);
    }

    private String textOrNull(JsonNode node) {
        return node == null || node.isNull() ? null : node.asText();
    }
}
