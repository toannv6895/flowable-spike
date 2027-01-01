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
import com.example.spike.recordmodel.api.FieldSensitivity;
import com.example.spike.recordmodel.api.RecordConstraint;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.api.StateTransition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.AggregateQuery;
import com.example.spike.recordstore.api.ChangeLogEntry;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.Operation;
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
 *
 * <p>GĐ5 lát B: mọi bề mặt nóng đi qua {@link DataAccessGate} duy
 * nhất. Store không tự dựng predicate: predicate hàng của cổng
 * được nhúng nguyên văn vào WHERE (alias {@code r} cho
 * {@code record_instance}, tham số bind theo thứ tự {@code ?}
 * trong {@code sqlPredicate}), mặt nạ trường theo hàng lấy từ
 * cổng, trường truy vấn qua {@code assertFieldQueryable}. Hàng
 * ngoài phạm vi = NOT_FOUND/rỗng thống nhất như không tồn tại.
 * Tương thích legacy {@code allowedGroups} nằm trong fallback
 * của cổng; constructor cũ không cổng dùng
 * {@link LegacyAllowedGroupsGate} nội bộ với đúng ngữ nghĩa cũ.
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
    private final DataAccessGate gate;
    private final int parallelWorkers;
    private final ObjectMapper mapper = new ObjectMapper();
    private final MovementEngine movementEngine = new MovementEngine(this);
    private final EventOutboxWriter outboxWriter = new EventOutboxWriter();
    private final RollupEngine rollupEngine = new RollupEngine(this);

    @org.springframework.beans.factory.annotation.Autowired
    public JdbcRecordStore(DataSource dataSource,
                           PromotionRegistry registry,
                           ComputedFields computed,
                           DataAccessGate gate,
                           @org.springframework.beans.factory.annotation.Value(
                                   "${spike.recordstore.parallel-workers:4}")
                           int parallelWorkers) {
        this.dataSource = dataSource;
        this.registry = registry;
        this.computed = computed;
        this.gate = gate == null ? new LegacyAllowedGroupsGate() : gate;
        this.parallelWorkers = Math.max(0, Math.min(parallelWorkers, 8));
        this.definitions = new DefinitionRepository(mapper);
    }

    /**
     * Constructor tương thích test/caller cũ chưa có cổng GĐ5:
     * fallback legacy {@code allowedGroups} (rỗng = chỉ admin),
     * predicate {@code TRUE}, mọi trường đọc/ghi được như trước
     * GĐ5. Sản phẩm phải tiêm cổng thật của lát A; fallback này
     * chỉ giữ hành vi cũ khi chưa có chính sách grant.
     */
    public JdbcRecordStore(DataSource dataSource,
                           PromotionRegistry registry,
                           ComputedFields computed,
                           int parallelWorkers) {
        this(dataSource, registry, computed,
                new LegacyAllowedGroupsGate(), parallelWorkers);
    }

    /**
     * Fallback legacy trong cổng: admin tenant hoặc thuộc
     * {@code allowedGroups} thì mọi thao tác, predicate TRUE,
     * không trường ẩn; ngoài ra NOT_FOUND thống nhất. Không sinh
     * {@link DataGrant} (hình dạng grant thuộc lát A) nên
     * {@code grants} rỗng và {@code policyVersion = -1} đánh dấu
     * "chưa có chính sách"; kiểm phạm vi hàng tạo/sau-sửa nhận
     * predicate TRUE là trong phạm vi.
     */
    static final class LegacyAllowedGroupsGate implements DataAccessGate {

        @Override
        public CompiledAccess authorize(ActorContext actor,
                                        RecordTypeDefinition definition,
                                        Operation operation) {
            boolean admin = actor.groups()
                    .contains(DefinitionSnapshot.ADMIN_GROUP);
            List<String> allowed = definition.safeAllowedGroups();
            if (!admin && allowed.stream()
                    .noneMatch(actor.groups()::contains)) {
                throw notFound();
            }
            if (operation == Operation.EXPORT) {
                // Own-decision 2026-12-28 (QA28-F-1): fallback
                // legacy không có grant tường minh nên EXPORT
                // fail-closed kể cả admin/allowedGroups; muốn
                // xuất phải publish chính sách có grant EXPORT.
                throw new RecordStoreException(
                        com.example.spike.recordstore.api.DataAccessErrorCodes.ACCESS_FORBIDDEN,
                        "Actor không có quyền EXPORT trên loại "
                                + definition.typeKey());
            }
            Set<String> fields = new HashSet<>();
            for (FieldDef field : definition.safeFields()) {
                if (field != null && field.name() != null) {
                    fields.add(field.name());
                }
            }
            Set<String> sensitive = new HashSet<>();
            for (FieldDef field : definition.safeFields()) {
                if (field != null && field.sensitive()) {
                    sensitive.add(field.name());
                }
            }
            return new CompiledAccess(true, operation, "TRUE", List.of(),
                    fields, fields, Set.of(), Set.of(), sensitive,
                    List.of(), Set.of(), admin, null, -1);
        }

        @Override
        public CompiledAccess authorize(ActorContext actor,
                                        RecordTypeDefinition definition,
                                        Operation operation,
                                        String tableAlias) {
            return authorize(actor, definition, operation);
        }

        @Override
        public boolean rowMatches(ActorContext actor,
                                  RecordTypeDefinition definition,
                                  DataGrant grant,
                                  Map<String, Object> row) {
            return true;
        }

        @Override
        public boolean rowMatches(ActorContext actor, DataGrant grant,
                                  Map<String, Object> row) {
            // Legacy predicate là TRUE; grant không tồn tại ở
            // fallback này nên đường này không được gọi thực tế.
            return true;
        }

        @Override
        public Set<String> readableFieldsForRow(ActorContext actor,
                                                CompiledAccess access,
                                                Map<String, Object> row) {
            return access.readableFieldsUniform() == null ? Set.of()
                    : access.readableFieldsUniform();
        }

        @Override
        public Set<String> readableFieldsForRow(ActorContext actor,
                RecordTypeDefinition definition, CompiledAccess access,
                Map<String, Object> row) {
            return readableFieldsForRow(actor, access, row);
        }

        @Override
        public Set<String> writableFieldsForRow(ActorContext actor,
                RecordTypeDefinition definition, CompiledAccess access,
                Map<String, Object> row) {
            return access.writableFieldsUniform() == null ? Set.of()
                    : access.writableFieldsUniform();
        }

        @Override
        public void assertFieldQueryable(CompiledAccess access,
                                         String field) {
            if (access.hiddenFields() != null
                    && access.hiddenFields().contains(field)) {
                throw new RecordStoreException(
                        ErrorCodes.FIELD_NOT_QUERYABLE,
                        "Trường " + field + " không được phép lọc");
            }
        }
    }

    // ---- Cổng phân quyền GĐ5: tiện ích dùng chung ----

    /** Predicate của cổng; rỗng + không admin = fail-closed FALSE. */
    static String predicateSql(CompiledAccess access) {
        String sql = access.sqlPredicate();
        if (sql == null || sql.isBlank()) {
            return access.admin() ? "TRUE" : "FALSE";
        }
        return sql;
    }

    static List<Object> predicateParams(CompiledAccess access) {
        return access.params() == null ? List.of() : access.params();
    }

    /**
     * Xin quyền một thao tác trên định nghĩa mới nhất. Cổng ném
     * NOT_FOUND (loại/hàng ngoài phạm vi) hoặc ACCESS_FORBIDDEN
     * (thiếu thao tác trên loại thấy được); store không tự quyết
     * thay cổng. Trả null từ cổng là lỗi cấu hình: fail-closed.
     */
    CompiledAccess authorize(ActorContext actor,
                             DefinitionSnapshot def, Operation operation) {
        CompiledAccess access = gate.authorize(actor, def.definition(),
                operation);
        if (access == null) {
            throw new RecordStoreException(ErrorCodes.ACCESS_FORBIDDEN,
                    "Không có quyền " + operation + " trên loại "
                            + def.typeKey());
        }
        return access;
    }

    /** Như {@link #authorize} nhưng rỗng khi bị từ chối. */
    Optional<CompiledAccess> tryAuthorize(ActorContext actor,
                                          DefinitionSnapshot def,
                                          Operation operation) {
        try {
            return Optional.of(authorize(actor, def, operation));
        } catch (RecordStoreException e) {
            if (ErrorCodes.NOT_FOUND.equals(e.errorCode())
                    || ErrorCodes.ACCESS_FORBIDDEN.equals(e.errorCode())
                    || com.example.spike.recordstore.api
                            .DataAccessErrorCodes.ACCESS_FORBIDDEN
                            .equals(e.errorCode())) {
                return Optional.empty();
            }
            throw e;
        }
    }

    /** Định nghĩa published mới nhất hoặc NOT_FOUND thống nhất. */
    DefinitionSnapshot latestDefinition(Connection conn,
                                        ActorContext actor,
                                        String typeKey)
            throws SQLException {
        return definitions.latestPublished(conn, actor.tenantId(), typeKey)
                .orElseThrow(JdbcRecordStore::notFound);
    }

    /** Bản đồ hàng cho evaluator/mặt nạ của cổng: data + hệ thống. */
    Map<String, Object> rowMap(Row row, Map<String, Object> data) {
        Map<String, Object> map = new LinkedHashMap<>(data);
        map.put("id", row.id().toString());
        map.put("tenantId", row.tenantId());
        map.put("typeKey", row.typeKey());
        map.put("status", row.status());
        map.put("parentId", row.parentId() == null ? null
                : row.parentId().toString());
        map.put("businessKey", row.businessKey());
        map.put("externalId", row.externalId());
        map.put("createdBy", row.createdBy());
        map.put("updatedBy", row.updatedBy());
        return map;
    }

    Map<String, Object> candidateMap(ActorContext actor,
                                     DefinitionSnapshot def,
                                     Map<String, Object> data,
                                     String status, String createdBy) {
        Map<String, Object> map = new LinkedHashMap<>(data);
        map.put("tenantId", actor.tenantId());
        map.put("typeKey", def.typeKey());
        map.put("status", status);
        map.put("createdBy", createdBy);
        map.put("updatedBy", actor.userId());
        return map;
    }

    /** Trường đọc được trên hàng này; null từ cổng = fail-closed. */
    Set<String> readableFields(ActorContext actor, CompiledAccess access,
                               Map<String, Object> rowMap) {
        if (access.admin()) {
            return null; // null = mọi trường (chỉ admin)
        }
        Set<String> readable = gate.readableFieldsForRow(actor, access,
                rowMap);
        if (readable == null) {
            readable = access.readableFieldsUniform();
        }
        return readable == null ? Set.of() : readable;
    }

    /**
     * Hàng ứng viên có trong phạm vi grant không (tạo mới/trạng
     * thái sau sửa/chuyển): admin luôn trong; có grant thì bất kỳ
     * grant nào khớp evaluator; không grant mà predicate TRUE
     * (legacy) là trong; còn lại fail-closed ngoài phạm vi.
     */
    boolean rowInScope(ActorContext actor, CompiledAccess access,
                       Map<String, Object> candidate) {
        if (access.admin()) {
            return true;
        }
        List<DataGrant> grants = access.grants() == null ? List.of()
                : access.grants();
        if (grants.isEmpty()) {
            return "TRUE".equalsIgnoreCase(predicateSql(access).trim());
        }
        return grants.stream()
                .anyMatch(grant -> gate.rowMatches(actor, grant, candidate));
    }

    void requireRowInScope(ActorContext actor, CompiledAccess access,
                           Map<String, Object> candidate, String message) {
        if (!rowInScope(actor, access, candidate)) {
            throw new RecordStoreException(ErrorCodes.ROW_OUT_OF_SCOPE,
                    message);
        }
    }

    /**
     * Nạp một hàng với predicate của cổng ngay trong WHERE (alias
     * r): ngoài phạm vi vắng mặt như không tồn tại, không nạp rồi
     * mới lọc trong bộ nhớ.
     */
    Row loadRowScoped(Connection conn, ActorContext actor,
                      DefinitionSnapshot def, CompiledAccess access,
                      UUID id, boolean forUpdate, boolean includeDeleted)
            throws SQLException {
        String sql = "SELECT " + prefixedColumns("r")
                + " FROM record_instance r WHERE r.id = ?"
                + " AND r.tenant_id = ? AND r.type_key = ?"
                + (includeDeleted ? "" : " AND r.deleted_at IS NULL")
                + " AND (" + predicateSql(access) + ")"
                + (forUpdate ? " FOR UPDATE" : "");
        List<Object> params = new ArrayList<>(
                List.of(id, actor.tenantId(), def.typeKey()));
        params.addAll(predicateParams(access));
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            bindAll(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapRow(rs) : null;
            }
        }
    }

    /** Tập id trong phạm vi predicate của một loại (một câu SQL). */
    Set<UUID> scopedIds(Connection conn, ActorContext actor,
                        DefinitionSnapshot def, CompiledAccess access,
                        Collection<UUID> ids) throws SQLException {
        if (ids == null || ids.isEmpty()) {
            return Set.of();
        }
        String sql = "SELECT r.id FROM record_instance r"
                + " WHERE r.tenant_id = ? AND r.type_key = ?"
                + " AND r.deleted_at IS NULL AND r.id = ANY(?::uuid[])"
                + " AND (" + predicateSql(access) + ")";
        Set<UUID> out = new HashSet<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, actor.tenantId());
            ps.setString(2, def.typeKey());
            ps.setArray(3, conn.createArrayOf("uuid", ids.toArray()));
            List<Object> params = predicateParams(access);
            for (int i = 0; i < params.size(); i++) {
                ps.setObject(4 + i, params.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getObject(1, UUID.class));
                }
            }
        }
        return out;
    }

    /**
     * Quyền dùng để mặt nạ view trả về sau ghi: ưu tiên READ
     * (view nhất quán với get/list), không có READ thì dùng quyền
     * của chính thao tác ghi.
     */
    CompiledAccess maskAccess(ActorContext actor, DefinitionSnapshot def,
                              CompiledAccess fallback) {
        return tryAuthorize(actor, def, Operation.READ).orElse(fallback);
    }

    /**
     * Kiểm payload ghi (T-ACC-04): trường ẩn đồng nhất có mặt =
     * từ chối nêu trường; trường computed gửi giá trị khác giá
     * trị server tính = từ chối nêu trường (gửi trùng giá trị
     * hiện tại do form/executor sao chép view thì qua, server
     * vẫn tính lại); trường không đọc được trên hàng mà payload
     * đổi giá trị (tạo mới: có mặt) = từ chối nêu trường. Trường
     * movement/rollup giữ mã readonly riêng ở
     * {@link #systemFieldValues}. Không ghi một phần: kiểm trước
     * mọi ghi, cùng giao dịch.
     */
    void assertPayloadFields(ActorContext actor, CompiledAccess access,
                             DefinitionSnapshot def,
                             Map<String, Object> payload,
                             Map<String, Object> currentData,
                             Map<String, Object> rowMapForAccess) {
        if (access.admin() || payload == null || payload.isEmpty()) {
            return;
        }
        Set<String> hidden = access.hiddenFields() == null ? Set.of()
                : access.hiddenFields();
        Set<String> readable = readableFields(actor, access,
                rowMapForAccess);
        // Mặt ghi tường minh (HR fix A 2026-12-24): operation
        // UPDATE + fieldDefault READ chỉ mở phạm vi hàng cho
        // hành động/transition, không cho sửa trực tiếp trường
        // chỉ-đọc. Đổi giá trị trường ngoài tập WRITE của hàng
        // này bị từ chối nêu trường, như trường ẩn.
        Set<String> writable = gate.writableFieldsForRow(actor,
                access, rowMapForAccess);
        if (writable == null) {
            writable = access.writableFieldsUniform();
        }
        if (writable == null) {
            writable = Set.of();
        }
        for (Map.Entry<String, Object> entry : payload.entrySet()) {
            String name = entry.getKey();
            FieldDef field = def.field(name);
            if (field == null
                    || field.effectiveKind() == FieldKind.CHILD_COLLECTION
                    || field.effectiveKind() == FieldKind.RELATION
                    || field.hasMovement() || field.hasRollup()) {
                continue; // normalize/systemFieldValues xử lý
            }
            if (hidden.contains(name)) {
                throw new RecordStoreException(
                        ErrorCodes.FIELD_ACCESS_DENIED,
                        "Trường " + name
                                + " không thuộc quyền ghi của bạn");
            }
            boolean sameAsCurrent = currentData != null
                    && valuesEqual(currentData.get(name), entry.getValue());
            if (field.computed()) {
                if (!sameAsCurrent && entry.getValue() != null) {
                    throw new RecordStoreException(
                            ErrorCodes.FIELD_ACCESS_DENIED,
                            "Trường " + name
                                    + " do hệ thống tính, không ghi trực tiếp được");
                }
                continue;
            }
            if (readable != null && !readable.contains(name)
                    && !sameAsCurrent) {
                throw new RecordStoreException(
                        ErrorCodes.FIELD_ACCESS_DENIED,
                        "Trường " + name
                                + " không thuộc quyền ghi của bạn");
            }
            if (!writable.contains(name) && !sameAsCurrent) {
                throw new RecordStoreException(
                        ErrorCodes.FIELD_ACCESS_DENIED,
                        "Trường " + name
                                + " không thuộc quyền ghi của bạn");
            }
        }
    }

    /**
     * Update là ảnh đầy đủ: trường actor không ghi được mà vắng
     * trong payload phải giữ giá trị đang lưu, không bị xoá trắng
     * vì mặt nạ view không chứa chúng.
     */
    Map<String, Object> preserveUnwritable(ActorContext actor,
                                           CompiledAccess access,
                                           DefinitionSnapshot def,
                                           Map<String, Object> payload,
                                           Map<String, Object> currentData,
                                           Map<String, Object> rowMap) {
        Map<String, Object> input = new LinkedHashMap<>(
                payload == null ? Map.of() : payload);
        if (access.admin() || currentData == null) {
            return input;
        }
        Set<String> hidden = access.hiddenFields() == null ? Set.of()
                : access.hiddenFields();
        Set<String> readable = readableFields(actor, access, rowMap);
        Set<String> writable = gate.writableFieldsForRow(actor,
                access, rowMap);
        if (writable == null) {
            writable = access.writableFieldsUniform();
        }
        for (FieldDef field : def.fields()) {
            if (input.containsKey(field.name())
                    || !currentData.containsKey(field.name())
                    || field.effectiveKind() == FieldKind.CHILD_COLLECTION
                    || field.effectiveKind() == FieldKind.RELATION
                    || field.systemMaintained()) {
                continue;
            }
            if (hidden.contains(field.name())
                    || (readable != null
                            && !readable.contains(field.name()))
                    || (writable != null
                            && !writable.contains(field.name()))) {
                input.put(field.name(), currentData.get(field.name()));
            }
        }
        return input;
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
            Optional<DefinitionSnapshot> found = definitions
                    .latestPublished(conn, actor.tenantId(), typeKey);
            if (found.isEmpty()) {
                return Optional.empty();
            }
            DefinitionSnapshot def = found.get();
            // Schema cũng là dữ liệu: cần quyền trên loại (READ,
            // hoặc CREATE cho mẫu nộp đơn chỉ-tạo), trường ẩn/
            // sensitive không hiện cho actor không có quyền
            // trường đó; admin thấy toàn bộ.
            Optional<CompiledAccess> access = tryAuthorize(actor, def,
                    Operation.READ);
            if (access.isEmpty()) {
                access = tryAuthorize(actor, def, Operation.CREATE);
            }
            if (access.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(filterSchema(def, access.get()));
        });
    }

    /**
     * Lọc schema theo quyền trường: bỏ trường ẩn đồng nhất và
     * trường sensitive/taint mà actor không đọc đồng nhất được.
     * Trường quyền không đồng nhất (đọc được trên một số hàng)
     * vẫn hiện vì actor có quyền trường đó trên các hàng đó.
     */
    private RecordTypeDefinition filterSchema(DefinitionSnapshot def,
                                              CompiledAccess access) {
        RecordTypeDefinition definition = def.definition();
        if (access.admin()) {
            return definition;
        }
        Set<String> hidden = access.hiddenFields() == null ? Set.of()
                : access.hiddenFields();
        Set<String> uniform = access.readableFieldsUniform() == null
                ? Set.of() : access.readableFieldsUniform();
        Set<String> tainted = FieldSensitivity
                .taintedFieldNames(def.fields());
        List<FieldDef> fields = def.fields().stream()
                .filter(field -> !hidden.contains(field.name()))
                .filter(field -> uniform.contains(field.name())
                        || (!field.sensitive()
                                && !tainted.contains(field.name())))
                .toList();
        if (fields.size() == def.fields().size()) {
            return definition;
        }
        return new RecordTypeDefinition(definition.tenantId(),
                definition.typeKey(), definition.version(),
                definition.status(), definition.dictionaryKey(), fields,
                definition.allowedGroups(), definition.initialStatus(),
                definition.contentHash(), definition.labels(),
                definition.transitions(), definition.safeConstraints(),
                definition.safeLockedStatuses());
    }

    /**
     * Định nghĩa thi hành hoặc NOT_FOUND thống nhất (kể cả ngoài
     * quyền). GĐ5: quyền loại do cổng quyết (READ), thay
     * {@code actorAllowed} trực tiếp; caller nội bộ
     * (movement/rollup) thừa hưởng cùng cổng ở mức loại.
     */
    DefinitionSnapshot requireDefinition(Connection conn,
                                                 ActorContext actor,
                                                 String typeKey)
            throws SQLException {
        DefinitionSnapshot def = latestDefinition(conn, actor, typeKey);
        authorize(actor, def, Operation.READ);
        return def;
    }

    /** Định nghĩa mới nhất + quyền một thao tác, một lần tra. */
    private record DefAccess(DefinitionSnapshot def,
                             CompiledAccess access) {
    }

    private DefAccess requireAccess(Connection conn, ActorContext actor,
                                    String typeKey, Operation operation)
            throws SQLException {
        DefinitionSnapshot def = latestDefinition(conn, actor, typeKey);
        return new DefAccess(def, authorize(actor, def, operation));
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
            if (!field.hasMovement() && !field.hasRollup()) {
                continue;
            }
            Object currentValue = current == null ? null
                    : current.get(field.name());
            if (current == null && (field.hasMovement()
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
                            field.hasMovement()
                                    ? ErrorCodes.MOVEMENT_FIELD_READONLY
                                    : ErrorCodes.ROLLUP_FIELD_READONLY,
                            "Trường " + field.name()
                                    + " do hệ thống duy trì, không sửa "
                                    + "trực tiếp được"
                                    + (field.hasMovement()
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

    @Override
    public java.util.List<String> myOperations(ActorContext actor,
                                               String typeKey) {
        return inTx(conn -> {
            DefinitionSnapshot def = latestDefinition(conn, actor, typeKey);
            java.util.List<String> out = new java.util.ArrayList<>();
            for (Operation operation : Operation.values()) {
                if (tryAuthorize(actor, def, operation).isPresent()) {
                    out.add(operation.name());
                }
            }
            return out;
        });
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
            DefAccess da = requireAccess(conn, actor, command.typeKey(),
                    Operation.CREATE);
            DefinitionSnapshot def = da.def();
            CompiledAccess access = da.access();
            computed.requireEngineIfNeeded(def);
            registry.ensureRegistry(conn, def);
            Map<String, PromotionRegistry.Slot> slots = registry.slots(conn, actor.tenantId(), def.typeKey());

            Map<String, Object> rawPayload = command.data() == null
                    ? Map.of() : command.data();
            Map<String, Object> input = new LinkedHashMap<>(rawPayload);
            input.putAll(computed.defaults(def, input, actor));
            Map<String, Object> computedValues = new LinkedHashMap<>(
                    computed.compute(def, input, Map.of(), actor));
            computedValues.putAll(systemFieldValues(def, input, null));
            Map<String, Object> data = DataNormalizer.normalize(
                    def, input, computedValues);
            computed.checkRequiredWhen(def, data, actor);
            String dataJson = serializeChecked(data);
            // Payload trường ẩn/chỉ-đọc/computed: từ chối nêu
            // trường, không bỏ qua im lặng, không ghi một phần.
            Map<String, Object> candidate = candidateMap(actor, def,
                    data, def.initialStatus(), actor.userId());
            assertPayloadFields(actor, access, def, rawPayload,
                    computedValues, candidate);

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

            // Hàng mới phải thoả predicate grant CREATE (trừ
            // admin): không tạo hàng ngoài phạm vi của chính mình.
            requireRowInScope(actor, access, candidate,
                    "Bản ghi tạo ra nằm ngoài phạm vi quyền tạo của bạn");

            Integer lineNo = null;
            if (command.parentId() != null) {
                lineNo = prepareChild(conn, actor, def, command.parentId());
            }
            checkReferences(conn, actor, def, data);
            // Loại trừ chính clientId: bản ghi thắng race có cùng giá
            // trị unique là replay, không phải vi phạm unique.
            checkUnique(conn, actor, def, slots, data,
                    command.clientId());
            checkConstraints(conn, actor, def, data,
                    def.initialStatus(), id);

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
            return new RecordCommands.CreateOutcome(
                    toView(actor, maskAccess(actor, def, access), def, row),
                    false);
        });
    }

    private RecordView replayOrConflict(Connection conn, ActorContext actor,
                                        DefinitionSnapshot def, Row existing,
                                        RecordCommands.CreateRecordCommand command,
                                        Map<String, Object> data)
            throws SQLException {
        // Tenant/loại khác: NOT_FOUND thống nhất, không lộ tồn tại
        // của id thuộc phạm vi khác (finding đội C F-03). Hàng có
        // sẵn ngoài phạm vi READ cũng NOT_FOUND: replay không
        // thành oracle tồn tại/xung đột.
        if (!existing.tenantId().equals(actor.tenantId())
                || !existing.typeKey().equals(def.typeKey())) {
            throw notFound();
        }
        Optional<CompiledAccess> readAccess = tryAuthorize(actor, def,
                Operation.READ);
        if (readAccess.isEmpty()
                || loadRowScoped(conn, actor, def, readAccess.get(),
                        existing.id(), false, true) == null) {
            throw notFound();
        }
        boolean sameTenantType = existing.deletedAt() == null;
        if (sameTenantType
                && Objects.equals(existing.parentId(), command.parentId())
                && Objects.equals(existing.businessKey(), command.businessKey())
                && Objects.equals(existing.externalId(), command.externalId())
                && dataEquals(def, parseData(existing.dataJson()), data)) {
            return toView(actor, readAccess.get(),
                    shapeDefinition(conn, actor, existing), existing);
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
        // Cha ngoài phạm vi READ = NOT_FOUND thống nhất, không
        // thêm dòng con vào hàng mình không thấy.
        DefinitionSnapshot parentLatest = definitions
                .latestPublished(conn, actor.tenantId(), parent.typeKey())
                .orElse(parentDef);
        CompiledAccess parentAccess = tryAuthorize(actor, parentLatest,
                Operation.READ).orElseThrow(JdbcRecordStore::notFound);
        if (loadRowScoped(conn, actor, parentLatest, parentAccess,
                parentId, false, false) == null) {
            throw notFound();
        }
        requireNotLocked(parentDef, parent);
        FieldDef childField = parentDef.childCollections().stream()
                .filter(f -> f.child() != null
                        && childDef.typeKey()
                                .equals(f.child().childTypeKey()))
                .findFirst().orElse(null);
        if (childField == null) {
            throw DataNormalizer.validation("Loại " + childDef.typeKey()
                    + " không phải dòng con của loại " + parent.typeKey());
        }
        if (!parentAccess.admin()
                && parentAccess.hiddenFields() != null
                && parentAccess.hiddenFields()
                        .contains(childField.name())) {
            throw new RecordStoreException(
                    ErrorCodes.FIELD_ACCESS_DENIED,
                    "Trường " + childField.name()
                            + " không thuộc quyền ghi của bạn");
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
            WriteTarget target = loadForWrite(conn, actor, command.id(),
                    Operation.UPDATE, false);
            Row row = target.row();
            DefinitionSnapshot def = target.shapeDef();
            CompiledAccess access = target.access();
            requireNotLocked(def, row);
            requireParentNotLocked(conn, actor, row.parentId());
            computed.requireEngineIfNeeded(def);
            if (command.rowVersion() != row.rowVersion()) {
                throw versionConflict(row);
            }
            registry.ensureRegistry(conn, def);
            Map<String, PromotionRegistry.Slot> slots = registry.slots(conn, actor.tenantId(), def.typeKey());
            Map<String, Object> payload = command.data() == null
                    ? Map.of() : command.data();
            Map<String, Object> beforeData = parseData(row.dataJson());
            Map<String, Object> beforeMap = rowMap(row, beforeData);
            // Payload trường ẩn/chỉ-đọc/computed đổi giá trị: từ
            // chối nêu trường trước mọi ghi.
            assertPayloadFields(actor, access, def, payload, beforeData,
                    beforeMap);
            Map<String, Object> input = preserveUnwritable(actor, access,
                    def, payload, beforeData, beforeMap);
            Map<String, List<Map<String, Object>>> children =
                    loadChildCollections(conn, actor, def, row.id());
            Map<String, Object> computedValues = new LinkedHashMap<>(
                    computed.compute(def, input, children, actor));
            computedValues.putAll(
                    systemFieldValues(def, input, beforeData));
            Map<String, Object> data = DataNormalizer.normalize(
                    def, input, computedValues);
            computed.checkRequiredWhen(def, data, actor);
            String dataJson = serializeChecked(data);
            // Không đẩy hàng ra ngoài phạm vi của chính mình.
            requireRowInScope(actor, access,
                    candidateMap(actor, def, data, row.status(),
                            row.createdBy()),
                    "Bản ghi sau khi sửa nằm ngoài phạm vi quyền của bạn");
            checkReferences(conn, actor, def, data);
            checkUnique(conn, actor, def, slots, data, row.id());
            checkConstraints(conn, actor, def, data, row.status(),
                    row.id());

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
            return toView(actor, maskAccess(actor, target.latestDef(),
                    access), def, loadRow(conn, row.id(), false));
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
            WriteTarget target = loadForWrite(conn, actor, command.id(),
                    Operation.DELETE, false);
            Row row = target.row();
            DefinitionSnapshot def = target.shapeDef();
            requireNotLocked(def, row);
            requireParentNotLocked(conn, actor, row.parentId());
            if (command.rowVersion() > 0
                    && command.rowVersion() != row.rowVersion()) {
                throw versionConflict(row);
            }
            deleteInternal(conn, actor, row, def, new HashSet<>(), 0,
                    target.access());
            if (row.parentId() != null) {
                recomputeParent(conn, actor, row.parentId(), 0);
            }
            return toView(actor, maskAccess(actor, target.latestDef(),
                    target.access()), def, loadRow(conn, row.id(), false));
        });
    }

    // ---- Máy trạng thái (GĐ2 lát 1) ----

    @Override
    public RecordView transition(ActorContext actor,
                                 RecordCommands.TransitionRecordCommand command) {
        return transitionInternal(actor, command, false);
    }

    @Override
    public RecordView transitionDirect(ActorContext actor,
            RecordCommands.TransitionRecordCommand command) {
        return transitionInternal(actor, command, true);
    }

    private RecordView transitionInternal(ActorContext actor,
            RecordCommands.TransitionRecordCommand command,
            boolean direct) {
        return inTx(conn -> {
            WriteTarget target = loadForWrite(conn, actor, command.id(),
                    Operation.TRANSITION, false);
            Row row = target.row();
            DefinitionSnapshot def = target.shapeDef();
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
            if (direct && t.safeActionOnly()) {
                throw new RecordStoreException(
                        ErrorCodes.TRANSITION_FORBIDDEN,
                        "Chuyển trạng thái này chỉ chạy qua hành động đã khai");
            }
            if (!def.callerAllowed(actor, t)) {
                // Không liệt kê callerGroups trong lỗi (QA GĐ5 #33).
                throw new RecordStoreException(
                        ErrorCodes.TRANSITION_FORBIDDEN,
                        "Transition " + t.name()
                                + " không thuộc quyền gọi của bạn");
            }
            if (t.actionOnlyFlag() && !command.viaAction()) {
                throw new RecordStoreException(
                        ErrorCodes.INVALID_TRANSITION,
                        "Chuyển trạng thái " + t.name()
                                + " phải thực hiện qua hành động đã khai"
                                + " để hiệu ứng kèm theo chạy cùng lúc");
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
            checkConstraints(conn, actor, def, data, t.toStatus(),
                    row.id());
            // Trạng thái đích vẫn phải trong phạm vi grant
            // TRANSITION (predicate có thể theo status).
            requireRowInScope(actor, target.access(),
                    candidateMap(actor, def, data, t.toStatus(),
                            row.createdBy()),
                    "Bản ghi sau chuyển trạng thái nằm ngoài phạm vi quyền của bạn");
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
            return toView(actor, maskAccess(actor, target.latestDef(),
                    target.access()), def, loadRow(conn, row.id(), false));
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
            // Đích ngoài phạm vi READ: guard không thành oracle
            // đọc dữ liệu loại/hàng khác (QA GĐ5 #9).
            DefinitionSnapshot targetLatest = definitions
                    .latestPublished(conn, actor.tenantId(),
                            target.typeKey())
                    .orElse(targetDef);
            CompiledAccess targetAccess = tryAuthorize(actor,
                    targetLatest, Operation.READ)
                    .orElseThrow(JdbcRecordStore::notFound);
            if (loadRowScoped(conn, actor, targetLatest, targetAccess,
                    targetId, false, false) == null) {
                throw notFound();
            }
            Map<String, Object> targetData = parseData(target.dataJson());
            Set<String> targetReadable = readableFields(actor,
                    targetAccess, rowMap(target, targetData));
            Map<String, Object> ref = new LinkedHashMap<>(
                    ComputedFields.typedValues(targetDef, targetData));
            if (targetReadable != null) {
                ref.keySet().retainAll(targetReadable);
            }
            ref.put("status", target.status());
            ref.put("createdBy", target.createdBy());
            ref.put("id", target.id().toString());
            record.put(field.name(), ref);
        }
        return record;
    }

    private void deleteInternal(Connection conn, ActorContext actor, Row row,
                                DefinitionSnapshot def, Set<UUID> visited,
                                int depth, CompiledAccess access)
            throws SQLException {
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
     * Reference tới bản ghi sắp xoá, theo onDelete của loại nguồn.
     * GĐ5 (QA #11): không lộ số lượng/tên loại nguồn ẩn, không
     * sửa/xoá hàng nguồn ngoài phạm vi ghi của actor. Hàng nguồn
     * ngoài phạm vi (kể cả loại nguồn không có quyền) chặn xoá
     * bằng thông điệp chung, không đếm, không nêu loại/trường;
     * detach/cascade chỉ áp lên hàng trong phạm vi UPDATE/DELETE
     * tương ứng. Tất cả cùng giao dịch.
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
                if (behavior == FieldDef.OnDeleteBehavior.BLOCK) {
                    throw referenceBlocked();
                }
                Operation writeOp = behavior
                        == FieldDef.OnDeleteBehavior.DETACH
                        ? Operation.UPDATE : Operation.DELETE;
                Optional<CompiledAccess> sourceAccess = tryAuthorize(
                        actor, sourceDef, writeOp);
                Set<UUID> writable = sourceAccess.isEmpty() ? Set.of()
                        : scopedIds(conn, actor, sourceDef,
                                sourceAccess.get(),
                                referencing.stream().map(Row::id).toList());
                if (writable.size() != referencing.size()) {
                    // Có hàng nguồn ngoài phạm vi ghi: không sửa
                    // chúng, không để reference treo tới hàng đã
                    // xoá, và không lộ chúng là ai/bao nhiêu.
                    throw referenceBlocked();
                }
                switch (behavior) {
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
                                        visited, depth + 1,
                                        sourceAccess.get());
                            }
                        }
                    }
                    case BLOCK -> throw referenceBlocked();
                }
            }
        }
    }

    /** Chặn xoá vì reference: một mã, một thông điệp, không số liệu. */
    private static RecordStoreException referenceBlocked() {
        return new RecordStoreException(ErrorCodes.REFERENCE_BLOCKED,
                "Bản ghi đang được bản ghi khác tham chiếu, không xoá được");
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
            // Khôi phục là ghi: quyền UPDATE + hàng trong phạm vi
            // predicate (kể cả đang xoá mềm), ngoài phạm vi 404.
            WriteTarget target = loadForWrite(conn, actor, command.id(),
                    Operation.UPDATE, true);
            Row row = target.row();
            if (row.deletedAt() == null) {
                throw notFound();
            }
            DefinitionSnapshot def = target.shapeDef();
            Map<String, Object> data = parseData(row.dataJson());
            checkReferences(conn, actor, def, data);
            Map<String, PromotionRegistry.Slot> slots = registry.slots(conn, actor.tenantId(), def.typeKey());
            checkUnique(conn, actor, def, slots, data, row.id());
            checkConstraints(conn, actor, def, data, row.status(),
                    row.id());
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
            return toView(actor, maskAccess(actor, target.latestDef(),
                    target.access()), def, loadRow(conn, row.id(), false));
        });
    }

    // ---- Đọc ----

    @Override
    public Optional<RecordView> get(ActorContext actor, String typeKey,
                                    UUID id) {
        return getScoped(actor, typeKey, id, false);
    }

    @Override
    public Optional<RecordView> getForUpdate(ActorContext actor,
                                             String typeKey, UUID id) {
        // Khoá để ghi nhưng phạm vi vẫn là READ: thao tác ghi sau
        // đó tự kiểm quyền + phạm vi của chính nó dưới khoá.
        return getScoped(actor, typeKey, id, true);
    }

    private Optional<RecordView> getScoped(ActorContext actor,
                                           String typeKey, UUID id,
                                           boolean forUpdate) {
        return inTx(conn -> {
            Optional<DefinitionSnapshot> found = definitions
                    .latestPublished(conn, actor.tenantId(), typeKey);
            if (found.isEmpty()) {
                return Optional.empty();
            }
            DefinitionSnapshot def = found.get();
            Optional<CompiledAccess> access = tryAuthorize(actor, def,
                    Operation.READ);
            if (access.isEmpty()) {
                return Optional.empty();
            }
            Row row = loadRowScoped(conn, actor, def, access.get(), id,
                    forUpdate, false);
            if (row == null) {
                return Optional.empty();
            }
            return Optional.of(toView(actor, access.get(),
                    shapeDefinition(conn, actor, row), row));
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
            // Quyền READ từng loại qua cổng; loại ngoài quyền thì
            // id của nó vắng mặt, không khoá.
            Map<String, DefAccess> accessByType = new LinkedHashMap<>();
            for (String typeKey : new HashSet<>(typeById.values())) {
                Optional<DefinitionSnapshot> def = definitions
                        .latestPublished(conn, actor.tenantId(), typeKey);
                if (def.isEmpty()) {
                    continue;
                }
                tryAuthorize(actor, def.get(), Operation.READ)
                        .ifPresent(access -> accessByType.put(typeKey,
                                new DefAccess(def.get(), access)));
            }
            List<UUID> lockable = sorted.stream()
                    .filter(id -> accessByType.containsKey(typeById.get(id)))
                    .toList();
            if (lockable.isEmpty()) {
                return List.of();
            }
            // Pha 2: khoá một lượt theo id tăng dần, predicate
            // hàng từng loại ngay trong WHERE:
            // (type_key = ? AND (predicate_i)) OR ... — hàng
            // ngoài phạm vi không bị khoá rồi mới lọc.
            StringBuilder branches = new StringBuilder();
            List<Object> branchParams = new ArrayList<>();
            for (DefAccess da : accessByType.values()) {
                if (!branches.isEmpty()) {
                    branches.append(" OR ");
                }
                branches.append("(r.type_key = ? AND (")
                        .append(predicateSql(da.access())).append("))");
                branchParams.add(da.def().typeKey());
                branchParams.addAll(predicateParams(da.access()));
            }
            List<Row> rows = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT " + prefixedColumns("r")
                            + " FROM record_instance r "
                            + "WHERE r.tenant_id = ?"
                            + " AND r.deleted_at IS NULL"
                            + " AND r.id = ANY(?::uuid[])"
                            + " AND (" + branches + ")"
                            + " ORDER BY r.id FOR UPDATE")) {
                ps.setString(1, actor.tenantId());
                ps.setArray(2, conn.createArrayOf("uuid",
                        lockable.toArray()));
                for (int i = 0; i < branchParams.size(); i++) {
                    ps.setObject(3 + i, branchParams.get(i));
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        rows.add(mapRow(rs));
                    }
                }
            }
            List<RecordView> views = new ArrayList<>();
            for (Row row : rows) {
                DefAccess da = accessByType.get(row.typeKey());
                if (da == null) {
                    continue;
                }
                views.add(toView(actor, da.access(),
                        shapeDefinition(conn, actor, row), row));
            }
            return List.copyOf(views);
        });
    }

    @Override
    public RecordPage query(ActorContext actor, String typeKey,
                            RecordQuery query) {
        return inTx(conn -> {
            DefAccess da = requireAccess(conn, actor, typeKey,
                    Operation.READ);
            return runQuery(conn, actor, da.def(), da.access(), query,
                    null);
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
            DefinitionSnapshot parentLatest = definitions
                    .latestPublished(conn, actor.tenantId(), parent.typeKey())
                    .orElse(parentDef);
            CompiledAccess parentAccess = tryAuthorize(actor, parentLatest,
                    Operation.READ).orElseThrow(JdbcRecordStore::notFound);
            if (loadRowScoped(conn, actor, parentLatest, parentAccess,
                    parentId, false, false) == null) {
                throw notFound();
            }
            FieldDef field = parentDef.field(childField);
            if (field == null
                    || field.effectiveKind() != FieldKind.CHILD_COLLECTION
                    || field.child() == null) {
                throw QueryCompiler.notAllowed("Trường " + childField
                        + " không phải tập dòng con của loại "
                        + parent.typeKey());
            }
            if (!parentAccess.admin()
                    && parentAccess.hiddenFields() != null
                    && parentAccess.hiddenFields().contains(childField)) {
                throw new RecordStoreException(
                        ErrorCodes.FIELD_NOT_QUERYABLE,
                        "Trường " + childField + " không được phép lọc");
            }
            DefAccess childDa = requireAccess(conn, actor,
                    field.child().childTypeKey(), Operation.READ);
            DefinitionSnapshot childDef = childDa.def();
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
            return runQuery(conn, actor, childDef, childDa.access(),
                    effective, parentId);
        });
    }

    private RecordPage runQuery(Connection conn, ActorContext actor,
                                DefinitionSnapshot def,
                                CompiledAccess access, RecordQuery query,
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
                typeKey -> childDefinition(conn, actor, typeKey),
                gate, access,
                typeKey -> childAccess(conn, actor, typeKey));
        QueryCompiler.CompiledFilter filter =
                compiler.compileFilter(q.filter(), "r");
        QueryCompiler.CompiledSort sort = compiler.compileSort(q.sort(), "r");

        // Predicate hàng của cổng trong WHERE dùng chung cho cả
        // count (total) và trang: số tổng cũng là dữ liệu, tính
        // sau predicate, không đường tắt đếm toàn loại.
        StringBuilder where = new StringBuilder(
                "r.tenant_id = ? AND r.type_key = ? AND r.deleted_at IS NULL"
                        + " AND (" + predicateSql(access) + ")");
        List<Object> baseParams = new ArrayList<>(
                List.of(actor.tenantId(), def.typeKey()));
        baseParams.addAll(predicateParams(access));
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
                    items.add(toView(actor, access, def, mapRow(rs)));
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

    /** Quyền READ loại con cho ChildExists; null = ngoài quyền. */
    private CompiledAccess childAccess(Connection conn, ActorContext actor,
                                       String typeKey) {
        DefinitionSnapshot childDef = childDefinition(conn, actor, typeKey);
        if (childDef == null) {
            return null;
        }
        return tryAuthorize(actor, childDef, Operation.READ).orElse(null);
    }

    // ---- Aggregate ----

    @Override
    public AggregateQuery.AggregateResult aggregate(ActorContext actor,
                                                    String typeKey,
                                                    AggregateQuery query) {
        return inTx(conn -> {
            // Aggregate là thao tác riêng: có READ không tự có
            // AGGREGATE; tổng tính sau predicate của cổng.
            DefAccess da = requireAccess(conn, actor, typeKey, Operation.AGGREGATE);
            DefinitionSnapshot def = da.def();
            CompiledAccess access = da.access();
            setParallelWorkers(conn);
            registry.ensureRegistry(conn, def);
            Map<String, PromotionRegistry.Slot> slots = registry.slots(conn, actor.tenantId(), def.typeKey());
            QueryCompiler compiler = new QueryCompiler(def, slots, actor,
                    t -> childDefinition(conn, actor, t),
                    gate, access, t -> childAccess(conn, actor, t));
            if (query.groupByField() != null
                    && !QueryCompiler.isSystemSortField(
                            query.groupByField())) {
                // groupBy chỉ trường đọc đồng nhất (assert nêu
                // trường; requireField trong compiler kiểm lại
                // sensitive/taint cho mọi actor).
                gate.assertFieldQueryable(access, query.groupByField());
            }
            String groupExpr = aggregateGroupExpression(compiler, def, query.groupByField());
            List<String> selectParts = new ArrayList<>(List.of(groupExpr + " AS group_value"));
            List<String> aliases = new ArrayList<>(); java.util.Set<String> maskedAliases = new HashSet<>();
            if (query.measures() == null || query.measures().isEmpty()) throw DataNormalizer.validation(
                    "Aggregate cần ít nhất một measure");
            if (query.measures().size() > AggregateQuery.MAX_MEASURES) throw DataNormalizer.validation(
                    "Aggregate tối đa " + AggregateQuery.MAX_MEASURES + " measure");
            for (AggregateQuery.Measure measure : query.measures()) {
                String alias = measure.function().name().toLowerCase()
                        + (measure.field() == null ? "" : "_" + measure.field());
                aliases.add(alias);
                boolean fieldMeasure = measure.field() != null
                        && !measure.field().equals("*");
                if (fieldMeasure && !access.readableFieldsUniform()
                        .contains(measure.field())) {
                    // CRM lát B: measure trên trường thiếu quyền đọc
                    // đồng nhất (vd tổng amount nhạy cảm) bị che
                    // null thay vì cấm cứng cả aggregate. Vẫn kiểm
                    // hình dạng (trường có thật, số đã promotion)
                    // để lỗi soạn không bị che thành null lặng lẽ;
                    // không đưa biểu thức vào SQL nên không oracle.
                    FieldDef maskedField = def.field(measure.field());
                    if (maskedField == null) {
                        throw QueryCompiler.notAllowed("Trường "
                                + measure.field()
                                + " không có trong định nghĩa loại "
                                + def.typeKey());
                    }
                    if (measure.function()
                            != AggregateQuery.AggregateFunction.COUNT
                            && (!FieldTypes.isPromoted(maskedField)
                            || FieldTypes.storageKind(maskedField)
                                    != FieldTypes.StorageKind.NUMERIC)) {
                        throw QueryCompiler.notAllowed("Trường "
                                + measure.field()
                                + " phải là trường số đã promotion mới aggregate được");
                    }
                    maskedAliases.add(alias);
                    continue;
                }
                if (fieldMeasure) {
                    gate.assertFieldQueryable(access, measure.field());
                }
                selectParts.add(measureExpression(compiler, def, measure)
                        + " AS " + alias);
            }
            if (selectParts.size() == 1) {
                // Mọi measure bị che: vẫn cần hàng nhóm + count nội bộ.
                selectParts.add("count(*) AS masked_dummy_count");
            }
            QueryCompiler.CompiledFilter filter = compiler.compileFilter(query.filter(), "r");
            String sql = "SELECT " + String.join(", ", selectParts)
                    + " FROM record_instance r WHERE r.tenant_id = ? "
                    + "AND r.type_key = ? AND r.deleted_at IS NULL AND ("
                    + predicateSql(access) + ") AND ("
                    + filter.sql() + ") GROUP BY " + groupExpr
                    + " ORDER BY group_value NULLS LAST LIMIT "
                    + (AggregateQuery.MAX_GROUPS + 1); // +1 detects truncation
            List<Object> params = new ArrayList<>(List.of(actor.tenantId(), def.typeKey()));
            params.addAll(predicateParams(access));
            params.addAll(filter.params());
            List<Map<String, Object>> rows = new ArrayList<>();
            boolean truncated = false;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                bindAll(ps, params);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        if (rows.size() >= AggregateQuery.MAX_GROUPS) { truncated = true; break; }
                        Map<String, Object> row = new LinkedHashMap<>();
                        Object group = rs.getObject("group_value");
                        String groupValue = group == null ? null : group.toString();
                        if (groupValue != null && groupValue.length() > AggregateQuery.MAX_GROUP_VALUE_CHARS) {
                            groupValue = groupValue.substring(0, AggregateQuery.MAX_GROUP_VALUE_CHARS); truncated = true;
                        }
                        row.put(query.groupByField(), groupValue);
                        for (String alias : aliases) {
                            if (maskedAliases.contains(alias)) {
                                row.put(alias, null);
                                continue;
                            }
                            Object value = rs.getObject(alias);
                            row.put(alias, value instanceof BigDecimal decimal
                                    ? decimal.toPlainString() : value);
                        }
                        rows.add(row);
                    }
                }
            }
            return new AggregateQuery.AggregateResult(rows, truncated);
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
            WriteTarget target = loadForWrite(conn, actor, fromId,
                    Operation.READ, false, false);
            Row from = target.row();
            DefinitionSnapshot def = target.shapeDef();
            FieldDef field = requireRelationField(def, relationKey);
            assertRelationFieldVisible(target.access(), relationKey);
            DefAccess targetDa = requireTargetAccess(conn, actor, field);
            // Chỉ trả id đích trong phạm vi READ của loại đích
            // (join + predicate trong WHERE): id đích ngoài phạm
            // vi/đã xoá vắng mặt, không lộ tồn tại.
            List<UUID> out = new ArrayList<>();
            String sql = "SELECT rel.to_id FROM record_relation rel"
                    + " JOIN record_instance r ON r.id = rel.to_id"
                    + " AND r.tenant_id = rel.tenant_id"
                    + " AND r.type_key = ? AND r.deleted_at IS NULL"
                    + " AND (" + predicateSql(targetDa.access()) + ")"
                    + " WHERE rel.tenant_id = ? AND rel.from_id = ?"
                    + " AND rel.relation_key = ? ORDER BY rel.to_id";
            List<Object> params = new ArrayList<>(
                    List.of(targetDa.def().typeKey()));
            params.addAll(predicateParams(targetDa.access()));
            params.add(actor.tenantId());
            params.add(fromId);
            params.add(relationKey);
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                bindAll(ps, params);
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
            WriteTarget target = loadForWrite(conn, actor, fromId,
                    Operation.UPDATE, false);
            Row from = target.row();
            DefinitionSnapshot def = target.shapeDef();
            requireNotLocked(def, from);
            FieldDef field = requireRelationField(def, relationKey);
            assertRelationFieldVisible(target.access(), relationKey);
            DefAccess targetDa = requireTargetAccess(conn, actor, field);
            List<UUID> targets = toIds == null ? List.of()
                    : List.copyOf(new java.util.LinkedHashSet<>(toIds));
            if (targets.size() > MAX_RELATIONS) {
                throw DataNormalizer.validation(
                        "Số quan hệ vượt trần " + MAX_RELATIONS);
            }
            // Đích ngoài phạm vi READ = lỗi thống nhất như id
            // không tồn tại, không phân biệt được.
            Set<UUID> visibleTargets = scopedIds(conn, actor,
                    targetDa.def(), targetDa.access(), targets);
            if (visibleTargets.size() != targets.size()) {
                throw DataNormalizer.validation(
                        "Bản ghi đích của quan hệ không tồn tại");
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

    /**
     * Quyền READ loại đích của quan hệ/reference. Loại đích
     * không khai thì dùng chính loại nguồn làm phạm vi kiểm id
     * (fail-closed thay vì bỏ kiểm).
     */
    private DefAccess requireTargetAccess(Connection conn,
                                          ActorContext actor,
                                          FieldDef field)
            throws SQLException {
        String targetType = field.reference() == null ? null
                : field.reference().targetTypeKey();
        if (targetType == null) {
            throw DataNormalizer.validation(
                    "Trường " + field.name() + " chưa khai loại đích");
        }
        return requireAccess(conn, actor, targetType, Operation.READ);
    }

    private void assertRelationFieldVisible(CompiledAccess access,
                                            String relationKey) {
        if (!access.admin() && access.hiddenFields() != null
                && access.hiddenFields().contains(relationKey)) {
            throw new RecordStoreException(
                    ErrorCodes.FIELD_NOT_QUERYABLE,
                    "Trường " + relationKey + " không được phép lọc");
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
            DefinitionSnapshot latest = definitions
                    .latestPublished(conn, actor.tenantId(), row.typeKey())
                    .orElse(def);
            CompiledAccess access = tryAuthorize(actor, latest,
                    Operation.READ).orElseThrow(JdbcRecordStore::notFound);
            // Hàng ngoài phạm vi predicate (kể cả đã xoá mềm):
            // NOT_FOUND thống nhất, lịch sử không thành đường vòng.
            if (loadRowScoped(conn, actor, latest, access, recordId,
                    false, true) == null) {
                throw notFound();
            }
            // Tên trường ẩn/sensitive/taint lọc khỏi changedFields
            // (QA GĐ5 #13); admin giữ tên trường cho audit.
            Set<String> readable = readableFields(actor, access,
                    rowMap(row, parseData(row.dataJson())));
            Set<String> tainted = FieldSensitivity
                    .taintedFieldNames(def.fields());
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
                        List<String> changed = parseStringArray(
                                rs.getString(4)).stream()
                                .filter(name -> access.admin()
                                        || "status".equals(name)
                                        || (readable != null
                                                && readable.contains(name)
                                                && !tainted.contains(name)))
                                .toList();
                        out.add(new ChangeLogEntry(rs.getLong(1), recordId,
                                row.typeKey(), rs.getInt(2),
                                ChangeLogEntry.Op.valueOf(
                                        rs.getString(3).toUpperCase()),
                                changed,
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

    /**
     * Sàn loại cho caller nội bộ (movement/rollup): GĐ5 đi qua
     * cổng READ thay {@code actorAllowed}; predicate hàng của
     * các bề mặt đó do wrapper/engine kiểm riêng.
     */
    void requireAllowedLatest(Connection conn, ActorContext actor,
                                      String typeKey,
                                      DefinitionSnapshot shapeDef)
            throws SQLException {
        Optional<DefinitionSnapshot> latest = definitions
                .latestPublished(conn, actor.tenantId(), typeKey);
        authorize(actor, latest.orElse(shapeDef), Operation.READ);
    }

    /** Hàng đích đã khoá trong phạm vi một thao tác. */
    record WriteTarget(Row row, DefinitionSnapshot shapeDef,
                       DefinitionSnapshot latestDef,
                       CompiledAccess access) {
    }

    /**
     * Nạp + khoá hàng cho một thao tác ghi/đọc-quan-hệ: tra loại
     * từ id (nội bộ, không lộ), xin quyền thao tác trên định
     * nghĩa mới nhất, rồi nạp lại với predicate trong WHERE +
     * FOR UPDATE. Ngoài phạm vi/không tồn tại/tenant khác đều
     * NOT_FOUND một mã một thông điệp.
     */
    WriteTarget loadForWrite(Connection conn, ActorContext actor,
                             UUID id, Operation operation,
                             boolean includeDeleted) throws SQLException {
        return loadForWrite(conn, actor, id, operation, includeDeleted,
                true);
    }

    WriteTarget loadForWrite(Connection conn, ActorContext actor,
                             UUID id, Operation operation,
                             boolean includeDeleted, boolean lock)
            throws SQLException {
        Row probe = loadRow(conn, id, false);
        if (probe == null || !probe.tenantId().equals(actor.tenantId())
                || (!includeDeleted && probe.deletedAt() != null)) {
            throw notFound();
        }
        DefinitionSnapshot shapeDef = shapeDefinition(conn, actor, probe);
        DefinitionSnapshot latestDef = definitions
                .latestPublished(conn, actor.tenantId(), probe.typeKey())
                .orElse(shapeDef);
        CompiledAccess access = tryAuthorize(actor, latestDef, operation)
                .orElseThrow(JdbcRecordStore::notFound);
        Row row = loadRowScoped(conn, actor, latestDef, access, id, lock,
                includeDeleted);
        if (row == null) {
            throw notFound();
        }
        return new WriteTarget(row, shapeDef, latestDef, access);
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
            // Đích phải trong phạm vi READ của loại đích (predicate
            // trong WHERE), không chỉ qua sàn loại: gán reference
            // tới hàng ngoài phạm vi = lỗi thống nhất như id
            // không tồn tại.
            boolean ok = false;
            if (field.reference() != null
                    && field.reference().targetTypeKey() != null) {
                Optional<DefinitionSnapshot> targetDef = definitions
                        .latestPublished(conn, actor.tenantId(),
                                field.reference().targetTypeKey());
                if (targetDef.isPresent()) {
                    Optional<CompiledAccess> targetAccess = tryAuthorize(
                            actor, targetDef.get(), Operation.READ);
                    ok = targetAccess.isPresent()
                            && loadRowScoped(conn, actor, targetDef.get(),
                                    targetAccess.get(), targetId, false,
                                    false) != null;
                }
            } else {
                Row target = loadRow(conn, targetId, false);
                ok = target != null
                        && target.tenantId().equals(actor.tenantId())
                        && target.deletedAt() == null;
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

    /**
     * Ràng buộc khai báo generic (expression/noOverlap/uniqueWhen)
     * thi hành ở mọi đường ghi trong cùng giao dịch. Chồng/trùng
     * tuần tự hoá bằng khoá advisory theo giá trị nhóm nên hai
     * luồng đồng thời tạo hai đơn chồng nhau chỉ một lọt; kiểm
     * không phụ thuộc phạm vi đọc của actor (hệ thống kiểm toàn
     * tenant, thông điệp không lộ bản ghi đối thủ).
     */
    private void checkConstraints(Connection conn, ActorContext actor,
                                  DefinitionSnapshot def,
                                  Map<String, Object> data,
                                  String status, UUID excludeId)
            throws SQLException {
        for (RecordConstraint c : def.definition().safeConstraints()) {
            if (c == null || c.kind() == null) {
                continue;
            }
            switch (c.kind()) {
                case RecordConstraint.EXPRESSION -> computed
                        .checkConstraintExpression(def, c, data, status,
                                actor);
                case RecordConstraint.NO_OVERLAP,
                        RecordConstraint.UNIQUE_WHEN -> {
                    if (!c.safeStatuses().contains(status)) {
                        continue;
                    }
                    List<Object> groupValues = new ArrayList<>();
                    boolean missing = false;
                    for (String field : c.safeGroupFields()) {
                        Object value = data.get(field);
                        if (value == null) {
                            missing = true;
                            break;
                        }
                        groupValues.add(value);
                    }
                    if (missing || groupValues.isEmpty()) {
                        continue;
                    }
                    try (PreparedStatement ps = conn.prepareStatement(
                            "SELECT pg_advisory_xact_lock(hashtext(?))")) {
                        ps.setString(1, "recordstore-constraint:"
                                + actor.tenantId() + ":" + def.typeKey()
                                + ":" + c.name() + ":" + groupValues);
                        ps.execute();
                    }
                    StringBuilder sql = new StringBuilder(
                            "SELECT data::text FROM record_instance"
                                    + " WHERE tenant_id = ?"
                                    + " AND type_key = ?"
                                    + " AND deleted_at IS NULL"
                                    + " AND status IN ("
                                    + String.join(",", java.util.Collections
                                            .nCopies(c.safeStatuses()
                                                    .size(), "?"))
                                    + ")");
                    if (excludeId != null) {
                        sql.append(" AND id <> ?");
                    }
                    for (String field : c.safeGroupFields()) {
                        sql.append(" AND data->>? = ?");
                    }
                    try (PreparedStatement ps = conn.prepareStatement(
                            sql.toString())) {
                        int i = 1;
                        ps.setString(i++, actor.tenantId());
                        ps.setString(i++, def.typeKey());
                        for (String s : c.safeStatuses()) {
                            ps.setString(i++, s);
                        }
                        if (excludeId != null) {
                            ps.setObject(i++, excludeId);
                        }
                        for (int g = 0; g < c.safeGroupFields()
                                .size(); g++) {
                            ps.setString(i++,
                                    c.safeGroupFields().get(g));
                            ps.setString(i++,
                                    String.valueOf(groupValues.get(g)));
                        }
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) {
                                Map<String, Object> other =
                                        parseData(rs.getString(1));
                                if (RecordConstraint.UNIQUE_WHEN
                                        .equals(c.kind())) {
                                    throw constraintViolated(c);
                                }
                                java.time.LocalDate start =
                                        constraintDate(data.get(
                                                c.startField()));
                                java.time.LocalDate end =
                                        constraintDate(data.get(
                                                c.endField()));
                                java.time.LocalDate otherStart =
                                        constraintDate(other.get(
                                                c.startField()));
                                java.time.LocalDate otherEnd =
                                        constraintDate(other.get(
                                                c.endField()));
                                if (start != null && end != null
                                        && otherStart != null
                                        && otherEnd != null
                                        && !start.isAfter(otherEnd)
                                        && !otherStart.isAfter(end)) {
                                    throw constraintViolated(c);
                                }
                            }
                        }
                    }
                }
                default -> {
                    // Kind lạ bị validator chặn lúc publish; bản ghi
                    // cũ không tự suy diễn thêm.
                }
            }
        }
    }

    private RecordStoreException constraintViolated(
            RecordConstraint c) {
        return new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                c.message() == null
                        ? "Bản ghi vi phạm ràng buộc " + c.name()
                        : c.message());
    }

    private static java.time.LocalDate constraintDate(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return java.time.LocalDate.parse(
                    value.toString().trim());
        } catch (RuntimeException e) {
            return null;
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
            Map<String, Object> computedValues = new LinkedHashMap<>(
                    computed.compute(parentDef, before, children, actor));
            // Gương rollup/movement của cha phải đi qua normalize
            // như đường update thường; thiếu bước này normalize
            // xoá gương khỏi data dù state rollup vẫn đúng.
            computedValues.putAll(
                    systemFieldValues(parentDef, before, before));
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

    /**
     * Dòng con cho computed/guard (QA GĐ5 #6): kiểm quyền loại
     * con + predicate hàng trong WHERE + mặt nạ trường theo
     * hàng. Loại con ngoài quyền READ = tập rỗng (fail-closed),
     * computed/guard không thành oracle trên dòng con actor
     * không đọc được. Hệ quả tuyên bố: computed vật chất hoá
     * tính trên tập con actor thấy được; duy trì computed toàn
     * phần dưới phạm vi hệ thống là carry-over thiết kế.
     */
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
            Optional<CompiledAccess> childAccess = childDef == null
                    ? Optional.empty()
                    : tryAuthorize(actor, childDef, Operation.READ);
            List<Map<String, Object>> rows = new ArrayList<>();
            if (childDef != null && childAccess.isPresent()) {
                String sql = "SELECT r.data::text, r.status, r.id,"
                        + " r.created_by, r.updated_by"
                        + " FROM record_instance r"
                        + " WHERE r.tenant_id = ? AND r.parent_id = ?"
                        + " AND r.type_key = ? AND r.deleted_at IS NULL"
                        + " AND (" + predicateSql(childAccess.get()) + ")"
                        + " ORDER BY r.line_no NULLS LAST, r.id LIMIT 10000";
                List<Object> params = new ArrayList<>(List.of(
                        actor.tenantId(), parentId, childType));
                params.addAll(predicateParams(childAccess.get()));
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    bindAll(ps, params);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            Map<String, Object> childData =
                                    parseData(rs.getString(1));
                            Map<String, Object> typed = ComputedFields
                                    .typedValues(childDef, childData);
                            Map<String, Object> childMap =
                                    new LinkedHashMap<>(childData);
                            childMap.put("status", rs.getString(2));
                            childMap.put("id",
                                    rs.getObject(3, UUID.class).toString());
                            childMap.put("createdBy", rs.getString(4));
                            childMap.put("updatedBy", rs.getString(5));
                            Set<String> readable = readableFields(actor,
                                    childAccess.get(), childMap);
                            if (readable != null) {
                                typed.keySet().retainAll(readable);
                            }
                            rows.add(typed);
                        }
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

    private boolean dataEquals(DefinitionSnapshot def,
                               Map<String, Object> stored,
                               Map<String, Object> incoming) {
        Set<String> keys = new HashSet<>();
        keys.addAll(stored.keySet());
        keys.addAll(incoming.keySet());
        for (String key : keys) {
            // Trường hệ thống duy trì (computed/movement/rollup)
            // được hệ thống ghi vào data sau khi tạo (vd rollup
            // totalAmount của chứng từ mẫu template): payload tạo
            // lại không mang chúng, vắng mặt không phải xung đột.
            FieldDef field = def.field(key);
            if (field != null && field.systemMaintained()) {
                continue;
            }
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

    /**
     * View trả cho actor: mặt nạ trường theo hàng từ cổng —
     * trường không đọc được vắng mặt trong {@code data} (không
     * null hoá, vắng mặt). Admin thấy mọi trường.
     */
    RecordView toView(ActorContext actor, CompiledAccess access,
                      DefinitionSnapshot def, Row row) {
        RecordView full = toView(def, row);
        if (access.admin()) {
            return full;
        }
        Set<String> readable = readableFields(actor, access,
                rowMap(row, parseData(row.dataJson())));
        if (readable == null) {
            return full;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        full.data().forEach((name, value) -> {
            if (readable.contains(name)) {
                data.put(name, value);
            }
        });
        return new RecordView(full.id(), full.tenantId(), full.typeKey(),
                full.typeVersion(), full.parentId(), full.lineNo(),
                full.businessKey(), full.externalId(), full.status(), data,
                full.rowVersion(), full.createdAt(), full.createdBy(),
                full.updatedAt(), full.updatedBy(), full.deletedAt());
    }

    /**
     * View nội bộ không mặt nạ: chỉ cho engine/caller hệ thống
     * trong cùng giao dịch, không trả thẳng cho actor qua bề mặt
     * nóng (mọi bề mặt nóng dùng bản có {@link CompiledAccess}).
     */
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

    /**
     * Đích biến động phải trong phạm vi UPDATE (khoá theo id tăng
     * dần như engine, cùng giao dịch): ngoài phạm vi =
     * MOVEMENT_TARGET_NOT_FOUND thống nhất. Kiểm ở wrapper vì
     * MovementEngine ngoài phạm vi file lát B; engine vẫn kiểm
     * sàn loại đích như cũ.
     */
    private void requireMovementTargetsInScope(Connection conn,
                                               ActorContext actor,
                                               Map<UUID, String> targets)
            throws SQLException {
        List<UUID> sorted = targets.keySet().stream().sorted().toList();
        for (UUID targetId : sorted) {
            WriteTarget target;
            try {
                // includeDeleted: chứng từ nguồn có thể đã xoá
                // mềm sau khi ghi biến động; đích đã xoá mềm vẫn
                // bị engine từ chối ở bước áp dụng như cũ.
                target = loadForWrite(conn, actor, targetId,
                        Operation.UPDATE, true);
            } catch (RecordStoreException e) {
                if (targets.get(targetId) != null) {
                    throw movementTargetNotFound();
                }
                // Chứng từ nguồn: người duyệt huỷ có TRANSITION,
                // không nhất thiết UPDATE.
                try {
                    target = loadForWrite(conn, actor, targetId,
                            Operation.TRANSITION, true);
                } catch (RecordStoreException e2) {
                    throw movementTargetNotFound();
                }
            }
            String expectedType = targets.get(targetId);
            if (expectedType != null
                    && !expectedType.equals(target.row().typeKey())) {
                throw movementTargetNotFound();
            }
        }
    }

    private static RecordStoreException movementTargetNotFound() {
        return new RecordStoreException(
                ErrorCodes.MOVEMENT_TARGET_NOT_FOUND,
                "Không tìm thấy bản ghi đích của biến động");
    }

    @Override
    public List<MovementApi.MovementResult> appendMovements(
            ActorContext actor,
            List<MovementApi.AppendCommand> commands) {
        return inTx(conn -> {
            Map<UUID, String> targets = new LinkedHashMap<>();
            if (commands != null) {
                for (MovementApi.AppendCommand command : commands) {
                    if (command != null && command.targetId() != null) {
                        targets.put(command.targetId(),
                                command.targetTypeKey());
                    }
                }
            }
            requireMovementTargetsInScope(conn, actor, targets);
            return movementEngine.append(conn, actor, commands);
        });
    }

    @Override
    public List<MovementApi.MovementResult> reverseMovementsOf(
            ActorContext actor, MovementApi.ReverseCommand command) {
        return inTx(conn -> {
            // QA GĐ5 #15: chứng từ nguồn + mọi đích phải trong
            // phạm vi UPDATE trước khi engine chạm tới; ngoài
            // phạm vi = NOT_FOUND thống nhất, lỗi
            // ALREADY_REVERSED/NOTHING_TO_REVERSE không thành
            // oracle trạng thái nguồn ẩn.
            Map<UUID, String> targets = new LinkedHashMap<>();
            // Nguồn khoá cùng lượt theo id tăng dần với đích
            // (thứ tự khoá toàn cục của engine, chống deadlock).
            targets.put(command.sourceRecordId(), null);
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT DISTINCT target_record_id, target_type_key"
                            + " FROM record_movement WHERE tenant_id = ?"
                            + " AND source_record_id = ?"
                            + " AND kind = 'NORMAL'")) {
                ps.setString(1, actor.tenantId());
                ps.setObject(2, command.sourceRecordId());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        targets.put(rs.getObject(1, UUID.class),
                                rs.getString(2));
                    }
                }
            }
            requireMovementTargetsInScope(conn, actor, targets);
            return movementEngine.reverseOf(conn, actor, command);
        });
    }

    @Override
    public MovementApi.MovementResult reverseMovement(
            ActorContext actor, UUID movementId, String reason,
            boolean guardOverride) {
        return inTx(conn -> {
            UUID sourceId = null;
            Map<UUID, String> targets = new LinkedHashMap<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT source_record_id, target_record_id,"
                            + " target_type_key FROM record_movement"
                            + " WHERE tenant_id = ? AND id = ?")) {
                ps.setString(1, actor.tenantId());
                ps.setObject(2, movementId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        sourceId = rs.getObject(1, UUID.class);
                        targets.put(rs.getObject(2, UUID.class),
                                rs.getString(3));
                    }
                }
            }
            if (!targets.isEmpty()) {
                if (sourceId != null) {
                    targets.put(sourceId, null);
                }
                requireMovementTargetsInScope(conn, actor, targets);
            }
            return movementEngine.reverseOne(conn, actor, movementId,
                    reason, guardOverride);
        });
    }

    @Override
    public List<MovementApi.MovementEntry> movements(
            ActorContext actor, String typeKey, UUID targetId,
            String fieldKey, Long beforeSeq, int limit) {
        return inTx(conn -> {
            // Đích ngoài phạm vi READ = NOT_FOUND; trường biến
            // động ẩn trên hàng = từ chối nêu trường; dòng có
            // nguồn ngoài phạm vi READ bị loại khỏi lịch sử.
            WriteTarget target = loadForWrite(conn, actor, targetId,
                    Operation.READ, false, false);
            if (!typeKey.equals(target.row().typeKey())) {
                throw notFound();
            }
            assertMovementFieldReadable(actor, target, fieldKey);
            List<MovementApi.MovementEntry> entries = movementEngine
                    .history(conn, actor, typeKey, targetId, fieldKey,
                            beforeSeq, limit);
            Map<String, Set<UUID>> sourceIdsByType = new LinkedHashMap<>();
            for (MovementApi.MovementEntry entry : entries) {
                if (entry.sourceRecordId() != null
                        && entry.sourceTypeKey() != null) {
                    sourceIdsByType
                            .computeIfAbsent(entry.sourceTypeKey(),
                                    k -> new HashSet<>())
                            .add(entry.sourceRecordId());
                }
            }
            Set<UUID> visibleSources = new HashSet<>();
            for (Map.Entry<String, Set<UUID>> e
                    : sourceIdsByType.entrySet()) {
                Optional<DefinitionSnapshot> sourceDef = definitions
                        .latestPublished(conn, actor.tenantId(), e.getKey());
                if (sourceDef.isEmpty()) {
                    continue;
                }
                Optional<CompiledAccess> sourceAccess = tryAuthorize(
                        actor, sourceDef.get(), Operation.READ);
                if (sourceAccess.isPresent()) {
                    visibleSources.addAll(scopedIds(conn, actor,
                            sourceDef.get(), sourceAccess.get(),
                            e.getValue()));
                }
            }
            return entries.stream()
                    .filter(entry -> entry.sourceRecordId() == null
                            || visibleSources
                                    .contains(entry.sourceRecordId()))
                    .toList();
        });
    }

    private void assertMovementFieldReadable(ActorContext actor,
                                             WriteTarget target,
                                             String fieldKey) {
        if (fieldKey == null || target.access().admin()) {
            return;
        }
        Set<String> readable = readableFields(actor, target.access(),
                rowMap(target.row(), parseData(target.row().dataJson())));
        if (readable != null && !readable.contains(fieldKey)) {
            throw new RecordStoreException(
                    ErrorCodes.FIELD_ACCESS_DENIED,
                    "Trường " + fieldKey
                            + " không thuộc quyền đọc của bạn");
        }
    }

    @Override
    public List<MovementApi.BalanceView> balances(
            ActorContext actor, String typeKey, UUID targetId) {
        return inTx(conn -> {
            WriteTarget target = loadForWrite(conn, actor, targetId,
                    Operation.READ, false, false);
            if (!typeKey.equals(target.row().typeKey())) {
                throw notFound();
            }
            List<MovementApi.BalanceView> views = movementEngine
                    .balances(conn, actor, typeKey, targetId);
            if (target.access().admin()) {
                return views;
            }
            Set<String> readable = readableFields(actor, target.access(),
                    rowMap(target.row(),
                            parseData(target.row().dataJson())));
            if (readable == null) {
                return views;
            }
            return views.stream()
                    .filter(view -> readable.contains(view.fieldKey()))
                    .toList();
        });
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
        return inTx(conn -> {
            // QA GĐ5 #16/thiết kế §3: không trả sourcesHidden
            // (số đếm nguồn ẩn tự nó là rò). API tương thích:
            // trường giữ nguyên kiểu nhưng luôn 0 từ GĐ5; cắt
            // theo limit không còn báo số bị cắt. Nguồn liệt kê
            // lọc theo predicate READ loại nguồn; auxSum/auxCount
            // bị triệt khi có nguồn ẩn/bị cắt để không lộ tổng/
            // số nguồn ẩn. Giá trị rollup gồm nguồn ẩn là tuyên
            // bố sản phẩm §3, giữ nguyên khi trường đọc được.
            WriteTarget target = loadForWrite(conn, actor, targetId,
                    Operation.READ, false, false);
            if (!typeKey.equals(target.row().typeKey())) {
                throw notFound();
            }
            assertMovementFieldReadable(actor, target, fieldKey);
            MovementApi.RollupExplanation explanation = rollupEngine
                    .explain(conn, actor, typeKey, targetId, fieldKey,
                            limit);
            FieldDef field = target.shapeDef().field(fieldKey);
            String sourceType = field == null || field.rollup() == null
                    ? null : field.rollup().sourceTypeKey();
            List<MovementApi.RollupSource> sources = explanation.sources();
            boolean suppressed = explanation.sourcesHidden() > 0;
            if (sourceType != null && !sources.isEmpty()) {
                Optional<DefinitionSnapshot> sourceDef = definitions
                        .latestPublished(conn, actor.tenantId(), sourceType);
                Optional<CompiledAccess> sourceAccess = sourceDef.isEmpty()
                        ? Optional.empty()
                        : tryAuthorize(actor, sourceDef.get(),
                                Operation.READ);
                if (sourceAccess.isEmpty()) {
                    sources = List.of();
                    suppressed = true;
                } else {
                    Set<UUID> visible = scopedIds(conn, actor,
                            sourceDef.get(), sourceAccess.get(),
                            sources.stream()
                                    .map(MovementApi.RollupSource
                                            ::sourceRecordId)
                                    .toList());
                    List<MovementApi.RollupSource> filtered = sources
                            .stream()
                            .filter(source -> visible
                                    .contains(source.sourceRecordId()))
                            .toList();
                    suppressed = suppressed
                            || filtered.size() != sources.size();
                    sources = filtered;
                }
            }
            return new MovementApi.RollupExplanation(
                    explanation.fieldKey(), explanation.value(),
                    suppressed ? null : explanation.auxSum(),
                    suppressed ? 0 : explanation.auxCount(),
                    sources, 0L);
        });
    }

    @Override
    public Optional<RecordView> findByBusinessKey(
            ActorContext actor, String typeKey, String businessKey) {
        // Predicate hàng ngay trong WHERE cùng business_key:
        // khoá ngoài phạm vi = rỗng như không tồn tại, không dò
        // được bằng businessKey (QA GĐ5 #18).
        return inTx(conn -> {
            Optional<DefinitionSnapshot> found = definitions
                    .latestPublished(conn, actor.tenantId(), typeKey);
            if (found.isEmpty()) {
                return Optional.empty();
            }
            DefinitionSnapshot def = found.get();
            Optional<CompiledAccess> access = tryAuthorize(actor, def,
                    Operation.READ);
            if (access.isEmpty()) {
                return Optional.empty();
            }
            String sql = "SELECT " + prefixedColumns("r")
                    + " FROM record_instance r WHERE r.tenant_id = ?"
                    + " AND r.type_key = ? AND r.business_key = ?"
                    + " AND r.deleted_at IS NULL AND ("
                    + predicateSql(access.get()) + ")";
            List<Object> params = new ArrayList<>(List.of(actor.tenantId(),
                    typeKey, businessKey));
            params.addAll(predicateParams(access.get()));
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                bindAll(ps, params);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return Optional.empty();
                    }
                    Row row = mapRow(rs);
                    return Optional.of(toView(actor, access.get(),
                            shapeDefinition(conn, actor, row), row));
                }
            }
        });
    }

    @Override
    public Set<Object> existingUniqueValues(ActorContext actor,
            String typeKey, String fieldName,
            Collection<?> values,
            Collection<String> excludeBusinessKeys) {
        List<Object> wanted = values == null ? List.of()
                : values.stream().filter(Objects::nonNull)
                        .map(value -> (Object) value).distinct()
                        .toList();
        if (wanted.isEmpty()) {
            return Set.of();
        }
        return inTx(conn -> {
            DefinitionSnapshot def = definitions
                    .latestPublished(conn, actor.tenantId(), typeKey)
                    .orElseThrow(() -> notFound());
            // Caller (preview nhập) đã authorize CREATE/UPDATE;
            // kiểm lại ở đây để phương thức không thành oracle
            // tồn tại cho actor không quyền ghi trên loại.
            if (tryAuthorize(actor, def, Operation.CREATE).isEmpty()
                    && tryAuthorize(actor, def,
                            Operation.UPDATE).isEmpty()) {
                throw new RecordStoreException(
                        ErrorCodes.ACCESS_FORBIDDEN,
                        "Actor không có quyền ghi trên loại "
                                + typeKey);
            }
            String expr;
            FieldDef field = null;
            if ("businessKey".equals(fieldName)) {
                expr = "business_key";
            } else if ("externalId".equals(fieldName)) {
                expr = "external_id";
            } else {
                field = def.fieldMap().get(fieldName);
                if (field == null || !field.unique()
                        || field.effectiveKind()
                                != FieldKind.SCALAR) {
                    return Set.of();
                }
                PromotionRegistry.Slot slot = registry
                        .slots(conn, actor.tenantId(), def.typeKey())
                        .get(field.name());
                expr = slot != null && slot.ready() ? slot.column()
                        : PromotionRegistry.jsonbExpression(field,
                                "");
            }
            // Khoá chuẩn hoá: số bỏ scale thừa (10.50 = 10.5 như
            // numeric DB), thời gian theo instant.
            Map<Object, Object> bySlotValue = new LinkedHashMap<>();
            for (Object value : wanted) {
                Object slotValue = field == null ? value
                        : DataNormalizer.slotValue(field, value);
                if (slotValue != null) {
                    bySlotValue.putIfAbsent(
                            uniqueValueKey(slotValue), value);
                }
            }
            List<Object> slotValues = new ArrayList<>();
            for (Object value : wanted) {
                Object slotValue = field == null ? value
                        : DataNormalizer.slotValue(field, value);
                if (slotValue != null
                        && !slotValues.contains(slotValue)) {
                    slotValues.add(slotValue);
                }
            }
            Set<Object> found = new HashSet<>();
            List<String> excluded = excludeBusinessKeys == null
                    ? List.of()
                    : excludeBusinessKeys.stream()
                            .filter(Objects::nonNull).distinct()
                            .toList();
            for (int from = 0; from < slotValues.size();
                    from += 500) {
                List<Object> chunk = slotValues.subList(from,
                        Math.min(from + 500, slotValues.size()));
                String placeholders = String.join(", ",
                        chunk.stream().map(v -> "?").toList());
                String sql = "SELECT DISTINCT " + expr
                        + " FROM record_instance"
                        + " WHERE tenant_id = ? AND type_key = ?"
                        + " AND deleted_at IS NULL AND " + expr
                        + " IN (" + placeholders + ")"
                        + (excluded.isEmpty() ? ""
                                : " AND NOT (business_key = ANY(?))");
                try (PreparedStatement ps = conn
                        .prepareStatement(sql)) {
                    int i = 1;
                    ps.setString(i++, actor.tenantId());
                    ps.setString(i++, typeKey);
                    for (Object value : chunk) {
                        ps.setObject(i++, value);
                    }
                    if (!excluded.isEmpty()) {
                        ps.setArray(i, conn.createArrayOf("text",
                                excluded.toArray()));
                    }
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            Object hit = bySlotValue.get(
                                    uniqueValueKey(rs.getObject(1)));
                            if (hit != null) {
                                found.add(hit);
                            }
                        }
                    }
                }
            }
            return found;
        });
    }

    private static Object uniqueValueKey(Object slotValue) {
        if (slotValue instanceof BigDecimal decimal) {
            return decimal.stripTrailingZeros();
        }
        if (slotValue instanceof OffsetDateTime odt) {
            return odt.toInstant();
        }
        if (slotValue instanceof java.sql.Timestamp ts) {
            return ts.toInstant();
        }
        return slotValue;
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
