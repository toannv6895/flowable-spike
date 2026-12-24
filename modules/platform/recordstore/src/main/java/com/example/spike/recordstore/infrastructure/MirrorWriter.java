package com.example.spike.recordstore.infrastructure;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.ChangeLogEntry;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.domain.DataNormalizer;
import com.example.spike.recordstore.domain.DefinitionSnapshot;

/**
 * Ghi gương vật chất hoá (số dư/rollup) vào {@code data} JSONB +
 * slot promotion trong cùng giao dịch với state, tăng
 * {@code row_version} một lần cho mỗi đích trong một lần ghi và
 * ghi change log. Computed đọc gương của chính bản ghi được tính
 * lại trong cùng lần ghi để không lệch một nhịp.
 */
final class MirrorWriter {

    private MirrorWriter() {
    }

    static String plain(BigDecimal value) {
        return value == null ? null
                : value.stripTrailingZeros().toPlainString();
    }

    static BigDecimal decimalOf(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        try {
            return new BigDecimal(value.toString().trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Áp các giá trị gương lên một đích đã khoá hàng. Giá trị null
     * = xoá trường khỏi data (avg/min/max rỗng). Không đổi gì thì
     * không tăng row_version, không change log.
     *
     * @return true nếu gương thật sự đổi
     */
    static boolean apply(JdbcRecordStore store, Connection conn,
                         ActorContext actor, DefinitionSnapshot def,
                         UUID targetId,
                         Map<String, BigDecimal> values)
            throws SQLException {
        JdbcRecordStore.Row row = store.loadRow(conn, targetId, true);
        if (row == null || !row.tenantId().equals(actor.tenantId())) {
            throw JdbcRecordStore.notFound();
        }
        Map<String, Object> before = store.parseData(row.dataJson());
        Map<String, Object> data = new LinkedHashMap<>(before);
        for (Map.Entry<String, BigDecimal> entry : values.entrySet()) {
            if (entry.getValue() == null) {
                data.remove(entry.getKey());
            } else {
                data.put(entry.getKey(), plain(entry.getValue()));
            }
        }
        // Computed của chính bản ghi có thể đọc gương vừa đổi.
        if (def.fields().stream().anyMatch(FieldDef::computed)) {
            store.computed().requireEngineIfNeeded(def);
            Map<String, List<Map<String, Object>>> children =
                    store.loadChildCollections(conn, actor, def, targetId);
            Map<String, Object> computedValues =
                    store.computed().compute(def, data, children, actor);
            for (FieldDef field : def.fields()) {
                if (!field.computed()) {
                    continue;
                }
                Object value = computedValues.get(field.name());
                Object normalized = DataNormalizer.normalizeValue(field,
                        value);
                if (normalized == null) {
                    data.remove(field.name());
                } else {
                    data.put(field.name(), normalized);
                }
            }
        }
        List<String> changed = JdbcRecordStore.changedFields(before, data);
        if (changed.isEmpty()) {
            return false;
        }
        Map<String, PromotionRegistry.Slot> slots =
                store.registry().slots(conn, actor.tenantId(),
                        def.typeKey());
        List<String> slotColumns = new ArrayList<>();
        List<Object> slotValues = new ArrayList<>();
        store.collectSlotValues(def, slots, data, slotColumns, slotValues);
        StringBuilder sql = new StringBuilder(
                "UPDATE record_instance SET data = ?::jsonb, "
                        + "row_version = row_version + 1, updated_at = ?, "
                        + "updated_by = ?");
        for (String column : slotColumns) {
            sql.append(", ").append(column).append(" = ?");
        }
        sql.append(" WHERE id = ? AND tenant_id = ? AND row_version = ?");
        Instant now = Instant.now();
        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            int i = 1;
            ps.setString(i++, store.serializeChecked(data));
            ps.setObject(i++, OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
            ps.setString(i++, actor.userId());
            for (Object value : slotValues) {
                ps.setObject(i++, value);
            }
            ps.setObject(i++, targetId);
            ps.setString(i++, actor.tenantId());
            ps.setLong(i, row.rowVersion());
            if (ps.executeUpdate() != 1) {
                throw new RecordStoreException(
                        ErrorCodes.VERSION_CONFLICT,
                        "Bản ghi đã thay đổi, nạp lại rồi thử lại");
            }
        }
        store.writeChangeLog(conn, actor, def, targetId,
                ChangeLogEntry.Op.UPDATED, changed, before, data, now);
        return true;
    }
}
