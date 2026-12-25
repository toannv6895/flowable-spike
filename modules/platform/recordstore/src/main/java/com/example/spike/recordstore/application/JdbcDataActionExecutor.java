package com.example.spike.recordstore.application;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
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
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.DataActionCommand;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.DataActionExecutor;
import com.example.spike.recordstore.api.DataActionResult;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.MovementApi;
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
 *
 * <p>GĐ5 (lát C): khi bean {@link DataAccessGate} hiện diện,
 * executor kiểm thêm hai lớp của thiết kế §5 — quyền gọi theo
 * grant ({@code grant.actions} chứa actionKey trên loại đích)
 * giao với phạm vi dữ liệu của actor trên từng hàng chạm, kiểm
 * động dưới khoá hàng (hàng có thể đổi chủ giữa chừng); id
 * ngoài phạm vi trả 404 thống nhất như không tồn tại, kể cả
 * dry-run. SoD khai trong định nghĩa ({@code sod.notCreator}/
 * {@code sod.notLastModifier}) chặn actor tự duyệt hàng mình
 * tạo/sửa gần nhất; actor tự động hoá (PROCESS/AGENT) không
 * thoả SoD thay người duyệt. Cổng vắng mặt = GĐ5 chưa bật,
 * hành vi callerGroups + sàn loại cũ giữ nguyên.
 */
@Service
@Profile("postgres")
public class JdbcDataActionExecutor implements DataActionExecutor {

    private static final Logger LOG =
            LoggerFactory.getLogger(JdbcDataActionExecutor.class);
    private static final String STORE_ERROR = "RECORD_STORE_ERROR";
    private static final int TX_TIMEOUT_SECONDS = 10;
    private static final int RETENTION_DAYS = 90;
    /** Thử lại deadlock/lock_timeout: giao dịch đã rollback sạch. */
    private static final int MAX_LOCK_RETRIES = 2;
    private static final int MAX_PURGE_BATCH = 5_000;
    private static final Set<String> NUMERIC_REFS = Set.of(
            "integer", "long", "decimal", "double", "float", "number",
            "money", "quantity");

    private final DataSource dataSource;
    private final RecordStore store;
    private final ObjectProvider<ExpressionParser> parser;
    private final ObjectProvider<Evaluator> evaluator;
    /** Cổng phân quyền GĐ5; null = chưa bật (xem javadoc lớp). */
    private final DataAccessGate gate;
    private final TransactionTemplate tx;
    private final ObjectMapper mapper = new ObjectMapper();

    public JdbcDataActionExecutor(DataSource dataSource, RecordStore store,
                                  ObjectProvider<ExpressionParser> parser,
                                  ObjectProvider<Evaluator> evaluator) {
        this(dataSource, store, parser, evaluator, (DataAccessGate) null);
    }

    public JdbcDataActionExecutor(DataSource dataSource, RecordStore store,
                                  ObjectProvider<ExpressionParser> parser,
                                  ObjectProvider<Evaluator> evaluator,
                                  DataAccessGate gate) {
        this.dataSource = dataSource;
        this.store = store;
        this.parser = parser;
        this.evaluator = evaluator;
        this.gate = gate;
        this.tx = new TransactionTemplate(
                new DataSourceTransactionManager(dataSource));
        this.tx.setTimeout(TX_TIMEOUT_SECONDS);
    }

