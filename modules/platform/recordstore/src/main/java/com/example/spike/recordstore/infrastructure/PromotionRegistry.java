package com.example.spike.recordstore.infrastructure;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.domain.DefinitionSnapshot;
import com.example.spike.recordstore.domain.FieldTypes;

/**
 * Registry chỉ mục + promotion slot (gd1-design §3.6, §4.3, cổng E1).
 *
 * <ul>
 *   <li>Slot cấp theo (tenant, loại, trường) và <b>đóng băng</b> trong
 *   registry: version định nghĩa sau thêm trường promoted chỉ nhận
 *   slot trống, không xê dịch slot đã cấp. Vượt trần slot = lỗi nêu
 *   con số, không cấp tràn.</li>
 *   <li>Đường ghi duy trì slot trong cùng giao dịch với JSONB; slot
 *   chưa {@code ready} (đang backfill) thì truy vấn đi đường
 *   safe-cast trên JSONB — kết quả đúng, chỉ chậm hơn.</li>
 *   <li>Backfill theo lô 5.000, resumable, chạy ngoài giao dịch ghi
 *   thường; dữ liệu bẩn đếm vào {@code dirty_count} (quarantine đếm
 *   được), không biến mất im lặng. Mọi slot pending của một loại
 *   backfill trong cùng một lượt UPDATE theo lô (đo promotion50
 *   2026-12-24: backfill từng slot + tạo chỉ mục xen kẽ làm mỗi lượt
 *   cập nhật dòng phải chạm mọi chỉ mục đã tạo, registry 50 loại
 *   không về ready trong 30 phút); tạo chỉ mục hoãn tới khi không
 *   còn backfill promoted pending. Vị từ backfill là
 *   {@code slot IS DISTINCT FROM expr} để slot thu hồi từ trường
 *   demote/đổi tên tái dùng an toàn, không giữ giá trị cũ.</li>
 *   <li>Demote/đổi tên: hàng registry của trường không còn đủ điều
 *   kiện slot/chỉ mục bị đánh {@code dropped}, slot được giải phóng
 *   cho trường khác, worker dọn chỉ mục vật lý của hàng dropped.
 *   Ensure chỉ mục hàng ready xoay vòng offset qua các vòng worker
 *   (trần 200/vòng không được làm hàng thứ 201+ đói vĩnh viễn khi
 *   nhiều loại cùng ready).</li>
 *   <li>Chỉ mục biểu thức/trigram/unique-promoted tạo bằng
 *   {@code CREATE INDEX CONCURRENTLY} ngoài giao dịch; INVALID index
 *   còn sót sau khi tiến trình chết bị drop và tạo lại, không cần
 *   DBA tay. Thất bại ghi {@code failed} + {@code last_error}.</li>
 *   <li>Chỉ mục registry là <b>partial theo (tenant, loại)</b> sở
 *   hữu trường: đo promotion50 2026-12-24, 756 chỉ mục không partial
 *   trên bảng chung 298k dòng chiếm 17 GB và write p95 gấp 3,88 lần
 *   baseline 1 loại (ngưỡng đăng ký trước ≤3 lần) vì mỗi insert cập
 *   nhật mọi chỉ mục của mọi loại. Partial làm insert/update chỉ
 *   chạm chỉ mục của đúng (tenant, loại); truy vấn lọc tenant/loại
 *   bằng tham số vẫn dùng được nhờ {@code force_custom_plan} ở
 *   đường query/aggregate (gate2). Tên chỉ mục bump hậu tố
 *   (_asc2/_desc2/_v4/_p) để DB cũ được nâng cấp và bản không
 *   partial bị drop, không giữ 17 GB im lặng.</li>
 *   <li>Hình dạng chỉ mục (cổng E6 gate2): biểu thức
 *   {@code (tenant, type, (expr), id) INCLUDE (slot số)} để lọc +
 *   sắp {@code id} không lật plan sang pkey và aggregate groupBy
 *   trường biểu thức + SUM slot số đi index-only thay seqscan JSONB;
 *   trường promoted có hai chỉ mục sắp xếp
 *   {@code (tenant, type, slot ASC|DESC NULLS LAST, id)} vì ngữ
 *   nghĩa sắp xếp NULLS LAST cả hai chiều không dùng chung một
 *   btree ngược chiều được. Chỉ mục slot nền toàn bảng của V32 bị
 *   V34 bỏ: registry sở hữu chỉ mục theo trường thật sự promoted.</li>
 * </ul>
 */
@Component
@Profile("postgres")
public class PromotionRegistry {

    private static final Logger LOG =
            LoggerFactory.getLogger(PromotionRegistry.class);
    static final int BACKFILL_BATCH = 5_000;
    private static final int MAX_BACKFILL_BATCHES_PER_RUN = 20;

    private final DataSource dataSource;
    private final DefinitionRepository definitions;
    /** Offset xoay vòng ensureReadyIndexes qua các vòng worker. */
    private final java.util.concurrent.atomic.AtomicInteger ensureOffset =
            new java.util.concurrent.atomic.AtomicInteger();

    public PromotionRegistry(DataSource dataSource) {
        this.dataSource = dataSource;
        this.definitions = new DefinitionRepository(
                new tools.jackson.databind.ObjectMapper());
    }

    /** Slot đã cấp cho một trường; {@code ready=false} khi đang backfill. */
    public record Slot(String column, boolean ready) {
    }

    record RegistryRow(String tenantId, String typeKey, String fieldKey,
                       String kind, String slot, String status) {
    }

