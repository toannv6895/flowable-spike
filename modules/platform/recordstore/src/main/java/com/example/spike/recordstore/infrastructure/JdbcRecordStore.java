package com.example.spike.recordstore.infrastructure;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.api.StateTransition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.AggregateQuery;
import com.example.spike.recordstore.api.ChangeLogEntry;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.MovementApi;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.recordstore.domain.CursorCodec;
import com.example.spike.recordstore.domain.DataNormalizer;
import com.example.spike.recordstore.domain.DefinitionSnapshot;
import com.example.spike.recordstore.domain.ExecutionBinding;
import com.example.spike.recordstore.domain.FieldTypes;
import com.example.spike.recordstore.domain.RecordIds;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Kho bản ghi JDBC thuần trên PostgreSQL (không JPA entity, không
 * ORM): mỗi lệnh là một giao dịch tường minh, change log ghi cùng
 * giao dịch, slot promotion duy trì cùng giao dịch với JSONB.
 *
 * <p>Sàn phân quyền E4 tại một cổng: mọi truy vấn gắn
 * {@code tenant_id = actor.tenant} + {@code deleted_at IS NULL};
 * định nghĩa không tồn tại và định nghĩa ngoài quyền
 * {@code allowedGroups} cùng trả NOT_FOUND thống nhất; aggregate/
 * children/reference không vượt quyền loại đích.
 */
@Service
@Profile("postgres")
public class JdbcRecordStore implements RecordStore {

    private static final Logger LOG =
            LoggerFactory.getLogger(JdbcRecordStore.class);
    static final String STORE_ERROR = "RECORD_STORE_ERROR";
    private static final int MAX_CHILDREN = 1_000;
    private static final int MAX_RELATIONS = 1_000;
    private static final String COLUMNS =
            "id, tenant_id, type_key, type_version, parent_id, line_no, "
                    + "business_key, external_id, status, data::text, "
                    + "row_version, created_at, created_by, updated_at, "
                    + "updated_by, deleted_at";

    private final DataSource dataSource;
    private final PromotionRegistry registry;
    private final ComputedFields computed;
    private final DefinitionRepository definitions;
    private final int parallelWorkers;
    private final ObjectMapper mapper = new ObjectMapper();
    private final MovementEngine movementEngine = new MovementEngine(this);
    private final EventOutboxWriter outboxWriter = new EventOutboxWriter();
    private final RollupEngine rollupEngine = new RollupEngine(this);

    public JdbcRecordStore(DataSource dataSource,
                           PromotionRegistry registry,
                           ComputedFields computed,
                           @org.springframework.beans.factory.annotation.Value(
                                   "${spike.recordstore.parallel-workers:4}")
                           int parallelWorkers) {
        this.dataSource = dataSource;
        this.registry = registry;
        this.computed = computed;
        this.parallelWorkers = Math.max(0, Math.min(parallelWorkers, 8));
        this.definitions = new DefinitionRepository(mapper);
    }

    /**
     * Count/aggregate trên bảng chung 1M dòng cần song song hoá
     * index-only scan mới đạt ngân sách E6 (đo gate2: aggregate
     * 118 -> 80 ms, count tổ hợp 113 -> 81 ms khi 2 -> 4 worker).
     * SET LOCAL chỉ trong giao dịch đọc này; planner tự bỏ qua
     * song song với tập nhỏ. Máy pilot 4 vCPU đặt property = 2.
     * force_custom_plan: generic plan với tham số tenant/type ước
     * sai selectivity và mất song song (aggregate API 67 -> 166 ms
     * sau 5 lần chạy khi plan cache chuyển generic, đo gate2).
     */
    // Điểm cắm engine GĐ3 (cùng package): một cổng ghi duy nhất,
    // engine tham gia giao dịch hiện tại qua inTx của store.
    DefinitionRepository definitions() {
        return definitions;
    }

    PromotionRegistry registry() {
        return registry;
    }

    ComputedFields computed() {
        return computed;
    }

    MovementEngine movementEngine() {
        return movementEngine;
    }

    EventOutboxWriter outboxWriter() {
        return outboxWriter;
    }

    RollupEngine rollupEngine() {
        return rollupEngine;
    }

