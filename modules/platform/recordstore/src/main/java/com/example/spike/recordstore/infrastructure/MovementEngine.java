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
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.MovementApi;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.recordstore.domain.DefinitionSnapshot;
import com.example.spike.recordstore.domain.ExecutionBinding;
import com.example.spike.recordstore.domain.RecordIds;

/**
 * Giao thức ghi biến động chống đua/âm (GĐ3): tiền-khoá hàng đích
 * theo id tăng dần rồi hàng {@code record_balance_state} theo
 * (đích, trường), guard đánh giá dưới khoá, cập nhật có điều kiện
 * biên cứng trong mệnh đề WHERE, CHECK DB là lưới thứ ba, dòng
 * {@code record_movement} chỉ-ghi-thêm + gương cùng giao dịch.
 * Đọc-kiểm tra-ghi không khoá bị cấm: hai phiếu cùng trừ trên một
 * số dư tuần tự hoá đúng điểm tranh chấp, số dư khác nhau song song.
 */
final class MovementEngine {

    static final int MAX_MOVEMENTS_PER_CALL = 500;

    private final JdbcRecordStore store;

    MovementEngine(JdbcRecordStore store) {
        this.store = store;
    }

    /** Lệnh nội bộ: kèm liên kết đảo ngược + chính sách guard đảo. */
    private record Internal(MovementApi.AppendCommand command,
                            UUID reversalOf, boolean reversal) {
    }

    private static final class BalanceState {
        BigDecimal balance;
        BigDecimal minBalance;
        BigDecimal maxBalance;
        Long lastSeq;

        BalanceState(BigDecimal balance, BigDecimal min, BigDecimal max,
                     Long lastSeq) {
            this.balance = balance;
            this.minBalance = min;
            this.maxBalance = max;
            this.lastSeq = lastSeq;
        }
    }

    // ---- Khởi tạo state khi tạo đích ----

    void initState(Connection conn, ActorContext actor,
                   DefinitionSnapshot def, UUID targetId)
            throws SQLException {
        for (FieldDef field : def.fields()) {
            if (!field.hasMovement()) {
                continue;
            }
            insertStateIfAbsent(conn, actor, def, targetId, field);
        }
    }