    /**
     * Bảo đảm registry có hàng cho mọi trường promoted/indexed/
     * searchable của định nghĩa. Chỉ khoá advisory khi thật sự thiếu
     * hàng, để đường ghi thường không bị tuần tự hoá theo loại.
     */
    void ensureRegistry(Connection conn, DefinitionSnapshot def)
            throws SQLException {
        List<RegistryRow> existing = rows(conn, def.tenantId(), def.typeKey());
        if (isComplete(def, existing)) {
            return;
        }
        advisoryLock(conn, def.tenantId(), def.typeKey());
        existing = rows(conn, def.tenantId(), def.typeKey());
        for (RegistryRow row : existing) {
            if (isStale(def, row)) {
                markStatus(conn, row, "dropped", null);
            }
        }
        existing = rows(conn, def.tenantId(), def.typeKey());
        Map<String, String> assigned = assignSlots(def, existing);
        boolean hasRows = countInstances(conn, def) > 0;
        for (FieldDef field : def.fields()) {
            if (assigned.containsKey(field.name())) {
                insertRow(conn, def, field.name(), "promoted",
                        assigned.get(field.name()),
                        hasRows ? "pending" : "ready");
            } else if (field.indexed()
                    && FieldTypes.storageKind(field)
                            != FieldTypes.StorageKind.OTHER) {
                insertRow(conn, def, field.name(), "expression", null, "pending");
            }
            if (field.searchable()) {
                insertRow(conn, def, field.name(), "trigram", null, "pending");
            }
        }
    }

    private boolean isComplete(DefinitionSnapshot def,
                               List<RegistryRow> existing) {
        for (RegistryRow row : existing) {
            if (isStale(def, row)) {
                return false;
            }
        }
        Map<String, String> assigned;
        try {
            assigned = assignSlots(def, existing);
        } catch (RecordStoreException e) {
            return false;
        }
        for (FieldDef field : def.fields()) {
            if (assigned.containsKey(field.name())
                    && find(existing, field.name(), "promoted") == null) {
                return false;
            }
            if (!assigned.containsKey(field.name()) && field.indexed()
                    && FieldTypes.storageKind(field)
                            != FieldTypes.StorageKind.OTHER
                    && find(existing, field.name(), "expression") == null) {
                return false;
            }
            if (field.searchable()
                    && find(existing, field.name(), "trigram") == null) {
                return false;
            }
        }
        return true;
    }

    /** Trường còn đủ điều kiện giữ slot promotion ở version hiện tại. */
    static boolean isSlotEligible(FieldDef field) {
        return FieldTypes.isPromoted(field)
                || FieldTypes.isAutoPromotedCandidate(field);
    }

    /**
     * Hàng registry lỗi thời so với định nghĩa hiện tại: trường đã bị
     * xoá/đổi tên, hoặc demote khỏi slot/chỉ mục. Hàng dropped không
     * stale nữa (đã thu hồi, chờ worker dọn chỉ mục vật lý).
     */
    static boolean isStale(DefinitionSnapshot def, RegistryRow row) {
        if (row.status().equals("dropped")) {
            return false;
        }
        FieldDef field = def.field(row.fieldKey());
        if (field == null) {
            return true;
        }
        return switch (row.kind()) {
            case "promoted" -> !isSlotEligible(field);
            case "expression" -> !field.indexed()
                    || FieldTypes.storageKind(field)
                            == FieldTypes.StorageKind.OTHER;
            case "trigram" -> !field.searchable();
            default -> true;
        };
    }