    private void setParallelWorkers(Connection conn) throws SQLException {
        // force_custom_plan luôn bật ở đường query/aggregate kể cả khi
        // parallel-workers=0: chỉ mục registry partial theo
        // (tenant, loại) chỉ được planner chọn khi giá trị tham số
        // tenant/type đã biết lúc lập kế hoạch; generic plan sẽ bỏ
        // qua chúng và quét toàn bảng chung.
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT set_config('max_parallel_workers_per_gather', ?, true),"
                        + " set_config('plan_cache_mode',"
                        + " 'force_custom_plan', true)")) {
            ps.setString(1, Integer.toString(Math.max(parallelWorkers, 0)));
            ps.execute();
        }
    }

    record Row(UUID id, String tenantId, String typeKey, int typeVersion,
               UUID parentId, Integer lineNo, String businessKey,
               String externalId, String status, String dataJson,
               long rowVersion, Instant createdAt, String createdBy,
               Instant updatedAt, String updatedBy, Instant deletedAt) {
    }

    @FunctionalInterface
    interface TxWork<T> {
        T run(Connection conn) throws Exception;
    }

    /**
     * Unit-of-work (GĐ2 R0, F-02): nếu đang có giao dịch Spring
     * hoạt động trên đúng DataSource này (executor mở bằng
     * DataSourceTransactionManager), tham gia giao dịch đó qua
     * DataSourceUtils — không commit/rollback, lỗi đánh dấu
     * rollbackOnly và ném lên cho chủ giao dịch quyết. Không có
     * giao dịch ngoài thì giữ nguyên hành vi GĐ1: mỗi lệnh một
     * giao dịch tường minh. Chỉ tham gia khi resource của
     * DataSource đã gắn: giao dịch của manager khác không làm
     * connection này thành nguyên tử được.
     */
    <T> T inTx(TxWork<T> work) {
        if (TransactionSynchronizationManager
                .isActualTransactionActive()
                && TransactionSynchronizationManager
                        .hasResource(dataSource)) {
            Connection conn = DataSourceUtils.getConnection(dataSource);
            try {
                // Giao dịch executor cũng phải force_custom_plan:
                // bước ghi kiểm unique trên chỉ mục registry partial
                // (tenant, loại) như đường ghi GĐ1; generic plan bỏ
                // qua chúng (đo promotion50 2026-12-24). SET LOCAL
                // trong giao dịch ngoài, lặp lại mỗi bước là vô hại.
                forceCustomPlan(conn);
                return work.run(conn);
            } catch (RecordStoreException e) {
                markRollbackOnly();
                throw e;
            } catch (SQLException e) {
                markRollbackOnly();
                throw translate(e);
            } catch (Exception e) {
                markRollbackOnly();
                LOG.warn("recordstore lỗi giao dịch", e);
                throw new RecordStoreException(STORE_ERROR,
                        "Kho bản ghi gặp lỗi, thử lại sau");
            } finally {
                DataSourceUtils.releaseConnection(conn, dataSource);
            }
        }
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            // Chỉ mục registry partial theo (tenant, loại) chỉ được
            // planner chọn khi giá trị tham số đã biết lúc lập kế
            // hoạch. Generic plan (sau 5 lần chạy prepared statement)
            // bỏ qua chúng: kiểm unique đường ghi quét toàn bảng
            // chung, write p95 baseline 4,88 -> 15,62 ms đo
            // promotion50 2026-12-24. SET LOCAL trong mọi giao dịch
            // recordstore, không đụng pool dùng chung của engine.
            forceCustomPlan(conn);
            try {
                T result = work.run(conn);
                conn.commit();
                return result;
            } catch (RecordStoreException e) {
                conn.rollback();
                throw e;
            } catch (SQLException e) {
                conn.rollback();
                throw translate(e);
            } catch (Exception e) {
                conn.rollback();
                LOG.warn("recordstore lỗi giao dịch", e);
                throw new RecordStoreException(STORE_ERROR,
                        "Kho bản ghi gặp lỗi, thử lại sau");
            }
        } catch (SQLException e) {
            throw translate(e);
        }
    }

    private void forceCustomPlan(Connection conn) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT set_config('plan_cache_mode',"
                        + " 'force_custom_plan', true)")) {
            ps.execute();
        }
    }

    private void markRollbackOnly() {
        try {
            TransactionAspectSupport.currentTransactionStatus()
                    .setRollbackOnly();
        } catch (Exception ignored) {
            // Không có trạng thái giao dịch để đánh dấu: chủ giao
            // dịch vẫn nhận exception và tự rollback.
        }
    }

    RecordStoreException translate(SQLException e) {
        if ("40P01".equals(e.getSQLState())
                || "55P03".equals(e.getSQLState())) {
            // Deadlock / lock_timeout: giao dịch đã rollback toàn bộ,
            // executor thử lại có trần; quá trần trả mã rõ 409.
            LOG.warn("recordstore xung đột khoá {}: {}", e.getSQLState(),
                    e.getMessage());
            return new RecordStoreException(
                    ErrorCodes.ACTION_LOCK_CONFLICT,
                    "Bản ghi đang bị giao dịch khác khoá, thử lại sau");
        }
        if ("23505".equals(e.getSQLState())) {
            return new RecordStoreException(ErrorCodes.UNIQUE_VIOLATION,
                    "Giá trị duy nhất đã tồn tại");
        }
        LOG.warn("recordstore lỗi SQL {}: {}", e.getSQLState(), e.getMessage());
        return new RecordStoreException(STORE_ERROR,
                "Kho bản ghi gặp lỗi, thử lại sau");
    }

    // ---- Định nghĩa ----

    @Override
    public Optional<RecordTypeDefinition> definition(ActorContext actor,
                                                     String typeKey) {
        return inTx(conn -> {
            Optional<DefinitionSnapshot> def = definitions
                    .latestPublished(conn, actor.tenantId(), typeKey);
            if (def.isEmpty() || !def.get().actorAllowed(actor)) {
                return Optional.empty();
            }
            return Optional.of(def.get().definition());
        });
    }

    /** Định nghĩa thi hành hoặc NOT_FOUND thống nhất (kể cả ngoài quyền). */
    DefinitionSnapshot requireDefinition(Connection conn,
                                                 ActorContext actor,
                                                 String typeKey)
            throws SQLException {
        DefinitionSnapshot def = definitions
                .latestPublished(conn, actor.tenantId(), typeKey)
                .orElseThrow(JdbcRecordStore::notFound);
        if (!def.actorAllowed(actor)) {
            throw notFound();
        }
        return def;
    }

    DefinitionSnapshot shapeDefinition(Connection conn,
                                               ActorContext actor, Row row)
            throws SQLException {
        return definitions.publishedVersion(conn, actor.tenantId(),
                        row.typeKey(), row.typeVersion())
                .orElseGet(() -> {
                    try {
                        return requireDefinition(conn, actor, row.typeKey());
                    } catch (SQLException e) {
                        throw new IllegalStateException(e);
                    }
                });
    }

    static RecordStoreException notFound() {
        return new RecordStoreException(ErrorCodes.NOT_FOUND,
                "Không tìm thấy bản ghi");
    }

    /** Khoá vòng đời mọi đường ghi (ADR-0003, F-03). */
    void requireNotLocked(DefinitionSnapshot def, Row row) {
        if (def.isLockedStatus(row.status())) {
            throw new RecordStoreException(ErrorCodes.STATE_LOCKED,
                    "Bản ghi đang ở trạng thái " + row.status()
                            + " đã khoá vòng đời, không sửa/xoá được");
        }
    }

    /** Dòng con không đổi được khi bản ghi cha đã khoá vòng đời. */
    private void requireParentNotLocked(Connection conn,
                                        ActorContext actor,
                                        UUID parentId)
            throws SQLException {
        if (parentId == null) {
            return;
        }
        Row parent = loadRow(conn, parentId, true);
        if (parent != null
                && parent.tenantId().equals(actor.tenantId())) {
            requireNotLocked(shapeDefinition(conn, actor, parent),
                    parent);
        }
    }


    // ---- GĐ3: gương movement/rollup trong ghi thường ----

    /**
     * Giá trị hệ thống cho trường movement/rollup khi ghi thường:
     * tạo mới = rỗng (số dư 0, count/sum 0, avg/min/max null), cập
     * nhật = giữ nguyên gương đang lưu. Client gửi giá trị khác
     * giá trị hiện tại/khác rỗng lúc tạo bị từ chối 400 readonly
     * (D3-3): tưởng đã sửa được số dư là lỗi nghiệp vụ nguy hiểm;
     * gửi trùng giá trị hiện tại (form gửi lại toàn bộ) qua êm.
     */
    private Map<String, Object> systemFieldValues(
            DefinitionSnapshot def, Map<String, Object> input,
            Map<String, Object> current) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (FieldDef field : def.fields()) {
            if (!field.isMovement() && !field.isRollup()) {
                continue;
            }
            Object currentValue = current == null ? null
                    : current.get(field.name());
            if (current == null && (field.isMovement()
                    || "count".equals(field.rollup().effectiveFunction())
                    || "sum".equals(field.rollup().effectiveFunction()))) {
                currentValue = "0";
            }
            Object sent = input == null ? null : input.get(field.name());
            if (sent != null) {
                BigDecimal sentDecimal = MirrorWriter.decimalOf(sent);
                BigDecimal currentDecimal =
                        MirrorWriter.decimalOf(currentValue);
                boolean same = sentDecimal != null
                        && currentDecimal != null
                        && sentDecimal.compareTo(currentDecimal) == 0;
                if (!same) {
                    throw new RecordStoreException(
                            field.isMovement()
                                    ? ErrorCodes.MOVEMENT_FIELD_READONLY
                                    : ErrorCodes.ROLLUP_FIELD_READONLY,
                            "Trường " + field.name()
                                    + " do hệ thống duy trì, không sửa "
                                    + "trực tiếp được"
                                    + (field.isMovement()
                                            ? ": số dư chỉ đổi qua biến động"
                                            : ": giá trị tổng hợp từ bản ghi nguồn"));
                }
            }
            if (currentValue != null) {
                out.put(field.name(), currentValue);
            }
        }
        return out;
    }

    private RollupEngine.SourceSnapshot snapshot(Row row,
                                                 Map<String, Object> data) {
        return new RollupEngine.SourceSnapshot(row.typeKey(), row.id(),
                row.parentId(), row.status(), data);
    }

    private void requireReconciliationAdmin(ActorContext actor) {
        if (!actor.groups().contains(DefinitionSnapshot.ADMIN_GROUP)) {
            throw new RecordStoreException(
                    ErrorCodes.RECONCILIATION_FORBIDDEN,
                    "Đối soát và sửa lệch chỉ dành cho quản trị tenant");
        }
    }

    // ---- Tạo ----

    @Override
    public RecordView create(ActorContext actor,
                             RecordCommands.CreateRecordCommand command) {
        return createOutcome(actor, command).view();
    }

    @Override
    public RecordCommands.CreateOutcome createOutcome(
            ActorContext actor,
            RecordCommands.CreateRecordCommand command) {
        return inTx(conn -> {
            DefinitionSnapshot def = requireDefinition(conn, actor,
                    command.typeKey());
            computed.requireEngineIfNeeded(def);
            registry.ensureRegistry(conn, def);
            Map<String, PromotionRegistry.Slot> slots =
                    registry.slots(conn, actor.tenantId(), def.typeKey());

            Map<String, Object> input = new LinkedHashMap<>(
                    command.data() == null ? Map.of() : command.data());
            input.putAll(computed.defaults(def, input, actor));
            Map<String, Object> computedValues = new LinkedHashMap<>(
                    computed.compute(def, input, Map.of(), actor));
            computedValues.putAll(systemFieldValues(def, input, null));
            Map<String, Object> data = DataNormalizer.normalize(
                    def, input, computedValues);
            computed.checkRequiredWhen(def, data, actor);
            String dataJson = serializeChecked(data);

            UUID id = command.clientId() != null ? command.clientId()
                    : RecordIds.newUuidV7();
            if (command.clientId() != null) {
                Row existing = loadRow(conn, id, false);
                if (existing != null) {
                    return new RecordCommands.CreateOutcome(
                            replayOrConflict(conn, actor, def, existing,
                                    command, data), true);
                }
            }

            Integer lineNo = null;
            if (command.parentId() != null) {
                lineNo = prepareChild(conn, actor, def, command.parentId());
            }
            checkReferences(conn, actor, def, data);
            // Loại trừ chính clientId: bản ghi thắng race có cùng giá
            // trị unique là replay, không phải vi phạm unique.
            checkUnique(conn, actor, def, slots, data,
                    command.clientId());

            Instant now = Instant.now();
            boolean inserted = insertRow(conn, actor, def, slots, id,
                    command, lineNo, data, dataJson, now);
            if (!inserted) {
                // Thua race trùng clientId: giao dịch thắng đã commit
                // (ON CONFLICT chờ), đọc lại và replay/conflict.
                Row existing = loadRow(conn, id, false);
                if (existing == null) {
                    throw new RecordStoreException(STORE_ERROR,
                            "Kho bản ghi gặp lỗi, thử lại sau");
                }
                return new RecordCommands.CreateOutcome(
                        replayOrConflict(conn, actor, def, existing,
                                command, data), true);
            }
            writeChangeLog(conn, actor, def, id, ChangeLogEntry.Op.CREATED,
                    List.copyOf(data.keySet()), Map.of(), data, now);
            movementEngine.initState(conn, actor, def, id);
            rollupEngine.initState(conn, actor, def, id);
            rollupEngine.sourceChanged(conn, actor, null,
                    new RollupEngine.SourceSnapshot(def.typeKey(), id,
                            command.parentId(), def.initialStatus(), data));
            if (command.parentId() != null) {
                recomputeParent(conn, actor, command.parentId(), 0);
            }
            Row row = loadRow(conn, id, false);
            return new RecordCommands.CreateOutcome(toView(def, row),
                    false);
        });
    }

    private RecordView replayOrConflict(Connection conn, ActorContext actor,
                                        DefinitionSnapshot def, Row existing,
                                        RecordCommands.CreateRecordCommand command,
                                        Map<String, Object> data)
            throws SQLException {
        // Tenant/loại khác: NOT_FOUND thống nhất, không lộ tồn tại
        // của id thuộc phạm vi khác (finding đội C F-03).
        if (!existing.tenantId().equals(actor.tenantId())
                || !existing.typeKey().equals(def.typeKey())) {
            throw notFound();
        }
        boolean sameTenantType = existing.deletedAt() == null;
        if (sameTenantType
                && Objects.equals(existing.parentId(), command.parentId())
                && Objects.equals(existing.businessKey(), command.businessKey())
                && Objects.equals(existing.externalId(), command.externalId())
                && dataEquals(parseData(existing.dataJson()), data)) {
            return toView(shapeDefinition(conn, actor, existing), existing);
        }
        throw new RecordStoreException(ErrorCodes.VERSION_CONFLICT,
                "Mã bản ghi đã tồn tại với nội dung khác");
    }

    /** @return false khi trùng clientId đã có (ON CONFLICT DO NOTHING) */
    private boolean insertRow(Connection conn, ActorContext actor,
                           DefinitionSnapshot def,
                           Map<String, PromotionRegistry.Slot> slots,
                           UUID id,
                           RecordCommands.CreateRecordCommand command,
                           Integer lineNo, Map<String, Object> data,
                           String dataJson, Instant now) throws SQLException {
        List<String> slotColumns = new ArrayList<>();
        List<Object> slotValues = new ArrayList<>();
        collectSlotValues(def, slots, data, slotColumns, slotValues);
        StringBuilder sql = new StringBuilder(
                "INSERT INTO record_instance (id, tenant_id, type_key, "
                        + "type_version, parent_id, line_no, business_key, "
                        + "external_id, status, data, row_version, source, "
                        + "created_at, created_by, updated_at, updated_by");
        for (String column : slotColumns) {
            sql.append(", ").append(column);
        }
        sql.append(") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, 1, ?, "
                + "?, ?, ?, ?");
        for (int i = 0; i < slotColumns.size(); i++) {
            sql.append(", ?");
        }
        sql.append(")");
        if (command.clientId() != null) {
            // Race trùng clientId chờ giao dịch thắng rồi DO NOTHING
            // thay vì lỗi unique PK; unique slot khác vẫn ném lỗi.
            sql.append(" ON CONFLICT (id) DO NOTHING");
        }
        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            int i = 1;
            ps.setObject(i++, id);
            ps.setString(i++, actor.tenantId());
            ps.setString(i++, def.typeKey());
            ps.setInt(i++, def.version());
            ps.setObject(i++, command.parentId());
            ps.setObject(i++, lineNo);
            ps.setString(i++, command.businessKey());
            ps.setString(i++, command.externalId());
            ps.setString(i++, def.initialStatus());
            ps.setString(i++, dataJson);
            ps.setString(i++, actor.source().name().toLowerCase());
            ps.setObject(i++, OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
            ps.setString(i++, actor.userId());
            ps.setObject(i++, OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
            ps.setString(i++, actor.userId());
            for (Object value : slotValues) {
                ps.setObject(i++, value);
            }
            return ps.executeUpdate() == 1;
        }
    }

    void collectSlotValues(DefinitionSnapshot def,
                                   Map<String, PromotionRegistry.Slot> slots,
                                   Map<String, Object> data,
                                   List<String> columns,
                                   List<Object> values) {
        // Mọi trường có slot trong registry, gồm auto-promotion
        // indexed TEXT (gate2): chỉ promotedFields() bắt buộc sẽ để
        // slot auto trống ở bản ghi mới và lọc theo slot mất dòng.
        for (FieldDef field : def.fields()) {
            PromotionRegistry.Slot slot = slots.get(field.name());
            if (slot == null) {
                continue;
            }
            columns.add(slot.column());
            values.add(DataNormalizer.slotValue(field, data.get(field.name())));
        }
    }

    /** Khoá hàng cha, kiểm quan hệ cha-con, cấp line_no kế tiếp. */
    private int prepareChild(Connection conn, ActorContext actor,
                             DefinitionSnapshot childDef, UUID parentId)
            throws SQLException {
        Row parent = loadRow(conn, parentId, true);
        if (parent == null || !parent.tenantId().equals(actor.tenantId())
                || parent.deletedAt() != null) {
            throw notFound();
        }
        DefinitionSnapshot parentDef = shapeDefinition(conn, actor, parent);
        requireNotLocked(parentDef, parent);
        boolean declared = parentDef.childCollections().stream().anyMatch(f ->
                f.child() != null
                        && childDef.typeKey().equals(f.child().childTypeKey()));
        if (!declared) {
            throw DataNormalizer.validation("Loại " + childDef.typeKey()
                    + " không phải dòng con của loại " + parent.typeKey());
        }
        String sql = "SELECT count(*), COALESCE(max(line_no), 0) "
                + "FROM record_instance WHERE tenant_id = ? AND parent_id = ? "
                + "AND type_key = ? AND deleted_at IS NULL";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, actor.tenantId());
            ps.setObject(2, parentId);
            ps.setString(3, childDef.typeKey());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                if (rs.getLong(1) >= MAX_CHILDREN) {
                    throw DataNormalizer.validation(
                            "Số dòng con vượt trần " + MAX_CHILDREN);
                }
                return rs.getInt(2) + 1;
            }
        }
    }

    // ---- Cập nhật ----

    @Override
    public RecordView update(ActorContext actor,
                             RecordCommands.UpdateRecordCommand command) {
        return inTx(conn -> {
            Row row = requireLiveRow(conn, actor, command.id(), true);
            DefinitionSnapshot def = shapeDefinition(conn, actor, row);
            requireAllowedLatest(conn, actor, row.typeKey(), def);
            requireNotLocked(def, row);
            requireParentNotLocked(conn, actor, row.parentId());
            computed.requireEngineIfNeeded(def);
            if (command.rowVersion() != row.rowVersion()) {
                throw versionConflict(row);
            }
            registry.ensureRegistry(conn, def);
            Map<String, PromotionRegistry.Slot> slots =
                    registry.slots(conn, actor.tenantId(), def.typeKey());
            Map<String, Object> input = command.data() == null
                    ? Map.of() : command.data();
            Map<String, List<Map<String, Object>>> children =
                    loadChildCollections(conn, actor, def, row.id());
            Map<String, Object> beforeData = parseData(row.dataJson());
            Map<String, Object> computedValues = new LinkedHashMap<>(
                    computed.compute(def, input, children, actor));
            computedValues.putAll(
                    systemFieldValues(def, input, beforeData));
            Map<String, Object> data = DataNormalizer.normalize(
                    def, input, computedValues);
            computed.checkRequiredWhen(def, data, actor);
            String dataJson = serializeChecked(data);
            checkReferences(conn, actor, def, data);
            checkUnique(conn, actor, def, slots, data, row.id());

            Map<String, Object> before = beforeData;
            Instant now = Instant.now();
            updateRow(conn, actor, def, slots, row, data, dataJson, now);
            writeChangeLog(conn, actor, def, row.id(),
                    ChangeLogEntry.Op.UPDATED, changedFields(before, data),
                    before, data, now);
            rollupEngine.sourceChanged(conn, actor, snapshot(row, before),
                    snapshot(row, data));
            if (row.parentId() != null) {
                recomputeParent(conn, actor, row.parentId(), 0);
            }
            return toView(def, loadRow(conn, row.id(), false));
        });
    }

    void updateRow(Connection conn, ActorContext actor,
                           DefinitionSnapshot def,
                           Map<String, PromotionRegistry.Slot> slots,
                           Row row, Map<String, Object> data,
                           String dataJson, Instant now) throws SQLException {
        List<String> slotColumns = new ArrayList<>();
        List<Object> slotValues = new ArrayList<>();
        collectSlotValues(def, slots, data, slotColumns, slotValues);
        StringBuilder sql = new StringBuilder(
                "UPDATE record_instance SET data = ?::jsonb, "
                        + "row_version = row_version + 1, updated_at = ?, "
                        + "updated_by = ?");
        for (String column : slotColumns) {
            sql.append(", ").append(column).append(" = ?");
        }
        sql.append(" WHERE id = ? AND tenant_id = ? AND row_version = ? "
                + "AND deleted_at IS NULL");
        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            int i = 1;
            ps.setString(i++, dataJson);
            ps.setObject(i++, OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
            ps.setString(i++, actor.userId());
            for (Object value : slotValues) {
                ps.setObject(i++, value);
            }
            ps.setObject(i++, row.id());
            ps.setString(i++, actor.tenantId());
            ps.setLong(i, row.rowVersion());
            if (ps.executeUpdate() != 1) {
                throw versionConflict(row);
            }
        }
    }

    private RecordStoreException versionConflict(Row row) {
        return new RecordStoreException(ErrorCodes.VERSION_CONFLICT,
                "Bản ghi đã thay đổi (phiên bản hiện tại " + row.rowVersion()
                        + "), nạp lại rồi thử lại");
    }

    // ---- Xoá mềm / khôi phục ----

    @Override
    public RecordView delete(ActorContext actor,
                             RecordCommands.DeleteRecordCommand command) {
        return inTx(conn -> {
            Row row = requireLiveRow(conn, actor, command.id(), true);
            DefinitionSnapshot def = shapeDefinition(conn, actor, row);
            requireAllowedLatest(conn, actor, row.typeKey(), def);
            requireNotLocked(def, row);
            requireParentNotLocked(conn, actor, row.parentId());
            if (command.rowVersion() > 0
                    && command.rowVersion() != row.rowVersion()) {
                throw versionConflict(row);
            }
            deleteInternal(conn, actor, row, def, new HashSet<>(), 0);
            if (row.parentId() != null) {
                recomputeParent(conn, actor, row.parentId(), 0);
            }
            return toView(def, loadRow(conn, row.id(), false));
        });
    }

    // ---- Máy trạng thái (GĐ2 lát 1) ----

    @Override
    public RecordView transition(ActorContext actor,
                                 RecordCommands.TransitionRecordCommand command) {
        return inTx(conn -> {
            Row row = requireLiveRow(conn, actor, command.id(), true);
            DefinitionSnapshot def = shapeDefinition(conn, actor, row);
            requireAllowedLatest(conn, actor, row.typeKey(), def);
            if (command.rowVersion() != row.rowVersion()) {
                throw versionConflict(row);
            }
            StateTransition t = def.definition()
                    .transition(command.transitionName());
            if (t == null) {
                throw new RecordStoreException(ErrorCodes.INVALID_TRANSITION,
                        "Loại " + row.typeKey() + " không khai transition "
                                + command.transitionName());
            }
            if (!def.callerAllowed(actor, t)) {
                throw new RecordStoreException(
                        ErrorCodes.TRANSITION_FORBIDDEN,
                        "Transition " + t.name()
                                + " chỉ dành cho nhóm "
                                + t.safeCallerGroups());
            }
            if (!t.safeFromStatuses().contains(row.status())) {
                throw new RecordStoreException(ErrorCodes.INVALID_TRANSITION,
                        "Transition " + t.name() + " cần trạng thái "
                                + t.safeFromStatuses() + " nhưng bản ghi đang "
                                + row.status());
            }
            Map<String, Object> data = parseData(row.dataJson());
            computed.checkGuard(def, t,
                    guardRecord(conn, actor, def, row, data),
                    loadChildCollections(conn, actor, def, row.id()),
                    actor);
            Instant now = Instant.now();
            // Chiếm trạng thái nguyên tử: điều kiện status + row_version
            // ngay trong UPDATE, hai luồng cùng duyệt chỉ một thắng.
            String placeholders = String.join(",",
                    java.util.Collections.nCopies(
                            t.safeFromStatuses().size(), "?"));
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE record_instance SET status = ?, "
                            + "row_version = row_version + 1, "
                            + "updated_at = ?, updated_by = ? "
                            + "WHERE id = ? AND tenant_id = ? "
                            + "AND row_version = ? AND deleted_at IS NULL "
                            + "AND status IN (" + placeholders + ")")) {
                int i = 1;
                ps.setString(i++, t.toStatus());
                ps.setObject(i++, OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
                ps.setString(i++, actor.userId());
                ps.setObject(i++, row.id());
                ps.setString(i++, actor.tenantId());
                ps.setLong(i++, row.rowVersion());
                for (String from : t.safeFromStatuses()) {
                    ps.setString(i++, from);
                }
                if (ps.executeUpdate() != 1) {
                    throw new RecordStoreException(
                            ErrorCodes.INVALID_TRANSITION,
                            "Transition " + t.name()
                                    + " không còn áp dụng được, nạp lại rồi thử lại");
                }
            }
            writeChangeLog(conn, actor, def, row.id(),
                    ChangeLogEntry.Op.TRANSITIONED, List.of("status"),
                    Map.of("status", row.status()),
                    Map.of("status", t.toStatus()), now,
                    row.status(), t.toStatus(), t.name());
            // Filter rollup có thể theo status nguồn.
            rollupEngine.sourceChanged(conn, actor, snapshot(row, data),
                    new RollupEngine.SourceSnapshot(row.typeKey(), row.id(),
                            row.parentId(), t.toStatus(), data));
            return toView(def, loadRow(conn, row.id(), false));
        });
    }

    /**
     * Ngữ cảnh guard đầy đủ (F-04): trường khai báo + trường hệ
     * thống chỉ-đọc + reference một cấp đã nạp (kiểm sàn loại đích
     * theo ADR-0003: ngoài quyền loại đích = NOT_FOUND thống nhất,
     * guard không thành oracle đọc dữ liệu loại khác).
     */
    private Map<String, Object> guardRecord(Connection conn,
                                            ActorContext actor,
                                            DefinitionSnapshot def,
                                            Row row,
                                            Map<String, Object> data)
            throws SQLException {
        Map<String, Object> record = new LinkedHashMap<>(data);
        record.put("status", row.status());
        record.put("createdBy", row.createdBy());
        record.put("updatedBy", row.updatedBy());
        record.put("createdAt", row.createdAt());
        record.put("updatedAt", row.updatedAt());
        record.put("rowVersion", BigDecimal.valueOf(row.rowVersion()));
        record.put("id", row.id().toString());
        for (FieldDef field : def.fields()) {
            if (field.effectiveKind() != FieldKind.REFERENCE) {
                continue;
            }
            Object value = data.get(field.name());
            if (!(value instanceof String text) || text.isBlank()) {
                continue;
            }
            UUID targetId;
            try {
                targetId = UUID.fromString(text.trim());
            } catch (IllegalArgumentException e) {
                record.put(field.name(), null);
                continue;
            }
            Row target = loadRow(conn, targetId, false);
            if (target == null
                    || !target.tenantId().equals(actor.tenantId())
                    || target.deletedAt() != null) {
                record.put(field.name(), null);
                continue;
            }
            DefinitionSnapshot targetDef =
                    shapeDefinition(conn, actor, target);
            if (!targetDef.actorAllowed(actor)) {
                throw notFound();
            }
            Map<String, Object> ref = new LinkedHashMap<>(
                    ComputedFields.typedValues(targetDef,
                            parseData(target.dataJson())));
            ref.put("status", target.status());
            ref.put("createdBy", target.createdBy());
            ref.put("id", target.id().toString());
            record.put(field.name(), ref);
        }
        return record;
    }

    private void deleteInternal(Connection conn, ActorContext actor, Row row,
                                DefinitionSnapshot def, Set<UUID> visited,
                                int depth) throws SQLException {
        requireNotLocked(def, row);
        if (!visited.add(row.id()) || depth > 10) {
            throw new RecordStoreException(ErrorCodes.REFERENCE_BLOCKED,
                    "Chuỗi xoá theo reference quá sâu hoặc vòng tròn");
        }
        handleIncomingReferences(conn, actor, row, visited, depth);
        movementEngine.requireDeletable(conn, actor, row);
        Instant now = Instant.now();
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE record_instance SET deleted_at = ?, deleted_by = ?, "
                        + "row_version = row_version + 1, updated_at = ?, "
                        + "updated_by = ? WHERE id = ? AND tenant_id = ? "
                        + "AND deleted_at IS NULL")) {
            OffsetDateTime at = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
            ps.setObject(1, at);
            ps.setString(2, actor.userId());
            ps.setObject(3, at);
            ps.setString(4, actor.userId());
            ps.setObject(5, row.id());
            ps.setString(6, actor.tenantId());
            ps.executeUpdate();
        }
        Map<String, Object> deletedData = parseData(row.dataJson());
        writeChangeLog(conn, actor, def, row.id(),
                ChangeLogEntry.Op.DELETED, List.of(),
                deletedData, Map.of(), now);
        rollupEngine.sourceChanged(conn, actor, snapshot(row, deletedData),
                null);
    }

    /**
     * Reference tới bản ghi sắp xoá, theo onDelete của loại nguồn:
     * block nêu số lượng, detach gỡ liên kết, cascadeSoft xoá mềm
     * bản ghi nguồn (đệ quy có trần). Tất cả cùng giao dịch.
     */
    private void handleIncomingReferences(Connection conn, ActorContext actor,
                                          Row target, Set<UUID> visited,
                                          int depth) throws SQLException {
        for (DefinitionSnapshot sourceDef
                : definitions.allLatestPublished(conn, actor.tenantId())) {
            for (FieldDef field : sourceDef.fields()) {
                if (field.effectiveKind() != FieldKind.REFERENCE
                        || field.reference() == null
                        || !target.typeKey().equals(
                                field.reference().targetTypeKey())) {
                    continue;
                }
                QueryCompiler.requireSafeName(field.name());
                List<Row> referencing = referencingRows(conn, actor,
                        sourceDef.typeKey(), field.name(), target.id());
                if (referencing.isEmpty()) {
                    continue;
                }
                FieldDef.OnDeleteBehavior behavior =
                        field.reference().onDelete() == null
                                ? FieldDef.OnDeleteBehavior.BLOCK
                                : field.reference().onDelete();
                switch (behavior) {
                    case BLOCK -> throw new RecordStoreException(
                            ErrorCodes.REFERENCE_BLOCKED,
                            "Còn " + referencing.size() + " bản ghi loại "
                                    + sourceDef.typeKey()
                                    + " đang tham chiếu tới bản ghi này");
                    case DETACH -> {
                        for (Row source : referencing) {
                            detachReference(conn, actor, sourceDef, source,
                                    field.name());
                        }
                    }
                    case CASCADE_SOFT -> {
                        for (Row source : referencing) {
                            Row locked = loadRow(conn, source.id(), true);
                            if (locked != null && locked.deletedAt() == null) {
                                deleteInternal(conn, actor, locked,
                                        shapeDefinition(conn, actor, locked),
                                        visited, depth + 1);
                            }
                        }
                    }
                }
            }
        }
    }

    private List<Row> referencingRows(Connection conn, ActorContext actor,
                                      String sourceType, String field,
                                      UUID targetId) throws SQLException {
        String sql = "SELECT " + COLUMNS + " FROM record_instance "
                + "WHERE tenant_id = ? AND type_key = ? AND deleted_at IS NULL "
                + "AND data->>? = ?";
        List<Row> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, actor.tenantId());
            ps.setString(2, sourceType);
            ps.setString(3, field);
            ps.setString(4, targetId.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(mapRow(rs));
                }
            }
        }
        return out;
    }

    private void detachReference(Connection conn, ActorContext actor,
                                 DefinitionSnapshot sourceDef, Row source,
                                 String fieldName) throws SQLException {
        Row locked = loadRow(conn, source.id(), true);
        if (locked == null || locked.deletedAt() != null) {
            return;
        }
        requireNotLocked(sourceDef, locked);
        Map<String, Object> before = parseData(locked.dataJson());
        Map<String, Object> data = new LinkedHashMap<>(before);
        data.remove(fieldName);
        Instant now = Instant.now();
        Map<String, PromotionRegistry.Slot> slots =
                registry.slots(conn, actor.tenantId(), sourceDef.typeKey());
        updateRow(conn, actor, sourceDef, slots, locked, data,
                serializeChecked(data), now);
        writeChangeLog(conn, actor, sourceDef, locked.id(),
                ChangeLogEntry.Op.UPDATED, List.of(fieldName), before, data,
                now);
        rollupEngine.sourceChanged(conn, actor, snapshot(locked, before),
                snapshot(locked, data));
    }

    @Override
    public RecordView restore(ActorContext actor,
                              RecordCommands.RestoreRecordCommand command) {
        return inTx(conn -> {
            Row row = loadRow(conn, command.id(), true);
            if (row == null || !row.tenantId().equals(actor.tenantId())
                    || row.deletedAt() == null) {
                throw notFound();
            }
            DefinitionSnapshot def = shapeDefinition(conn, actor, row);
            requireAllowedLatest(conn, actor, row.typeKey(), def);
            Map<String, Object> data = parseData(row.dataJson());
            checkReferences(conn, actor, def, data);
            Map<String, PromotionRegistry.Slot> slots =
                    registry.slots(conn, actor.tenantId(), def.typeKey());
            checkUnique(conn, actor, def, slots, data, row.id());
            Instant now = Instant.now();
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE record_instance SET deleted_at = NULL, "
                            + "deleted_by = NULL, "
                            + "row_version = row_version + 1, updated_at = ?, "
                            + "updated_by = ? WHERE id = ? AND tenant_id = ?")) {
                ps.setObject(1,
                        OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
                ps.setString(2, actor.userId());
                ps.setObject(3, row.id());
                ps.setString(4, actor.tenantId());
                ps.executeUpdate();
            }
            writeChangeLog(conn, actor, def, row.id(),
                    ChangeLogEntry.Op.RESTORED, List.of(), Map.of(), data,
                    now);
            movementEngine.initState(conn, actor, def, row.id());
            rollupEngine.initState(conn, actor, def, row.id());
            rollupEngine.sourceChanged(conn, actor, null,
                    snapshot(row, data));
            return toView(def, loadRow(conn, row.id(), false));
        });
    }

    // ---- Đọc ----

    @Override
    public Optional<RecordView> get(ActorContext actor, String typeKey,
                                    UUID id) {
        return inTx(conn -> {
            Row row = loadRow(conn, id, false);
            if (row == null || !row.tenantId().equals(actor.tenantId())
                    || !row.typeKey().equals(typeKey)
                    || row.deletedAt() != null) {
                return Optional.empty();
            }
            DefinitionSnapshot def = shapeDefinition(conn, actor, row);
            try {
                requireAllowedLatest(conn, actor, typeKey, def);
            } catch (RecordStoreException e) {
                return Optional.empty();
            }
            return Optional.of(toView(def, row));
        });
    }

    @Override
    public Optional<RecordView> getForUpdate(ActorContext actor,
                                             String typeKey, UUID id) {
        return inTx(conn -> {
            Row row = loadRow(conn, id, true);
            if (row == null || !row.tenantId().equals(actor.tenantId())
                    || !row.typeKey().equals(typeKey)
                    || row.deletedAt() != null) {
                return Optional.empty();
            }
            DefinitionSnapshot def = shapeDefinition(conn, actor, row);
            try {
                requireAllowedLatest(conn, actor, typeKey, def);
            } catch (RecordStoreException e) {
                return Optional.empty();
            }
            return Optional.of(toView(def, row));
        });
    }

    /**
     * lockAll (GĐ2-B): một câu SELECT ... ORDER BY id FOR UPDATE với
     * predicate tenant + chưa xoá mềm ngay trong SQL, nên không bao
     * giờ khoá hàng của tenant khác. Trước khi khoá, đọc type_key
     * không khoá để loại đích ngoài quyền loại (không khoá rồi mới
     * từ chối); sau khi khoá kiểm lại quyền trên bản mới nhất —
     * quyền đổi giữa chừng thì đích vắng mặt và caller rollback,
     * khoá được giải phóng. Thứ tự id tăng dần là thứ tự khoá toàn
     * cục: hai giao dịch chạm cùng tập đích theo thứ tự bước ngược
     * nhau vẫn khoá cùng thứ tự nên không tạo vòng chờ.
     */
    @Override
    public List<RecordView> lockAll(ActorContext actor,
                                    Collection<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<UUID> sorted = ids.stream().filter(Objects::nonNull)
                .distinct().sorted(Comparator.naturalOrder()).toList();
        if (sorted.isEmpty()) {
            return List.of();
        }
        return inTx(conn -> {
            // Pha 1: loại đích ngoài quyền loại trước khi khoá.
            Map<UUID, String> typeById = new LinkedHashMap<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, type_key FROM record_instance "
                            + "WHERE tenant_id = ? AND deleted_at IS NULL "
                            + "AND id = ANY(?::uuid[])")) {
                ps.setString(1, actor.tenantId());
                ps.setArray(2, conn.createArrayOf("uuid",
                        sorted.toArray()));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        typeById.put(rs.getObject(1, UUID.class),
                                rs.getString(2));
                    }
                }
            }
            Map<String, Boolean> allowedByType = new LinkedHashMap<>();
            List<UUID> lockable = new ArrayList<>();
            for (UUID id : sorted) {
                String typeKey = typeById.get(id);
                if (typeKey == null) {
                    continue;
                }
                Boolean allowed = allowedByType.get(typeKey);
                if (allowed == null) {
                    allowed = definitions.latestPublished(conn,
                                    actor.tenantId(), typeKey)
                            .map(def -> def.actorAllowed(actor))
                            .orElse(false);
                    allowedByType.put(typeKey, allowed);
                }
                if (allowed) {
                    lockable.add(id);
                }
            }
            if (lockable.isEmpty()) {
                return List.of();
            }
            // Pha 2: khoá một lượt theo id tăng dần.
            List<Row> rows = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT " + COLUMNS + " FROM record_instance "
                            + "WHERE tenant_id = ? AND deleted_at IS NULL "
                            + "AND id = ANY(?::uuid[]) "
                            + "ORDER BY id FOR UPDATE")) {
                ps.setString(1, actor.tenantId());
                ps.setArray(2, conn.createArrayOf("uuid",
                        lockable.toArray()));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        rows.add(mapRow(rs));
                    }
                }
            }
            List<RecordView> views = new ArrayList<>();
            for (Row row : rows) {
                DefinitionSnapshot def = shapeDefinition(conn, actor, row);
                try {
                    requireAllowedLatest(conn, actor, row.typeKey(), def);
                } catch (RecordStoreException e) {
                    continue;
                }
                views.add(toView(def, row));
            }
            return List.copyOf(views);
        });
    }

    @Override
    public RecordPage query(ActorContext actor, String typeKey,
                            RecordQuery query) {
        return inTx(conn -> {
            DefinitionSnapshot def = requireDefinition(conn, actor, typeKey);
            return runQuery(conn, actor, def, query, null);
        });
    }

    @Override
    public RecordPage children(ActorContext actor, UUID parentId,
                               String childField, RecordQuery query) {
        return inTx(conn -> {
            Row parent = loadRow(conn, parentId, false);
            if (parent == null || !parent.tenantId().equals(actor.tenantId())
                    || parent.deletedAt() != null) {
                throw notFound();
            }
            DefinitionSnapshot parentDef = shapeDefinition(conn, actor, parent);
            requireAllowedLatest(conn, actor, parent.typeKey(), parentDef);
            FieldDef field = parentDef.field(childField);
            if (field == null
                    || field.effectiveKind() != FieldKind.CHILD_COLLECTION
                    || field.child() == null) {
                throw QueryCompiler.notAllowed("Trường " + childField
                        + " không phải tập dòng con của loại "
                        + parent.typeKey());
            }
            DefinitionSnapshot childDef = requireDefinition(conn, actor,
                    field.child().childTypeKey());
            RecordQuery effective = query;
            String orderBy = field.child().orderBy();
            if (orderBy != null && !QueryCompiler.isSystemSortField(orderBy)) {
                FieldDef orderField = childDef.field(orderBy);
                if (orderField == null
                        || !(FieldTypes.isPromoted(orderField)
                        || orderField.indexed() || orderField.searchable())) {
                    orderBy = "lineNo";
                }
            }
            if ((query == null || query.sort() == null
                    || query.sort().isEmpty())
                    && orderBy != null) {
                effective = new RecordQuery(
                        query == null ? null : query.filter(),
                        List.of(new RecordQuery.SortKey(orderBy, true)),
                        query == null ? null : query.cursor(),
                        query == null ? 0 : query.limit(),
                        query == null ? null : query.offset());
            }
            return runQuery(conn, actor, childDef, effective, parentId);
        });
    }

    private RecordPage runQuery(Connection conn, ActorContext actor,
                                DefinitionSnapshot def, RecordQuery query,
                                UUID parentId) throws SQLException {
        RecordQuery q = query == null
                ? new RecordQuery(null, List.of(), null, 0, null) : query;
        int limit = q.limit() <= 0 ? 50
                : Math.min(q.limit(), QueryCompiler.MAX_LIMIT);
        if (q.offset() != null && q.cursor() != null) {
            throw DataNormalizer.validation(
                    "Chỉ dùng một trong cursor hoặc offset");
        }
        if (q.offset() != null && (q.offset() < 0
                || q.offset() > QueryCompiler.MAX_OFFSET)) {
            throw DataNormalizer.validation("Offset tối đa "
                    + QueryCompiler.MAX_OFFSET + ", dùng cursor cho trang sâu");
        }
        // Publish không gọi được recordstore (chiều phụ thuộc
        // recordstore -> recordmodel) nên registry chỉ mục/promotion
        // phải tự bảo đảm ở mọi đường chạm định nghĩa, gồm đọc:
        // loại publish xong + dữ liệu seed/import thẳng mà chưa ghi
        // qua API vẫn phải có chỉ mục nền (cổng E1/E6, bench bắt được).
        registry.ensureRegistry(conn, def);
        Map<String, PromotionRegistry.Slot> slots =
                registry.slots(conn, actor.tenantId(), def.typeKey());
        QueryCompiler compiler = new QueryCompiler(def, slots, actor,
                typeKey -> childDefinition(conn, actor, typeKey));
        QueryCompiler.CompiledFilter filter =
                compiler.compileFilter(q.filter(), "r");
        QueryCompiler.CompiledSort sort = compiler.compileSort(q.sort(), "r");

        StringBuilder where = new StringBuilder(
                "r.tenant_id = ? AND r.type_key = ? AND r.deleted_at IS NULL");
        List<Object> baseParams = new ArrayList<>(
                List.of(actor.tenantId(), def.typeKey()));
        if (parentId != null) {
            where.append(" AND r.parent_id = ?");
            baseParams.add(parentId);
        }
        where.append(" AND (").append(filter.sql()).append(")");
        baseParams.addAll(filter.params());

        setParallelWorkers(conn);
        long total = countRows(conn, where.toString(), baseParams);

        List<Object> pageParams = new ArrayList<>(baseParams);
        StringBuilder pageWhere = new StringBuilder(where);
        if (q.cursor() != null) {
            QueryCompiler.CompiledFilter keyset =
                    compiler.keysetPredicate(sort, q.cursor(), "r");
            pageWhere.append(" AND ").append(keyset.sql());
            pageParams.addAll(keyset.params());
        }
        String sql = "SELECT " + prefixedColumns("r")
                + " FROM record_instance r WHERE " + pageWhere
                + " ORDER BY " + sort.orderBySql() + " LIMIT ?"
                + (q.offset() != null ? " OFFSET ?" : "");
        pageParams.add(limit);
        if (q.offset() != null) {
            pageParams.add(q.offset());
        }
        List<RecordView> items = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            bindAll(ps, pageParams);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    items.add(toView(def, mapRow(rs)));
                }
            }
        }
        String nextCursor = null;
        if (items.size() == limit && q.offset() == null) {
            RecordView last = items.get(items.size() - 1);
            List<String> sortValues = new ArrayList<>();
            for (String name : sort.names()) {
                sortValues.add(sortValueOf(last, name));
            }
            nextCursor = CursorCodec.encode(sortValues, last.id().toString());
        }
        return new RecordPage(items, nextCursor, total);
    }

    private String sortValueOf(RecordView view, String name) {
        Object value = switch (name) {
            case "createdAt" -> view.createdAt();
            case "updatedAt" -> view.updatedAt();
            case "status" -> view.status();
            case "businessKey" -> view.businessKey();
            case "externalId" -> view.externalId();
            case "lineNo" -> view.lineNo();
            default -> view.data().get(name);
        };
        return value == null ? null : value.toString();
    }

    private long countRows(Connection conn, String where,
                           List<Object> params) throws SQLException {
        String sql = "SELECT count(*) FROM record_instance r WHERE " + where;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            bindAll(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private DefinitionSnapshot childDefinition(Connection conn,
                                               ActorContext actor,
                                               String typeKey) {
        try {
            return definitions.latestPublished(conn, actor.tenantId(), typeKey)
                    .orElse(null);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- Aggregate ----

    @Override
    public AggregateQuery.AggregateResult aggregate(ActorContext actor,
                                                    String typeKey,
                                                    AggregateQuery query) {
        return inTx(conn -> {
            DefinitionSnapshot def = requireDefinition(conn, actor, typeKey);
            setParallelWorkers(conn);
            registry.ensureRegistry(conn, def);
            Map<String, PromotionRegistry.Slot> slots =
                    registry.slots(conn, actor.tenantId(), def.typeKey());
            QueryCompiler compiler = new QueryCompiler(def, slots, actor,
                    t -> childDefinition(conn, actor, t));
            String groupExpr = aggregateGroupExpression(compiler, def,
                    query.groupByField());
            List<String> selectParts = new ArrayList<>();
            selectParts.add(groupExpr + " AS group_value");
            List<String> aliases = new ArrayList<>();
            if (query.measures() == null || query.measures().isEmpty()) {
                throw DataNormalizer.validation(
                        "Aggregate cần ít nhất một measure");
            }
            for (AggregateQuery.Measure measure : query.measures()) {
                String alias = measure.function().name().toLowerCase()
                        + (measure.field() == null ? "" : "_" + measure.field());
                aliases.add(alias);
                selectParts.add(measureExpression(compiler, def, measure)
                        + " AS " + alias);
            }
            QueryCompiler.CompiledFilter filter =
                    compiler.compileFilter(query.filter(), "r");
            String sql = "SELECT " + String.join(", ", selectParts)
                    + " FROM record_instance r WHERE r.tenant_id = ? "
                    + "AND r.type_key = ? AND r.deleted_at IS NULL AND ("
                    + filter.sql() + ") GROUP BY " + groupExpr
                    + " ORDER BY group_value NULLS LAST LIMIT 1000";
            List<Object> params = new ArrayList<>(
                    List.of(actor.tenantId(), def.typeKey()));
            params.addAll(filter.params());
            List<Map<String, Object>> rows = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                bindAll(ps, params);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        Object group = rs.getObject("group_value");
                        row.put(query.groupByField(),
                                group == null ? null : group.toString());
                        for (String alias : aliases) {
                            Object value = rs.getObject(alias);
                            row.put(alias, value instanceof BigDecimal decimal
                                    ? decimal.toPlainString() : value);
                        }
                        rows.add(row);
                    }
                }
            }
            return new AggregateQuery.AggregateResult(rows);
        });
    }

    private String aggregateGroupExpression(QueryCompiler compiler,
                                            DefinitionSnapshot def,
                                            String groupByField) {
        if (groupByField == null || groupByField.isBlank()) {
            throw DataNormalizer.validation("Aggregate cần groupByField");
        }
        if (QueryCompiler.isSystemSortField(groupByField)) {
            return "r." + QueryCompiler.systemColumn(groupByField);
        }
        FieldDef field = compiler.requireField(groupByField);
        if (!compiler.isSortable(field)) {
            throw QueryCompiler.notAllowed("Trường " + groupByField
                    + " chưa khai indexed/promotion, không groupBy được");
        }
        return compiler.fieldExpression(field, "r");
    }

    private String measureExpression(QueryCompiler compiler,
                                     DefinitionSnapshot def,
                                     AggregateQuery.Measure measure) {
        if (measure.function() == AggregateQuery.AggregateFunction.COUNT
                && (measure.field() == null || measure.field().equals("*"))) {
            return "count(*)";
        }
        FieldDef field = compiler.requireField(measure.field());
        if (measure.function() != AggregateQuery.AggregateFunction.COUNT
                && (!FieldTypes.isPromoted(field)
                || FieldTypes.storageKind(field)
                        != FieldTypes.StorageKind.NUMERIC)) {
            throw QueryCompiler.notAllowed("Trường " + measure.field()
                    + " phải là trường số đã promotion mới aggregate được");
        }
        String expr = compiler.fieldExpression(field, "r");
        return switch (measure.function()) {
            case COUNT -> "count(" + expr + ")";
            case SUM -> "COALESCE(sum(" + expr + "), 0)";
            case AVG -> "avg(" + expr + ")";
            case MIN -> "min(" + expr + ")";
            case MAX -> "max(" + expr + ")";
        };
    }

    // ---- Quan hệ ----

    @Override
    public List<UUID> relations(ActorContext actor, UUID fromId,
                                String relationKey) {
        return inTx(conn -> {
            Row from = requireLiveRow(conn, actor, fromId, false);
            DefinitionSnapshot def = shapeDefinition(conn, actor, from);
            requireAllowedLatest(conn, actor, from.typeKey(), def);
            FieldDef field = requireRelationField(def, relationKey);
            requireTargetTypeAllowed(conn, actor, field);
            List<UUID> out = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT to_id FROM record_relation WHERE tenant_id = ? "
                            + "AND from_id = ? AND relation_key = ? "
                            + "ORDER BY to_id")) {
                ps.setString(1, actor.tenantId());
                ps.setObject(2, fromId);
                ps.setString(3, relationKey);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(rs.getObject(1, UUID.class));
                    }
                }
            }
            return out;
        });
    }

    @Override
    public void replaceRelations(ActorContext actor, UUID fromId,
                                 String relationKey, List<UUID> toIds) {
        inTx(conn -> {
            Row from = requireLiveRow(conn, actor, fromId, true);
            DefinitionSnapshot def = shapeDefinition(conn, actor, from);
            requireAllowedLatest(conn, actor, from.typeKey(), def);
            requireNotLocked(def, from);
            FieldDef field = requireRelationField(def, relationKey);
            requireTargetTypeAllowed(conn, actor, field);
            List<UUID> targets = toIds == null ? List.of()
                    : List.copyOf(new java.util.LinkedHashSet<>(toIds));
            if (targets.size() > MAX_RELATIONS) {
                throw DataNormalizer.validation(
                        "Số quan hệ vượt trần " + MAX_RELATIONS);
            }
            for (UUID targetId : targets) {
                Row target = loadRow(conn, targetId, false);
                if (target == null
                        || !target.tenantId().equals(actor.tenantId())
                        || target.deletedAt() != null
                        || (field.reference() != null
                        && field.reference().targetTypeKey() != null
                        && !field.reference().targetTypeKey()
                                .equals(target.typeKey()))) {
                    throw DataNormalizer.validation(
                            "Bản ghi đích của quan hệ không tồn tại");
                }
            }
            List<UUID> oldTargets = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT to_id FROM record_relation WHERE tenant_id = ? "
                            + "AND from_id = ? AND relation_key = ?")) {
                ps.setString(1, actor.tenantId());
                ps.setObject(2, fromId);
                ps.setString(3, relationKey);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        oldTargets.add(rs.getObject(1, UUID.class));
                    }
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM record_relation WHERE tenant_id = ? "
                            + "AND from_id = ? AND relation_key = ?")) {
                ps.setString(1, actor.tenantId());
                ps.setObject(2, fromId);
                ps.setString(3, relationKey);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO record_relation (from_id, tenant_id, "
                            + "relation_key, to_id, created_at, created_by) "
                            + "VALUES (?, ?, ?, ?, ?, ?)")) {
                for (UUID targetId : targets) {
                    ps.setObject(1, fromId);
                    ps.setString(2, actor.tenantId());
                    ps.setString(3, relationKey);
                    ps.setObject(4, targetId);
                    ps.setObject(5, OffsetDateTime.now(ZoneOffset.UTC));
                    ps.setString(6, actor.userId());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            rollupEngine.relationsChanged(conn, actor, from, relationKey,
                    oldTargets, targets);
            return null;
        });
    }

    private FieldDef requireRelationField(DefinitionSnapshot def,
                                          String relationKey) {
        FieldDef field = def.field(relationKey);
        if (field == null || field.effectiveKind() != FieldKind.RELATION) {
            throw QueryCompiler.notAllowed("Trường " + relationKey
                    + " không phải quan hệ của loại " + def.typeKey());
        }
        return field;
    }

    private void requireTargetTypeAllowed(Connection conn, ActorContext actor,
                                          FieldDef field) throws SQLException {
        if (field.reference() != null
                && field.reference().targetTypeKey() != null) {
            requireDefinition(conn, actor, field.reference().targetTypeKey());
        }
    }

    // ---- Lịch sử ----

    @Override
    public List<ChangeLogEntry> history(ActorContext actor, UUID recordId,
                                        int limit) {
        return inTx(conn -> {
            Row row = loadRow(conn, recordId, false);
            if (row == null || !row.tenantId().equals(actor.tenantId())) {
                throw notFound();
            }
            DefinitionSnapshot def = shapeDefinition(conn, actor, row);
            requireAllowedLatest(conn, actor, row.typeKey(), def);
            int capped = limit <= 0 ? 50 : Math.min(limit, 200);
            List<ChangeLogEntry> out = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT seq, type_version, op, changed_fields::text, "
                            + "actor_id, source, at FROM record_change_log "
                            + "WHERE tenant_id = ? AND record_id = ? "
                            + "ORDER BY seq DESC LIMIT ?")) {
                ps.setString(1, actor.tenantId());
                ps.setObject(2, recordId);
                ps.setInt(3, capped);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(new ChangeLogEntry(rs.getLong(1), recordId,
                                row.typeKey(), rs.getInt(2),
                                ChangeLogEntry.Op.valueOf(
                                        rs.getString(3).toUpperCase()),
                                parseStringArray(rs.getString(4)),
                                rs.getString(5),
                                ActorContext.Source.valueOf(
                                        rs.getString(6).toUpperCase()),
                                rs.getObject(7, OffsetDateTime.class)
                                        .toInstant()));
                    }
                }
            }
            return out;
        });
    }

    // ---- Kiểm tra dùng chung ----

    void requireAllowedLatest(Connection conn, ActorContext actor,
                                      String typeKey,
                                      DefinitionSnapshot shapeDef)
            throws SQLException {
        Optional<DefinitionSnapshot> latest = definitions
                .latestPublished(conn, actor.tenantId(), typeKey);
        DefinitionSnapshot accessDef = latest.orElse(shapeDef);
        if (!accessDef.actorAllowed(actor)) {
            throw notFound();
        }
    }

    Row requireLiveRow(Connection conn, ActorContext actor, UUID id,
                               boolean forUpdate) throws SQLException {
        Row row = loadRow(conn, id, forUpdate);
        if (row == null || !row.tenantId().equals(actor.tenantId())
                || row.deletedAt() != null) {
            throw notFound();
        }
        return row;
    }

    private void checkReferences(Connection conn, ActorContext actor,
                                 DefinitionSnapshot def,
                                 Map<String, Object> data)
            throws SQLException {
        for (FieldDef field : def.fields()) {
            if (field.effectiveKind() != FieldKind.REFERENCE) {
                continue;
            }
            Object value = data.get(field.name());
            if (value == null) {
                continue;
            }
            UUID targetId = UUID.fromString(value.toString());
            Row target = loadRow(conn, targetId, false);
            boolean ok = target != null
                    && target.tenantId().equals(actor.tenantId())
                    && target.deletedAt() == null
                    && (field.reference() == null
                    || field.reference().targetTypeKey() == null
                    || field.reference().targetTypeKey()
                            .equals(target.typeKey()));
            if (ok && field.reference() != null
                    && field.reference().targetTypeKey() != null) {
                Optional<DefinitionSnapshot> targetDef = definitions
                        .latestPublished(conn, actor.tenantId(),
                                field.reference().targetTypeKey());
                ok = targetDef.isPresent()
                        && targetDef.get().actorAllowed(actor);
            }
            if (!ok) {
                throw DataNormalizer.validation("Trường " + field.name()
                        + ": bản ghi đích không tồn tại");
            }
            // Khoá chia sẻ chống đua xoá đích trong lúc ghi reference.
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id FROM record_instance WHERE id = ? "
                            + "AND deleted_at IS NULL FOR SHARE")) {
                ps.setObject(1, targetId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        throw DataNormalizer.validation("Trường "
                                + field.name()
                                + ": bản ghi đích không tồn tại");
                    }
                }
            }
        }
    }

    private void checkUnique(Connection conn, ActorContext actor,
                             DefinitionSnapshot def,
                             Map<String, PromotionRegistry.Slot> slots,
                             Map<String, Object> data, UUID excludeId)
            throws SQLException {
        for (FieldDef field : def.fields()) {
            if (!field.unique()
                    || field.effectiveKind() != FieldKind.SCALAR) {
                continue;
            }
            Object value = data.get(field.name());
            if (value == null) {
                continue;
            }
            // Tuần tự hoá kiểm-trùng + ghi theo giá trị, kể cả khi
            // unique index trên slot chưa tạo xong.
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT pg_advisory_xact_lock(hashtext(?))")) {
                ps.setString(1, "recordstore-unique:" + actor.tenantId()
                        + ":" + def.typeKey() + ":" + field.name()
                        + ":" + value);
                ps.execute();
            }
            PromotionRegistry.Slot slot = slots.get(field.name());
            String expr = slot != null && slot.ready()
                    ? slot.column()
                    : PromotionRegistry.jsonbExpression(field, "");
            String sql = "SELECT id FROM record_instance WHERE tenant_id = ? "
                    + "AND type_key = ? AND deleted_at IS NULL AND "
                    + expr + " = ?"
                    + (excludeId != null ? " AND id <> ?" : "") + " LIMIT 1";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, actor.tenantId());
                ps.setString(2, def.typeKey());
                ps.setObject(3, DataNormalizer.slotValue(field, value));
                if (excludeId != null) {
                    ps.setObject(4, excludeId);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        throw new RecordStoreException(
                                ErrorCodes.UNIQUE_VIOLATION,
                                "Giá trị trường " + field.name()
                                        + " đã tồn tại");
                    }
                }
            }
        }
    }

    /** Tính lại computed của cha sau khi dòng con đổi; đệ quy lên trên. */
    private void recomputeParent(Connection conn, ActorContext actor,
                                 UUID parentId, int depth)
            throws SQLException {
        if (depth > 5) {
            return;
        }
        Row parent = loadRow(conn, parentId, true);
        if (parent == null || parent.deletedAt() != null) {
            return;
        }
        DefinitionSnapshot parentDef = shapeDefinition(conn, actor, parent);
        Map<String, Object> before = parseData(parent.dataJson());
        Map<String, Object> data = before;
        if (parentDef.fields().stream()
                .anyMatch(f -> f.computedExpression() != null)) {
            computed.requireEngineIfNeeded(parentDef);
            Map<String, List<Map<String, Object>>> children =
                    loadChildCollections(conn, actor, parentDef, parent.id());
            Map<String, Object> computedValues =
                    computed.compute(parentDef, before, children, actor);
            data = DataNormalizer.normalize(parentDef, before,
                    computedValues);
        }
        Map<String, PromotionRegistry.Slot> slots =
                registry.slots(conn, actor.tenantId(), parentDef.typeKey());
        Instant now = Instant.now();
        updateRow(conn, actor, parentDef, slots, parent, data,
                serializeChecked(data), now);
        writeChangeLog(conn, actor, parentDef, parent.id(),
                ChangeLogEntry.Op.UPDATED, changedFields(before, data),
                before, data, now);
        // Computed của cha có thể là trường nguồn rollup của ông.
        rollupEngine.sourceChanged(conn, actor, snapshot(parent, before),
                snapshot(parent, data));
        if (parent.parentId() != null) {
            recomputeParent(conn, actor, parent.parentId(), depth + 1);
        }
    }

    Map<String, List<Map<String, Object>>> loadChildCollections(
            Connection conn, ActorContext actor, DefinitionSnapshot def,
            UUID parentId) throws SQLException {
        Map<String, List<Map<String, Object>>> out = new LinkedHashMap<>();
        for (FieldDef field : def.childCollections()) {
            if (field.child() == null) {
                continue;
            }
            String childType = field.child().childTypeKey();
            DefinitionSnapshot childDef = definitions
                    .latestPublished(conn, actor.tenantId(), childType)
                    .orElse(null);
            List<Map<String, Object>> rows = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT data::text FROM record_instance "
                            + "WHERE tenant_id = ? AND parent_id = ? "
                            + "AND type_key = ? AND deleted_at IS NULL "
                            + "ORDER BY line_no NULLS LAST, id LIMIT 10000")) {
                ps.setString(1, actor.tenantId());
                ps.setObject(2, parentId);
                ps.setString(3, childType);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Map<String, Object> childData =
                                parseData(rs.getString(1));
                        rows.add(childDef == null ? childData
                                : ComputedFields.typedValues(childDef,
                                        childData));
                    }
                }
            }
            out.put(field.name(), rows);
        }
        return out;
    }

    // ---- Change log ----

    void writeChangeLog(Connection conn, ActorContext actor,
                                DefinitionSnapshot def, UUID recordId,
                                ChangeLogEntry.Op op,
                                List<String> changedFields,
                                Map<String, Object> before,
                                Map<String, Object> after, Instant now)
            throws SQLException {
        writeChangeLog(conn, actor, def, recordId, op, changedFields,
                before, after, now, null, null);
    }

    void writeChangeLog(Connection conn, ActorContext actor,
                                DefinitionSnapshot def, UUID recordId,
                                ChangeLogEntry.Op op,
                                List<String> changedFields,
                                Map<String, Object> before,
                                Map<String, Object> after, Instant now,
                                String statusFrom, String statusTo)
            throws SQLException {
        writeChangeLog(conn, actor, def, recordId, op, changedFields,
                before, after, now, statusFrom, statusTo, null);
    }

    void writeChangeLog(Connection conn, ActorContext actor,
                                DefinitionSnapshot def, UUID recordId,
                                ChangeLogEntry.Op op,
                                List<String> changedFields,
                                Map<String, Object> before,
                                Map<String, Object> after, Instant now,
                                String statusFrom, String statusTo,
                                String transitionKey)
            throws SQLException {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("before", projectable(def, before));
        payload.put("after", projectable(def, after));
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO record_change_log (tenant_id, record_id, "
                        + "type_key, type_version, op, changed_fields, "
                        + "payload, actor_id, source, at, execution_id, "
                        + "status_from, status_to) VALUES "
                        + "(?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?, "
                        + "?, ?, ?)")) {
            ps.setString(1, actor.tenantId());
            ps.setObject(2, recordId);
            ps.setString(3, def.typeKey());
            ps.setInt(4, def.version());
            ps.setString(5, op.name().toLowerCase());
            ps.setString(6, mapper.writeValueAsString(changedFields));
            ps.setString(7, mapper.writeValueAsString(payload));
            ps.setString(8, actor.userId());
            ps.setString(9, actor.source().name().toLowerCase());
            ps.setObject(10, OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
            ps.setObject(11, ExecutionBinding.current());
            ps.setString(12, statusFrom);
            ps.setString(13, statusTo);
            ps.executeUpdate();
        } catch (Exception e) {
            if (e instanceof SQLException sql) {
                throw sql;
            }
            throw new IllegalStateException("Không ghi được change log", e);
        }
        // GĐ4: ý định sự kiện chuẩn cùng giao dịch với change log
        // (cổng ghi duy nhất: CRUD/hành động canonical/import qua
        // store đều qua đây). Rollback giao dịch nguồn = 0 sự kiện.
        outboxWriter.writeRecordEvent(conn, actor, def, recordId, op,
                changedFields, before, after, now, statusFrom,
                statusTo, transitionKey);
    }

    private Map<String, Object> projectable(DefinitionSnapshot def,
                                            Map<String, Object> data) {
        // Change log cùng sàn F9 với outbox: sensitive/taint vắng
        // cả khi định nghĩa lách validator; movement/rollup
        // projectable giữ nguyên cho lịch sử nội bộ (payload sự
        // kiện thường loại chúng, xem EventOutboxWriter).
        return EventOutboxWriter.changelogProjectable(def, data);
    }

    static List<String> changedFields(Map<String, Object> before,
                                      Map<String, Object> after) {
        Set<String> keys = new java.util.TreeSet<>();
        keys.addAll(before.keySet());
        keys.addAll(after.keySet());
        List<String> out = new ArrayList<>();
        for (String key : keys) {
            if (!valuesEqual(before.get(key), after.get(key))) {
                out.add(key);
            }
        }
        return out;
    }

    private static boolean valuesEqual(Object a, Object b) {
        if (Objects.equals(a, b)) {
            return true;
        }
        if (a instanceof String sa && b instanceof String sb) {
            try {
                return new BigDecimal(sa).compareTo(new BigDecimal(sb)) == 0;
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        return false;
    }

    private boolean dataEquals(Map<String, Object> stored,
                               Map<String, Object> incoming) {
        Set<String> keys = new HashSet<>();
        keys.addAll(stored.keySet());
        keys.addAll(incoming.keySet());
        for (String key : keys) {
            if (!valuesEqual(stored.get(key), incoming.get(key))) {
                return false;
            }
        }
        return true;
    }

    // ---- Ánh xạ hàng / JSON ----

    Row loadRow(Connection conn, UUID id, boolean forUpdate)
            throws SQLException {
        String sql = "SELECT " + COLUMNS + " FROM record_instance WHERE id = ?"
                + (forUpdate ? " FOR UPDATE" : "");
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapRow(rs) : null;
            }
        }
    }

    private Row mapRow(ResultSet rs) throws SQLException {
        return new Row(
                rs.getObject("id", UUID.class),
                rs.getString("tenant_id"),
                rs.getString("type_key"),
                rs.getInt("type_version"),
                rs.getObject("parent_id", UUID.class),
                rs.getObject("line_no", Integer.class),
                rs.getString("business_key"),
                rs.getString("external_id"),
                rs.getString("status"),
                rs.getString("data"),
                rs.getLong("row_version"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getString("created_by"),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
                rs.getString("updated_by"),
                rs.getObject("deleted_at", OffsetDateTime.class) == null
                        ? null
                        : rs.getObject("deleted_at", OffsetDateTime.class)
                                .toInstant());
    }

    private static String prefixedColumns(String alias) {
        StringBuilder out = new StringBuilder();
        for (String column : COLUMNS.split(", ")) {
            if (!out.isEmpty()) {
                out.append(", ");
            }
            if (column.contains("::")) {
                out.append(alias).append(".").append(column);
            } else {
                out.append(alias).append(".").append(column);
            }
        }
        return out.toString();
    }

    RecordView toView(DefinitionSnapshot def, Row row) {
        Map<String, Object> stored = parseData(row.dataJson());
        if (def.fields().isEmpty()) {
            return new RecordView(row.id(), row.tenantId(), row.typeKey(),
                    row.typeVersion(), row.parentId(), row.lineNo(),
                    row.businessKey(), row.externalId(), row.status(), stored,
                    row.rowVersion(), row.createdAt(), row.createdBy(),
                    row.updatedAt(), row.updatedBy(), row.deletedAt());
        }
        Map<String, Object> data = new LinkedHashMap<>();
        for (FieldDef field : def.fields()) {
            if (field.effectiveKind() == FieldKind.CHILD_COLLECTION
                    || field.effectiveKind() == FieldKind.RELATION) {
                continue;
            }
            if (stored.containsKey(field.name())) {
                data.put(field.name(), stored.get(field.name()));
            }
        }
        return new RecordView(row.id(), row.tenantId(), row.typeKey(),
                row.typeVersion(), row.parentId(), row.lineNo(),
                row.businessKey(), row.externalId(), row.status(), data,
                row.rowVersion(), row.createdAt(), row.createdBy(),
                row.updatedAt(), row.updatedBy(), row.deletedAt());
    }

    Map<String, Object> parseData(String json) {
        try {
            JsonNode root = mapper.readTree(json);
            Map<String, Object> out = new LinkedHashMap<>();
            if (root != null && root.isObject()) {
                root.properties().forEach(e ->
                        out.put(e.getKey(), jsonValue(e.getValue())));
            }
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("Dữ liệu bản ghi không đọc được",
                    e);
        }
    }

    private Object jsonValue(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isTextual()) {
            return node.asText();
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isNumber()) {
            return node.decimalValue();
        }
        if (node.isArray()) {
            List<Object> out = new ArrayList<>();
            node.forEach(item -> out.add(jsonValue(item)));
            return out;
        }
        if (node.isObject()) {
            Map<String, Object> out = new LinkedHashMap<>();
            node.properties().forEach(e ->
                    out.put(e.getKey(), jsonValue(e.getValue())));
            return out;
        }
        return node.asText();
    }

    private List<String> parseStringArray(String json) {
        try {
            JsonNode root = mapper.readTree(json);
            List<String> out = new ArrayList<>();
            if (root != null && root.isArray()) {
                root.forEach(item -> out.add(item.asText()));
            }
            return out;
        } catch (Exception e) {
            return List.of();
        }
    }

    String serializeChecked(Map<String, Object> data) {
        try {
            String json = mapper.writeValueAsString(data);
            if (json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length
                    > DataNormalizer.MAX_DATA_BYTES) {
                throw new RecordStoreException(ErrorCodes.RECORD_TOO_LARGE,
                        "Bản ghi vượt trần "
                                + (DataNormalizer.MAX_DATA_BYTES / 1024)
                                + " KB");
            }
            return json;
        } catch (RecordStoreException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Không tuần tự hoá được dữ liệu",
                    e);
        }
    }

    private void bindAll(PreparedStatement ps, List<Object> params)
            throws SQLException {
        for (int i = 0; i < params.size(); i++) {
            ps.setObject(i + 1, params.get(i));
        }
    }

    // ---- GĐ3 API: biến động / đảo ngược / đối soát / rollup ----

    @Override
    public List<MovementApi.MovementResult> appendMovements(
            ActorContext actor,
            List<MovementApi.AppendCommand> commands) {
        return inTx(conn -> movementEngine.append(conn, actor, commands));
    }

    @Override
    public List<MovementApi.MovementResult> reverseMovementsOf(
            ActorContext actor, MovementApi.ReverseCommand command) {
        return inTx(conn -> movementEngine.reverseOf(conn, actor, command));
    }

    @Override
    public MovementApi.MovementResult reverseMovement(
            ActorContext actor, UUID movementId, String reason,
            boolean guardOverride) {
        return inTx(conn -> movementEngine.reverseOne(conn, actor,
                movementId, reason, guardOverride));
    }

    @Override
    public List<MovementApi.MovementEntry> movements(
            ActorContext actor, String typeKey, UUID targetId,
            String fieldKey, Long beforeSeq, int limit) {
        return inTx(conn -> movementEngine.history(conn, actor, typeKey,
                targetId, fieldKey, beforeSeq, limit));
    }

    @Override
    public List<MovementApi.BalanceView> balances(
            ActorContext actor, String typeKey, UUID targetId) {
        return inTx(conn -> movementEngine.balances(conn, actor, typeKey,
                targetId));
    }

    @Override
    public MovementApi.ReconciliationRun reconcile(
            ActorContext actor, MovementApi.ScopeKind scopeKind,
            String typeKey, String fieldKey) {
        requireReconciliationAdmin(actor);
        return inTx(conn -> scopeKind == MovementApi.ScopeKind.ROLLUP
                ? rollupEngine.reconcile(conn, actor, typeKey, fieldKey)
                : movementEngine.reconcile(conn, actor, typeKey, fieldKey));
    }

    @Override
    public MovementApi.Finding repairFinding(
            ActorContext actor, UUID findingId,
            MovementApi.RepairResolution resolution, String reason) {
        requireReconciliationAdmin(actor);
        return inTx(conn -> movementEngine.repair(conn, actor, findingId,
                resolution, reason));
    }

    @Override
    public MovementApi.RollupExplanation rollupSources(
            ActorContext actor, String typeKey, UUID targetId,
            String fieldKey, int limit) {
        return inTx(conn -> rollupEngine.explain(conn, actor, typeKey,
                targetId, fieldKey, limit));
    }

    @Override
    public Optional<RecordView> findByBusinessKey(
            ActorContext actor, String typeKey, String businessKey) {
        return inTx(conn -> movementEngine.findByBusinessKey(conn, actor,
                typeKey, businessKey));
    }

    @Override
    public void lockBusinessKeys(ActorContext actor,
            java.util.List<MovementApi.CreateOrGetCommand> commands) {
        inTx(conn -> {
            movementEngine.lockBusinessKeys(conn, actor, commands);
            return null;
        });
    }

    @Override
    public RecordView createOrGetByBusinessKey(
            ActorContext actor, MovementApi.CreateOrGetCommand command) {
        return inTx(conn -> movementEngine.createOrGet(conn, actor,
                command));
    }
}
