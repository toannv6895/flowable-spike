package com.example.spike.recordstore.infrastructure;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.MovementApi;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.domain.DefinitionSnapshot;
import com.example.spike.recordstore.domain.RecordIds;

/**
 * Duy trì rollup một cấp trong giao dịch ghi bản ghi nguồn (GĐ3):
 * COUNT/SUM/AVG áp delta O(1) trên {@code record_rollup_state}
 * (AVG giữ aux sum+count), MIN/MAX so sánh O(1) khi thêm/tăng cực
 * trị và quét lại tập nguồn của cha dưới khoá khi cực trị bị mất.
 * Mọi đường ghi nguồn (CRUD, hành động, xoá mềm/khôi phục, đổi
 * reference/relation, transition đổi status) đi qua cổng này ở
 * store nên vòng qua hành động vẫn đúng. Đồng bộ, không eventual:
 * đọc-sau-ghi đúng; cha nóng tuần tự hoá trên hàng state + gương.
 */
final class RollupEngine {

    static final int MAX_SOURCES_PER_PARENT = 10_000;

    private final JdbcRecordStore store;

    RollupEngine(JdbcRecordStore store) {
        this.store = store;
    }

    /** Ảnh chụp một bản ghi nguồn trước/sau ghi; null = vắng mặt. */
    record SourceSnapshot(String typeKey, UUID id, UUID parentId,
                          String status, Map<String, Object> data) {
    }

    private record Contribution(UUID parentId, boolean included,
                                BigDecimal value) {
        static final Contribution NONE = new Contribution(null, false, null);
    }

    private record RollupField(DefinitionSnapshot parentDef, FieldDef field) {
    }

    private record StateRow(BigDecimal value, BigDecimal auxSum,
                            long auxCount) {
    }

    // ---- Khởi tạo state khi tạo cha ----

    void initState(Connection conn, ActorContext actor,
                   DefinitionSnapshot def, UUID parentId)
            throws SQLException {
        for (FieldDef field : def.fields()) {
            if (!field.hasRollup()) {
                continue;
            }
            insertStateIfAbsent(conn, actor, def, parentId, field,
                    emptyValue(field), BigDecimal.ZERO, 0);
        }
    }

    static BigDecimal emptyValue(FieldDef field) {
        return switch (field.rollup().effectiveFunction()) {
            case "count", "sum" -> BigDecimal.ZERO;
            default -> null;
        };
    }