    private void insertStateIfAbsent(Connection conn, ActorContext actor,
                                     DefinitionSnapshot def, UUID targetId,
                                     FieldDef field) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO record_balance_state (tenant_id, "
                        + "target_record_id, target_type_key, field_key, "
                        + "balance, min_balance, max_balance, updated_at) "
                        + "VALUES (?, ?, ?, ?, 0, ?, ?, ?) "
                        + "ON CONFLICT (tenant_id, target_record_id, "
                        + "field_key) DO NOTHING")) {
            ps.setString(1, actor.tenantId());
            ps.setObject(2, targetId);
            ps.setString(3, def.typeKey());
            ps.setString(4, field.name());
            ps.setObject(5, decimalOrNull(field.movement().minBalance()));
            ps.setObject(6, decimalOrNull(field.movement().maxBalance()));
            ps.setObject(7, OffsetDateTime.now(ZoneOffset.UTC));
            ps.executeUpdate();
        }
    }

    static BigDecimal decimalOrNull(String text) {
        return text == null || text.isBlank() ? null
                : new BigDecimal(text.trim());
    }

    // ---- Ghi biến động đa đích nguyên tử ----

    List<MovementApi.MovementResult> append(
            Connection conn, ActorContext actor,
            List<MovementApi.AppendCommand> commands) throws SQLException {
        List<Internal> internal = new ArrayList<>();
        for (MovementApi.AppendCommand command : commands) {
            if (command.kind() == MovementApi.Kind.REVERSAL) {
                throw new RecordStoreException(
                        ErrorCodes.VALIDATION_FAILED,
                        "Dòng đảo ngược chỉ sinh qua reverseMovementsOf/"
                                + "reverseMovement, không ghi trực tiếp");
            }
            internal.add(new Internal(command, null, false));
        }
        return applyAll(conn, actor, internal);
    }

    private List<MovementApi.MovementResult> applyAll(
            Connection conn, ActorContext actor, List<Internal> commands)
            throws SQLException {
        if (commands.isEmpty()) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "Danh sách biến động trống");
        }
        if (commands.size() > MAX_MOVEMENTS_PER_CALL) {
            throw new RecordStoreException(
                    ErrorCodes.ACTION_GOVERNOR_LIMIT,
                    "Số biến động " + commands.size() + " vượt trần "
                            + MAX_MOVEMENTS_PER_CALL);
        }
        // 1) Tiền-khoá hàng đích theo id tăng dần (thứ tự toàn cục).
        List<UUID> targetIds = commands.stream()
                .map(c -> c.command().targetId()).distinct().sorted()
                .toList();
        Map<UUID, JdbcRecordStore.Row> targets = new LinkedHashMap<>();
        Map<UUID, DefinitionSnapshot> defs = new LinkedHashMap<>();
        for (UUID targetId : targetIds) {
            JdbcRecordStore.Row row = store.loadRow(conn, targetId, true);
            if (row == null || !row.tenantId().equals(actor.tenantId())
                    || row.deletedAt() != null) {
                throw targetNotFound();
            }
            targets.put(targetId, row);
            DefinitionSnapshot def = store.shapeDefinition(conn, actor, row);
            try {
                store.requireAllowedLatest(conn, actor, row.typeKey(), def);
            } catch (RecordStoreException e) {
                throw targetNotFound();
            }
            defs.put(targetId, def);
        }
        // 2) Kiểm trường + sinh state lười, rồi khoá state theo
        // (đích, trường) chuẩn hoá.
        record StateKey(UUID targetId, String fieldKey) {
        }
        List<StateKey> stateKeys = new ArrayList<>();
        for (Internal internal : commands) {
            MovementApi.AppendCommand command = internal.command();
            JdbcRecordStore.Row row = targets.get(command.targetId());
            if (command.targetTypeKey() != null
                    && !command.targetTypeKey().equals(row.typeKey())) {
                throw targetNotFound();
            }
            FieldDef field = defs.get(command.targetId())
                    .field(command.fieldKey());
            if (field == null || !field.hasMovement()) {
                throw new RecordStoreException(
                        ErrorCodes.VALIDATION_FAILED,
                        "Trường " + command.fieldKey()
                                + " không phải trường biến động của loại "
                                + row.typeKey());
            }
            StateKey key = new StateKey(command.targetId(),
                    command.fieldKey());
            if (!stateKeys.contains(key)) {
                stateKeys.add(key);
                insertStateIfAbsent(conn, actor,
                        defs.get(command.targetId()), command.targetId(),
                        field);
            }
        }
        stateKeys.sort(Comparator.comparing(StateKey::targetId)
                .thenComparing(StateKey::fieldKey));
        Map<StateKey, BalanceState> states = new LinkedHashMap<>();
        for (StateKey key : stateKeys) {
            states.put(key, lockState(conn, actor, key.targetId(),
                    key.fieldKey()));
            syncBoundsSnapshot(conn, actor, key.targetId(), key.fieldKey(),
                    defs.get(key.targetId()).field(key.fieldKey()),
                    states.get(key));
        }
        // 2b) Đảo ngược: kiểm lại dưới khoá đích/state — dòng gốc đã
        // bị đảo bởi giao dịch thắng đua thì dừng sạch tại đây với
        // ALREADY_REVERSED, không ghi một phần rồi mới chạm unique
        // uq_record_movement_one_reversal giữa chừng (QA F2). Unique
        // DB vẫn là trọng tài cuối, ánh xạ theo tên constraint.
        for (Internal internal : commands) {
            if (internal.reversalOf() != null
                    && alreadyReversed(conn, internal.reversalOf())) {
                throw new RecordStoreException(
                        ErrorCodes.ALREADY_REVERSED,
                        "Biến động gốc đã bị đảo ngược, không đảo lần hai");
            }
        }
        // 3) Nguồn chứng từ phải cùng tenant (không oracle tenant khác).
        for (Internal internal : commands) {
            UUID sourceId = internal.command().sourceRecordId();
            if (sourceId != null) {
                JdbcRecordStore.Row source = store.loadRow(conn, sourceId,
                        false);
                if (source == null
                        || !source.tenantId().equals(actor.tenantId())) {
                    throw targetNotFound();
                }
            }
        }
        // 4) Áp tuần tự theo thứ tự lệnh (guard thấy số dư đã cập
        // nhật trong giao dịch: ca 6+6 trên tồn 10 chặn ở dòng hai).
        List<MovementApi.MovementResult> results = new ArrayList<>();
        Map<UUID, Map<String, BigDecimal>> mirrors = new LinkedHashMap<>();
        for (Internal internal : commands) {
            MovementApi.AppendCommand command = internal.command();
            StateKey key = new StateKey(command.targetId(),
                    command.fieldKey());
            BalanceState state = states.get(key);
            DefinitionSnapshot def = defs.get(command.targetId());
            FieldDef field = def.field(command.fieldKey());
            MovementApi.MovementResult result = applyOne(conn, actor,
                    internal, def, field, targets.get(command.targetId()),
                    state);
            results.add(result);
            mirrors.computeIfAbsent(command.targetId(),
                    k -> new LinkedHashMap<>())
                    .put(command.fieldKey(), state.balance);
        }
        // 5) Gương một lần cho mỗi đích, cùng giao dịch.
        for (Map.Entry<UUID, Map<String, BigDecimal>> entry
                : mirrors.entrySet()) {
            MirrorWriter.apply(store, conn, actor,
                    defs.get(entry.getKey()), entry.getKey(),
                    entry.getValue());
        }
        return results;
    }

    private MovementApi.MovementResult applyOne(
            Connection conn, ActorContext actor, Internal internal,
            DefinitionSnapshot def, FieldDef field,
            JdbcRecordStore.Row target, BalanceState state)
            throws SQLException {
        MovementApi.AppendCommand command = internal.command();
        BigDecimal delta = command.delta();
        if (delta == null || delta.compareTo(BigDecimal.ZERO) == 0) {
            throw new RecordStoreException(ErrorCodes.MOVEMENT_DELTA_ZERO,
                    "Biến động trường " + field.name()
                            + " có delta bằng 0: biến động 0 là nhiễu audit, "
                            + "không ghi");
        }
        int scale = field.movement().effectiveScale();
        if (scale >= 0
                && delta.stripTrailingZeros().scale() > scale) {
            throw new RecordStoreException(
                    ErrorCodes.MOVEMENT_SCALE_EXCEEDED,
                    "Delta " + MirrorWriter.plain(delta) + " của trường "
                            + field.name() + " vượt scale khai báo " + scale
                            + ", không làm tròn ngầm");
        }
        BigDecimal before = state.balance;
        BigDecimal after = before.add(delta);
        if (after.precision() - after.scale() > 28) {
            throw new RecordStoreException(ErrorCodes.BALANCE_OVERFLOW,
                    "Số dư trường " + field.name() + " tràn giới hạn lưu trữ");
        }
        MovementApi.Kind kind = command.kind() == null
                ? MovementApi.Kind.NORMAL : command.kind();
        if (kind == MovementApi.Kind.OPENING) {
            if (before.compareTo(BigDecimal.ZERO) != 0
                    || movementCount(conn, actor, command.targetId(),
                            field.name()) > 0) {
                throw new RecordStoreException(ErrorCodes.OPENING_NOT_FIRST,
                        "Biến động mở đầu của trường " + field.name()
                                + " phải là dòng đầu tiên của chuỗi số dư");
            }
        }
        if (kind == MovementApi.Kind.ADJUSTMENT
                && (command.reason() == null
                        || command.reason().isBlank())) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "Biến động điều chỉnh trường " + field.name()
                            + " bắt buộc có lý do");
        }
        // Guard biểu thức dưới khoá; biên cứng kiểm riêng và không
        // override được.
        boolean guardOverrideUsed = false;
        String guard = field.movement().guard();
        if (guard != null && !guard.isBlank()) {
            Map<String, Object> targetData =
                    store.parseData(target.dataJson());
            targetData.put(field.name(), MirrorWriter.plain(before));
            boolean passes = store.computed().evaluateBalanceGuard(guard,
                    def, targetData, before, delta, actor);
            if (!passes) {
                guardOverrideUsed = requireOverride(actor, field, command,
                        internal.reversal());
                if (!guardOverrideUsed) {
                    throw guardViolated(field, before, delta, after);
                }
            }
        }
        if ((state.minBalance != null
                && after.compareTo(state.minBalance) < 0)
                || (state.maxBalance != null
                        && after.compareTo(state.maxBalance) > 0)) {
            throw guardViolated(field, before, delta, after);
        }
        // Cập nhật có điều kiện: biên nằm trong WHERE là lưới độc
        // lập với khoá; CHECK trên hàng là lưới thứ ba.
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE record_balance_state SET balance = balance + ?, "
                        + "version = version + 1, updated_at = ? "
                        + "WHERE tenant_id = ? AND target_record_id = ? "
                        + "AND field_key = ? "
                        + "AND (min_balance IS NULL "
                        + "OR balance + ? >= min_balance) "
                        + "AND (max_balance IS NULL "
                        + "OR balance + ? <= max_balance)")) {
            ps.setObject(1, delta);
            ps.setObject(2, OffsetDateTime.now(ZoneOffset.UTC));
            ps.setString(3, actor.tenantId());
            ps.setObject(4, command.targetId());
            ps.setString(5, field.name());
            ps.setObject(6, delta);
            ps.setObject(7, delta);
            if (ps.executeUpdate() != 1) {
                throw guardViolated(field, before, delta, after);
            }
        }
        UUID movementId = RecordIds.newUuidV7();
        long seq;
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO record_movement (id, tenant_id, "
                        + "target_record_id, target_type_key, field_key, "
                        + "delta, balance_before, balance_after, kind, "
                        + "source_record_id, source_type_key, action_key, "
                        + "action_version, execution_id, step_index, "
                        + "step_ordinal, reversal_of, guard_override, "
                        + "reason, actor_id, source, effective_at, "
                        + "created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, "
                        + "?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "RETURNING seq")) {
            int i = 1;
            ps.setObject(i++, movementId);
            ps.setString(i++, actor.tenantId());
            ps.setObject(i++, command.targetId());
            ps.setString(i++, target.typeKey());
            ps.setString(i++, field.name());
            ps.setObject(i++, delta);
            ps.setObject(i++, before);
            ps.setObject(i++, after);
            ps.setString(i++, kind.name());
            ps.setObject(i++, command.sourceRecordId());
            ps.setString(i++, command.sourceTypeKey());
            ps.setString(i++, command.actionKey());
            ps.setObject(i++, command.actionVersion());
            ps.setObject(i++, ExecutionBinding.current());
            ps.setObject(i++, command.stepIndex());
            ps.setObject(i++, command.stepOrdinal());
            ps.setObject(i++, internal.reversalOf());
            ps.setBoolean(i++, guardOverrideUsed);
            ps.setString(i++, command.reason());
            ps.setString(i++, actor.userId());
            ps.setString(i++, actor.source().name().toLowerCase());
            ps.setObject(i++, command.effectiveAt() == null ? null
                    : OffsetDateTime.ofInstant(command.effectiveAt(),
                            ZoneOffset.UTC));
            ps.setObject(i, OffsetDateTime.now(ZoneOffset.UTC));
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                seq = rs.getLong(1);
            }
        } catch (SQLException e) {
            if ("23505".equals(e.getSQLState()) && e.getMessage() != null
                    && e.getMessage()
                            .contains("uq_record_movement_one_reversal")) {
                throw new RecordStoreException(ErrorCodes.ALREADY_REVERSED,
                        "Biến động gốc đã bị đảo ngược, không đảo lần hai");
            }
            if ("23505".equals(e.getSQLState()) && e.getMessage() != null
                    && e.getMessage()
                            .contains("uq_record_movement_one_opening")) {
                throw new RecordStoreException(ErrorCodes.OPENING_NOT_FIRST,
                        "Số dư trường " + field.name()
                                + " đã có biến động mở đầu");
            }
            throw e;
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE record_balance_state SET last_movement_seq = ? "
                        + "WHERE tenant_id = ? AND target_record_id = ? "
                        + "AND field_key = ?")) {
            ps.setLong(1, seq);
            ps.setString(2, actor.tenantId());
            ps.setObject(3, command.targetId());
            ps.setString(4, field.name());
            ps.executeUpdate();
        }
        state.balance = after;
        state.lastSeq = seq;
        // GĐ4: sự kiện biến động cùng giao dịch với dòng biến
        // động; rollback sau bước này (guard bước sau, assert
        // hành động) xoá cả hai, không sự kiện ma.
        store.outboxWriter().writeMovementEvent(conn, actor, def,
                command.targetId(),
                new EventOutboxWriter.MovementEvent(movementId, seq,
                        field.name(), delta, before, after, kind.name(),
                        command.sourceRecordId(),
                        command.sourceTypeKey(), command.actionKey(),
                        command.actionVersion(), command.stepIndex(),
                        command.stepOrdinal(), internal.reversalOf(),
                        guardOverrideUsed, command.effectiveAt()),
                Instant.now());
        return new MovementApi.MovementResult(movementId, seq,
                target.typeKey(), command.targetId(), field.name(), delta,
                before, after, kind, internal.reversalOf());
    }

    /**
     * Override guard chỉ khi đủ ba điều kiện: trường khai
     * allowGuardOverride, actor thuộc nhóm đó (hoặc admin), lệnh
     * khai override kèm lý do. Đảo ngược còn cần chính sách trường
     * enforceWithOverride. Thiếu bất kỳ điều kiện nào mà vẫn xin
     * override = GUARD_OVERRIDE_FORBIDDEN; không xin = guard chặn.
     */
    private boolean requireOverride(ActorContext actor, FieldDef field,
                                    MovementApi.AppendCommand command,
                                    boolean reversal) {
        if (!command.guardOverride()) {
            return false;
        }
        String permission = field.movement().allowGuardOverride();
        boolean allowed = permission != null && !permission.isBlank()
                && (actor.groups().contains(permission)
                        || actor.groups().contains(
                                DefinitionSnapshot.ADMIN_GROUP))
                && command.reason() != null
                && !command.reason().isBlank()
                && (!reversal || field.movement().overrideOnReversal());
        if (!allowed) {
            throw new RecordStoreException(
                    ErrorCodes.GUARD_OVERRIDE_FORBIDDEN,
                    "Không được vượt guard trường " + field.name()
                            + ": cần khai quyền vượt guard, thuộc nhóm đó "
                            + "và lý do không rỗng"
                            + (reversal
                                    ? ", chính sách đảo ngược cho phép" : ""));
        }
        return true;
    }

    private RecordStoreException guardViolated(FieldDef field,
                                               BigDecimal before,
                                               BigDecimal delta,
                                               BigDecimal after) {
        String template = field.movement().guardMessage();
        String message;
        if (template != null && !template.isBlank()) {
            message = template
                    .replace("{balanceBefore}", MirrorWriter.plain(before))
                    .replace("{balanceAfter}", MirrorWriter.plain(after))
                    .replace("{delta}", MirrorWriter.plain(delta))
                    .replace("{deltaAbs}",
                            MirrorWriter.plain(delta.abs()))
                    .replace("{field}", field.name());
        } else {
            message = "Số dư trường " + field.name() + " hiện "
                    + MirrorWriter.plain(before) + ", biến động "
                    + MirrorWriter.plain(delta) + " đưa về "
                    + MirrorWriter.plain(after)
                    + " vi phạm điều kiện số dư";
            if (field.movement().minBalance() != null) {
                message += " (tối thiểu "
                        + field.movement().minBalance() + ")";
            }
            if (field.movement().maxBalance() != null) {
                message += " (tối đa " + field.movement().maxBalance()
                        + ")";
            }
        }
        return new RecordStoreException(ErrorCodes.BALANCE_GUARD_VIOLATED,
                message);
    }

    private static RecordStoreException targetNotFound() {
        return new RecordStoreException(
                ErrorCodes.MOVEMENT_TARGET_NOT_FOUND,
                "Không tìm thấy bản ghi đích của biến động");
    }

    private BalanceState lockState(Connection conn, ActorContext actor,
                                   UUID targetId, String fieldKey)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT balance, min_balance, max_balance, "
                        + "last_movement_seq FROM record_balance_state "
                        + "WHERE tenant_id = ? AND target_record_id = ? "
                        + "AND field_key = ? FOR UPDATE")) {
            ps.setString(1, actor.tenantId());
            ps.setObject(2, targetId);
            ps.setString(3, fieldKey);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new RecordStoreException(
                            JdbcRecordStore.STORE_ERROR,
                            "Thiếu hàng trạng thái số dư");
                }
                BigDecimal balance = rs.getBigDecimal(1);
                BigDecimal min = rs.getBigDecimal(2);
                BigDecimal max = rs.getBigDecimal(3);
                long lastSeq = rs.getLong(4);
                boolean lastSeqNull = rs.wasNull();
                return new BalanceState(balance, min, max,
                        lastSeqNull ? null : lastSeq);
            }
        }
    }

    /**
     * Snapshot biên trên hàng state đồng bộ theo định nghĩa hiện
     * hành khi nới biên (additive); siết biên khi đã có biến động
     * bị validator chặn ở publish nên ở đây không gặp số dư ngoài
     * biên mới — nếu gặp, CHECK sẽ chặn và lỗi lộ rõ.
     */
    private void syncBoundsSnapshot(Connection conn, ActorContext actor,
                                    UUID targetId, String fieldKey,
                                    FieldDef field, BalanceState state)
            throws SQLException {
        BigDecimal min = decimalOrNull(field.movement().minBalance());
        BigDecimal max = decimalOrNull(field.movement().maxBalance());
        if (equalNullable(min, state.minBalance)
                && equalNullable(max, state.maxBalance)) {
            return;
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE record_balance_state SET min_balance = ?, "
                        + "max_balance = ? WHERE tenant_id = ? "
                        + "AND target_record_id = ? AND field_key = ?")) {
            ps.setObject(1, min);
            ps.setObject(2, max);
            ps.setString(3, actor.tenantId());
            ps.setObject(4, targetId);
            ps.setString(5, fieldKey);
            ps.executeUpdate();
        }
        state.minBalance = min;
        state.maxBalance = max;
    }

    private static boolean equalNullable(BigDecimal a, BigDecimal b) {
        return a == null ? b == null
                : b != null && a.compareTo(b) == 0;
    }

    private boolean alreadyReversed(Connection conn, UUID movementId)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT 1 FROM record_movement WHERE reversal_of = ?")) {
            ps.setObject(1, movementId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private long movementCount(Connection conn, ActorContext actor,
                               UUID targetId, String fieldKey)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT count(*) FROM record_movement WHERE tenant_id = ? "
                        + "AND target_record_id = ? AND field_key = ?")) {
            ps.setString(1, actor.tenantId());
            ps.setObject(2, targetId);
            ps.setString(3, fieldKey);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    // ---- Đảo ngược ----

    List<MovementApi.MovementResult> reverseOf(Connection conn,
                                               ActorContext actor,
                                               MovementApi.ReverseCommand cmd)
            throws SQLException {
        JdbcRecordStore.Row source = store.loadRow(conn,
                cmd.sourceRecordId(), false);
        if (source == null
                || !source.tenantId().equals(actor.tenantId())) {
            throw targetNotFound();
        }
        List<OriginalMovement> originals = originalsOf(conn, actor,
                cmd.sourceRecordId());
        if (!originals.isEmpty()) {
            // Tiền-khoá chứng từ nguồn + mọi đích theo id tăng dần
            // rồi NẠP LẠI tập chưa đảo dưới khoá (QA F2): tập nạp
            // trước khoá có thể đã bị đảo một phần bởi giao dịch
            // thắng đua; ghi theo tập cũ sẽ chạm unique giữa chừng
            // hoặc đảo trùng. Ngữ nghĩa đảo phần còn lại: dòng đã
            // đảo riêng lẻ trước đó không bị đảo lại, phần còn lại
            // đảo tiếp — tuyên bố tường minh, xem tài liệu GĐ3.
            java.util.TreeSet<UUID> lockIds = new java.util.TreeSet<>();
            lockIds.add(cmd.sourceRecordId());
            for (OriginalMovement original : originals) {
                lockIds.add(original.targetId());
            }
            for (UUID lockId : lockIds) {
                JdbcRecordStore.Row locked = store.loadRow(conn, lockId,
                        true);
                if (locked == null
                        || !locked.tenantId().equals(actor.tenantId())) {
                    throw targetNotFound();
                }
            }
            originals = originalsOf(conn, actor, cmd.sourceRecordId());
        }
        if (originals.isEmpty()) {
            if (cmd.allowEmpty()) {
                return List.of();
            }
            long total = countBySource(conn, actor, cmd.sourceRecordId());
            if (total == 0) {
                throw new RecordStoreException(
                        ErrorCodes.NOTHING_TO_REVERSE,
                        "Chứng từ nguồn chưa có biến động nào để đảo ngược");
            }
            throw new RecordStoreException(ErrorCodes.ALREADY_REVERSED,
                    "Mọi biến động của chứng từ nguồn đã bị đảo ngược");
        }
        List<Internal> commands = new ArrayList<>();
        int ordinal = 0;
        for (OriginalMovement original : originals) {
            commands.add(new Internal(new MovementApi.AppendCommand(
                    original.targetTypeKey(), original.targetId(),
                    original.fieldKey(), original.delta().negate(),
                    MovementApi.Kind.REVERSAL, cmd.sourceRecordId(),
                    source.typeKey(), cmd.actionKey(), cmd.actionVersion(),
                    cmd.stepIndex(), ordinal++, cmd.reason(),
                    cmd.guardOverride(), null),
                    original.id(), true));
        }
        return applyAll(conn, actor, commands);
    }

    MovementApi.MovementResult reverseOne(Connection conn,
                                          ActorContext actor,
                                          UUID movementId, String reason,
                                          boolean guardOverride)
            throws SQLException {
        OriginalMovement original = null;
        String kind = null;
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, target_record_id, target_type_key, field_key, "
                        + "delta, kind, source_record_id, source_type_key "
                        + "FROM record_movement WHERE tenant_id = ? "
                        + "AND id = ?")) {
            ps.setString(1, actor.tenantId());
            ps.setObject(2, movementId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    original = new OriginalMovement(
                            rs.getObject(1, UUID.class),
                            rs.getObject(2, UUID.class), rs.getString(3),
                            rs.getString(4), rs.getBigDecimal(5));
                    kind = rs.getString(6);
                }
            }
        }
        if (original == null) {
            throw targetNotFound();
        }
        if ("REVERSAL".equals(kind)) {
            throw new RecordStoreException(ErrorCodes.REVERSAL_OF_REVERSAL,
                    "Không đảo ngược một dòng đảo ngược: chạy lại hành "
                            + "động gốc để sinh biến động mới");
        }
        if (reason == null || reason.isBlank()) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "Đảo một dòng biến động bắt buộc có lý do");
        }
        return applyAll(conn, actor, List.of(new Internal(
                new MovementApi.AppendCommand(original.targetTypeKey(),
                        original.targetId(), original.fieldKey(),
                        original.delta().negate(),
                        MovementApi.Kind.REVERSAL, null, null, null, null,
                        null, 0, reason, guardOverride, null),
                original.id(), true))).get(0);
    }

    private record OriginalMovement(UUID id, UUID targetId,
                                    String targetTypeKey, String fieldKey,
                                    BigDecimal delta) {
    }

    /** Biến động NORMAL chưa bị đảo của một nguồn, seq giảm dần. */
    private List<OriginalMovement> originalsOf(Connection conn,
                                               ActorContext actor,
                                               UUID sourceRecordId)
            throws SQLException {
        List<OriginalMovement> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT m.id, m.target_record_id, m.target_type_key, "
                        + "m.field_key, m.delta FROM record_movement m "
                        + "WHERE m.tenant_id = ? AND m.source_record_id = ? "
                        + "AND m.kind = 'NORMAL' AND NOT EXISTS ("
                        + "SELECT 1 FROM record_movement r "
                        + "WHERE r.reversal_of = m.id) ORDER BY m.seq DESC")) {
            ps.setString(1, actor.tenantId());
            ps.setObject(2, sourceRecordId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new OriginalMovement(
                            rs.getObject(1, UUID.class),
                            rs.getObject(2, UUID.class), rs.getString(3),
                            rs.getString(4), rs.getBigDecimal(5)));
                }
            }
        }
        return out;
    }

    private long countBySource(Connection conn, ActorContext actor,
                               UUID sourceRecordId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT count(*) FROM record_movement WHERE tenant_id = ? "
                        + "AND source_record_id = ? AND kind = 'NORMAL'")) {
            ps.setString(1, actor.tenantId());
            ps.setObject(2, sourceRecordId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    /** Chặn xoá: đích còn số dư / chứng từ còn biến động chưa đảo. */
    void requireDeletable(Connection conn, ActorContext actor,
                          JdbcRecordStore.Row row) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT field_key, balance FROM record_balance_state "
                        + "WHERE tenant_id = ? AND target_record_id = ? "
                        + "AND balance <> 0 ORDER BY field_key")) {
            ps.setString(1, actor.tenantId());
            ps.setObject(2, row.id());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    throw new RecordStoreException(
                            ErrorCodes.BALANCE_NOT_ZERO,
                            "Không xoá được: trường " + rs.getString(1)
                                    + " còn số dư "
                                    + MirrorWriter.plain(
                                            rs.getBigDecimal(2))
                                    + ", đảo ngược/điều chỉnh về 0 trước");
                }
            }
        }
        long unreversed = originalsOf(conn, actor, row.id()).size();
        if (unreversed > 0) {
            throw new RecordStoreException(
                    ErrorCodes.SOURCE_HAS_MOVEMENTS,
                    "Không xoá được: chứng từ còn " + unreversed
                            + " biến động chưa đảo ngược, huỷ bằng hành "
                            + "động đảo ngược thay vì xoá");
        }
    }

    // ---- Đọc lịch sử / số dư ----

    List<MovementApi.MovementEntry> history(Connection conn,
                                            ActorContext actor,
                                            String typeKey, UUID targetId,
                                            String fieldKey, Long beforeSeq,
                                            int limit) throws SQLException {
        JdbcRecordStore.Row row = store.loadRow(conn, targetId, false);
        if (row == null || !row.tenantId().equals(actor.tenantId())
                || !row.typeKey().equals(typeKey)
                || row.deletedAt() != null) {
            throw JdbcRecordStore.notFound();
        }
        DefinitionSnapshot def = store.shapeDefinition(conn, actor, row);
        store.requireAllowedLatest(conn, actor, typeKey, def);
        int capped = limit <= 0 ? 50 : Math.min(limit, 200);
        StringBuilder sql = new StringBuilder(
                "SELECT m.id, m.seq, m.field_key, m.delta, "
                        + "m.balance_before, m.balance_after, m.kind, "
                        + "m.source_record_id, m.source_type_key, "
                        + "m.action_key, m.actor_id, m.reason, "
                        + "m.guard_override, m.reversal_of, r.id, "
                        + "m.effective_at, m.created_at "
                        + "FROM record_movement m LEFT JOIN record_movement r "
                        + "ON r.reversal_of = m.id "
                        + "WHERE m.tenant_id = ? "
                        + "AND m.target_record_id = ?");
        List<Object> params = new ArrayList<>(
                List.of(actor.tenantId(), targetId));
        if (fieldKey != null && !fieldKey.isBlank()) {
            sql.append(" AND m.field_key = ?");
            params.add(fieldKey);
        }
        if (beforeSeq != null) {
            sql.append(" AND m.seq < ?");
            params.add(beforeSeq);
        }
        sql.append(" ORDER BY m.seq DESC LIMIT ?");
        params.add(capped);
        List<MovementApi.MovementEntry> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                ps.setObject(i + 1, params.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new MovementApi.MovementEntry(
                            rs.getObject(1, UUID.class), rs.getLong(2),
                            rs.getString(3), rs.getBigDecimal(4),
                            rs.getBigDecimal(5), rs.getBigDecimal(6),
                            MovementApi.Kind.valueOf(rs.getString(7)),
                            rs.getObject(8, UUID.class), rs.getString(9),
                            rs.getString(10), rs.getString(11),
                            rs.getString(12), rs.getBoolean(13),
                            rs.getObject(14, UUID.class),
                            rs.getObject(15, UUID.class),
                            instantOrNull(rs, 16), instantOrNull(rs, 17)));
                }
            }
        }
        return out;
    }

    List<MovementApi.BalanceView> balances(Connection conn,
                                           ActorContext actor,
                                           String typeKey, UUID targetId)
            throws SQLException {
        JdbcRecordStore.Row row = store.loadRow(conn, targetId, false);
        if (row == null || !row.tenantId().equals(actor.tenantId())
                || !row.typeKey().equals(typeKey)
                || row.deletedAt() != null) {
            throw JdbcRecordStore.notFound();
        }
        DefinitionSnapshot def = store.shapeDefinition(conn, actor, row);
        store.requireAllowedLatest(conn, actor, typeKey, def);
        Map<String, Object> data = store.parseData(row.dataJson());
        List<MovementApi.BalanceView> out = new ArrayList<>();
        for (FieldDef field : def.fields()) {
            if (!field.hasMovement()) {
                continue;
            }
            BigDecimal balance = null;
            Long lastSeq = null;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT balance, last_movement_seq "
                            + "FROM record_balance_state WHERE tenant_id = ? "
                            + "AND target_record_id = ? AND field_key = ?")) {
                ps.setString(1, actor.tenantId());
                ps.setObject(2, targetId);
                ps.setString(3, field.name());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        balance = rs.getBigDecimal(1);
                        long seq = rs.getLong(2);
                        lastSeq = rs.wasNull() ? null : seq;
                    }
                }
            }
            BigDecimal sum = BigDecimal.ZERO;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COALESCE(sum(delta), 0) FROM record_movement "
                            + "WHERE tenant_id = ? AND target_record_id = ? "
                            + "AND field_key = ?")) {
                ps.setString(1, actor.tenantId());
                ps.setObject(2, targetId);
                ps.setString(3, field.name());
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    sum = rs.getBigDecimal(1);
                }
            }
            out.add(new MovementApi.BalanceView(field.name(), balance, sum,
                    MirrorWriter.decimalOf(data.get(field.name())),
                    lastSeq));
        }
        return out;
    }

    private static Instant instantOrNull(ResultSet rs, int index)
            throws SQLException {
        OffsetDateTime value = rs.getObject(index, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    // ---- Đối soát số dư vs tổng delta ----

    MovementApi.ReconciliationRun reconcile(Connection conn,
                                            ActorContext actor,
                                            String typeKey, String fieldKey)
            throws SQLException {
        DefinitionSnapshot def = store.requireDefinition(conn, actor,
                typeKey);
        FieldDef field = def.field(fieldKey);
        if (field == null || !field.hasMovement()) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "Trường " + fieldKey
                            + " không phải trường biến động của loại "
                            + typeKey);
        }
        UUID runId = RecordIds.newUuidV7();
        Instant started = Instant.now();
        long watermark = 0;
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COALESCE(max(seq), 0) FROM record_movement "
                        + "WHERE tenant_id = ?")) {
            ps.setString(1, actor.tenantId());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                watermark = rs.getLong(1);
            }
        }
        insertRun(conn, actor, runId, "movement", typeKey, fieldKey,
                watermark, started);
        // Khoá mọi hàng state của phạm vi: ghi biến động chờ ở khoá
        // state nên tổng delta/state/gương đọc nhất quán, không lệch
        // giả do ghi song song.
        Map<UUID, BalanceState> states = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT target_record_id, balance, min_balance, "
                        + "max_balance, last_movement_seq "
                        + "FROM record_balance_state WHERE tenant_id = ? "
                        + "AND target_type_key = ? AND field_key = ? "
                        + "ORDER BY target_record_id FOR UPDATE")) {
            ps.setString(1, actor.tenantId());
            ps.setString(2, typeKey);
            ps.setString(3, fieldKey);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID targetId = rs.getObject(1, UUID.class);
                    BigDecimal balance = rs.getBigDecimal(2);
                    BigDecimal min = rs.getBigDecimal(3);
                    BigDecimal max = rs.getBigDecimal(4);
                    long seq = rs.getLong(5);
                    boolean seqNull = rs.wasNull();
                    states.put(targetId, new BalanceState(balance, min,
                            max, seqNull ? null : seq));
                }
            }
        }
        Map<UUID, BigDecimal> sums = new LinkedHashMap<>();
        Map<UUID, Long> lastSeqs = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT target_record_id, sum(delta), max(seq) "
                        + "FROM record_movement WHERE tenant_id = ? "
                        + "AND target_type_key = ? AND field_key = ? "
                        + "GROUP BY target_record_id")) {
            ps.setString(1, actor.tenantId());
            ps.setString(2, typeKey);
            ps.setString(3, fieldKey);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    sums.put(rs.getObject(1, UUID.class),
                            rs.getBigDecimal(2));
                    lastSeqs.put(rs.getObject(1, UUID.class),
                            rs.getLong(3));
                }
            }
        }
        Map<UUID, BigDecimal> mirrors = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, data->>? FROM record_instance "
                        + "WHERE tenant_id = ? AND type_key = ?")) {
            ps.setString(1, fieldKey);
            ps.setString(2, actor.tenantId());
            ps.setString(3, typeKey);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    mirrors.put(rs.getObject(1, UUID.class),
                            MirrorWriter.decimalOf(rs.getString(2)));
                }
            }
        }
        Set<UUID> targetIds = new java.util.TreeSet<>();
        targetIds.addAll(states.keySet());
        targetIds.addAll(sums.keySet());
        targetIds.addAll(mirrors.keySet());
        List<MovementApi.Finding> findings = new ArrayList<>();
        for (UUID targetId : targetIds) {
            BigDecimal sum = sums.getOrDefault(targetId, BigDecimal.ZERO);
            BalanceState state = states.get(targetId);
            BigDecimal mirror = mirrors.get(targetId);
            if (state == null) {
                if (sum.compareTo(BigDecimal.ZERO) != 0
                        || (mirror != null
                                && mirror.compareTo(BigDecimal.ZERO) != 0)) {
                    findings.add(insertFinding(conn, actor, runId,
                            "sum_vs_state", targetId, fieldKey, sum, null,
                            "Thiếu hàng trạng thái số dư, tổng delta "
                                    + MirrorWriter.plain(sum)
                                    + ", gương "
                                    + MirrorWriter.plain(mirror),
                            null, null));
                }
                continue;
            }
            if (sum.compareTo(state.balance) != 0) {
                findings.add(insertFinding(conn, actor, runId,
                        "sum_vs_state", targetId, fieldKey, sum,
                        state.balance,
                        "Tổng delta " + MirrorWriter.plain(sum)
                                + " khác số dư vật chất hoá "
                                + MirrorWriter.plain(state.balance),
                        null, null));
            }
            if (mirror == null
                    || mirror.compareTo(state.balance) != 0) {
                findings.add(insertFinding(conn, actor, runId,
                        "mirror_vs_state", targetId, fieldKey, state.balance,
                        mirror,
                        "Gương trong bản ghi "
                                + MirrorWriter.plain(mirror)
                                + " khác số dư vật chất hoá "
                                + MirrorWriter.plain(state.balance),
                        null, null));
            }
            Long expectedLast = lastSeqs.get(targetId);
            if (expectedLast != null
                    && !expectedLast.equals(state.lastSeq)) {
                findings.add(insertFinding(conn, actor, runId,
                        "chain_break", targetId, fieldKey, null, null,
                        "last_movement_seq đang lưu " + state.lastSeq
                                + ", dòng biến động cuối là seq "
                                + expectedLast,
                        null, null));
            }
            if ((state.minBalance != null
                    && state.balance.compareTo(state.minBalance) < 0)
                    || (state.maxBalance != null && state.balance
                            .compareTo(state.maxBalance) > 0)) {
                findings.add(insertFinding(conn, actor, runId, "bound",
                        targetId, fieldKey, null, state.balance,
                        "Số dư ngoài biên cứng ["
                                + MirrorWriter.plain(state.minBalance)
                                + ", "
                                + MirrorWriter.plain(state.maxBalance)
                                + "]",
                        null, null));
            }
        }
        findings.addAll(chainBreaks(conn, actor, runId, typeKey, fieldKey));
        findings.addAll(reversalDeltaBreaks(conn, actor, runId, typeKey,
                fieldKey));
        Instant finished = Instant.now();
        closeRun(conn, runId, targetIds.size(), findings.size(), finished);
        return new MovementApi.ReconciliationRun(runId,
                MovementApi.ScopeKind.MOVEMENT, typeKey, fieldKey, "done",
                watermark, targetIds.size(), findings, started, finished);
    }

    private List<MovementApi.Finding> chainBreaks(Connection conn,
                                                  ActorContext actor,
                                                  UUID runId, String typeKey,
                                                  String fieldKey)
            throws SQLException {
        List<MovementApi.Finding> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT target_record_id, seq, balance_before, prev_after "
                        + "FROM (SELECT target_record_id, seq, "
                        + "balance_before, lag(balance_after) OVER ("
                        + "PARTITION BY target_record_id ORDER BY seq) "
                        + "AS prev_after FROM record_movement "
                        + "WHERE tenant_id = ? AND target_type_key = ? "
                        + "AND field_key = ?) chain "
                        + "WHERE prev_after IS NOT NULL "
                        + "AND balance_before <> prev_after "
                        + "ORDER BY seq LIMIT 1000")) {
            ps.setString(1, actor.tenantId());
            ps.setString(2, typeKey);
            ps.setString(3, fieldKey);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(insertFinding(conn, actor, runId, "chain_break",
                            rs.getObject(1, UUID.class), fieldKey,
                            rs.getBigDecimal(4), rs.getBigDecimal(3),
                            "Chuỗi số dư đứt tại seq " + rs.getLong(2)
                                    + ": balance_before "
                                    + MirrorWriter.plain(
                                            rs.getBigDecimal(3))
                                    + " khác balance_after dòng trước "
                                    + MirrorWriter.plain(
                                            rs.getBigDecimal(4)),
                            null, null));
                }
            }
        }
        return out;
    }

    private List<MovementApi.Finding> reversalDeltaBreaks(
            Connection conn, ActorContext actor, UUID runId, String typeKey,
            String fieldKey) throws SQLException {
        List<MovementApi.Finding> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT r.target_record_id, r.seq, -o.delta, r.delta "
                        + "FROM record_movement r JOIN record_movement o "
                        + "ON o.id = r.reversal_of WHERE r.tenant_id = ? "
                        + "AND r.target_type_key = ? AND r.field_key = ? "
                        + "AND r.delta <> -o.delta ORDER BY r.seq "
                        + "LIMIT 1000")) {
            ps.setString(1, actor.tenantId());
            ps.setString(2, typeKey);
            ps.setString(3, fieldKey);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(insertFinding(conn, actor, runId,
                            "reversal_delta",
                            rs.getObject(1, UUID.class), fieldKey,
                            rs.getBigDecimal(3), rs.getBigDecimal(4),
                            "Dòng đảo seq " + rs.getLong(2)
                                    + " không phủ định đúng delta gốc",
                            null, null));
                }
            }
        }
        return out;
    }

    // ---- Sửa lệch ----

    MovementApi.Finding repair(Connection conn, ActorContext actor,
                               UUID findingId,
                               MovementApi.RepairResolution resolution,
                               String reason) throws SQLException {
        if (reason == null || reason.isBlank()) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "Sửa lệch đối soát bắt buộc có lý do");
        }
        MovementApi.Finding finding = loadFinding(conn, actor, findingId);
        if (finding == null) {
            throw JdbcRecordStore.notFound();
        }
        if (finding.resolution() != null) {
            throw new RecordStoreException(ErrorCodes.VERSION_CONFLICT,
                    "Finding đã được xử lý: " + finding.resolution());
        }
        JdbcRecordStore.Row target = store.loadRow(conn,
                finding.targetRecordId(), true);
        if (target == null
                || !target.tenantId().equals(actor.tenantId())) {
            throw JdbcRecordStore.notFound();
        }
        DefinitionSnapshot def = store.shapeDefinition(conn, actor, target);
        FieldDef field = def.field(finding.fieldKey());
        if (field == null || !field.hasMovement()) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "Finding không thuộc trường biến động");
        }
        insertStateIfAbsent(conn, actor, def, target.id(), field);
        BalanceState state = lockState(conn, actor, target.id(),
                field.name());
        // Kiểm lại finding DƯỚI khoá đích/state (QA F3): bản nạp
        // trước khoá có thể đã được sửa bởi giao dịch thắng đua;
        // tổng delta/số dư dùng để sửa luôn tính lại tại thời điểm
        // sửa dưới khoá (dưới đây), không dùng số snapshot của run
        // đối soát — biến động hợp lệ chen giữa run và lúc sửa
        // không bị ghi đè. CAS resolution IS NULL ở UPDATE cuối là
        // lưới thứ hai.
        MovementApi.Finding fresh = loadFinding(conn, actor, findingId);
        if (fresh == null) {
            throw JdbcRecordStore.notFound();
        }
        if (fresh.resolution() != null) {
            throw new RecordStoreException(ErrorCodes.VERSION_CONFLICT,
                    "Finding đã được xử lý: " + fresh.resolution());
        }
        if ("chain_break".equals(fresh.checkKind())
                || "reversal_delta".equals(fresh.checkKind())) {
            // Đứt chuỗi/dòng đảo sai delta là bằng chứng mất mát dữ
            // liệu: hai đường sửa thường sẽ che mất bằng chứng mà
            // chuỗi vẫn đứt. Đóng phải qua điều tra + run đối soát
            // lại, không sửa máy móc tại đây.
            throw new RecordStoreException(
                    ErrorCodes.VALIDATION_FAILED,
                    "Finding " + fresh.checkKind()
                            + " không đóng bằng sửa tin biến động/tin"
                            + " số dư: điều tra nguyên nhân rồi chạy"
                            + " đối soát lại");
        }
        BigDecimal sum = BigDecimal.ZERO;
        Long lastSeq = null;
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COALESCE(sum(delta), 0), max(seq) "
                        + "FROM record_movement WHERE tenant_id = ? "
                        + "AND target_record_id = ? AND field_key = ?")) {
            ps.setString(1, actor.tenantId());
            ps.setObject(2, target.id());
            ps.setString(3, field.name());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                sum = rs.getBigDecimal(1);
                long seq = rs.getLong(2);
                lastSeq = rs.wasNull() ? null : seq;
            }
        }
        String resolutionCode;
        if (resolution == MovementApi.RepairResolution.TRUST_MOVEMENTS) {
            // Tin biến động: đặt lại state/gương = tổng delta, không
            // sinh dòng movement.
            updateBalance(conn, actor, target.id(), field.name(), sum,
                    lastSeq);
            MirrorWriter.apply(store, conn, actor, def, target.id(),
                    Map.of(field.name(), sum));
            resolutionCode = "repaired_trust_movements";
        } else {
            // Tin số dư: ghi ADJUSTMENT để tổng khớp số dư, lịch sử
            // tự giải thích. Guard không áp cho sửa lệch vận hành,
            // biên cứng vẫn do CHECK giữ (số dư đang trong biên).
            BigDecimal delta = state.balance.subtract(sum);
            if (delta.compareTo(BigDecimal.ZERO) != 0) {
                UUID movementId = RecordIds.newUuidV7();
                long seq;
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO record_movement (id, tenant_id, "
                                + "target_record_id, target_type_key, "
                                + "field_key, delta, balance_before, "
                                + "balance_after, kind, reason, actor_id, "
                                + "source, created_at) VALUES (?, ?, ?, ?, "
                                + "?, ?, ?, ?, 'ADJUSTMENT', ?, ?, ?, ?) "
                                + "RETURNING seq")) {
                    int i = 1;
                    ps.setObject(i++, movementId);
                    ps.setString(i++, actor.tenantId());
                    ps.setObject(i++, target.id());
                    ps.setString(i++, target.typeKey());
                    ps.setString(i++, field.name());
                    ps.setObject(i++, delta);
                    ps.setObject(i++, sum);
                    ps.setObject(i++, state.balance);
                    ps.setString(i++, reason);
                    ps.setString(i++, actor.userId());
                    ps.setString(i++,
                            actor.source().name().toLowerCase());
                    ps.setObject(i, OffsetDateTime.now(ZoneOffset.UTC));
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        seq = rs.getLong(1);
                    }
                }
                updateBalance(conn, actor, target.id(), field.name(),
                        state.balance, seq);
                store.outboxWriter().writeMovementEvent(conn, actor,
                        def, target.id(),
                        new EventOutboxWriter.MovementEvent(movementId,
                                seq, field.name(), delta, sum,
                                state.balance, "ADJUSTMENT", null, null,
                                null, null, null, null, null, false,
                                null),
                        Instant.now());
            }
            MirrorWriter.apply(store, conn, actor, def, target.id(),
                    Map.of(field.name(), state.balance));
            resolutionCode = "repaired_trust_balance";
        }
        Instant now = Instant.now();
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE record_reconciliation_finding SET resolution = ?, "
                        + "resolved_by = ?, resolved_at = ? WHERE id = ? "
                        + "AND tenant_id = ? AND resolution IS NULL")) {
            ps.setString(1, resolutionCode);
            ps.setString(2, actor.userId());
            ps.setObject(3, OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
            ps.setObject(4, findingId);
            ps.setString(5, actor.tenantId());
            if (ps.executeUpdate() != 1) {
                throw new RecordStoreException(
                        ErrorCodes.VERSION_CONFLICT,
                        "Finding đã được xử lý đồng thời");
            }
        }
        return loadFinding(conn, actor, findingId);
    }

    private void updateBalance(Connection conn, ActorContext actor,
                               UUID targetId, String fieldKey,
                               BigDecimal balance, Long lastSeq)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE record_balance_state SET balance = ?, "
                        + "last_movement_seq = ?, version = version + 1, "
                        + "updated_at = ? WHERE tenant_id = ? "
                        + "AND target_record_id = ? AND field_key = ?")) {
            ps.setObject(1, balance);
            ps.setObject(2, lastSeq);
            ps.setObject(3, OffsetDateTime.now(ZoneOffset.UTC));
            ps.setString(4, actor.tenantId());
            ps.setObject(5, targetId);
            ps.setString(6, fieldKey);
            ps.executeUpdate();
        }
    }

    private MovementApi.Finding loadFinding(Connection conn,
                                            ActorContext actor,
                                            UUID findingId)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, run_id, check_kind, target_record_id, "
                        + "field_key, expected, actual, diff, detail, "
                        + "resolution, resolved_by, resolved_at, created_at "
                        + "FROM record_reconciliation_finding "
                        + "WHERE tenant_id = ? AND id = ?")) {
            ps.setString(1, actor.tenantId());
            ps.setObject(2, findingId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return new MovementApi.Finding(
                        rs.getObject(1, UUID.class),
                        rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getObject(4, UUID.class), rs.getString(5),
                        rs.getBigDecimal(6), rs.getBigDecimal(7),
                        rs.getBigDecimal(8), rs.getString(9),
                        rs.getString(10), rs.getString(11),
                        instantOrNull(rs, 12), instantOrNull(rs, 13));
            }
        }
    }

    // ---- Run/finding dùng chung với rollup ----

    static void insertRun(Connection conn, ActorContext actor, UUID runId,
                          String scopeKind, String typeKey, String fieldKey,
                          Long watermarkSeq, Instant started)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO record_reconciliation_run (id, tenant_id, "
                        + "scope_kind, type_key, field_key, status, "
                        + "watermark_seq, started_at, triggered_by) "
                        + "VALUES (?, ?, ?, ?, ?, 'running', ?, ?, ?)")) {
            ps.setObject(1, runId);
            ps.setString(2, actor.tenantId());
            ps.setString(3, scopeKind);
            ps.setString(4, typeKey);
            ps.setString(5, fieldKey);
            ps.setObject(6, watermarkSeq);
            ps.setObject(7, OffsetDateTime.ofInstant(started,
                    ZoneOffset.UTC));
            ps.setString(8, actor.userId());
            ps.executeUpdate();
        }
    }

    static void closeRun(Connection conn, UUID runId, long targetsChecked,
                         int findingsCount, Instant finished)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE record_reconciliation_run SET status = 'done', "
                        + "targets_checked = ?, findings_count = ?, "
                        + "finished_at = ? WHERE id = ?")) {
            ps.setLong(1, targetsChecked);
            ps.setInt(2, findingsCount);
            ps.setObject(3, OffsetDateTime.ofInstant(finished,
                    ZoneOffset.UTC));
            ps.setObject(4, runId);
            ps.executeUpdate();
        }
    }

    static MovementApi.Finding insertFinding(
            Connection conn, ActorContext actor, UUID runId,
            String checkKind, UUID targetId, String fieldKey,
            BigDecimal expected, BigDecimal actual, String detail,
            String resolution, String resolvedBy) throws SQLException {
        UUID findingId = RecordIds.newUuidV7();
        Instant now = Instant.now();
        BigDecimal diff = expected == null || actual == null ? null
                : actual.subtract(expected);
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO record_reconciliation_finding (id, run_id, "
                        + "tenant_id, target_record_id, field_key, "
                        + "check_kind, expected, actual, diff, detail, "
                        + "resolution, resolved_by, resolved_at, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            int i = 1;
            ps.setObject(i++, findingId);
            ps.setObject(i++, runId);
            ps.setString(i++, actor.tenantId());
            ps.setObject(i++, targetId);
            ps.setString(i++, fieldKey);
            ps.setString(i++, checkKind);
            ps.setObject(i++, expected);
            ps.setObject(i++, actual);
            ps.setObject(i++, diff);
            ps.setString(i++, detail == null ? "" : detail);
            ps.setString(i++, resolution);
            ps.setString(i++, resolvedBy);
            ps.setObject(i++, resolution == null ? null
                    : OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
            ps.setObject(i, OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
            ps.executeUpdate();
        }
        return new MovementApi.Finding(findingId, runId, checkKind, targetId,
                fieldKey, expected, actual, diff, detail, resolution,
                resolvedBy, resolution == null ? null : now, now);
    }

    java.util.Optional<RecordView> findByBusinessKey(
            Connection conn, ActorContext actor, String typeKey,
            String businessKey) throws SQLException {
        UUID id = null;
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id FROM record_instance WHERE tenant_id = ? "
                        + "AND type_key = ? AND business_key = ? "
                        + "AND deleted_at IS NULL")) {
            ps.setString(1, actor.tenantId());
            ps.setString(2, typeKey);
            ps.setString(3, businessKey);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    id = rs.getObject(1, UUID.class);
                }
            }
        }
        if (id == null) {
            return java.util.Optional.empty();
        }
        return store.get(actor, typeKey, id);
    }

    // ---- Đích create-or-get theo business_key ----

    /**
     * Tiền-khoá advisory mọi khoá create-or-get theo thứ tự chuẩn
     * hoá (loại, khoá) TRƯỚC mọi khoá hàng/state (QA F1): hai hành
     * động trộn đích theo khoá với đích có sẵn theo thứ tự bước
     * ngược nhau vẫn giành advisory cùng một thứ tự toàn cục nên
     * không deadlock cấu trúc. Chỉ khoá, không tạo bản ghi — bước
     * bị {@code when} bỏ qua không sinh hiệu ứng. Khoá advisory
     * giao dịch giữ tới commit/rollback, createOrGet giành lại
     * cùng khoá trong cùng giao dịch là reentrant.
     */
    void lockBusinessKeys(Connection conn, ActorContext actor,
                          List<MovementApi.CreateOrGetCommand> commands)
            throws SQLException {
        List<MovementApi.CreateOrGetCommand> sorted = commands.stream()
                .filter(c -> c.typeKey() != null
                        && c.businessKey() != null
                        && !c.businessKey().isBlank())
                .distinct()
                .sorted(Comparator
                        .comparing(MovementApi.CreateOrGetCommand::typeKey)
                        .thenComparing(
                                MovementApi.CreateOrGetCommand::businessKey))
                .toList();
        for (MovementApi.CreateOrGetCommand command : sorted) {
            advisoryLock(conn, actor, command.typeKey(),
                    command.businessKey());
        }
    }

    private void advisoryLock(Connection conn, ActorContext actor,
                              String typeKey, String businessKey)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT pg_advisory_xact_lock(hashtext(?))")) {
            ps.setString(1, "recordstore-create-or-get:" + actor.tenantId()
                    + ":" + typeKey + ":" + businessKey);
            ps.execute();
        }
    }

    RecordView createOrGet(Connection conn, ActorContext actor,
                           MovementApi.CreateOrGetCommand command)
            throws SQLException {
        if (command.businessKey() == null
                || command.businessKey().isBlank()) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "Đích theo khoá cần businessKey không rỗng");
        }
        // Khoá advisory theo (tenant, loại, khoá) tuần tự hoá đua tạo;
        // unique index business_key (tenant, loại, khoá) là lưới cuối.
        // Executor tiền-khoá mọi khoá theo thứ tự chuẩn hoá trước
        // pha khoá hàng (lockBusinessKeys); đường gọi trực tiếp một
        // khoá đơn lẻ giành tại đây.
        advisoryLock(conn, actor, command.typeKey(),
                command.businessKey());
        UUID existingId = null;
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id FROM record_instance WHERE tenant_id = ? "
                        + "AND type_key = ? AND business_key = ? "
                        + "AND deleted_at IS NULL")) {
            ps.setString(1, actor.tenantId());
            ps.setString(2, command.typeKey());
            ps.setString(3, command.businessKey());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    existingId = rs.getObject(1, UUID.class);
                }
            }
        }
        if (existingId != null) {
            return store.getForUpdate(actor, command.typeKey(), existingId)
                    .orElseThrow(MovementEngine::targetNotFound);
        }
        return store.create(actor, new RecordCommands.CreateRecordCommand(
                command.typeKey(), null, null, command.businessKey(), null,
                command.createFields() == null ? Map.of()
                        : command.createFields()));
    }
}