    /**
     * Cấp slot: giữ nguyên slot đã có trong registry, trường mới lấy
     * slot trống đầu tiên của nhóm kiểu. Thuần, test được không cần DB.
     */
    static Map<String, String> assignSlots(DefinitionSnapshot def,
                                           List<RegistryRow> existing) {
        Map<String, String> assigned = new LinkedHashMap<>();
        Map<String, List<String>> usedByGroup = new LinkedHashMap<>();
        for (RegistryRow row : existing) {
            if (!row.kind().equals("promoted") || row.slot() == null
                    || row.status().equals("dropped")) {
                continue;
            }
            FieldDef field = def.field(row.fieldKey());
            if (field == null || !isSlotEligible(field)) {
                // Demote/đổi tên: slot chết không được chặn trường mới.
                continue;
            }
            assigned.put(row.fieldKey(), row.slot());
            usedByGroup.computeIfAbsent(slotGroup(row.slot()),
                    k -> new ArrayList<>()).add(row.slot());
        }
        // Tầng 1 bắt buộc: aggregatable/unique, vượt trần là lỗi rõ.
        for (FieldDef field : def.promotedFields()) {
            if (assigned.containsKey(field.name())) {
                continue;
            }
            String chosen = chooseSlot(field, usedByGroup);
            if (chosen == null) {
                FieldTypes.StorageKind kind = FieldTypes.storageKind(field);
                throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                        "Loại " + def.typeKey() + " vượt trần promotion "
                                + FieldTypes.slotCapacity(kind)
                                + " trường kiểu " + kind
                                + " (trường " + field.name()
                                + "): bỏ aggregatable/unique ở một trường khác");
            }
            assigned.put(field.name(), chosen);
        }
        // Tầng 2 auto: indexed TEXT còn slot thì promotion, hết slot
        // thì trường đi chỉ mục biểu thức (không lỗi). Slot auto đã
        // cấp ở version trước đóng băng như slot bắt buộc; version
        // sau thêm trường bắt buộc mà hết slot sẽ lỗi ở tầng 1.
        for (FieldDef field : def.fields()) {
            if (assigned.containsKey(field.name())
                    || !FieldTypes.isAutoPromotedCandidate(field)) {
                continue;
            }
            String chosen = chooseSlot(field, usedByGroup);
            if (chosen != null) {
                assigned.put(field.name(), chosen);
            }
        }
        return assigned;
    }

    private static String chooseSlot(FieldDef field,
                                     Map<String, List<String>> usedByGroup) {
        FieldTypes.StorageKind kind = FieldTypes.storageKind(field);
        int capacity = FieldTypes.slotCapacity(kind);
        List<String> used = usedByGroup.computeIfAbsent(
                slotGroup(FieldTypes.slotColumn(kind, 1)),
                k -> new ArrayList<>());
        for (int i = 1; i <= capacity; i++) {
            String candidate = FieldTypes.slotColumn(kind, i);
            if (!used.contains(candidate)) {
                used.add(candidate);
                return candidate;
            }
        }
        return null;
    }

    private static String slotGroup(String slotColumn) {
        return slotColumn.substring(0, slotColumn.lastIndexOf('_'));
    }

    /** Slot hiện hành theo trường, đọc từ registry (không tự cấp). */
    Map<String, Slot> slots(Connection conn, String tenantId, String typeKey)
            throws SQLException {
        Map<String, Slot> out = new LinkedHashMap<>();
        for (RegistryRow row : rows(conn, tenantId, typeKey)) {
            if (row.kind().equals("promoted") && row.slot() != null
                    && !row.status().equals("dropped")) {
                out.put(row.fieldKey(),
                        new Slot(row.slot(), row.status().equals("ready")));
            }
        }
        return out;
    }

    private List<RegistryRow> rows(Connection conn, String tenantId,
                                   String typeKey) throws SQLException {
        String sql = "SELECT field_key, kind, slot, status FROM record_field_index "
                + "WHERE tenant_id = ? AND type_key = ?";
        List<RegistryRow> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tenantId);
            ps.setString(2, typeKey);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new RegistryRow(tenantId, typeKey,
                            rs.getString(1), rs.getString(2),
                            rs.getString(3), rs.getString(4)));
                }
            }
        }
        return out;
    }

    private static RegistryRow find(List<RegistryRow> rows, String field,
                                    String kind) {
        return rows.stream()
                .filter(r -> r.fieldKey().equals(field)
                        && r.kind().equals(kind)
                        && !r.status().equals("dropped"))
                .findFirst().orElse(null);
    }

    private void insertRow(Connection conn, DefinitionSnapshot def,
                           String field, String kind, String slot,
                           String status) throws SQLException {
        String sql = "INSERT INTO record_field_index (tenant_id, type_key, "
                + "field_key, kind, slot, status, dirty_count, created_at, "
                + "ready_at) VALUES (?, ?, ?, ?, ?, ?, 0, ?, ?) "
                + "ON CONFLICT (tenant_id, type_key, field_key, kind) "
                + "DO UPDATE SET slot = EXCLUDED.slot, "
                + "status = EXCLUDED.status, index_name = NULL, "
                + "dirty_count = 0, last_error = NULL, "
                + "created_at = EXCLUDED.created_at, "
                + "ready_at = EXCLUDED.ready_at "
                + "WHERE record_field_index.status = 'dropped'";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, def.tenantId());
            ps.setString(2, def.typeKey());
            ps.setString(3, field);
            ps.setString(4, kind);
            ps.setString(5, slot);
            ps.setString(6, status);
            ps.setObject(7, java.time.OffsetDateTime.now());
            ps.setObject(8, status.equals("ready")
                    ? java.time.OffsetDateTime.now() : null);
            ps.executeUpdate();
        }
    }

    private long countInstances(Connection conn, DefinitionSnapshot def)
            throws SQLException {
        String sql = "SELECT count(*) FROM record_instance "
                + "WHERE tenant_id = ? AND type_key = ? AND deleted_at IS NULL";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, def.tenantId());
            ps.setString(2, def.typeKey());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    static void advisoryLock(Connection conn, String tenantId, String typeKey)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT pg_advisory_xact_lock(hashtext(?))")) {
            ps.setString(1, "recordstore:" + tenantId + ":" + typeKey);
            ps.execute();
        }
    }

    // ---- Worker nền: backfill + tạo chỉ mục ----

    @Scheduled(fixedDelayString = "${spike.recordstore.index-poll-ms:60000}")
    public void scheduledRun() {
        try {
            runOnce();
        } catch (Exception e) {
            LOG.warn("recordstore index worker lỗi: {}", e.getMessage());
        }
    }

    /**
     * Một vòng xử lý hàng pending; trả số hàng đã chuyển ready/failed.
     * Single-flight bằng advisory lock toàn cục: hai vòng worker
     * (nhiều instance hoặc scheduler pool) cùng CREATE INDEX
     * CONCURRENTLY trên record_instance deadlock lẫn nhau (bắt được
     * ở cổng gate2 khi index tạo trong lúc seed/import lớn). Vòng
     * không lấy được khoá thì bỏ qua, vòng sau xử lý tiếp.
     */
    public int runOnce() throws SQLException {
        try (Connection lockConn = dataSource.getConnection()) {
            lockConn.setAutoCommit(true);
            try (PreparedStatement ps = lockConn.prepareStatement(
                    "SELECT pg_try_advisory_lock(hashtext(?))")) {
                ps.setString(1, "recordstore-index-worker");
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next() || !rs.getBoolean(1)) {
                        return 0;
                    }
                }
            }
            try {
                return runOnceLocked();
            } finally {
                try (PreparedStatement ps = lockConn.prepareStatement(
                        "SELECT pg_advisory_unlock(hashtext(?))")) {
                    ps.setString(1, "recordstore-index-worker");
                    ps.execute();
                }
            }
        }
    }

    private int runOnceLocked() throws SQLException {
        List<RegistryRow> pending = pendingRows();
        int done = 0;
        boolean promotedPending = pending.stream()
                .anyMatch(r -> r.kind().equals("promoted"));
        // Backfill promoted theo nhóm (tenant, loại): một lượt UPDATE
        // điền mọi slot pending của loại, thay vì mỗi slot một lượt
        // quét/cập nhật lại cùng dòng.
        Map<String, List<RegistryRow>> groups = new LinkedHashMap<>();
        for (RegistryRow row : pending) {
            if (row.kind().equals("promoted")) {
                groups.computeIfAbsent(row.tenantId() + "|" + row.typeKey(),
                        k -> new ArrayList<>()).add(row);
            }
        }
        for (List<RegistryRow> group : groups.values()) {
            try {
                done += backfillGroup(group);
            } catch (Exception e) {
                handleWorkerError(group, e);
                if (!isTransient(e)) {
                    done += group.size();
                }
            }
        }
        if (!promotedPending) {
            // Tạo chỉ mục chỉ khi không còn backfill promoted: chỉ mục
            // tạo sớm làm mọi lượt UPDATE backfill sau đó phải cập
            // nhật thêm một chỉ mục trên bảng chung (write
            // amplification đo ở promotion50). Truy vấn trong lúc chờ
            // vẫn đúng qua slot/JSONB, chỉ chưa hứa tốc độ.
            for (RegistryRow row : pending) {
                if (row.kind().equals("promoted")) {
                    continue;
                }
                try {
                    createIndex(row);
                    done++;
                } catch (Exception e) {
                    handleWorkerError(List.of(row), e);
                    if (!isTransient(e)) {
                        done++;
                    }
                }
            }
            done += ensureReadyIndexes();
        }
        return done + cleanupDroppedIndexes();
    }

    private void handleWorkerError(List<RegistryRow> rows, Exception e) {
        if (isTransient(e)) {
            // Deadlock/serialization với giao dịch ghi dài là thoáng
            // qua: giữ pending thử lại vòng sau, không hạ failed vĩnh
            // viễn cần DBA tay (E1).
            LOG.warn("recordstore index {} thoáng qua, thử lại: {}",
                    rows, e.getMessage());
        } else {
            for (RegistryRow row : rows) {
                markFailed(row, e.getMessage());
            }
        }
    }

    /**
     * Dọn chỉ mục vật lý của hàng dropped (demote/đổi tên) rồi đánh
     * dấu đã dọn bằng index_name rỗng để không DROP lại mỗi vòng.
     * Tên chỉ mục tính lại từ hàng nên hàng chưa kịp ghi index_name
     * (worker chết giữa chừng) vẫn được dọn.
     */
    private int cleanupDroppedIndexes() throws SQLException {
        String sql = "SELECT tenant_id, type_key, field_key, kind, slot, "
                + "status FROM record_field_index WHERE status = 'dropped' "
                + "AND (index_name IS NULL OR index_name <> '') "
                + "ORDER BY created_at, tenant_id, type_key, field_key "
                + "LIMIT 50";
        List<RegistryRow> rows = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                rows.add(new RegistryRow(rs.getString(1), rs.getString(2),
                        rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getString(6)));
            }
        }
        int done = 0;
        for (RegistryRow row : rows) {
            String base = indexName(row);
            List<String> names = switch (row.kind()) {
                case "promoted" -> List.of(base + "_asc2", base + "_desc2",
                        base + "_asc", base + "_desc",
                        base + "_uq2", base + "_uq");
                case "expression" -> List.of(base + "_v4", base + "_v3",
                        base);
                default -> List.of(base + "_p", base);
            };
            try (Connection conn = dataSource.getConnection()) {
                conn.setAutoCommit(true);
                try (Statement st = conn.createStatement()) {
                    for (String name : names) {
                        st.execute("DROP INDEX CONCURRENTLY IF EXISTS "
                                + name);
                    }
                }
            }
            try (Connection conn = dataSource.getConnection();
                 PreparedStatement ps = conn.prepareStatement(
                         "UPDATE record_field_index SET index_name = '' "
                         + "WHERE tenant_id = ? AND type_key = ? "
                         + "AND field_key = ? AND kind = ? "
                         + "AND status = 'dropped'")) {
                ps.setString(1, row.tenantId());
                ps.setString(2, row.typeKey());
                ps.setString(3, row.fieldKey());
                ps.setString(4, row.kind());
                done += ps.executeUpdate();
            }
        }
        return done;
    }

    /** Lỗi thoáng qua đáng thử lại: deadlock / serialization failure. */
    static boolean isTransient(Throwable e) {
        for (Throwable cause = e; cause != null;
             cause = cause.getCause()) {
            if (cause instanceof SQLException sql
                    && ("40P01".equals(sql.getSQLState())
                            || "40001".equals(sql.getSQLState()))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Bảo đảm chỉ mục vật lý cho hàng đã ready: promoted cần hai chỉ
     * mục sắp xếp (+ unique nếu trường unique), expression cần bản
     * v3 (id trailing, không INCLUDE). Hàng ready từ trước gate2
     * hoặc DB vừa qua V34 (bỏ chỉ mục slot nền) được nâng cấp tại
     * đây; thiếu chỉ mục chỉ làm truy vấn chậm, không sai kết quả,
     * nên lỗi tạo chỉ mục sắp xếp/biểu thức ghi last_error và thử
     * lại vòng sau thay vì hạ hàng xuống failed. Riêng unique thất
     * bại (trùng dữ liệu bẩn) vẫn markFailed để admin thấy
     * quarantine; đường ghi vẫn kiểm trùng bằng advisory lock nên
     * bất biến không vỡ.
     */
    private int ensureReadyIndexes() throws SQLException {
        // Xoay vòng offset: trần 200/vòng với ORDER BY cố định làm
        // hàng ready thứ 201+ không bao giờ được ensure khi nhiều
        // loại cùng ready (50 loại = 350 hàng promoted+expression).
        int offset = ensureOffset.get();
        String sql = "SELECT tenant_id, type_key, field_key, kind, slot, "
                + "status, index_name FROM record_field_index "
                + "WHERE status = 'ready' AND kind IN ('promoted', "
                + "'expression') ORDER BY created_at, tenant_id, "
                + "type_key, field_key, kind LIMIT 200 OFFSET ?";
        record ReadyRow(RegistryRow row, String indexName) {
        }
        List<ReadyRow> rows = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, offset);
            try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                rows.add(new ReadyRow(new RegistryRow(rs.getString(1),
                        rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6)), rs.getString(7)));
            }
            }
        }
        ensureOffset.set(nextEnsureOffset(offset, rows.size()));
        int done = 0;
        for (ReadyRow ready : rows) {
            RegistryRow row = ready.row();
            try {
                if (row.kind().equals("promoted")) {
                    done += ensurePromotedIndexes(row, ready.indexName());
                } else if (ready.indexName() == null
                        || !ready.indexName().endsWith("_v4")) {
                    upgradeExpressionIndex(row, ready.indexName());
                    done++;
                }
            } catch (Exception e) {
                LOG.warn("recordstore ensure index {} lỗi: {}", row,
                        e.getMessage());
                markError(row, e.getMessage());
            }
        }
        return done;
    }

    /** Offset vòng ensure kế tiếp; hết danh sách thì quay về đầu. */
    static int nextEnsureOffset(int offset, int fetched) {
        return fetched < 200 ? 0 : offset + 200;
    }

    private int ensurePromotedIndexes(RegistryRow row, String indexName)
            throws SQLException {
        boolean unique;
        List<String> measureSlots;
        try (Connection conn = dataSource.getConnection()) {
            DefinitionSnapshot def = definitions
                    .latestPublished(conn, row.tenantId(), row.typeKey())
                    .orElse(null);
            FieldDef field = def == null ? null : def.field(row.fieldKey());
            unique = field != null && field.unique();
            measureSlots = measureSlots(conn, def, row);
        }
        int done = 0;
        for (boolean ascending : new boolean[] {true, false}) {
            // _asc2/_desc2: bản partial theo (tenant, loại); bản cũ
            // không partial bị drop sau khi bản mới valid (dưới).
            String name = indexName(row) + (ascending ? "_asc2" : "_desc2");
            if (ensureIndex(name,
                    promotedSortDdl(row, name, ascending, measureSlots))) {
                done++;
            }
        }
        if (indexName == null || done > 0) {
            // Vừa tạo bản partial (kể cả DB cũ đã có index_name): dọn bản
            // sắp xếp không partial của gate2 nếu còn.
            try (Connection conn = dataSource.getConnection()) {
                conn.setAutoCommit(true);
                try (Statement st = conn.createStatement()) {
                    st.execute("DROP INDEX CONCURRENTLY IF EXISTS "
                            + indexName(row) + "_asc");
                    st.execute("DROP INDEX CONCURRENTLY IF EXISTS "
                            + indexName(row) + "_desc");
                }
            }
            done++;
        }
        if (unique) {
            try {
                // _uq2: bản partial theo tenant/loại (gate2); _uq cũ
                // toàn bảng bị drop sau khi bản mới valid.
                if (ensureIndex(indexName(row) + "_uq2",
                        uniqueDdl(row, indexName(row) + "_uq2"))) {
                    done++;
                }
                try (Connection conn = dataSource.getConnection()) {
                    conn.setAutoCommit(true);
                    try (Statement st = conn.createStatement()) {
                        st.execute("DROP INDEX CONCURRENTLY IF EXISTS "
                                + indexName(row) + "_uq");
                    }
                }
            } catch (Exception e) {
                markFailed(row, e.getMessage());
                done++;
            }
        }
        if (done > 0) {
            try (Connection conn = dataSource.getConnection();
                 PreparedStatement ps = conn.prepareStatement(
                         "UPDATE record_field_index SET index_name = ? "
                                 + "WHERE tenant_id = ? AND type_key = ? "
                                 + "AND field_key = ? AND kind = 'promoted'")) {
                ps.setString(1, indexName(row));
                ps.setString(2, row.tenantId());
                ps.setString(3, row.typeKey());
                ps.setString(4, row.fieldKey());
                ps.executeUpdate();
            }
        }
        return done;
    }

    private void upgradeExpressionIndex(RegistryRow row, String oldName)
            throws SQLException {
        FieldDef field;
        try (Connection conn = dataSource.getConnection()) {
            DefinitionSnapshot def = definitions
                    .latestPublished(conn, row.tenantId(), row.typeKey())
                    .orElse(null);
            field = def == null ? null : def.field(row.fieldKey());
            if (field == null) {
                markStatus(conn, row, "dropped", null);
                return;
            }
        }
        String name = indexName(row) + "_v4";
        ensureIndex(name, expressionDdl(row, field, name));
        if (oldName != null && !oldName.equals(name)) {
            try (Connection conn = dataSource.getConnection()) {
                conn.setAutoCommit(true);
                try (Statement st = conn.createStatement()) {
                    st.execute("DROP INDEX CONCURRENTLY IF EXISTS "
                            + oldName);
                }
            }
        }
        try (Connection conn = dataSource.getConnection()) {
            markStatus(conn, row, "ready", name);
        }
    }

    /**
     * Tạo chỉ mục nếu chưa có bản valid cùng tên; INVALID còn sót bị
     * drop trước. Trả true khi thật sự tạo mới.
     */
    private boolean ensureIndex(String name, String ddl)
            throws SQLException {
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(true);
            if (indexValid(conn, name)) {
                return false;
            }
            dropInvalidIndex(conn, name);
            try (Statement st = conn.createStatement()) {
                // Xây chỉ mục song song trên máy nhiều CPU; phiên này
                // chỉ tạo một chỉ mục nên không tranh worker với nhau.
                st.execute("SET max_parallel_maintenance_workers = 4");
                st.execute("SET maintenance_work_mem = '512MB'");
                st.execute(ddl);
            } catch (SQLException e) {
                // CREATE INDEX CONCURRENTLY thất bại (vd unique trùng
                // dữ liệu bẩn) để lại INVALID index: dọn ngay để
                // không còn chỉ mục hỏng vĩnh viễn chờ DBA tay (E1).
                // Tiến trình chết giữa chừng không chạy được đoạn
                // này; vòng worker sau dropInvalidIndex ở trên xử lý.
                dropInvalidIndex(conn, name);
                throw e;
            }
            return true;
        }
    }

    private boolean indexValid(Connection conn, String indexName)
            throws SQLException {
        String sql = "SELECT i.indisvalid FROM pg_index i "
                + "JOIN pg_class c ON c.oid = i.indexrelid WHERE c.relname = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, indexName);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getBoolean(1);
            }
        }
    }

    /**
     * Slot số của trường aggregatable cùng loại: INCLUDE vào chỉ mục
     * sắp xếp để aggregate groupBy trường này + SUM/AVG/MIN/MAX đi
     * index-only. Chỉ slot measure thật, không cả 4 slot số: mỗi cột
     * INCLUDE phình mọi entry của chỉ mục dùng chung toàn bảng.
     * Định nghĩa sau thêm trường aggregatable thì chỉ mục cũ thiếu
     * INCLUDE đó (aggregate vẫn đúng, heap fetch) — rebuild theo
     * thay đổi định nghĩa là carry-over ghi trong báo cáo gate2.
     */
    private List<String> measureSlots(Connection conn,
                                      DefinitionSnapshot def,
                                      RegistryRow row) throws SQLException {
        if (def == null) {
            return List.of();
        }
        Map<String, String> assigned = assignSlots(def,
                rows(conn, row.tenantId(), row.typeKey()));
        List<String> slots = new ArrayList<>();
        for (FieldDef field : def.fields()) {
            String slot = assigned.get(field.name());
            if (field.aggregatable() && slot != null
                    && !slot.equals(row.slot())
                    && FieldTypes.storageKind(field)
                            == FieldTypes.StorageKind.NUMERIC
                    && !slots.contains(slot)) {
                slots.add(slot);
            }
        }
        return slots;
    }

    static String includeClause(List<String> slots) {
        return slots.isEmpty() ? ""
                : " INCLUDE (" + String.join(", ", slots) + ")";
    }

    static String expressionDdl(RegistryRow row, FieldDef field,
                                String name) {
        // Không INCLUDE slot số: chỉ mục biểu thức JSONB không đi
        // index-only scan được trên PostgreSQL (biến data trong vị
        // từ/groupBy), INCLUDE chỉ phình chỉ mục (đo gate2). id
        // trailing để lọc + sắp id không lật plan sang pkey.
        // Partial theo (tenant, loại) như chỉ mục sắp xếp.
        return "CREATE INDEX CONCURRENTLY IF NOT EXISTS " + name
                + " ON record_instance (tenant_id, type_key, ("
                + jsonbExpression(field, "") + "), id)"
                + " WHERE deleted_at IS NULL AND tenant_id = '"
                + literal(row.tenantId()) + "' AND type_key = '"
                + literal(row.typeKey()) + "'";
    }

    static String promotedSortDdl(RegistryRow row, String name,
                                  boolean ascending,
                                  List<String> measureSlots) {
        return "CREATE INDEX CONCURRENTLY IF NOT EXISTS " + name
                + " ON record_instance (tenant_id, type_key, " + row.slot()
                + (ascending ? " ASC" : " DESC") + " NULLS LAST, id ASC)"
                + includeClause(measureSlots)
                + " WHERE deleted_at IS NULL AND tenant_id = '"
                + literal(row.tenantId()) + "' AND type_key = '"
                + literal(row.typeKey()) + "'";
    }

    static String uniqueDdl(RegistryRow row, String name) {
        // Partial theo đúng (tenant, loại) sở hữu trường unique: slot
        // dùng chung toàn bảng, unique không partial sẽ cấm trùng
        // slot ở mọi loại khác cùng slot (vd amount trùng giá trị
        // chặn unique index của loại khác) và không bao giờ tạo
        // được trên bảng chung có dữ liệu. Enforcement partial vẫn
        // đúng với giá trị thật khi ghi; tra cứu checkUnique đi chỉ
        // mục sắp xếp của slot + advisory lock.
        return "CREATE UNIQUE INDEX CONCURRENTLY IF NOT EXISTS " + name
                + " ON record_instance (tenant_id, type_key, " + row.slot()
                + ") WHERE deleted_at IS NULL AND " + row.slot()
                + " IS NOT NULL AND tenant_id = '" + literal(row.tenantId())
                + "' AND type_key = '" + literal(row.typeKey()) + "'";
    }

    private static String literal(String value) {
        return value.replace("'", "''");
    }

    private List<RegistryRow> pendingRows() throws SQLException {
        String sql = "SELECT tenant_id, type_key, field_key, kind, slot, status "
                + "FROM record_field_index WHERE status = 'pending' "
                + "ORDER BY (kind = 'promoted') DESC, created_at, "
                + "tenant_id, type_key, field_key, kind LIMIT 50";
        List<RegistryRow> out = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(new RegistryRow(rs.getString(1), rs.getString(2),
                        rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getString(6)));
            }
        }
        return out;
    }

    /**
     * Backfill mọi slot promoted pending của một (tenant, loại) trong
     * cùng lượt UPDATE theo lô; trả số hàng đã chuyển ready/dropped.
     * Một dòng chỉ bị cập nhật một lần cho mọi slot thay vì một lần
     * mỗi slot — mỗi lượt cập nhật chạm mọi chỉ mục trên bảng chung
     * nên đây là hệ số nhân chính ở trần nhiều loại. Vị từ
     * {@code IS DISTINCT FROM} vừa resumable vừa ghi đè giá trị cũ
     * khi slot được tái dùng sau demote/đổi tên; dòng ghi qua API đã
     * có slot đúng trong cùng giao dịch ghi nên không bị ghi ngược.
     */
    private int backfillGroup(List<RegistryRow> group) throws SQLException {
        RegistryRow first = group.get(0);
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                DefinitionSnapshot def = definitions
                        .latestPublished(conn, first.tenantId(),
                                first.typeKey())
                        .orElse(null);
                List<RegistryRow> live = new ArrayList<>();
                List<FieldDef> fields = new ArrayList<>();
                int done = 0;
                for (RegistryRow row : group) {
                    FieldDef field = def == null ? null
                            : def.field(row.fieldKey());
                    if (field == null || !isSlotEligible(field)) {
                        markStatus(conn, row, "dropped", null);
                        done++;
                    } else {
                        live.add(row);
                        fields.add(field);
                        updateDirtyCount(conn, row, field);
                    }
                }
                if (live.isEmpty()) {
                    conn.commit();
                    return done;
                }
                for (int batch = 0; batch < MAX_BACKFILL_BATCHES_PER_RUN;
                     batch++) {
                    int updated = backfillBatch(conn, live, fields);
                    conn.commit();
                    if (updated < BACKFILL_BATCH) {
                        break;
                    }
                }
                if (remainingBackfill(conn, live, fields) == 0) {
                    for (RegistryRow row : live) {
                        markStatus(conn, row, "ready", null);
                    }
                    conn.commit();
                    return done + live.size();
                }
                conn.commit();
                return done;
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            }
        }
    }

    /** SQL backfill một lô cho mọi slot của nhóm; thuần, test được. */
    static String backfillSql(List<RegistryRow> rows,
                              List<FieldDef> fields) {
        StringBuilder set = new StringBuilder();
        StringBuilder distinct = new StringBuilder();
        for (int i = 0; i < rows.size(); i++) {
            String expr = jsonbExpression(fields.get(i), "");
            if (i > 0) {
                set.append(", ");
                distinct.append(" OR ");
            }
            set.append(rows.get(i).slot()).append(" = ").append(expr);
            distinct.append(rows.get(i).slot())
                    .append(" IS DISTINCT FROM (").append(expr).append(")");
        }
        return "UPDATE record_instance SET " + set
                + " WHERE id IN (SELECT id FROM record_instance "
                + "WHERE tenant_id = ? AND type_key = ? "
                + "AND deleted_at IS NULL AND (" + distinct + ") "
                + "LIMIT " + BACKFILL_BATCH + ")";
    }

    private int backfillBatch(Connection conn, List<RegistryRow> rows,
                              List<FieldDef> fields) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                backfillSql(rows, fields))) {
            ps.setString(1, rows.get(0).tenantId());
            ps.setString(2, rows.get(0).typeKey());
            return ps.executeUpdate();
        }
    }

    private long remainingBackfill(Connection conn, List<RegistryRow> rows,
                                   List<FieldDef> fields)
            throws SQLException {
        StringBuilder distinct = new StringBuilder();
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) {
                distinct.append(" OR ");
            }
            distinct.append(rows.get(i).slot())
                    .append(" IS DISTINCT FROM (")
                    .append(jsonbExpression(fields.get(i), ""))
                    .append(")");
        }
        String sql = "SELECT count(*) FROM record_instance "
                + "WHERE tenant_id = ? AND type_key = ? "
                + "AND deleted_at IS NULL AND (" + distinct + ")";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, rows.get(0).tenantId());
            ps.setString(2, rows.get(0).typeKey());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private void updateDirtyCount(Connection conn, RegistryRow row,
                                  FieldDef field) throws SQLException {
        String fn = FieldTypes.safeCastFunction(FieldTypes.storageKind(field));
        if (fn == null) {
            return;
        }
        String sql = "UPDATE record_field_index SET dirty_count = ("
                + "SELECT count(*) FROM record_instance WHERE tenant_id = ? "
                + "AND type_key = ? AND deleted_at IS NULL "
                + "AND data->>? IS NOT NULL AND " + fn + "(data->>?) IS NULL) "
                + "WHERE tenant_id = ? AND type_key = ? AND field_key = ? "
                + "AND kind = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, row.tenantId());
            ps.setString(2, row.typeKey());
            ps.setString(3, row.fieldKey());
            ps.setString(4, row.fieldKey());
            ps.setString(5, row.tenantId());
            ps.setString(6, row.typeKey());
            ps.setString(7, row.fieldKey());
            ps.setString(8, row.kind());
            ps.executeUpdate();
        }
    }

    private void createIndex(RegistryRow row) throws SQLException {
        DefinitionSnapshot def;
        try (Connection conn = dataSource.getConnection()) {
            def = definitions.latestPublished(conn, row.tenantId(), row.typeKey())
                    .orElse(null);
            if (def == null || def.field(row.fieldKey()) == null) {
                markStatus(conn, row, "dropped", null);
                return;
            }
            updateDirtyCount(conn, row, def.field(row.fieldKey()));
        }
        FieldDef field = def.field(row.fieldKey());
        boolean trigram = row.kind().equals("trigram");
        String name = indexName(row) + (trigram ? "_p" : "_v4");
        String ddl = trigram
                ? "CREATE INDEX CONCURRENTLY IF NOT EXISTS " + name
                        + " ON record_instance USING gin ((data->>'"
                        + field.name() + "') gin_trgm_ops) "
                        + "WHERE deleted_at IS NULL AND tenant_id = '"
                        + literal(row.tenantId()) + "' AND type_key = '"
                        + literal(row.typeKey()) + "'"
                : expressionDdl(row, field, name);
        ensureIndex(name, ddl);
        try (Connection conn = dataSource.getConnection()) {
            markStatus(conn, row, "ready", name);
        }
    }

    private void dropInvalidIndex(Connection conn, String indexName)
            throws SQLException {
        String sql = "SELECT i.indisvalid FROM pg_index i "
                + "JOIN pg_class c ON c.oid = i.indexrelid WHERE c.relname = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, indexName);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && !rs.getBoolean(1)) {
                    try (Statement st = conn.createStatement()) {
                        st.execute("DROP INDEX CONCURRENTLY IF EXISTS "
                                + indexName);
                    }
                }
            }
        }
    }

    private void markStatus(Connection conn, RegistryRow row, String status,
                            String indexName) throws SQLException {
        String sql = "UPDATE record_field_index SET status = ?, "
                + "index_name = COALESCE(?, index_name), last_error = NULL, "
                + "ready_at = CASE WHEN ? = 'ready' THEN ? ELSE ready_at END "
                + "WHERE tenant_id = ? AND type_key = ? AND field_key = ? "
                + "AND kind = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, status);
            ps.setString(2, indexName);
            ps.setString(3, status);
            ps.setObject(4, java.time.OffsetDateTime.now());
            ps.setString(5, row.tenantId());
            ps.setString(6, row.typeKey());
            ps.setString(7, row.fieldKey());
            ps.setString(8, row.kind());
            ps.executeUpdate();
        }
    }

    /** Ghi lỗi ensure-index mà không đổi trạng thái ready. */
    private void markError(RegistryRow row, String error) {
        String sql = "UPDATE record_field_index SET last_error = ? "
                + "WHERE tenant_id = ? AND type_key = ? AND field_key = ? "
                + "AND kind = ?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, error == null ? "unknown"
                    : error.substring(0, Math.min(error.length(), 500)));
            ps.setString(2, row.tenantId());
            ps.setString(3, row.typeKey());
            ps.setString(4, row.fieldKey());
            ps.setString(5, row.kind());
            ps.executeUpdate();
        } catch (SQLException e) {
            LOG.warn("Không ghi được last_error cho {}: {}", row,
                    e.getMessage());
        }
    }

    private void markFailed(RegistryRow row, String error) {
        String sql = "UPDATE record_field_index SET status = 'failed', "
                + "last_error = ? WHERE tenant_id = ? AND type_key = ? "
                + "AND field_key = ? AND kind = ?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, error == null ? "unknown"
                    : error.substring(0, Math.min(error.length(), 500)));
            ps.setString(2, row.tenantId());
            ps.setString(3, row.typeKey());
            ps.setString(4, row.fieldKey());
            ps.setString(5, row.kind());
            ps.executeUpdate();
        } catch (SQLException e) {
            LOG.warn("Không ghi được trạng thái failed cho {}: {}",
                    row, e.getMessage());
        }
    }

    /** Biểu thức đọc trường từ JSONB, safe-cast theo kiểu. */
    static String jsonbExpression(FieldDef field, String alias) {
        QueryCompiler.requireSafeName(field.name());
        String prefix = alias == null || alias.isEmpty() ? "" : alias + ".";
        String raw = prefix + "data->>'" + field.name() + "'";
        if (FieldTypes.storageKind(field) == FieldTypes.StorageKind.DATE) {
            // Ngày so sánh ở mốc nửa đêm UTC, khớp slot prom_ts.
            return "((safe_date(" + raw + ")::timestamp) AT TIME ZONE 'UTC')";
        }
        String fn = FieldTypes.safeCastFunction(FieldTypes.storageKind(field));
        return fn == null ? raw : fn + "(" + raw + ")";
    }

    static String indexName(RegistryRow row) {
        String material = row.tenantId() + "|" + row.typeKey() + "|"
                + row.fieldKey() + "|" + row.kind();
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(material.getBytes(StandardCharsets.UTF_8));
            return "ix_rec_" + HexFormat.of().formatHex(hash).substring(0, 20);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    Instant now() {
        return Instant.now();
    }
}