    @Autowired
    public JdbcDataActionExecutor(
            DataSource dataSource, RecordStore store,
            ObjectProvider<ExpressionParser> parser,
            ObjectProvider<Evaluator> evaluator,
            ObjectProvider<DataAccessGate> gateProvider) {
        this(dataSource, store, parser, evaluator,
                gateProvider.getIfAvailable());
        if (gate == null) {
            LOG.warn("DataAccessGate absent: action executor runs"
                    + " on legacy callerGroups + type floor (GD5 off)");
        }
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
        // Deadlock còn sót (đích chỉ biết giữa chừng: cha tạo trong
        // lúc chạy, dòng con mới) -> rollback toàn bộ, chưa hiệu ứng
        // nào dispatch, thử lại tối đa 2 lần cùng khoá idempotency
        // với jitter. Lỗi guard/validate/quyền không thử lại.
        for (int attempt = 0; ; attempt++) {
            try {
                return tx.execute(status -> runInTx(actor, command,
                        payloadHash));
            } catch (IdempotencyRace race) {
                return replayOrConflict(actor, command, payloadHash);
            } catch (RecordStoreException e) {
                if (!ErrorCodes.ACTION_LOCK_CONFLICT.equals(e.errorCode())
                        || attempt >= MAX_LOCK_RETRIES) {
                    throw e;
                }
                LOG.warn("executor deadlock, thử lại lần {}: {}",
                        attempt + 1, command.actionKey());
                try {
                    Thread.sleep(20L * (attempt + 1)
                            + java.util.concurrent.ThreadLocalRandom
                                    .current().nextLong(40));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    /**
     * Retention (GĐ2-B): xoá theo lô hàng succeeded quá expires_at,
     * SKIP LOCKED để job song song/replay không chặn nhau; hàng
     * chưa succeeded và change log không bị đụng.
     *
     * <p>QA GĐ5 #30: đây là <em>job hệ thống</em> — không actor,
     * không tenant, và cố ý như vậy: retention áp mọi tenant theo
     * {@code expires_at} đã chốt lúc đóng execution, caller dự
     * kiến duy nhất là {@code ExecutionRetentionJob} theo lịch.
     * Không bề mặt HTTP nào gọi tới đây; đừng nối endpoint vào
     * phương thức này. Để bề mặt không mù, mỗi lô ghi audit log
     * số hàng đã xoá <em>theo tenant</em> (RETURNING tenant_id)
     * kèm mốc cắt — truy được tenant nào mất bao nhiêu execution
     * ở lượt nào mà không cần actor giả.
     */
    @Override
    public int purgeExpiredExecutions(Instant now, int batchSize) {
        int batch = Math.max(1, Math.min(batchSize, MAX_PURGE_BATCH));
        Instant cutoff = now == null ? Instant.now() : now;
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "DELETE FROM data_action_execution WHERE id IN ("
                             + "SELECT id FROM data_action_execution "
                             + "WHERE status = 'succeeded' "
                             + "AND expires_at <= ? "
                             + "ORDER BY expires_at LIMIT ? "
                             + "FOR UPDATE SKIP LOCKED) "
                             + "RETURNING tenant_id")) {
            ps.setObject(1, OffsetDateTime.ofInstant(cutoff,
                    ZoneOffset.UTC));
            ps.setInt(2, batch);
            Map<String, Integer> perTenant = new LinkedHashMap<>();
            int deleted = 0;
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    perTenant.merge(rs.getString(1), 1, Integer::sum);
                    deleted++;
                }
            }
            if (deleted > 0) {
                LOG.info("audit purgeExpiredExecutions cutoff={}"
                                + " deleted={} perTenant={}",
                        cutoff, deleted, perTenant);
            }
            return deleted;
        } catch (SQLException e) {
            throw storeError(e);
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
        requireGrantAction(actor, command);
    }

    /**
     * GĐ5 §5: quyền gọi theo grant — {@code grant.actions} phải
     * chứa actionKey trên loại đích, giao với callerGroups ở
     * trên (không lớp nào thay lớp nào). Hành động không đích
     * không có loại để authorize: chỉ callerGroups + phạm vi
     * hàng từng bước (ghi rõ là partial trong báo cáo lát).
     * Grant lấy từ authorize READ ∪ TRANSITION vì {@code actions}
     * là chiều riêng, không nằm trong operations.
     */
    private void requireGrantAction(ActorContext actor,
                                    DataActionCommand command) {
        if (gate == null || command.targetTypeKey() == null) {
            return;
        }
        RecordTypeDefinition definition = store
                .definition(actor, command.targetTypeKey())
                .orElseThrow(() -> new RecordStoreException(
                        ErrorCodes.NOT_FOUND,
                        "Không tìm thấy hành động"));
        List<DataGrant> grants = new ArrayList<>();
        for (Operation operation : List.of(Operation.READ,
                Operation.TRANSITION)) {
            CompiledAccess access = authorizeOrNull(actor, definition,
                    operation);
            if (access != null) {
                if (access.admin()) {
                    return;
                }
                grants.addAll(access.grants());
            }
        }
        boolean granted = grants.stream().anyMatch(grant ->
                grant.actions() != null && grant.actions()
                        .contains(command.actionKey()));
        if (!granted) {
            throw new RecordStoreException(ErrorCodes.NOT_FOUND,
                    "Không tìm thấy hành động");
        }
    }

    /** Null khi cổng từ chối thao tác trên loại (fail-closed). */
    private CompiledAccess authorizeOrNull(ActorContext actor,
                                           RecordTypeDefinition def,
                                           Operation operation) {
        CompiledAccess access;
        try {
            access = gate.authorize(actor, def, operation);
        } catch (RecordStoreException denied) {
            return null;
        }
        if (access == null || (!access.admin()
                && (access.grants() == null
                        || access.grants().isEmpty()))) {
            return null;
        }
        return access;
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
                        + "result_json = ?::jsonb, finished_at = ?, "
                        + "expires_at = ? WHERE id = ?")) {
            ps.setString(1, mapper.writeValueAsString(resultNode(result)));
            ps.setObject(2, OffsetDateTime.ofInstant(finishedAt,
                    ZoneOffset.UTC));
            // Retention tính từ finished_at (thiết kế 02 mục 4).
            ps.setObject(3, OffsetDateTime.ofInstant(
                    finishedAt.plus(RETENTION_DAYS, ChronoUnit.DAYS),
                    ZoneOffset.UTC));
            ps.setObject(4, executionId);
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

    /** Luật SoD đọc từ definition_json của version đang chạy. */
    record SodRule(boolean notCreator, boolean notLastModifier) {
        boolean declared() {
            return notCreator || notLastModifier;
        }
    }

    /** Dạng khai: {"notCreator":true,"notLastModifier":true}. */
    static SodRule parseSodRule(JsonNode node) {
        if (node == null || !node.isObject()) {
            return new SodRule(false, false);
        }
        return new SodRule(bool(node, "notCreator"),
                bool(node, "notLastModifier"));
    }

    private static boolean bool(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isBoolean() && value.asBoolean();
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
        /** Cache authorize theo (loại, thao tác) trong một lần chạy. */
        private final Map<String, CompiledAccess> accessCache =
                new LinkedHashMap<>();
        private final Map<String, RecordTypeDefinition> definitionCache =
                new LinkedHashMap<>();
        private SodRule sod;
        private boolean sodLoaded;
        private int expandedSteps;
        private int recordsWritten;
        private int stepIndex = -1;
        private int movementOrdinal;

        Run(ActorContext actor, DataActionCommand command, Instant now) {
            this.actor = actor;
            this.command = command;
            this.now = now;
        }

        /**
         * Pha khoá trước khi ghi (thiết kế 02 mục 3): mọi đích biết
         * trước — đích chính, đích tường minh của bước, cha tường
         * minh của create, cha + dòng con của forEach tập con, đích
         * từ phần tử mảng đầu vào — khoá một lượt lockAll theo id
         * tăng dần. Hai hành động chạm cùng tập đích theo thứ tự
         * bước ngược nhau vẫn khoá cùng thứ tự nên không deadlock.
         * Đích vắng mặt/ngoài quyền không lỗi ở pha này (bước bị
         * when bỏ qua không được lỗi vì đích thiếu); bước thật sự
         * chạy kiểm lại qua requireTarget. Riêng đích chính vắng
         * mặt/sai loại/lệch expectedRowVersion lỗi ngay.
         */
        void lockTarget() {
            // Pha 0 (QA F1): tiền-khoá advisory mọi đích
            // create-or-get theo khoá, thứ tự chuẩn hoá (loại,
            // khoá), TRƯỚC mọi khoá hàng/state. Hai hành động trộn
            // đích theo khoá với đích có sẵn theo thứ tự bước/phần
            // tử ngược nhau vẫn giành khoá cùng thứ tự toàn cục.
            // Chỉ khoá, không tạo bản ghi: bước bị when bỏ qua
            // không sinh hiệu ứng. Khoá không phân giải được tại
            // pha này (biểu thức cần $record/bước trước) hoãn tới
            // lúc chạy, deadlock còn sót đi đường thử lại executor.
            List<MovementApi.CreateOrGetCommand> keyLocks =
                    new ArrayList<>();
            for (DataActionCommand.Step step : command.safeSteps()) {
                collectKeyLocks(step, keyLocks);
            }
            if (!keyLocks.isEmpty()) {
                store.lockBusinessKeys(actor, keyLocks);
            }
            Set<UUID> ids = new LinkedHashSet<>();
            if (command.targetId() != null) {
                ids.add(command.targetId());
            }
            for (DataActionCommand.Step step : command.safeSteps()) {
                collectLockIds(step, ids);
            }
            if (ids.size() > DataActionPayloads.MAX_LOCKED_RECORDS) {
                throw governor("Số bản ghi khoá " + ids.size()
                        + " vượt trần "
                        + DataActionPayloads.MAX_LOCKED_RECORDS);
            }
            Map<UUID, RecordView> locked = new LinkedHashMap<>();
            for (RecordView view : store.lockAll(actor, ids)) {
                locked.put(view.id(), view);
            }
            if (command.targetId() == null) {
                return;
            }
            target = locked.get(command.targetId());
            if (target == null || (command.targetTypeKey() != null
                    && !command.targetTypeKey().equals(target.typeKey()))) {
                throw new RecordStoreException(ErrorCodes.NOT_FOUND,
                        "Không tìm thấy bản ghi đích");
            }
            // Phạm vi dữ liệu + SoD kiểm dưới khoá TRƯỚC
            // expectedRowVersion: ngoài phạm vi không được học
            // rowVersion hiện tại qua thông điệp xung đột.
            requireRowScope(target, Operation.READ);
            requireSod(target);
            if (command.expectedRowVersion() != null
                    && command.expectedRowVersion() != target.rowVersion()) {
                throw new RecordStoreException(ErrorCodes.VERSION_CONFLICT,
                        "Bản ghi đích đã thay đổi (phiên bản hiện tại "
                                + target.rowVersion()
                                + "), nạp lại rồi thử lại");
            }
        }

        private void collectKeyLocks(DataActionCommand.Step step,
                List<MovementApi.CreateOrGetCommand> out) {
            switch (step) {
                case DataActionCommand.Step.AppendMovementStep s ->
                        collectAppendKeyLock(s, null, out);
                case DataActionCommand.Step.ForEachStep s -> {
                    if (s.inner() instanceof DataActionCommand.Step
                            .AppendMovementStep append
                            && "key".equals(append.targetKind())
                            && "create".equals(append.onMissing())) {
                        try {
                            List<?> items = switch (s.source()) {
                                case DataActionCommand.ForEachSource
                                        .InputArray array ->
                                        inputArray(array.inputName());
                                case DataActionCommand.ForEachSource
                                        .ChildCollection child -> {
                                    UUID parentId = child.parentId() != null
                                            ? child.parentId()
                                            : command.targetId();
                                    yield parentId == null ? List.of()
                                            : childViews(parentId,
                                                    child.childField());
                                }
                            };
                            for (Object item : items) {
                                collectAppendKeyLock(append, item, out);
                            }
                        } catch (RuntimeException deferred) {
                            LOG.debug("forEach {} hoãn tiền-khoá đích "
                                    + "theo khoá tới lúc chạy: {}",
                                    s.stepId(), deferred.getMessage());
                        }
                    }
                }
                default -> {
                }
            }
        }

        private void collectAppendKeyLock(
                DataActionCommand.Step.AppendMovementStep step,
                Object item,
                List<MovementApi.CreateOrGetCommand> out) {
            if (!"key".equals(step.targetKind())
                    || !"create".equals(step.onMissing())) {
                return;
            }
            try {
                String businessKey = resolveText(step.businessKey(),
                        item);
                if (businessKey != null && !businessKey.isBlank()
                        && step.typeKey() != null) {
                    out.add(new MovementApi.CreateOrGetCommand(
                            step.typeKey(), businessKey, Map.of()));
                }
            } catch (RuntimeException deferred) {
                LOG.debug("appendMovement {} hoãn tiền-khoá đích theo "
                        + "khoá tới lúc chạy: {}", step.stepId(),
                        deferred.getMessage());
            }
        }

        private void collectLockIds(DataActionCommand.Step step,
                                    Set<UUID> ids) {
            switch (step) {
                case DataActionCommand.Step.AssertStep s -> {
                }
                case DataActionCommand.Step.CreateStep s -> {
                    if (s.parentId() != null) {
                        ids.add(s.parentId());
                    }
                }
                case DataActionCommand.Step.UpdateStep s -> {
                    if (s.targetId() != null) {
                        ids.add(s.targetId());
                    }
                }
                case DataActionCommand.Step.DeleteStep s -> {
                    if (s.targetId() != null) {
                        ids.add(s.targetId());
                    }
                }
                case DataActionCommand.Step.TransitionStep s -> {
                    if (s.targetId() != null) {
                        ids.add(s.targetId());
                    }
                }
                case DataActionCommand.Step.ForEachStep s ->
                        collectForEachLockIds(s, ids);
                case DataActionCommand.Step.AppendMovementStep s ->
                        collectAppendLockIds(s, ids);
                case DataActionCommand.Step.ReverseMovementsStep s -> {
                    // Đích đảo chỉ biết khi nạp biến động gốc; store
                    // tiền-khoá chuẩn hoá trong applyAll, deadlock còn
                    // sót đi đường thử lại của executor.
                }
            }
        }

        private void collectAppendLockIds(
                DataActionCommand.Step.AppendMovementStep step,
                Set<UUID> ids) {
            String kind = step.targetKind() == null ? "self"
                    : step.targetKind();
            switch (kind) {
                case "explicit" -> {
                    if (step.targetId() != null) {
                        ids.add(step.targetId());
                    }
                }
                case "reference" -> {
                    UUID resolved = resolveReferenceTarget(step);
                    if (resolved != null) {
                        ids.add(resolved);
                    }
                }
                default -> {
                    // self = đích chính đã khoá; key/item phân giải
                    // lúc chạy và store tiền-khoá chuẩn hoá.
                }
            }
        }

        private UUID resolveReferenceTarget(
                DataActionCommand.Step.AppendMovementStep step) {
            if (command.targetId() == null
                    || command.targetTypeKey() == null) {
                return null;
            }
            try {
                RecordView main = store.get(actor,
                        command.targetTypeKey(), command.targetId())
                        .orElse(null);
                if (main == null) {
                    return null;
                }
                Object value = main.data().get(step.referenceField());
                return value == null ? null
                        : UUID.fromString(value.toString().trim());
            } catch (RuntimeException deferred) {
                LOG.debug("appendMovement {} hoãn phân giải đích "
                        + "reference tới lúc chạy: {}", step.stepId(),
                        deferred.getMessage());
                return null;
            }
        }

        private void collectForEachLockIds(
                DataActionCommand.Step.ForEachStep step, Set<UUID> ids) {
            switch (step.source()) {
                case DataActionCommand.ForEachSource.InputArray array -> {
                    if (step.inner() instanceof
                            DataActionCommand.Step.CreateStep) {
                        collectLockIds(step.inner(), ids);
                    } else if (step.inner() instanceof
                            DataActionCommand.Step.AppendMovementStep append
                            && "itemReference".equals(
                                    append.targetKind())) {
                        try {
                            for (Object item : inputArray(
                                    array.inputName())) {
                                UUID id = tryItemReferenceId(item,
                                        append.referenceField());
                                if (id != null) {
                                    ids.add(id);
                                }
                            }
                        } catch (RecordStoreException deferred) {
                            LOG.debug("forEach {} hoãn kiểm mảng đầu "
                                    + "vào tới lúc chạy: {}",
                                    step.stepId(), deferred.errorCode());
                        }
                    } else {
                        try {
                            for (Object item : inputArray(
                                    array.inputName())) {
                                UUID id = tryItemId(item);
                                if (id != null) {
                                    ids.add(id);
                                }
                            }
                        } catch (RecordStoreException deferred) {
                            LOG.debug("forEach {} hoãn kiểm mảng đầu "
                                    + "vào tới lúc chạy: {}",
                                    step.stepId(), deferred.errorCode());
                        }
                    }
                }
                case DataActionCommand.ForEachSource.ChildCollection child -> {
                    UUID parentId = child.parentId() != null
                            ? child.parentId() : command.targetId();
                    if (parentId != null) {
                        ids.add(parentId);
                        // Dòng con biết trước khoá cùng lượt với cha.
                        // Lỗi phân giải (cha thiếu/trường sai) hoãn
                        // tới lúc bước chạy thật.
                        try {
                            for (RecordView view : childViews(parentId,
                                    child.childField())) {
                                ids.add(view.id());
                                if (step.inner() instanceof
                                        DataActionCommand.Step
                                                .AppendMovementStep append
                                        && "itemReference".equals(
                                                append.targetKind())) {
                                    UUID refId = tryItemReferenceId(view,
                                            append.referenceField());
                                    if (refId != null) {
                                        ids.add(refId);
                                    }
                                }
                            }
                        } catch (RecordStoreException deferred) {
                            LOG.debug("forEach {} hoãn phân giải tập "
                                    + "con tới lúc chạy: {}",
                                    step.stepId(), deferred.errorCode());
                        }
                    }
                }
            }
        }

        private List<Object> inputArray(String inputName) {
            Object value = command.safeInput().get(inputName);
            if (value == null) {
                throw new RecordStoreException(
                        ErrorCodes.ACTION_INPUT_INVALID,
                        "Thiếu đầu vào mảng " + inputName);
            }
            if (!(value instanceof List<?> list)) {
                throw new RecordStoreException(
                        ErrorCodes.ACTION_INPUT_INVALID,
                        "Đầu vào " + inputName + " phải là mảng");
            }
            return new ArrayList<>(list);
        }

        /** Dòng con theo thứ tự xác định lineNo, id; trần governor. */
        private List<RecordView> childViews(UUID parentId,
                                            String childField) {
            var page = store.children(actor, parentId, childField,
                    new com.example.spike.recordstore.api.RecordQuery(
                            null, List.of(), null,
                            DataActionPayloads.MAX_FOREACH_ELEMENTS,
                            null));
            if (page.totalCount()
                    > DataActionPayloads.MAX_FOREACH_ELEMENTS) {
                throw governor("Tập con " + childField + " có "
                        + page.totalCount() + " phần tử, vượt trần "
                        + DataActionPayloads.MAX_FOREACH_ELEMENTS);
            }
            List<RecordView> views = new ArrayList<>(page.items());
            views.sort(Comparator
                    .comparing(RecordView::lineNo,
                            Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(RecordView::id));
            return views;
        }

        private RecordStoreException governor(String message) {
            return new RecordStoreException(
                    ErrorCodes.ACTION_GOVERNOR_LIMIT, message);
        }

        private void countExpanded(int elements, String stepId) {
            expandedSteps += elements;
            if (expandedSteps
                    > DataActionPayloads.MAX_EXPANDED_STEPS) {
                throw governor("Bước mở rộng tới " + stepId + " là "
                        + expandedSteps + ", vượt trần "
                        + DataActionPayloads.MAX_EXPANDED_STEPS);
            }
        }

        private void countWritten(String stepId) {
            recordsWritten++;
            if (recordsWritten
                    > DataActionPayloads.MAX_RECORDS_WRITTEN) {
                throw governor("Số bản ghi ghi tới bước " + stepId
                        + " là " + recordsWritten + ", vượt trần "
                        + DataActionPayloads.MAX_RECORDS_WRITTEN);
            }
        }

        void step(DataActionCommand.Step step) {
            stepIndex++;
            movementOrdinal = 0;
            if (step.when() != null && !step.when().isBlank()
                    && !evaluateBoolean(step.when())) {
                trace.add(new DataActionResult.StepTrace(step.stepId(),
                        kind(step), "SKIPPED", null));
                return;
            }
            if (step instanceof DataActionCommand.Step.ForEachStep s) {
                forEachStep(s);
                return;
            }
            countExpanded(1, step.stepId());
            switch (step) {
                case DataActionCommand.Step.AssertStep s -> assertStep(s);
                case DataActionCommand.Step.CreateStep s ->
                        createStep(s, null, -1, null);
                case DataActionCommand.Step.UpdateStep s ->
                        updateStep(s, null, null);
                case DataActionCommand.Step.DeleteStep s ->
                        deleteStep(s, null);
                case DataActionCommand.Step.TransitionStep s ->
                        transitionStep(s, null);
                case DataActionCommand.Step.AppendMovementStep s ->
                        appendMovementStep(s, null);
                case DataActionCommand.Step.ReverseMovementsStep s ->
                        reverseMovementsStep(s);
                case DataActionCommand.Step.ForEachStep s ->
                        throw new IllegalStateException("forEach lồng");
            }
        }

        /**
         * forEach một cấp: phần tử xử lý tuần tự theo thứ tự xác
         * định, mọi phần tử cùng giao dịch — một phần tử hỏng
         * rollback toàn bộ, khoá idempotency không bị tiêu. Trần
         * phần tử/bước mở rộng/bản ghi ghi kiểm trước khi áp phần
         * tử đầu tiên của bước.
         */
        private void forEachStep(DataActionCommand.Step.ForEachStep step) {
            List<Object> items;
            UUID childParentId = null;
            switch (step.source()) {
                case DataActionCommand.ForEachSource.InputArray array ->
                        items = inputArray(array.inputName());
                case DataActionCommand.ForEachSource.ChildCollection child -> {
                    UUID parentId = child.parentId() != null
                            ? child.parentId()
                            : child.parentStepId() != null
                                    ? createdByStep
                                            .get(child.parentStepId()).id()
                                    : command.targetId();
                    childParentId = parentId;
                    List<RecordView> views = childViews(parentId,
                            child.childField());
                    // Dòng con mới xuất hiện sau pha khoá (cha vừa
                    // tạo trong giao dịch, hoặc tạo đồng thời trước
                    // khi ta khoá cha): khoá bổ sung một lượt sắp id.
                    store.lockAll(actor, views.stream()
                            .map(RecordView::id).toList());
                    items = new ArrayList<>(views);
                }
            }
            if (items.size() > DataActionPayloads.MAX_FOREACH_ELEMENTS) {
                throw governor("forEach " + step.stepId() + " có "
                        + items.size() + " phần tử, vượt trần "
                        + DataActionPayloads.MAX_FOREACH_ELEMENTS);
            }
            countExpanded(Math.max(items.size(), 1), step.stepId());
            if (recordsWritten + items.size()
                    > DataActionPayloads.MAX_RECORDS_WRITTEN
                    && !(step.inner() instanceof
                    DataActionCommand.Step.AssertStep)) {
                throw governor("Số bản ghi ghi tới bước "
                        + step.stepId() + " là "
                        + (recordsWritten + items.size())
                        + ", vượt trần "
                        + DataActionPayloads.MAX_RECORDS_WRITTEN);
            }
            if (items.isEmpty()) {
                trace.add(new DataActionResult.StepTrace(step.stepId(),
                        "forEach", "APPLIED", childParentId));
                return;
            }
            if (step.inner() instanceof
                    DataActionCommand.Step.AppendMovementStep append) {
                // Đa đích nguyên tử: gom mọi phần tử rồi một lần gọi
                // store tiền-khoá chuẩn hoá; một phần tử hỏng
                // rollback toàn bộ hành động.
                if (append.when() != null && !append.when().isBlank()
                        && !evaluateBoolean(append.when())) {
                    trace.add(new DataActionResult.StepTrace(
                            step.stepId(), "appendMovement", "SKIPPED",
                            childParentId));
                    return;
                }
                List<MovementApi.AppendCommand> commands =
                        new ArrayList<>();
                for (Object item : items) {
                    commands.addAll(movementCommands(append, item));
                }
                if (commands.isEmpty()) {
                    throw new RecordStoreException(
                            ErrorCodes.MOVEMENT_DELTA_ZERO,
                            "Mọi delta của bước " + step.stepId()
                                    + " đều bằng 0: biến động 0 là "
                                    + "nhiễu audit, không ghi");
                }
                requireMovementScope(commands);
                List<MovementApi.MovementResult> results =
                        store.appendMovements(actor, commands);
                for (Object item : items) {
                    countWritten(step.stepId());
                }
                registerMovementResults(append, results);
                return;
            }
            for (int i = 0; i < items.size(); i++) {
                Object item = items.get(i);
                DataActionCommand.Step inner = step.inner();
                if (inner.when() != null && !inner.when().isBlank()
                        && !evaluateBoolean(inner.when())) {
                    trace.add(new DataActionResult.StepTrace(
                            step.stepId(), kind(inner), "SKIPPED",
                            tryItemId(item)));
                    continue;
                }
                switch (inner) {
                    case DataActionCommand.Step.CreateStep s ->
                            createStep(s, item, i,
                                    item instanceof RecordView view
                                            ? view.id() : null);
                    case DataActionCommand.Step.UpdateStep s ->
                            updateStep(s, requireItemId(step, item), item);
                    case DataActionCommand.Step.DeleteStep s ->
                            deleteStep(s, requireItemId(step, item));
                    case DataActionCommand.Step.TransitionStep s ->
                            transitionStep(s,
                                    requireItemId(step, item));
                    case DataActionCommand.Step.AssertStep s ->
                            throw invalidStep(step,
                                    "assert không nằm trong forEach");
                    case DataActionCommand.Step.AppendMovementStep s ->
                            throw new IllegalStateException(
                                    "appendMovement forEach đi đường "
                                            + "đa đích nguyên tử");
                    case DataActionCommand.Step.ReverseMovementsStep s ->
                            throw invalidStep(step,
                                    "reverseMovementsOf không nằm "
                                            + "trong forEach");
                    case DataActionCommand.Step.ForEachStep s ->
                            throw invalidStep(step,
                                    "forEach không lồng nhau");
                }
            }
        }

        private RecordStoreException invalidStep(
                DataActionCommand.Step step, String detail) {
            return new RecordStoreException(
                    ErrorCodes.ACTION_INPUT_INVALID,
                    "Bước " + step.stepId() + ": " + detail);
        }

        private UUID requireItemId(DataActionCommand.Step step,
                                   Object item) {
            UUID id = tryItemId(item);
            if (id == null) {
                throw invalidStep(step, "phần tử thiếu id đích hợp lệ");
            }
            return id;
        }

        private UUID tryItemId(Object item) {
            Object raw = switch (item) {
                case null -> null;
                case RecordView view -> view.id();
                case UUID uuid -> uuid;
                case Map<?, ?> map -> map.get("id");
                case String text -> text;
                default -> null;
            };
            if (raw instanceof UUID uuid) {
                return uuid;
            }
            if (raw instanceof String text) {
                try {
                    return UUID.fromString(text.trim());
                } catch (IllegalArgumentException e) {
                    return null;
                }
            }
            return null;
        }

        private String kind(DataActionCommand.Step step) {
            return switch (step) {
                case DataActionCommand.Step.AssertStep s -> "assert";
                case DataActionCommand.Step.CreateStep s -> "create";
                case DataActionCommand.Step.UpdateStep s -> "update";
                case DataActionCommand.Step.DeleteStep s -> "delete";
                case DataActionCommand.Step.TransitionStep s ->
                        "transition";
                case DataActionCommand.Step.AppendMovementStep s ->
                        "appendMovement";
                case DataActionCommand.Step.ReverseMovementsStep s ->
                        "reverseMovementsOf";
                case DataActionCommand.Step.ForEachStep s -> "forEach";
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

        private void createStep(DataActionCommand.Step.CreateStep step,
                                Object item, int index,
                                UUID parentOverride) {
            // Cha khai tường minh (parentStepId/parentId) thắng cha
            // mặc định là phần tử forEach: nhân dòng con sang cha
            // đích mới thay vì tạo dòng con của từng dòng nguồn.
            UUID parentId = step.parentStepId() != null
                    ? createdByStep.get(step.parentStepId()).id()
                    : step.parentId() != null ? step.parentId()
                            : parentOverride;
            UUID clientId = index < 0
                    ? DataActionPayloads.deterministicCreateId(actor,
                            command, step.stepId())
                    : DataActionPayloads.deterministicCreateId(actor,
                            command, step.stepId(), index);
            RecordView view = store.create(actor,
                    new RecordCommands.CreateRecordCommand(step.typeKey(),
                            clientId,
                            parentId, step.businessKey(), step.externalId(),
                            resolveValues(step.fieldValues(), item)));
            // Tạo hàng ngoài predicate CREATE của chính actor bị
            // chặn (thiết kế §3) — rollback toàn hành động, không
            // tạo hàng mình không thấy rồi mất dấu.
            if (gate != null) {
                try {
                    requireRowScope(view, Operation.CREATE);
                } catch (RecordStoreException outOfScope) {
                    throw new RecordStoreException(
                            ErrorCodes.ACTION_GUARD_BLOCKED,
                            "Bản ghi tạo ra nằm ngoài phạm vi dữ liệu"
                                    + " được phép");
                }
            }
            if (index < 0) {
                createdByStep.put(step.stepId(), view);
            }
            countWritten(step.stepId());
            created.add(ref(view));
            trace.add(new DataActionResult.StepTrace(step.stepId(),
                    "create", "APPLIED", view.id()));
        }

        private void updateStep(DataActionCommand.Step.UpdateStep step,
                                UUID itemTargetId, Object item) {
            RecordView current = requireTarget(step.typeKey(),
                    itemTargetId != null ? itemTargetId : step.targetId(),
                    Operation.UPDATE);
            Map<String, Object> data = new LinkedHashMap<>(current.data());
            data.putAll(resolveValues(step.fieldValues(), item));
            RecordView view = store.update(actor,
                    new RecordCommands.UpdateRecordCommand(current.id(),
                            current.rowVersion(), data));
            countWritten(step.stepId());
            updated.add(ref(view));
            refreshTarget(view);
            trace.add(new DataActionResult.StepTrace(step.stepId(),
                    "update", "APPLIED", view.id()));
        }

        private void deleteStep(DataActionCommand.Step.DeleteStep step,
                                UUID itemTargetId) {
            RecordView current = requireTarget(step.typeKey(),
                    itemTargetId != null ? itemTargetId : step.targetId(),
                    Operation.DELETE);
            RecordView view = store.delete(actor,
                    new RecordCommands.DeleteRecordCommand(current.id(),
                            current.rowVersion()));
            countWritten(step.stepId());
            deleted.add(ref(view));
            refreshTarget(view);
            trace.add(new DataActionResult.StepTrace(step.stepId(),
                    "delete", "APPLIED", view.id()));
        }

        private void transitionStep(
                DataActionCommand.Step.TransitionStep step,
                UUID itemTargetId) {
            RecordView current = requireTarget(step.typeKey(),
                    itemTargetId != null ? itemTargetId : step.targetId(),
                    Operation.TRANSITION);
            RecordView view = store.transition(actor,
                    new RecordCommands.TransitionRecordCommand(current.id(),
                            current.rowVersion(), step.transitionName(),
                            true));
            countWritten(step.stepId());
            transitions.add(new DataActionResult.TransitionRef(
                    view.typeKey(), view.id(), current.status(),
                    view.status()));
            refreshTarget(view);
            trace.add(new DataActionResult.StepTrace(step.stepId(),
                    "transition", "APPLIED", view.id()));
        }


        private void appendMovementStep(
                DataActionCommand.Step.AppendMovementStep step,
                Object item) {
            List<MovementApi.AppendCommand> commands =
                    movementCommands(step, item);
            if (commands.isEmpty()) {
                throw new RecordStoreException(
                        ErrorCodes.MOVEMENT_DELTA_ZERO,
                        "Mọi delta của bước " + step.stepId()
                                + " đều bằng 0: biến động 0 là nhiễu "
                                + "audit, không ghi");
            }
            requireMovementScope(commands);
            List<MovementApi.MovementResult> results =
                    store.appendMovements(actor, commands);
            countWritten(step.stepId());
            registerMovementResults(step, results);
        }

        private void reverseMovementsStep(
                DataActionCommand.Step.ReverseMovementsStep step) {
            if (target == null) {
                throw invalidStep(step,
                        "reverseMovementsOf cần đích chính");
            }
            try {
                requireRowScope(target, Operation.UPDATE);
            } catch (RecordStoreException e) {
                // Huỷ chứng từ: người duyệt có TRANSITION, không cần UPDATE.
                requireRowScope(target, Operation.TRANSITION);
            }
            requireSod(target);
            String reason = resolveText(step.reason(), null);
            List<MovementApi.MovementResult> results =
                    store.reverseMovementsOf(actor,
                            new MovementApi.ReverseCommand(target.id(),
                                    step.allowEmpty(), reason,
                                    step.guardOverride(),
                                    command.actionKey(),
                                    command.actionVersion(), stepIndex));
            countWritten(step.stepId());
            Set<UUID> seen = new LinkedHashSet<>();
            for (MovementApi.MovementResult result : results) {
                if (seen.add(result.targetId())) {
                    store.get(actor, result.targetTypeKey(),
                            result.targetId()).ifPresent(view -> {
                        updated.add(ref(view));
                        refreshTarget(view);
                    });
                }
                trace.add(new DataActionResult.StepTrace(step.stepId(),
                        "reverseMovementsOf", "APPLIED",
                        result.targetId()));
            }
            if (results.isEmpty()) {
                trace.add(new DataActionResult.StepTrace(step.stepId(),
                        "reverseMovementsOf", "APPLIED", target.id()));
            }
        }

        private void registerMovementResults(
                DataActionCommand.Step.AppendMovementStep step,
                List<MovementApi.MovementResult> results) {
            Set<UUID> seen = new LinkedHashSet<>();
            for (MovementApi.MovementResult result : results) {
                if (seen.add(result.targetId())) {
                    store.get(actor, result.targetTypeKey(),
                            result.targetId()).ifPresent(view -> {
                        updated.add(ref(view));
                        refreshTarget(view);
                    });
                }
                trace.add(new DataActionResult.StepTrace(step.stepId(),
                        "appendMovement", "APPLIED", result.targetId()));
            }
        }

        /**
         * Mọi đích biến động phải trong phạm vi UPDATE của actor
         * dưới khoá trước khi ghi; đích ngoài phạm vi = 404
         * thống nhất. Đích vừa tạo trong lần chạy này đã qua
         * kiểm CREATE và hàng còn khoá — kiểm lại vẫn đúng vì
         * predicate CREATE/UPDATE có thể khác nhau.
         */
        private void requireMovementScope(
                List<MovementApi.AppendCommand> commands) {
            if (gate == null) {
                return;
            }
            Set<String> seen = new LinkedHashSet<>();
            for (MovementApi.AppendCommand append : commands) {
                String key = append.targetTypeKey() + ":"
                        + append.targetId();
                if (!seen.add(key)) {
                    continue;
                }
                RecordView view = store.getForUpdate(actor,
                        append.targetTypeKey(), append.targetId())
                        .orElseThrow(this::notFoundTarget);
                requireRowScope(view, Operation.UPDATE);
                // SoD chỉ áp đích chính của hành động, không áp đích
                // movement: bản ghi số dư tạo-or-get trong chính lệnh
                // này có createdBy = actor nên sẽ tự chặn mọi lần ghi sổ.
            }
        }

        /**
         * Dựng lệnh biến động cho một đích (đa trường): phân giải
         * đích self/explicit/reference/key/item/itemReference, delta
         * decimal chính xác, chứng từ nguồn là đích chính.
         */
        private List<MovementApi.AppendCommand> movementCommands(
                DataActionCommand.Step.AppendMovementStep step,
                Object item) {
            String targetKind = step.targetKind() == null ? "self"
                    : step.targetKind();
            String typeKey = step.typeKey();
            UUID targetId;
            switch (targetKind) {
                case "self" -> {
                    if (target == null) {
                        throw invalidStep(step,
                                "appendMovement self cần đích chính");
                    }
                    typeKey = target.typeKey();
                    targetId = target.id();
                }
                case "explicit" -> targetId = step.targetId();
                case "reference" -> {
                    RecordView main = requireTarget(
                            command.targetTypeKey(), command.targetId());
                    Object value = main.data().get(step.referenceField());
                    targetId = parseTargetId(step, value);
                }
                case "key" -> {
                    String businessKey = resolveText(step.businessKey(),
                            item);
                    if (businessKey == null || businessKey.isBlank()) {
                        throw invalidStep(step,
                                "businessKey của đích theo khoá trống");
                    }
                    Map<String, Object> createFields = resolveValues(
                            step.createFields(), item);
                    RecordView resolved;
                    if ("create".equals(step.onMissing())) {
                        resolved = store.createOrGetByBusinessKey(actor,
                                new MovementApi.CreateOrGetCommand(
                                        typeKey, businessKey,
                                        createFields));
                    } else {
                        resolved = findByBusinessKey(typeKey, businessKey);
                        if (resolved == null) {
                            throw new RecordStoreException(
                                    ErrorCodes.MOVEMENT_TARGET_NOT_FOUND,
                                    "Không tìm thấy bản ghi đích theo "
                                            + "khoá " + businessKey);
                        }
                    }
                    targetId = resolved.id();
                }
                case "item" -> targetId = requireItemId(step, item);
                case "itemReference" -> {
                    Object value = itemValue(
                            new DataActionCommand.FieldValue.ItemRef(
                                    step.referenceField()), item);
                    targetId = parseTargetId(step, value);
                }
                default -> throw invalidStep(step,
                        "targetKind không hỗ trợ: " + targetKind);
            }
            String reason = resolveText(step.reason(), item);
            MovementApi.Kind kind = step.movementKind() == null
                    ? MovementApi.Kind.NORMAL
                    : MovementApi.Kind.valueOf(step.movementKind());
            List<MovementApi.AppendCommand> commands = new ArrayList<>();
            for (Map.Entry<String, DataActionCommand.FieldValue> entry
                    : step.deltas().entrySet()) {
                Object raw = resolveValue(entry.getValue(), item);
                BigDecimal delta = toDelta(step, entry.getKey(), raw);
                // Delta 0 trong lệnh đa trường (vd dòng bút toán chỉ
                // Nợ hoặc chỉ Có) là không ghi trường đó, không phải
                // lỗi; mọi delta đều 0 vẫn lỗi ở bước gọi.
                if (delta.compareTo(BigDecimal.ZERO) == 0) {
                    continue;
                }
                commands.add(new MovementApi.AppendCommand(typeKey,
                        targetId, entry.getKey(), delta, kind,
                        target == null ? null : target.id(),
                        target == null ? null : target.typeKey(),
                        command.actionKey(), command.actionVersion(),
                        stepIndex, movementOrdinal++, reason,
                        step.guardOverride(), null));
            }
            return commands;
        }

        private RecordView findByBusinessKey(String typeKey,
                                             String businessKey) {
            return store.findByBusinessKey(actor, typeKey, businessKey)
                    .orElse(null);
        }

        private UUID parseTargetId(
                DataActionCommand.Step.AppendMovementStep step,
                Object value) {
            if (value == null) {
                throw new RecordStoreException(
                        ErrorCodes.MOVEMENT_TARGET_NOT_FOUND,
                        "Trường tham chiếu " + step.referenceField()
                                + " trống, không có đích biến động");
            }
            try {
                return UUID.fromString(value.toString().trim());
            } catch (IllegalArgumentException e) {
                throw invalidStep(step, "Đích biến động từ trường "
                        + step.referenceField() + " không phải mã bản ghi");
            }
        }

        private UUID tryItemReferenceId(Object item, String field) {
            try {
                Object value = switch (item) {
                    case RecordView view -> view.data().get(field);
                    case Map<?, ?> map -> map.get(field);
                    case null, default -> null;
                };
                return value == null ? null
                        : UUID.fromString(value.toString().trim());
            } catch (RuntimeException e) {
                return null;
            }
        }

        private BigDecimal toDelta(
                DataActionCommand.Step.AppendMovementStep step,
                String field, Object raw) {
            if (raw instanceof BigDecimal decimal) {
                return decimal;
            }
            if (raw instanceof String text) {
                try {
                    return new BigDecimal(text.trim());
                } catch (NumberFormatException e) {
                    throw invalidStep(step, "Delta trường " + field
                            + " không phải số thập phân: " + text);
                }
            }
            if (raw instanceof Byte || raw instanceof Short
                    || raw instanceof Integer || raw instanceof Long) {
                return BigDecimal.valueOf(((Number) raw).longValue());
            }
            throw invalidStep(step, "Delta trường " + field
                    + " phải là số thập phân dạng chuỗi, không dùng số "
                    + "thực dấu phẩy động");
        }

        private String resolveText(
                DataActionCommand.FieldValue value, Object item) {
            if (value == null) {
                return null;
            }
            Object raw = resolveValue(value, item);
            return raw == null ? null : raw.toString();
        }

        private Object resolveValue(
                DataActionCommand.FieldValue value, Object item) {
            return switch (value) {
                case DataActionCommand.FieldValue.Literal v -> v.value();
                case DataActionCommand.FieldValue.InputRef v -> {
                    if (!command.safeInput().containsKey(v.inputName())) {
                        throw new RecordStoreException(
                                ErrorCodes.ACTION_INPUT_INVALID,
                                "Thiếu đầu vào " + v.inputName());
                    }
                    yield normalizeValue(command.safeInput().get(v.inputName()));
                }
                case DataActionCommand.FieldValue.Expression v ->
                        evaluate(v.expression(), item);
                case DataActionCommand.FieldValue.StepRef v ->
                        createdByStep.get(v.stepId()).id().toString();
                case DataActionCommand.FieldValue.ItemRef v ->
                        itemValue(v, item);
            };
        }

        private RecordView requireTarget(String typeKey, UUID targetId) {
            return requireTarget(typeKey, targetId, Operation.UPDATE);
        }

        /**
         * Đích của bước dưới khoá hàng + phạm vi dữ liệu GĐ5:
         * hàng ngoài predicate của actor cho thao tác này trả
         * 404 thống nhất như không tồn tại (không oracle), SoD
         * kiểm trên chính hàng chạm.
         */
        private RecordView requireTarget(String typeKey, UUID targetId,
                                         Operation operation) {
            RecordView view;
            if (targetId == null) {
                if (target == null) {
                    throw new RecordStoreException(
                            ErrorCodes.ACTION_INPUT_INVALID,
                            "Bước thiếu đích và lệnh không có đích chính");
                }
                // Nạp lại trong giao dịch: rowVersion mới nhất sau
                // các bước trước, hàng đã khoá từ lockTarget/bước trước.
                view = store.getForUpdate(actor, target.typeKey(),
                        target.id()).orElseThrow(() ->
                        new RecordStoreException(ErrorCodes.NOT_FOUND,
                                "Không tìm thấy bản ghi đích"));
            } else {
                view = store.getForUpdate(actor, typeKey, targetId)
                        .orElseThrow(() -> new RecordStoreException(
                                ErrorCodes.NOT_FOUND,
                                "Không tìm thấy bản ghi đích"));
            }
            requireRowScope(view, operation);
            requireSod(view);
            return view;
        }

        /** Phạm vi hàng theo cổng; vắng cổng = hành vi cũ. */
        private void requireRowScope(RecordView view,
                                     Operation operation) {
            if (gate == null) {
                return;
            }
            Map<String, Object> row = JdbcProjectionService.rowMap(
                    view.typeKey(), view.status(), view.data(),
                    view.createdBy(), view.updatedBy(), view.id(),
                    actor.tenantId());
            CompiledAccess access = accessFor(view.typeKey(),
                    operation);
            if (access != null) {
                if (access.admin()) {
                    return;
                }
                for (DataGrant grant : access.grants()) {
                    if (gate.rowMatches(actor, grant, row)) {
                        return;
                    }
                }
            }
            // Suy quyền từ action grant (HR fix A 2026-12-24):
            // grant chứa actionKey trên loại đích chính là đơn vị
            // uỷ quyền của hành động — bước nội bộ đòi UPDATE trên
            // chính hàng đích không bắt tác giả grant thêm UPDATE
            // (grant UPDATE mở cả sửa trực tiếp ngoài hành động).
            // Fail-closed: chỉ loại đích chính, chỉ khi hàng khớp
            // predicate của grant mang action đó; loại khác (đích
            // movement) vẫn cần operation tường minh của loại đó.
            if (operation == Operation.UPDATE
                    && view.typeKey().equals(command.targetTypeKey())) {
                for (Operation base : List.of(Operation.READ,
                        Operation.TRANSITION)) {
                    CompiledAccess baseAccess = accessFor(
                            view.typeKey(), base);
                    if (baseAccess == null) {
                        continue;
                    }
                    if (baseAccess.admin()) {
                        return;
                    }
                    for (DataGrant grant : baseAccess.grants()) {
                        if (grant.actions() != null
                                && grant.actions().contains(
                                        command.actionKey())
                                && gate.rowMatches(actor, grant,
                                        row)) {
                            return;
                        }
                    }
                }
            }
            throw notFoundTarget();
        }

        private RecordStoreException notFoundTarget() {
            return new RecordStoreException(ErrorCodes.NOT_FOUND,
                    "Không tìm thấy bản ghi đích");
        }

        private CompiledAccess accessFor(String typeKey,
                                         Operation operation) {
            String key = typeKey + ":" + operation;
            if (!accessCache.containsKey(key)) {
                RecordTypeDefinition definition = definitionCache
                        .computeIfAbsent(typeKey, type -> store
                                .definition(actor, type).orElse(null));
                accessCache.put(key, definition == null ? null
                        : authorizeOrNull(actor, definition,
                                operation));
            }
            return accessCache.get(key);
        }

        // ---- SoD khai trong định nghĩa hành động ----

        private void requireSod(RecordView view) {
            SodRule rule = sodRule();
            if (!rule.declared()) {
                return;
            }
            // Automation không thoả SoD thay người duyệt (§5).
            if (actor.source() == ActorContext.Source.PROCESS
                    || actor.source() == ActorContext.Source.AGENT) {
                throw sodBlocked();
            }
            if (rule.notCreator()
                    && actor.userId().equals(view.createdBy())) {
                throw sodBlocked();
            }
            if (rule.notLastModifier()
                    && actor.userId().equals(view.updatedBy())) {
                throw sodBlocked();
            }
        }

        private RecordStoreException sodBlocked() {
            return new RecordStoreException(
                    ErrorCodes.ACTION_GUARD_BLOCKED,
                    "Người tạo hoặc sửa gần nhất không được tự thực"
                            + " hiện hành động này");
        }

        /**
         * Đọc khai báo {@code sod} từ hàng định nghĩa đã publish
         * của đúng version lệnh đang chạy, trong giao dịch hiện
         * tại. Định nghĩa không có trong DB (lệnh dựng tay) hoặc
         * không khai sod = không SoD (tương thích ngược).
         */
        private SodRule sodRule() {
            if (!sodLoaded) {
                sodLoaded = true;
                sod = loadSodRule();
            }
            return sod;
        }

        private SodRule loadSodRule() {
            Connection conn = DataSourceUtils.getConnection(dataSource);
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT definition_json::text"
                            + " FROM data_action_definition"
                            + " WHERE tenant_id = ? AND action_key = ?"
                            + " AND version = ?")) {
                ps.setString(1, actor.tenantId());
                ps.setString(2, command.actionKey());
                ps.setInt(3, command.actionVersion());
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return new SodRule(false, false);
                    }
                    return parseSodRule(mapper.readTree(rs.getString(1))
                            .get("sod"));
                }
            } catch (SQLException e) {
                throw storeError(e);
            } finally {
                DataSourceUtils.releaseConnection(conn, dataSource);
            }
        }

        private void refreshTarget(RecordView view) {
            if (target != null && target.id().equals(view.id())) {
                target = view;
            }
        }

        private Map<String, Object> resolveValues(
                Map<String, DataActionCommand.FieldValue> fieldValues,
                Object item) {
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
                        yield normalizeValue(command.safeInput().get(v.inputName()));
                    }
                    case DataActionCommand.FieldValue.Expression v ->
                            normalizeValue(evaluate(v.expression(), item));
                    case DataActionCommand.FieldValue.StepRef v ->
                            createdByStep.get(v.stepId()).id().toString();
                    case DataActionCommand.FieldValue.ItemRef v ->
                            itemValue(v, item);
                };
                out.put(entry.getKey(), value);
            }
            return out;
        }

        private Object itemValue(DataActionCommand.FieldValue.ItemRef ref,
                                 Object item) {
            if (ref.fieldName() == null || ref.fieldName().isBlank()) {
                if (item instanceof RecordView view) {
                    return view.id().toString();
                }
                return item;
            }
            Object value = switch (item) {
                case null -> null;
                case RecordView view -> switch (ref.fieldName()) {
                    case "id" -> view.id().toString();
                    case "status" -> view.status();
                    case "rowVersion" -> view.rowVersion();
                    case "parentId" -> view.parentId() == null ? null
                            : view.parentId().toString();
                    case "lineNo" -> view.lineNo();
                    default -> view.data().get(ref.fieldName());
                };
                case Map<?, ?> map -> map.get(ref.fieldName());
                default -> null;
            };
            boolean present = switch (item) {
                // Trường đã định nghĩa nhưng vắng giá trị = null
                // tường minh (dòng nguồn thiếu trường tuỳ chọn vẫn
                // nhân được); trường không định nghĩa mới là lỗi.
                case RecordView view -> view.data()
                        .containsKey(ref.fieldName())
                        || Set.of("id", "status", "rowVersion",
                                "parentId", "lineNo")
                                .contains(ref.fieldName())
                        || store.definition(actor, view.typeKey())
                                .map(def -> def.field(
                                        ref.fieldName()) != null)
                                .orElse(false);
                case Map<?, ?> map -> map.containsKey(ref.fieldName());
                case null, default -> false;
            };
            if (!present) {
                throw new RecordStoreException(
                        ErrorCodes.ACTION_INPUT_INVALID,
                        "Phần tử forEach thiếu trường "
                                + ref.fieldName());
            }
            return value;
        }

        private Object normalizeValue(Object value) {
            return switch (value) {
                case null -> null;
                case BigDecimal decimal ->
                        decimal.stripTrailingZeros().toPlainString();
                case Instant instant -> instant.toString();
                case LocalDate date -> date.toString();
                case Number number -> new BigDecimal(
                        number.toString()).stripTrailingZeros()
                        .toPlainString();
                default -> value;
            };
        }

        private boolean evaluateBoolean(String expression) {
            return Boolean.TRUE.equals(evaluate(expression));
        }

        private Object evaluate(String expression) {
            return evaluate(expression, null);
        }

        private Object evaluate(String expression, Object item) {
            if (parser.getIfAvailable() == null
                    || evaluator.getIfAvailable() == null) {
                throw new RecordStoreException(
                        "RECORD_EXPRESSION_ENGINE_UNAVAILABLE",
                        "Hành động có biểu thức nhưng bộ máy biểu thức "
                                + "chưa sẵn sàng");
            }
            Map<String, Object> variables = item == null ? Map.of()
                    : Map.of("item", itemContext(item));
            EvalContext context = new EvalContext(recordContext(),
                    command.safeInput(), actor.userId(), now,
                    ZoneId.of("Asia/Ho_Chi_Minh"), Map.of(), variables);
            return evaluator.getObject().evaluate(
                    parser.getObject().parse(expression,
                            CostLimits.DEFAULT),
                    context, CostLimits.DEFAULT);
        }

        /** $item: trường phần tử forEach, decimal chuỗi ép BigDecimal. */
        private Map<String, Object> itemContext(Object item) {
            Map<String, Object> out = new LinkedHashMap<>();
            Map<String, Object> raw = switch (item) {
                case RecordView view -> {
                    Map<String, Object> map =
                            new LinkedHashMap<>(view.data());
                    map.put("id", view.id().toString());
                    map.put("status", view.status());
                    map.put("parentId", view.parentId() == null ? null
                            : view.parentId().toString());
                    yield map;
                }
                case Map<?, ?> map -> {
                    Map<String, Object> converted = new LinkedHashMap<>();
                    map.forEach((k, v) ->
                            converted.put(String.valueOf(k), v));
                    yield converted;
                }
                case null, default -> Map.of();
            };
            // Bản ghi thật: ép theo kiểu trường (mã tài khoản "131"
            // là chuỗi, không thành số). Phần tử inputArray không có
            // định nghĩa: giữ suy luận số cho delta movement.
            RecordTypeDefinition itemDef = item instanceof RecordView view
                    ? store.definition(actor, view.typeKey()).orElse(null)
                    : null;
            for (Map.Entry<String, Object> entry : raw.entrySet()) {
                Object value = entry.getValue();
                if (itemDef != null) {
                    value = coerceTyped(
                            itemDef.field(entry.getKey()), value);
                } else if (value instanceof String text
                        && !entry.getKey().equals("id")
                        && !entry.getKey().endsWith("Ref")) {
                    try {
                        value = new BigDecimal(text.trim());
                    } catch (NumberFormatException ignored) {
                        value = text;
                    }
                }
                out.put(entry.getKey(), value);
            }
            return out;
        }

        /**
         * Ép giá trị lưu trữ theo kiểu trường cho biểu thức hành động:
         * số thành BigDecimal, ngày thành LocalDate, thời điểm thành
         * Instant — để hàm như addDays/daysBetween dùng được trên
         * $record. Giá trị không parse được giữ nguyên chuỗi
         * (fail-closed ở hàm biểu thức, không nuốt lỗi dữ liệu).
         */
        private Object coerceTyped(FieldDef field, Object value) {
            if (field == null || !(value instanceof String text)
                    || field.typeRef() == null) {
                return value;
            }
            String type = field.typeRef().trim().toLowerCase();
            try {
                if (NUMERIC_REFS.contains(type)) {
                    return new BigDecimal(text);
                }
                if (type.equals("date")) {
                    return LocalDate.parse(text.trim());
                }
                if (type.equals("datetime")
                        || type.equals("timestamp")) {
                    try {
                        return Instant.parse(text.trim());
                    } catch (RuntimeException notInstant) {
                        return OffsetDateTime.parse(text.trim())
                                .toInstant();
                    }
                }
            } catch (RuntimeException unparsable) {
                return value;
            }
            return value;
        }

        /** $record: dữ liệu đích chính (đã ép kiểu) + hệ thống. */
        private Map<String, Object> recordContext() {
            if (target == null) {
                return Map.of();
            }
            RecordView current = store.get(actor, target.typeKey(),
                    target.id()).orElse(target);
            Map<String, Object> record = new LinkedHashMap<>();
            RecordTypeDefinition definition = store.definition(actor,
                    current.typeKey()).orElse(null);
            // Trường đã định nghĩa nhưng vắng giá trị = null tường
            // minh trong $record (như trường reference ở dưới):
            // biểu thức sao chép trường tuỳ chọn không vỡ vì
            // trường chưa có giá trị; trường lạ vẫn lỗi.
            if (definition != null) {
                for (FieldDef field : definition.safeFields()) {
                    record.put(field.name(), null);
                }
            }
            for (Map.Entry<String, Object> entry
                    : current.data().entrySet()) {
                FieldDef field = definition == null ? null
                        : definition.field(entry.getKey());
                record.put(entry.getKey(),
                        coerceTyped(field, entry.getValue()));
            }
            record.put("status", current.status());
            record.put("createdBy", current.createdBy());
            record.put("updatedBy", current.updatedBy());
            record.put("createdAt", current.createdAt());
            record.put("updatedAt", current.updatedAt());
            record.put("rowVersion",
                    BigDecimal.valueOf(current.rowVersion()));
            record.put("id", current.id().toString());
            // Reference một cấp nạp thành map như guard transition
            // (F-04) để assert đọc được trường đích, vd trần theo
            // lương của nhân viên được tham chiếu. Đọc qua store nên
            // mặt nạ trường của actor vẫn áp: trường ẩn vắng mặt
            // thành null tường minh, assert fail-closed thay vì
            // thành oracle đọc dữ liệu ẩn.
            if (definition != null) {
                for (FieldDef field : definition.safeFields()) {
                    if (field.effectiveKind()
                            != com.example.spike.recordmodel.api
                                    .FieldKind.REFERENCE
                            || field.reference() == null) {
                        continue;
                    }
                    Object raw = current.data().get(field.name());
                    if (!(raw instanceof String text)
                            || text.isBlank()) {
                        record.put(field.name(), null);
                        continue;
                    }
                    try {
                        UUID refId = UUID.fromString(text.trim());
                        RecordView refView = store.get(actor,
                                field.reference().targetTypeKey(), refId)
                                .orElse(null);
                        if (refView == null) {
                            record.put(field.name(), null);
                            continue;
                        }
                        Map<String, Object> ref =
                                new LinkedHashMap<>();
                        RecordTypeDefinition refDef = store
                                .definition(actor, refView.typeKey())
                                .orElse(null);
                        if (refDef != null) {
                            for (FieldDef refField
                                    : refDef.safeFields()) {
                                ref.put(refField.name(), null);
                            }
                        }
                        for (Map.Entry<String, Object> e
                                : refView.data().entrySet()) {
                            FieldDef refField = refDef == null ? null
                                    : refDef.field(e.getKey());
                            ref.put(e.getKey(),
                                    coerceTyped(refField, e.getValue()));
                        }
                        ref.put("status", refView.status());
                        ref.put("id", refView.id().toString());
                        record.put(field.name(), ref);
                    } catch (IllegalArgumentException badId) {
                        record.put(field.name(), null);
                    }
                }
            }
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