    private boolean insertStateIfAbsent(Connection conn, ActorContext actor,
                                        DefinitionSnapshot parentDef,
                                        UUID parentId, FieldDef field,
                                        BigDecimal value, BigDecimal auxSum,
                                        long auxCount) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO record_rollup_state (tenant_id, parent_id, "
                        + "parent_type_key, field_key, value, aux_sum, "
                        + "aux_count, updated_at) VALUES (?, ?, ?, ?, ?, "
                        + "?, ?, ?) ON CONFLICT (tenant_id, parent_id, "
                        + "field_key) DO NOTHING")) {
            ps.setString(1, actor.tenantId());
            ps.setObject(2, parentId);
            ps.setString(3, parentDef.typeKey());
            ps.setString(4, field.name());
            ps.setObject(5, value);
            ps.setObject(6, auxSum);
            ps.setLong(7, auxCount);
            ps.setObject(8, OffsetDateTime.now(ZoneOffset.UTC));
            return ps.executeUpdate() == 1;
        }
    }

    // ---- Maintenance khi nguồn đổi ----

    /**
     * Nguồn tạo/sửa/xoá mềm/khôi phục/transition: đóng góp cũ rút,
     * đóng góp mới thêm, đổi cha = rút cha cũ + thêm cha mới trong
     * cùng giao dịch. Đóng góp không đổi thì không chạm state.
     */
    void sourceChanged(Connection conn, ActorContext actor,
                       SourceSnapshot oldSource, SourceSnapshot newSource)
            throws SQLException {
        String sourceType = newSource != null ? newSource.typeKey()
                : oldSource.typeKey();
        List<RollupField> affected = affectedFields(conn, actor, sourceType);
        if (affected.isEmpty()) {
            return;
        }
        // Gom theo cha để tiền-khoá cha + state theo thứ tự chuẩn hoá.
        Map<UUID, List<RunnableDelta>> byParent = new LinkedHashMap<>();
        for (RollupField rf : affected) {
            if ("relation".equals(rf.field().rollup().sourceKind())) {
                // Cha suy ra từ record_relation; tập cha không đổi khi
                // chính nguồn đổi (đổi liên kết đi qua relationsChanged).
                UUID sourceId = newSource != null ? newSource.id()
                        : oldSource.id();
                for (UUID parentId : relationParents(conn, actor,
                        rf.field().rollup().relationKey(), sourceId)) {
                    Contribution oldC = contribution(conn, actor, rf,
                            oldSource, parentId);
                    Contribution newC = contribution(conn, actor, rf,
                            newSource, parentId);
                    queueDelta(byParent, rf, parentId, oldC, newC);
                }
                continue;
            }
            Contribution oldC = contribution(conn, actor, rf, oldSource, null);
            Contribution newC = contribution(conn, actor, rf, newSource, null);
            if (oldC.parentId() != null
                    && oldC.parentId().equals(newC.parentId())) {
                queueDelta(byParent, rf, oldC.parentId(), oldC, newC);
            } else {
                if (oldC.parentId() != null) {
                    queueDelta(byParent, rf, oldC.parentId(), oldC,
                            Contribution.NONE);
                }
                if (newC.parentId() != null) {
                    queueDelta(byParent, rf, newC.parentId(),
                            Contribution.NONE, newC);
                }
            }
        }
        applyQueued(conn, actor, byParent);
    }

    /** Đổi liên kết relation của một cha: rút nguồn gỡ, thêm nguồn mới. */
    void relationsChanged(Connection conn, ActorContext actor,
                          JdbcRecordStore.Row parent, String relationKey,
                          List<UUID> oldToIds, List<UUID> newToIds)
            throws SQLException {
        DefinitionSnapshot parentDef = store.shapeDefinition(conn, actor,
                parent);
        Set<UUID> removed = new LinkedHashSet<>(oldToIds);
        removed.removeAll(newToIds);
        Set<UUID> added = new LinkedHashSet<>(newToIds);
        added.removeAll(oldToIds);
        if (removed.isEmpty() && added.isEmpty()) {
            return;
        }
        Map<UUID, List<RunnableDelta>> byParent = new LinkedHashMap<>();
        for (FieldDef field : parentDef.fields()) {
            if (!field.hasRollup()
                    || !"relation".equals(field.rollup().sourceKind())
                    || !relationKey.equals(field.rollup().relationKey())) {
                continue;
            }
            RollupField rf = new RollupField(parentDef, field);
            for (UUID sourceId : removed) {
                SourceSnapshot source = snapshotOf(conn, actor, sourceId);
                if (source != null) {
                    queueDelta(byParent, rf, parent.id(),
                            contribution(conn, actor, rf, source,
                                    parent.id()),
                            Contribution.NONE);
                }
            }
            for (UUID sourceId : added) {
                SourceSnapshot source = snapshotOf(conn, actor, sourceId);
                if (source != null) {
                    queueDelta(byParent, rf, parent.id(),
                            Contribution.NONE,
                            contribution(conn, actor, rf, source,
                                    parent.id()));
                }
            }
        }
        applyQueued(conn, actor, byParent);
    }

    private record RunnableDelta(RollupField rf, Contribution oldC,
                                 Contribution newC) {
    }

    private void queueDelta(Map<UUID, List<RunnableDelta>> byParent,
                            RollupField rf, UUID parentId,
                            Contribution oldC, Contribution newC) {
        if (oldC.included() == newC.included()
                && equalDecimal(oldC.value(), newC.value())) {
            return;
        }
        byParent.computeIfAbsent(parentId, k -> new ArrayList<>())
                .add(new RunnableDelta(rf, oldC, newC));
    }

    private static boolean equalDecimal(BigDecimal a, BigDecimal b) {
        return a == null ? b == null
                : b != null && a.compareTo(b) == 0;
    }

    private void applyQueued(Connection conn, ActorContext actor,
                             Map<UUID, List<RunnableDelta>> byParent)
            throws SQLException {
        if (byParent.isEmpty()) {
            return;
        }
        List<UUID> parentIds = byParent.keySet().stream().sorted().toList();
        // Tiền-khoá hàng cha theo id tăng dần, rồi state theo
        // (parent, field): cùng thứ tự nhóm với appendMovement.
        Map<UUID, JdbcRecordStore.Row> parents = new LinkedHashMap<>();
        for (UUID parentId : parentIds) {
            JdbcRecordStore.Row parent = store.loadRow(conn, parentId, true);
            if (parent == null
                    || !parent.tenantId().equals(actor.tenantId())
                    || parent.deletedAt() != null) {
                // Cha đã xoá mềm/không tồn tại: đóng góp vào cha chết
                // không vật chất hoá; khôi phục cha sẽ đối soát lại.
                continue;
            }
            parents.put(parentId, parent);
        }
        for (UUID parentId : parentIds) {
            List<RunnableDelta> deltas = byParent.get(parentId);
            if (!parents.containsKey(parentId)) {
                continue;
            }
            deltas.sort(Comparator.comparing(d -> d.rf().field().name()));
            Map<String, BigDecimal> mirror = new LinkedHashMap<>();
            DefinitionSnapshot parentDef = null;
            for (RunnableDelta delta : deltas) {
                parentDef = delta.rf().parentDef();
                BigDecimal value = applyDelta(conn, actor, delta.rf(),
                        parentId, delta.oldC(), delta.newC());
                mirror.put(delta.rf().field().name(), value);
            }
            if (parentDef != null && !mirror.isEmpty()) {
                MirrorWriter.apply(store, conn, actor, parentDef, parentId,
                        mirror);
            }
        }
    }

    /**
     * Áp một delta đóng góp lên state đã khoá; trả giá trị rollup
     * mới cho gương. State chưa có (cha tạo trước GĐ3) thì tính lại
     * toàn phần từ nguồn thay vì áp delta lên nền không biết.
     */
    private BigDecimal applyDelta(Connection conn, ActorContext actor,
                                  RollupField rf, UUID parentId,
                                  Contribution oldC, Contribution newC)
            throws SQLException {
        FieldDef field = rf.field();
        boolean created = insertStateIfAbsent(conn, actor, rf.parentDef(),
                parentId, field, emptyValue(field), BigDecimal.ZERO, 0);
        StateRow state = lockState(conn, actor, parentId, field.name());
        if (created && hasExistingSources(conn, actor, rf, parentId)) {
            return recomputeLocked(conn, actor, rf, parentId);
        }
        String function = field.rollup().effectiveFunction();
        BigDecimal auxSum = state.auxSum();
        long auxCount = state.auxCount();
        BigDecimal value;
        switch (function) {
            case "count" -> {
                auxCount += (newC.included() ? 1 : 0)
                        - (oldC.included() ? 1 : 0);
                value = BigDecimal.valueOf(auxCount);
            }
            case "sum", "avg" -> {
                if (oldC.included() && oldC.value() != null) {
                    auxSum = auxSum.subtract(oldC.value());
                    auxCount--;
                }
                if (newC.included() && newC.value() != null) {
                    auxSum = auxSum.add(newC.value());
                    auxCount++;
                }
                value = "sum".equals(function) ? auxSum
                        : auxCount == 0 ? null
                                : auxSum.divide(
                                        BigDecimal.valueOf(auxCount), 10,
                                        RoundingMode.HALF_UP);
            }
            case "min", "max" -> {
                boolean min = "min".equals(function);
                BigDecimal current = state.value();
                boolean losesExtreme = oldC.included()
                        && oldC.value() != null && current != null
                        && oldC.value().compareTo(current) == 0
                        && (!newC.included() || newC.value() == null
                                || (min ? newC.value().compareTo(current) > 0
                                        : newC.value().compareTo(current)
                                                < 0));
                if (losesExtreme) {
                    return recomputeLocked(conn, actor, rf, parentId);
                }
                if (oldC.included() && oldC.value() != null) {
                    auxCount--;
                    auxSum = auxSum.subtract(oldC.value());
                }
                if (newC.included() && newC.value() != null) {
                    auxCount++;
                    auxSum = auxSum.add(newC.value());
                    if (current == null || (min
                            ? newC.value().compareTo(current) < 0
                            : newC.value().compareTo(current) > 0)) {
                        current = newC.value();
                    }
                }
                value = auxCount == 0 ? null : current;
            }
            default -> throw new RecordStoreException(
                    ErrorCodes.VALIDATION_FAILED,
                    "Hàm rollup không hỗ trợ: " + function);
        }
        updateState(conn, actor, parentId, field.name(), value, auxSum,
                auxCount);
        return value;
    }

    private boolean hasExistingSources(Connection conn, ActorContext actor,
                                       RollupField rf, UUID parentId)
            throws SQLException {
        return !scanSources(conn, actor, rf, parentId, 1).isEmpty();
    }

    /** Tính lại toàn phần từ nguồn; caller đã khoá cha + state. */
    BigDecimal recomputeLocked(Connection conn, ActorContext actor,
                               RollupField rf, UUID parentId)
            throws SQLException {
        List<SourceSnapshot> sources = scanSources(conn, actor, rf, parentId,
                MAX_SOURCES_PER_PARENT + 1);
        if (sources.size() > MAX_SOURCES_PER_PARENT) {
            throw new RecordStoreException(
                    ErrorCodes.ACTION_GOVERNOR_LIMIT,
                    "Rollup " + rf.field().name() + " có hơn "
                            + MAX_SOURCES_PER_PARENT
                            + " bản ghi nguồn cho một cha, vượt trần quét lại");
        }
        Aggregate aggregate = aggregate(conn, actor, rf, sources, parentId);
        insertStateIfAbsent(conn, actor, rf.parentDef(), parentId,
                rf.field(), aggregate.value(), aggregate.auxSum(),
                aggregate.auxCount());
        lockState(conn, actor, parentId, rf.field().name());
        updateState(conn, actor, parentId, rf.field().name(),
                aggregate.value(), aggregate.auxSum(), aggregate.auxCount());
        return aggregate.value();
    }

    record Aggregate(BigDecimal value, BigDecimal auxSum, long auxCount,
                     List<MovementApi.RollupSource> sources) {
    }

    Aggregate aggregate(Connection conn, ActorContext actor, RollupField rf,
                        List<SourceSnapshot> sources, UUID parentId)
            throws SQLException {
        String function = rf.field().rollup().effectiveFunction();
        BigDecimal auxSum = BigDecimal.ZERO;
        long auxCount = 0;
        BigDecimal extreme = null;
        List<MovementApi.RollupSource> explained = new ArrayList<>();
        for (SourceSnapshot source : sources) {
            Contribution c = contribution(conn, actor, rf, source, parentId);
            explained.add(new MovementApi.RollupSource(source.id(),
                    source.typeKey(),
                    c.included() ? c.value() : null, c.included()));
            if (!c.included()) {
                continue;
            }
            if ("count".equals(function)) {
                auxCount++;
                continue;
            }
            if (c.value() == null) {
                continue;
            }
            auxSum = auxSum.add(c.value());
            auxCount++;
            if (extreme == null || ("min".equals(function)
                    ? c.value().compareTo(extreme) < 0
                    : c.value().compareTo(extreme) > 0)) {
                extreme = c.value();
            }
        }
        BigDecimal value = switch (function) {
            case "count" -> BigDecimal.valueOf(auxCount);
            case "sum" -> auxSum;
            case "avg" -> auxCount == 0 ? null
                    : auxSum.divide(BigDecimal.valueOf(auxCount), 10,
                            RoundingMode.HALF_UP);
            case "min", "max" -> extreme;
            default -> throw new RecordStoreException(
                    ErrorCodes.VALIDATION_FAILED,
                    "Hàm rollup không hỗ trợ: " + function);
        };
        return new Aggregate(value, auxSum, auxCount, explained);
    }

    // ---- Đóng góp + quét nguồn ----

    private Contribution contribution(Connection conn, ActorContext actor,
                                      RollupField rf, SourceSnapshot source,
                                      UUID fixedParentId)
            throws SQLException {
        if (source == null) {
            return Contribution.NONE;
        }
        FieldDef.RollupDef rollup = rf.field().rollup();
        UUID parentId = fixedParentId;
        if (parentId == null) {
            parentId = switch (rollup.sourceKind()) {
                case "inverseReference" -> uuidOf(
                        source.data().get(rollup.referenceField()));
                case "childCollection" -> source.parentId();
                default -> null;
            };
        }
        if (parentId == null) {
            return Contribution.NONE;
        }
        DefinitionSnapshot sourceDef = store.definitions()
                .latestPublished(conn, actor.tenantId(), source.typeKey())
                .orElse(null);
        Map<String, Object> data = new LinkedHashMap<>(source.data());
        data.put("status", source.status());
        boolean included = sourceDef == null
                ? rollup.filter() == null || rollup.filter().isBlank()
                : store.computed().evaluateRollupFilter(rollup.filter(),
                        sourceDef, data, actor);
        BigDecimal value = rollup.sourceField() == null ? null
                : MirrorWriter.decimalOf(source.data().get(
                        rollup.sourceField()));
        return new Contribution(parentId, included, value);
    }

    private static UUID uuidOf(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return UUID.fromString(value.toString().trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    List<SourceSnapshot> scanSources(Connection conn, ActorContext actor,
                                     RollupField rf, UUID parentId,
                                     int limit) throws SQLException {
        FieldDef.RollupDef rollup = rf.field().rollup();
        String sql;
        List<Object> params = new ArrayList<>();
        String columns = "r.id, r.type_key, r.parent_id, r.status, "
                + "r.data::text";
        switch (rollup.sourceKind()) {
            case "inverseReference" -> {
                sql = "SELECT " + columns + " FROM record_instance r "
                        + "WHERE r.tenant_id = ? AND r.type_key = ? "
                        + "AND r.deleted_at IS NULL AND r.data->>? = ? "
                        + "ORDER BY r.id LIMIT ?";
                params.add(actor.tenantId());
                params.add(rollup.sourceTypeKey());
                params.add(rollup.referenceField());
                params.add(parentId.toString());
            }
            case "childCollection" -> {
                sql = "SELECT " + columns + " FROM record_instance r "
                        + "WHERE r.tenant_id = ? AND r.type_key = ? "
                        + "AND r.deleted_at IS NULL AND r.parent_id = ? "
                        + "ORDER BY r.line_no NULLS LAST, r.id LIMIT ?";
                params.add(actor.tenantId());
                params.add(rollup.sourceTypeKey());
                params.add(parentId);
            }
            case "relation" -> {
                sql = "SELECT " + columns + " FROM record_instance r "
                        + "JOIN record_relation rel ON rel.to_id = r.id "
                        + "AND rel.tenant_id = r.tenant_id "
                        + "WHERE r.tenant_id = ? AND r.type_key = ? "
                        + "AND r.deleted_at IS NULL AND rel.from_id = ? "
                        + "AND rel.relation_key = ? ORDER BY r.id LIMIT ?";
                params.add(actor.tenantId());
                params.add(rollup.sourceTypeKey());
                params.add(parentId);
                params.add(rollup.relationKey());
            }
            default -> throw new RecordStoreException(
                    ErrorCodes.VALIDATION_FAILED,
                    "Loại nguồn rollup không hỗ trợ: "
                            + rollup.sourceKind());
        }
        params.add(limit);
        List<SourceSnapshot> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < params.size(); i++) {
                ps.setObject(i + 1, params.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new SourceSnapshot(rs.getString(2),
                            rs.getObject(1, UUID.class),
                            rs.getObject(3, UUID.class), rs.getString(4),
                            store.parseData(rs.getString(5))));
                }
            }
        }
        return out;
    }

    private List<UUID> relationParents(Connection conn, ActorContext actor,
                                       String relationKey, UUID sourceId)
            throws SQLException {
        List<UUID> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT from_id FROM record_relation WHERE tenant_id = ? "
                        + "AND to_id = ? AND relation_key = ? "
                        + "ORDER BY from_id")) {
            ps.setString(1, actor.tenantId());
            ps.setObject(2, sourceId);
            ps.setString(3, relationKey);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getObject(1, UUID.class));
                }
            }
        }
        return out;
    }

    private SourceSnapshot snapshotOf(Connection conn, ActorContext actor,
                                      UUID id) throws SQLException {
        JdbcRecordStore.Row row = store.loadRow(conn, id, false);
        if (row == null || !row.tenantId().equals(actor.tenantId())
                || row.deletedAt() != null) {
            return null;
        }
        return new SourceSnapshot(row.typeKey(), row.id(), row.parentId(),
                row.status(), store.parseData(row.dataJson()));
    }

    /** Mọi trường rollup mà loại nguồn này đóng góp vào. */
    List<RollupField> affectedFields(Connection conn, ActorContext actor,
                                     String sourceTypeKey)
            throws SQLException {
        List<RollupField> out = new ArrayList<>();
        for (DefinitionSnapshot def : store.definitions()
                .allLatestPublished(conn, actor.tenantId())) {
            for (FieldDef field : def.fields()) {
                if (field.hasRollup() && sourceTypeKey.equals(
                        field.rollup().sourceTypeKey())) {
                    out.add(new RollupField(def, field));
                }
            }
        }
        return out;
    }

    // ---- State ----

    private StateRow lockState(Connection conn, ActorContext actor,
                               UUID parentId, String fieldKey)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT value, aux_sum, aux_count FROM record_rollup_state "
                        + "WHERE tenant_id = ? AND parent_id = ? "
                        + "AND field_key = ? FOR UPDATE")) {
            ps.setString(1, actor.tenantId());
            ps.setObject(2, parentId);
            ps.setString(3, fieldKey);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new RecordStoreException(
                            JdbcRecordStore.STORE_ERROR,
                            "Thiếu hàng trạng thái rollup");
                }
                return new StateRow(rs.getBigDecimal(1),
                        rs.getBigDecimal(2), rs.getLong(3));
            }
        }
    }

    private void updateState(Connection conn, ActorContext actor,
                             UUID parentId, String fieldKey,
                             BigDecimal value, BigDecimal auxSum,
                             long auxCount) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE record_rollup_state SET value = ?, aux_sum = ?, "
                        + "aux_count = ?, version = version + 1, "
                        + "updated_at = ? WHERE tenant_id = ? "
                        + "AND parent_id = ? AND field_key = ?")) {
            ps.setObject(1, value);
            ps.setObject(2, auxSum);
            ps.setLong(3, auxCount);
            ps.setObject(4, OffsetDateTime.now(ZoneOffset.UTC));
            ps.setString(5, actor.tenantId());
            ps.setObject(6, parentId);
            ps.setString(7, fieldKey);
            ps.executeUpdate();
        }
    }

    // ---- API giải thích + đối soát rollup ----

    MovementApi.RollupExplanation explain(Connection conn,
                                          ActorContext actor,
                                          String typeKey, UUID parentId,
                                          String fieldKey, int limit)
            throws SQLException {
        JdbcRecordStore.Row parent = store.loadRow(conn, parentId, false);
        if (parent == null || !parent.tenantId().equals(actor.tenantId())
                || !parent.typeKey().equals(typeKey)
                || parent.deletedAt() != null) {
            throw JdbcRecordStore.notFound();
        }
        DefinitionSnapshot parentDef = store.shapeDefinition(conn, actor,
                parent);
        store.requireAllowedLatest(conn, actor, typeKey, parentDef);
        FieldDef field = parentDef.field(fieldKey);
        if (field == null || !field.hasRollup()) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "Trường " + fieldKey + " không phải rollup của loại "
                            + typeKey);
        }
        RollupField rf = new RollupField(parentDef, field);
        int capped = limit <= 0 ? 200 : Math.min(limit, 1_000);
        List<SourceSnapshot> sources = scanSources(conn, actor, rf, parentId,
                MAX_SOURCES_PER_PARENT + 1);
        Aggregate aggregate = aggregate(conn, actor, rf, sources, parentId);
        // Nguồn ngoài quyền loại: trả tổng, ẩn dòng, nêu số ẩn.
        boolean sourceAllowed = store.definitions()
                .latestPublished(conn, actor.tenantId(),
                        field.rollup().sourceTypeKey())
                .map(def -> def.actorAllowed(actor)).orElse(false);
        List<MovementApi.RollupSource> visible = sourceAllowed
                ? aggregate.sources().stream().limit(capped).toList()
                : List.of();
        long hidden = sourceAllowed
                ? Math.max(0, aggregate.sources().size() - capped)
                : aggregate.sources().size();
        StateRow state = readState(conn, actor, parentId, fieldKey);
        return new MovementApi.RollupExplanation(fieldKey,
                state == null ? aggregate.value() : state.value(),
                state == null ? aggregate.auxSum() : state.auxSum(),
                state == null ? aggregate.auxCount() : state.auxCount(),
                visible, hidden);
    }

    private StateRow readState(Connection conn, ActorContext actor,
                               UUID parentId, String fieldKey)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT value, aux_sum, aux_count FROM record_rollup_state "
                        + "WHERE tenant_id = ? AND parent_id = ? "
                        + "AND field_key = ?")) {
            ps.setString(1, actor.tenantId());
            ps.setObject(2, parentId);
            ps.setString(3, fieldKey);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new StateRow(rs.getBigDecimal(1),
                        rs.getBigDecimal(2), rs.getLong(3)) : null;
            }
        }
    }

    /**
     * Đối soát rollup: tính lại từ nguồn so state + gương, tự sửa
     * dưới khoá kèm finding auto_repaired (nguồn sự thật tính lại
     * được toàn phần nên tự sửa an toàn, khác biến động).
     */
    MovementApi.ReconciliationRun reconcile(Connection conn,
                                            ActorContext actor,
                                            String typeKey, String fieldKey)
            throws SQLException {
        DefinitionSnapshot parentDef = store.requireDefinition(conn, actor,
                typeKey);
        FieldDef field = parentDef.field(fieldKey);
        if (field == null || !field.hasRollup()) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "Trường " + fieldKey + " không phải rollup của loại "
                            + typeKey);
        }
        RollupField rf = new RollupField(parentDef, field);
        UUID runId = RecordIds.newUuidV7();
        Instant started = Instant.now();
        MovementEngine.insertRun(conn, actor, runId, "rollup", typeKey,
                fieldKey, null, started);
        List<UUID> parentIds = parentIdsOfType(conn, actor, typeKey);
        List<MovementApi.Finding> findings = new ArrayList<>();
        for (UUID parentId : parentIds) {
            JdbcRecordStore.Row parent = store.loadRow(conn, parentId, true);
            if (parent == null || parent.deletedAt() != null) {
                continue;
            }
            List<SourceSnapshot> sources = scanSources(conn, actor, rf,
                    parentId, MAX_SOURCES_PER_PARENT + 1);
            Aggregate expected = aggregate(conn, actor, rf, sources,
                    parentId);
            insertStateIfAbsent(conn, actor, parentDef, parentId, field,
                    expected.value(), expected.auxSum(),
                    expected.auxCount());
            StateRow state = lockState(conn, actor, parentId, fieldKey);
            BigDecimal mirror = MirrorWriter.decimalOf(
                    store.parseData(parent.dataJson()).get(fieldKey));
            boolean valueDiff = !equalDecimal(expected.value(),
                    state.value());
            boolean auxDiff = expected.auxSum().compareTo(state.auxSum()) != 0
                    || expected.auxCount() != state.auxCount();
            boolean mirrorDiff = !equalDecimal(expected.value(), mirror);
            if (!valueDiff && !auxDiff && !mirrorDiff) {
                continue;
            }
            String checkKind = valueDiff ? "rollup_recompute"
                    : mirrorDiff ? "rollup_mirror" : "rollup_aux";
            updateState(conn, actor, parentId, fieldKey, expected.value(),
                    expected.auxSum(), expected.auxCount());
            Map<String, BigDecimal> mirrorFix = new LinkedHashMap<>();
            mirrorFix.put(fieldKey, expected.value());
            MirrorWriter.apply(store, conn, actor, parentDef, parentId,
                    mirrorFix);
            findings.add(MovementEngine.insertFinding(conn, actor, runId,
                    checkKind, parentId, fieldKey, expected.value(),
                    state.value(),
                    "Tính lại từ " + sources.size() + " nguồn; aux kỳ vọng "
                            + MirrorWriter.plain(expected.auxSum()) + "/"
                            + expected.auxCount() + ", đang lưu "
                            + MirrorWriter.plain(state.auxSum()) + "/"
                            + state.auxCount() + ", gương "
                            + MirrorWriter.plain(mirror),
                    "auto_repaired", actor.userId()));
        }
        Instant finished = Instant.now();
        MovementEngine.closeRun(conn, runId, parentIds.size(),
                findings.size(), finished);
        return new MovementApi.ReconciliationRun(runId,
                MovementApi.ScopeKind.ROLLUP, typeKey, fieldKey, "done",
                null, parentIds.size(), findings, started, finished);
    }

    private List<UUID> parentIdsOfType(Connection conn, ActorContext actor,
                                       String typeKey) throws SQLException {
        List<UUID> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id FROM record_instance WHERE tenant_id = ? "
                        + "AND type_key = ? AND deleted_at IS NULL "
                        + "ORDER BY id")) {
            ps.setString(1, actor.tenantId());
            ps.setString(2, typeKey);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getObject(1, UUID.class));
                }
            }
        }
        return out;
    }
}
