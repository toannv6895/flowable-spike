package com.example.spike.recordstore.application;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.ProjectionApi;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.domain.ProjectionPolicy;
import com.example.spike.recordstore.infrastructure.ProjectionProperties;
import com.example.spike.recordstore.infrastructure.QuickwitProjectionAdapter;
import tools.jackson.databind.ObjectMapper;

/**
 * Consumer + truy vấn lớp chiếu GĐ4. Nguồn sự kiện là
 * {@code record_change_log} + {@code record_movement} (mầm
 * outbox/projection GĐ1, ghi cùng giao dịch với thay đổi bản ghi);
 * khi {@code event_outbox} GĐ4 đóng băng, consumer đổi nguồn đọc mà
 * không đổi hợp đồng chiếu.
 *
 * <p>Bất biến: cursor theo tenant tiến theo thứ tự seq và dừng trước
 * sự kiện kẹt (asOf liên tục, F11); dedup theo
 * {@code (tenant_id, event_id)} ở inbox; tài liệu bản ghi upsert
 * theo row_version nên phát lại/chồng lấn an toàn; trường nhạy cảm
 * và suy diễn (taint) không vào chiếu và bị lọc lại theo chính sách
 * hiện tại lúc đọc (F9/F10); phân quyền tenant + loại áp ở truy vấn
 * chiếu kể cả số tổng. Chiếu cục bộ trong PostgreSQL là bản tương
 * đương mặc định; chỉ mục ngoài là adapter tuỳ chọn, hỏng thì tìm
 * kiếm suy giảm có nhãn về bản cục bộ.
 *
 * <p>GĐ5 (lát C): khi bean {@link DataAccessGate} hiện diện, mọi
 * bề mặt đọc của lớp này đi qua cổng phân quyền dữ liệu —
 * search {@code SEARCH}, lịch sử {@code READ}, xuất CSV
 * {@code EXPORT}: loại không có grant bị loại khỏi search, hàng
 * ngoài predicate của actor bị loại <em>trước</em> khi đếm tổng/
 * phân trang (tổng là dữ liệu), trường ẩn/sensitive vắng cả tên
 * lẫn giá trị và lọc trên trường ẩn là lỗi nêu trường. Predicate
 * hàng kiểm lại trên bản ghi nóng (nguồn sự thật) bằng
 * {@code rowMatches} vì tài liệu chiếu không chứa mọi trường
 * predicate; thu hồi quyền có hiệu lực ngay ở truy vấn kế tiếp,
 * không chờ rebuild chiếu. Cổng vắng mặt = GĐ5 chưa bật cho
 * tenant (thiết kế §7: tắt cờ quay về {@code allowedGroups}),
 * hành vi GĐ4 giữ nguyên; export là bề mặt mới nên vắng cổng thì
 * đóng (fail-closed), không xuất theo quyền loại cũ.
 */
@Service
@Profile("postgres")
public class JdbcProjectionService implements ProjectionApi {

    private static final Logger LOG =
            LoggerFactory.getLogger(JdbcProjectionService.class);
    private static final int MAX_LAG_SAMPLES = 1_000;
    private static final int MAX_REBUILD_ROUNDS = 10_000;
    /** Trần ứng viên search khi lọc predicate hàng trong bộ nhớ. */
    static final int SEARCH_CANDIDATE_CAP = 5_000;
    /** Trần dòng một lần xuất CSV (governor bề mặt xuất). */
    static final int EXPORT_MAX_ROWS = 10_000;
    static final int EXPORT_DEFAULT_ROWS = 1_000;
    /** Trần hàng quét khi xuất trước khi lọc predicate. */
    static final int EXPORT_SCAN_CAP = 50_000;

    private final DataSource dataSource;
    private final ProjectionProperties properties;
    private final QuickwitProjectionAdapter external;
    /** Cổng phân quyền GĐ5; null = chưa bật (xem javadoc lớp). */
    private final DataAccessGate gate;
    private final ProjectionDefinitions definitions =
            new ProjectionDefinitions();
    private final ObjectMapper mapper = definitions.mapper();
    private final Deque<Long> lagSamplesMs = new ArrayDeque<>();
    private final AtomicBoolean polling = new AtomicBoolean();
    private final ExecutorService executor =
            Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable,
                        "record-projection-consumer");
                thread.setDaemon(true);
                return thread;
            });
    private volatile String lastExternalError;

    public JdbcProjectionService(DataSource dataSource,
                                 ProjectionProperties properties,
                                 QuickwitProjectionAdapter external) {
        this(dataSource, properties, external, (DataAccessGate) null);
    }

    public JdbcProjectionService(DataSource dataSource,
                                 ProjectionProperties properties,
                                 QuickwitProjectionAdapter external,
                                 DataAccessGate gate) {
        this.dataSource = dataSource;
        this.properties = properties;
        this.external = external;
        this.gate = gate;
    }

    @Autowired
    public JdbcProjectionService(
            DataSource dataSource, ProjectionProperties properties,
            QuickwitProjectionAdapter external,
            ObjectProvider<DataAccessGate> gateProvider) {
        this(dataSource, properties, external,
                gateProvider.getIfAvailable());
        if (gate == null) {
            LOG.warn("DataAccessGate absent: projection search runs"
                    + " on legacy type-level allowedGroups (GD5 off);"
                    + " CSV export stays closed");
        }
    }

    // ---- Consumer ----

    @Scheduled(fixedDelayString =
            "${spike.record.projection.poll-ms:2000}")
    public void trigger() {
        if (!properties.isEnabled()
                || !polling.compareAndSet(false, true)) {
            return;
        }
        executor.execute(() -> {
            try {
                pollOnce();
            } catch (RuntimeException e) {
                LOG.warn("Projection consumer run failed: {}",
                        e.getMessage());
            } finally {
                polling.set(false);
            }
        });
    }

    /** Một vòng chiếu mọi tenant; trả số sự kiện đã áp. */
    public int pollOnce() {
        if (!properties.isEnabled()) {
            return 0;
        }
        int applied = 0;
        for (String tenantId : knownTenants()) {
            applied += pollTenant(tenantId,
                    Math.max(1, properties.getBatchSize()));
        }
        return applied;
    }

    int pollTenant(String tenantId, int batchSize) {
        int applied = 0;
        applied += pollChanges(tenantId, batchSize);
        applied += pollMovements(tenantId, batchSize);
        return applied;
    }

    private int pollChanges(String tenantId, int batchSize) {
        List<ChangeEvent> events = readChanges(tenantId, batchSize);
        int applied = 0;
        List<Map<String, Object>> externalDocs = new ArrayList<>();
        for (ChangeEvent event : events) {
            try {
                Map<String, Object> doc = applyChange(event);
                if (doc != null) {
                    externalDocs.add(doc);
                }
                applied++;
            } catch (RuntimeException e) {
                recordFailure(tenantId, event.eventId(), "change",
                        event.seq(), e);
                LOG.warn("Projection change event {} stuck: {}",
                        event.eventId(), e.getMessage());
                break;
            }
        }
        ingestExternal(externalDocs);
        return applied;
    }

    private int pollMovements(String tenantId, int batchSize) {
        List<MovementEvent> events = readMovements(tenantId, batchSize);
        int applied = 0;
        for (MovementEvent event : events) {
            try {
                applyMovement(event);
                applied++;
            } catch (RuntimeException e) {
                recordFailure(tenantId, event.eventId(), "movement",
                        event.seq(), e);
                LOG.warn("Projection movement event {} stuck: {}",
                        event.eventId(), e.getMessage());
                break;
            }
        }
        return applied;
    }

    private Map<String, Object> applyChange(ChangeEvent event) {
        return inTx(conn -> {
            if (isSkipped(conn, event.tenantId(), event.eventId())
                    || !claimInbox(conn, event.tenantId(),
                            event.eventId())) {
                advanceCursor(conn, event.tenantId(), "change",
                        event.seq(), event.at());
                return null;
            }
            ProjectionPolicy policy = definitions
                    .policy(conn, event.tenantId(), event.typeKey())
                    .orElseThrow(() -> new IllegalStateException(
                            "Loại bản ghi không còn định nghĩa published: "
                                    + event.typeKey()));
            insertHistory(conn, event, policy);
            Map<String, Object> doc = upsertDocument(conn, event, policy);
            advanceCursor(conn, event.tenantId(), "change",
                    event.seq(), event.at());
            sampleLag(event.at());
            return doc;
        });
    }

    private void applyMovement(MovementEvent event) {
        inTx(conn -> {
            if (!isSkipped(conn, event.tenantId(), event.eventId())
                    && claimInbox(conn, event.tenantId(),
                            event.eventId())) {
                ProjectionPolicy policy = definitions
                        .policy(conn, event.tenantId(),
                                event.targetTypeKey())
                        .orElseThrow(() -> new IllegalStateException(
                                "Loại đích không còn định nghĩa"
                                        + " published: "
                                        + event.targetTypeKey()));
                // Delta của trường ẩn/không chiếu lộ số dư trường
                // ẩn (F9): vắng khỏi chiếu lịch sử.
                if (policy.isProjectable(event.fieldKey())) {
                    insertMovement(conn, event);
                }
            }
            advanceCursor(conn, event.tenantId(), "movement",
                    event.seq(), event.at());
            sampleLag(event.at());
            return null;
        });
    }

    private void insertHistory(Connection conn, ChangeEvent event,
                               ProjectionPolicy policy)
            throws SQLException {
        Map<String, Object> payload = policy.filterPayload(
                parseMap(event.payloadJson()));
        List<String> changed = policy.filterChangedFields(
                parseStringList(event.changedFieldsJson()));
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO record_projection_history (tenant_id,"
                        + " event_id, seq, record_id, type_key, op,"
                        + " actor_id, changed_fields, payload, at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb,"
                        + " ?::jsonb, ?)"
                        + " ON CONFLICT (tenant_id, event_id) DO NOTHING")) {
            ps.setString(1, event.tenantId());
            ps.setString(2, event.eventId());
            ps.setLong(3, event.seq());
            ps.setObject(4, event.recordId());
            ps.setString(5, event.typeKey());
            ps.setString(6, event.op());
            ps.setString(7, event.actorId());
            ps.setString(8, mapper.writeValueAsString(changed));
            ps.setString(9, mapper.writeValueAsString(payload));
            ps.setObject(10, odt(event.at()));
            ps.executeUpdate();
        }
    }

    private Map<String, Object> upsertDocument(Connection conn,
                                               ChangeEvent event,
                                               ProjectionPolicy policy)
            throws SQLException {
        InstanceRow row = loadInstance(conn, event.tenantId(),
                event.recordId());
        if (row == null) {
            // Bản ghi đã biến mất khỏi nguồn: tombstone, lịch sử
            // vẫn tra được theo quyền.
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO record_projection_doc (tenant_id,"
                            + " type_key, record_id, row_version, status,"
                            + " deleted, fields, search_text, updated_at,"
                            + " projected_at) VALUES (?, ?, ?, 0,"
                            + " 'deleted', true, '{}'::jsonb, '', ?, ?)"
                            + " ON CONFLICT (tenant_id, type_key,"
                            + " record_id) DO UPDATE SET deleted = true,"
                            + " fields = '{}'::jsonb, search_text = '',"
                            + " projected_at = EXCLUDED.projected_at")) {
                ps.setString(1, event.tenantId());
                ps.setString(2, event.typeKey());
                ps.setObject(3, event.recordId());
                ps.setObject(4, odt(event.at()));
                ps.setObject(5, odt(Instant.now()));
                ps.executeUpdate();
            }
            return externalDoc(event, 0, "deleted", true, Map.of(), "",
                    event.at());
        }
        Map<String, Object> fields = policy.filterFields(
                parseMap(row.dataJson()));
        String searchText = policy.searchText(fields);
        boolean deleted = row.deletedAt() != null;
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO record_projection_doc (tenant_id, type_key,"
                        + " record_id, row_version, status, deleted,"
                        + " fields, search_text, updated_at, projected_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?)"
                        + " ON CONFLICT (tenant_id, type_key, record_id)"
                        + " DO UPDATE SET row_version ="
                        + " EXCLUDED.row_version,"
                        + " status = EXCLUDED.status,"
                        + " deleted = EXCLUDED.deleted,"
                        + " fields = EXCLUDED.fields,"
                        + " search_text = EXCLUDED.search_text,"
                        + " updated_at = EXCLUDED.updated_at,"
                        + " projected_at = EXCLUDED.projected_at"
                        + " WHERE EXCLUDED.row_version >="
                        + " record_projection_doc.row_version")) {
            ps.setString(1, event.tenantId());
            ps.setString(2, row.typeKey());
            ps.setObject(3, row.id());
            ps.setLong(4, row.rowVersion());
            ps.setString(5, row.status());
            ps.setBoolean(6, deleted);
            ps.setString(7, mapper.writeValueAsString(fields));
            ps.setString(8, searchText);
            ps.setObject(9, odt(row.updatedAt()));
            ps.setObject(10, odt(Instant.now()));
            ps.executeUpdate();
        }
        return externalDoc(event, row.rowVersion(), row.status(), deleted,
                fields, searchText, row.updatedAt());
    }

    private Map<String, Object> externalDoc(ChangeEvent event,
                                            long rowVersion, String status,
                                            boolean deleted,
                                            Map<String, Object> fields,
                                            String searchText,
                                            Instant updatedAt) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("event_id", event.eventId());
        doc.put("tenant_id", event.tenantId());
        doc.put("type_key", event.typeKey());
        doc.put("record_id", event.recordId().toString());
        doc.put("status", status);
        doc.put("deleted", deleted);
        doc.put("row_version", rowVersion);
        doc.put("updated_at", updatedAt.toString());
        doc.put("search_text", searchText);
        doc.put("fields", fields);
        return doc;
    }

    private void insertMovement(Connection conn, MovementEvent event)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO record_projection_movement (tenant_id,"
                        + " movement_id, seq, target_record_id,"
                        + " target_type_key, field_key, delta,"
                        + " balance_after, kind, reason, actor_id, at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
                        + " ON CONFLICT (tenant_id, movement_id)"
                        + " DO NOTHING")) {
            ps.setString(1, event.tenantId());
            ps.setObject(2, event.movementId());
            ps.setLong(3, event.seq());
            ps.setObject(4, event.targetRecordId());
            ps.setString(5, event.targetTypeKey());
            ps.setString(6, event.fieldKey());
            ps.setBigDecimal(7, event.delta());
            ps.setBigDecimal(8, event.balanceAfter());
            ps.setString(9, event.kind());
            ps.setString(10, event.reason());
            ps.setString(11, event.actorId());
            ps.setObject(12, odt(event.at()));
            ps.executeUpdate();
        }
    }

    private void ingestExternal(List<Map<String, Object>> docs) {
        if (!external.enabled() || docs.isEmpty()) {
            return;
        }
        try {
            external.ingest(docs);
            lastExternalError = null;
        } catch (RuntimeException e) {
            // Chiếu cục bộ đã commit; chỉ mục ngoài lệch sẽ được
            // rebuild/replay bù. Suy giảm phải nhìn thấy được.
            lastExternalError = e.getMessage();
            LOG.warn("External projection ingest failed: {}",
                    e.getMessage());
        }
    }

    // ---- Truy vấn ----

    @Override
    public SearchResult search(ActorContext actor, SearchQuery query) {
        // QA GĐ5 #19: hàng xoá mềm không phải bề mặt công khai —
        // chỉ admin tenant bật được, và mỗi lần bật ghi audit.
        if (query.includeDeleted()) {
            requireAdmin(actor);
            LOG.info("audit search includeDeleted tenant={} actor={}",
                    actor.tenantId(), actor.userId());
        }
        return inTx(conn -> {
            Map<String, ProjectionPolicy> policies =
                    definitions.policies(conn, actor.tenantId());
            // GĐ5: cổng là thẩm quyền duy nhất khi hiện diện —
            // authorize SEARCH từng loại, loại bị từ chối vắng
            // mặt lặng lẽ (search đa loại không 403 vì một loại).
            Map<String, CompiledAccess> access = gate == null ? null
                    : authorizeTypes(actor, policies, query.typeKeys(),
                            Operation.SEARCH);
            List<String> allowedTypes = access == null
                    ? allowedTypes(actor, policies, query.typeKeys())
                    : new ArrayList<>(access.keySet());
            validateFieldFilters(query, allowedTypes, policies, access);
            // Tồn đọng báo theo phạm vi actor thấy được, không
            // phải số toàn tenant cho mọi người search (QA #19);
            // admin vận hành vẫn thấy toàn tenant ở status().
            Backlog backlog = ProjectionDefinitions.isAdmin(actor)
                    ? backlog(conn, actor.tenantId())
                    : backlog(conn, actor.tenantId(), allowedTypes);
            if (allowedTypes.isEmpty()) {
                return new SearchResult(0, List.of(), backlog.asOf(),
                        backlog.count(), backlog.oldestAgeSeconds(),
                        backlog.count() > 0);
            }
            if (properties.externalBackend()) {
                try {
                    return searchExternal(conn, actor, query,
                            allowedTypes, policies, backlog, access);
                } catch (RuntimeException e) {
                    lastExternalError = e.getMessage();
                    LOG.warn("External projection search failed,"
                            + " falling back: {}", e.getMessage());
                    SearchResult local = searchLocal(conn, actor, query,
                            allowedTypes, policies, backlog, access);
                    return new SearchResult(local.total(), local.hits(),
                            local.asOf(), local.backlogCount(),
                            local.oldestBacklogAgeSeconds(), true);
                }
            }
            return searchLocal(conn, actor, query, allowedTypes,
                    policies, backlog, access);
        });
    }

    private SearchResult searchLocal(Connection conn, ActorContext actor,
                                     SearchQuery query,
                                     List<String> allowedTypes,
                                     Map<String, ProjectionPolicy> policies,
                                     Backlog backlog,
                                     Map<String, CompiledAccess> access)
            throws SQLException {
        StringBuilder where = new StringBuilder(
                " WHERE tenant_id = ? AND type_key = ANY(?)");
        List<Object> params = new ArrayList<>();
        params.add(actor.tenantId());
        params.add(allowedTypes.toArray(new String[0]));
        if (!query.includeDeleted()) {
            where.append(" AND NOT deleted");
        }
        if (query.status() != null && !query.status().isBlank()) {
            where.append(" AND status = ?");
            params.add(query.status());
        }
        String normalized = ProjectionPolicy.normalize(query.text());
        if (!normalized.isBlank()) {
            for (String token : normalized.split("\\s+")) {
                where.append(" AND search_text LIKE ? ESCAPE '\\'");
                params.add("%" + escapeLike(token) + "%");
            }
        }
        for (Map.Entry<String, String> filter
                : query.fieldEquals().entrySet()) {
            where.append(" AND fields ->> ? = ?");
            params.add(filter.getKey());
            params.add(filter.getValue());
        }
        // Kiểm lại văn bản theo chính sách hiện tại: search_text
        // đã chiếu trước khi trường thành nhạy cảm không được làm
        // lộ tồn tại qua khớp truy vấn hay số tổng (F10).
        boolean textQuery = !normalized.isBlank();
        // Có cổng: predicate hàng lọc sau khi nạp ứng viên nên
        // phải nạp tới trần rồi mới đếm/phân trang — tổng và
        // trang đều sau predicate, không đếm nhanh toàn tenant.
        boolean postFilter = textQuery || access != null;
        int fetchLimit = postFilter ? SEARCH_CANDIDATE_CAP
                : query.size();
        int fetchOffset = postFilter ? 0
                : query.page() * query.size();
        List<Hit> candidates = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT record_id, type_key, status, fields::text,"
                        + " updated_at, deleted"
                        + " FROM record_projection_doc" + where
                        + " ORDER BY updated_at DESC, record_id"
                        + " LIMIT ? OFFSET ?")) {
            bind(ps, params);
            ps.setInt(params.size() + 1, fetchLimit);
            ps.setInt(params.size() + 2, fetchOffset);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String typeKey = rs.getString(2);
                    Map<String, Object> fields = policies.get(typeKey)
                            .filterFields(parseMap(rs.getString(4)));
                    // Có cổng: khớp văn bản kiểm lại sau mặt nạ
                    // trường trong verifyHits — trường ẩn không
                    // được làm lộ tồn tại qua khớp/tổng.
                    if (access == null && textQuery && !matchesText(
                            policies.get(typeKey), fields, normalized)) {
                        continue;
                    }
                    candidates.add(new Hit(rs.getObject(1, UUID.class),
                            typeKey, rs.getString(3), fields,
                            instant(rs, 5), rs.getBoolean(6)));
                }
            }
        }
        boolean truncated = false;
        if (access != null) {
            truncated = candidates.size() >= SEARCH_CANDIDATE_CAP;
            candidates = verifyHits(conn, actor, query, candidates,
                    policies, access, normalized);
        }
        long total;
        List<Hit> hits;
        if (postFilter) {
            total = candidates.size();
            int from = Math.min(query.page() * query.size(),
                    candidates.size());
            int to = Math.min(from + query.size(), candidates.size());
            hits = candidates.subList(from, to);
        } else {
            hits = candidates;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT count(*) FROM record_projection_doc"
                            + where)) {
                bind(ps, params);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    total = rs.getLong(1);
                }
            }
        }
        return new SearchResult(total, hits, backlog.asOf(),
                backlog.count(), backlog.oldestAgeSeconds(),
                backlog.count() > 0 || lastExternalError != null
                        || truncated);
    }

    private SearchResult searchExternal(Connection conn,
                                        ActorContext actor,
                                        SearchQuery query,
                                        List<String> allowedTypes,
                                        Map<String, ProjectionPolicy> policies,
                                        Backlog backlog,
                                        Map<String, CompiledAccess> access)
            throws SQLException {
        int fetch = (query.page() + 1) * query.size() * 4 + 100;
        if (access != null) {
            // Predicate hàng lọc sau chỉ mục ngoài: nạp cửa sổ
            // rộng hơn để tổng sau predicate không hụt lặng lẽ;
            // chạm trần thì gắn nhãn suy giảm.
            fetch = Math.min(SEARCH_CANDIDATE_CAP,
                    Math.max(fetch, 1_000));
        }
        List<Map<String, Object>> raw = external.search(actor.tenantId(),
                allowedTypes, ProjectionPolicy.normalize(query.text()),
                query.status(), query.includeDeleted(), fetch);
        // Khử trùng bản phát lại: giữ row_version mới nhất mỗi bản ghi;
        // lọc lại tenant/loại/trường theo chính sách hiện tại.
        Map<String, Map<String, Object>> byRecord = new LinkedHashMap<>();
        for (Map<String, Object> doc : raw) {
            if (!actor.tenantId().equals(doc.get("tenant_id"))
                    || !allowedTypes.contains(doc.get("type_key"))) {
                continue;
            }
            String key = doc.get("type_key") + ":" + doc.get("record_id");
            Map<String, Object> current = byRecord.get(key);
            if (current == null || versionOf(doc) >= versionOf(current)) {
                byRecord.put(key, doc);
            }
        }
        List<Hit> all = new ArrayList<>();
        for (Map<String, Object> doc : byRecord.values()) {
            String typeKey = String.valueOf(doc.get("type_key"));
            @SuppressWarnings("unchecked")
            Map<String, Object> rawFields = doc.get("fields")
                    instanceof Map<?, ?> map
                    ? (Map<String, Object>) map : Map.of();
            Map<String, Object> fields = policies.get(typeKey)
                    .filterFields(rawFields);
            String normalized = ProjectionPolicy.normalize(query.text());
            if (!normalized.isBlank() && !matchesText(
                    policies.get(typeKey), fields, normalized)) {
                continue;
            }
            boolean matches = query.fieldEquals().entrySet().stream()
                    .allMatch(e -> e.getValue().equals(
                            String.valueOf(fields.get(e.getKey()))));
            if (!matches) {
                continue;
            }
            all.add(new Hit(UUID.fromString(
                    String.valueOf(doc.get("record_id"))), typeKey,
                    String.valueOf(doc.get("status")), fields,
                    Instant.parse(String.valueOf(doc.get("updated_at"))),
                    Boolean.TRUE.equals(doc.get("deleted"))));
        }
        boolean truncated = access != null && raw.size() >= fetch;
        if (access != null) {
            all = verifyHits(conn, actor, query, all, policies, access,
                    ProjectionPolicy.normalize(query.text()));
        }
        all.sort(Comparator.comparing(Hit::updatedAt).reversed());
        int from = Math.min(query.page() * query.size(), all.size());
        int to = Math.min(from + query.size(), all.size());
        return new SearchResult(all.size(), all.subList(from, to),
                backlog.asOf(), backlog.count(),
                backlog.oldestAgeSeconds(),
                backlog.count() > 0 || truncated);
    }

    @Override
    public HistoryResult history(ActorContext actor, String typeKey,
                                 UUID recordId, int limit) {
        int capped = limit <= 0 ? 100 : Math.min(limit, 500);
        return inTx(conn -> {
            ProjectionPolicy policy = definitions
                    .policy(conn, actor.tenantId(), typeKey)
                    .filter(p -> gate != null
                            || ProjectionDefinitions.actorAllowed(
                                    actor, p.definition()))
                    .orElseThrow(() -> new RecordStoreException(
                            ErrorCodes.NOT_FOUND,
                            "Không tìm thấy bản ghi"));
            // GĐ5: lịch sử là bề mặt đọc — hàng ngoài phạm vi =
            // 404 như không tồn tại, payload cắt theo trường
            // actor đọc được trên chính hàng đó.
            Set<String> readable = null;
            if (gate != null) {
                CompiledAccess access = authorizeOrNull(actor,
                        policy.definition(), Operation.READ);
                HotRow hot = loadHotRows(conn, actor.tenantId(),
                        List.of(recordId)).get(recordId);
                if (access == null || hot == null
                        || !typeKey.equals(hot.typeKey())
                        || !rowInScope(actor, access, hot)) {
                    throw new RecordStoreException(
                            ErrorCodes.NOT_FOUND,
                            "Không tìm thấy bản ghi");
                }
                readable = gate.readableFieldsForRow(actor, access,
                        rowMap(hot));
            }
            Set<String> readableFields = readable;
            List<HistoryEntry> entries = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT event_id, op, actor_id, changed_fields::text,"
                            + " payload::text, at"
                            + " FROM record_projection_history"
                            + " WHERE tenant_id = ? AND record_id = ?"
                            + " AND type_key = ? ORDER BY at DESC, seq DESC"
                            + " LIMIT ?")) {
                ps.setString(1, actor.tenantId());
                ps.setObject(2, recordId);
                ps.setString(3, typeKey);
                ps.setInt(4, capped);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        entries.add(new HistoryEntry("change",
                                rs.getString(1), rs.getString(2), null,
                                null, null, rs.getString(3),
                                maskChangedFields(policy,
                                        parseStringList(rs.getString(4)),
                                        readableFields),
                                maskPayload(policy,
                                        parseMap(rs.getString(5)),
                                        readableFields),
                                instant(rs, 6)));
                    }
                }
            }
            // Hợp nhất cửa sổ nóng + chiếu, khử trùng movementId:
            // chồng lấn archive không đếm đôi (F11).
            Map<UUID, HistoryEntry> movements = new LinkedHashMap<>();
            Map<String, BigDecimal> totals = new LinkedHashMap<>();
            collectMovements(conn, actor, typeKey, recordId, policy,
                    movements, true, readableFields);
            collectMovements(conn, actor, typeKey, recordId, policy,
                    movements, false, readableFields);
            for (HistoryEntry entry : movements.values()) {
                totals.merge(entry.fieldKey(),
                        new BigDecimal(entry.delta()), BigDecimal::add);
            }
            entries.addAll(movements.values());
            entries.sort(Comparator.comparing(HistoryEntry::at)
                    .reversed());
            if (entries.size() > capped) {
                entries = new ArrayList<>(entries.subList(0, capped));
            }
            Map<String, String> totalText = new LinkedHashMap<>();
            totals.forEach((k, v) -> totalText.put(k,
                    v.stripTrailingZeros().toPlainString()));
            Backlog backlog = ProjectionDefinitions.isAdmin(actor)
                    ? backlog(conn, actor.tenantId())
                    : backlog(conn, actor.tenantId(), List.of(typeKey));
            return new HistoryResult(entries, totalText, backlog.asOf(),
                    backlog.count());
        });
    }

    private void collectMovements(Connection conn, ActorContext actor,
                                  String typeKey, UUID recordId,
                                  ProjectionPolicy policy,
                                  Map<UUID, HistoryEntry> into,
                                  boolean hot,
                                  Set<String> readableFields)
            throws SQLException {
        String sql = hot
                ? "SELECT id, field_key, delta, balance_after, kind,"
                        + " actor_id, created_at FROM record_movement"
                        + " WHERE tenant_id = ? AND target_record_id = ?"
                        + " AND target_type_key = ?"
                : "SELECT movement_id, field_key, delta, balance_after,"
                        + " kind, actor_id, at"
                        + " FROM record_projection_movement"
                        + " WHERE tenant_id = ? AND target_record_id = ?"
                        + " AND target_type_key = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, actor.tenantId());
            ps.setObject(2, recordId);
            ps.setString(3, typeKey);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String fieldKey = rs.getString(2);
                    if (!policy.isProjectable(fieldKey)
                            || (readableFields != null
                                    && !readableFields
                                            .contains(fieldKey))) {
                        continue;
                    }
                    UUID movementId = rs.getObject(1, UUID.class);
                    into.putIfAbsent(movementId, new HistoryEntry(
                            "movement", "movement:" + movementId,
                            rs.getString(5), fieldKey,
                            rs.getBigDecimal(3).stripTrailingZeros()
                                    .toPlainString(),
                            rs.getBigDecimal(4).stripTrailingZeros()
                                    .toPlainString(),
                            rs.getString(6), List.of(), Map.of(),
                            instant(rs, 7)));
                }
            }
        }
    }

    // ---- Vận hành ----

    @Override
    public Status status(ActorContext actor) {
        requireAdmin(actor);
        return inTx(conn -> {
            Backlog backlog = backlog(conn, actor.tenantId());
            long documents = count(conn,
                    "SELECT count(*) FROM record_projection_doc"
                            + " WHERE tenant_id = ?", actor.tenantId());
            long history = count(conn,
                    "SELECT count(*) FROM record_projection_history"
                            + " WHERE tenant_id = ?", actor.tenantId());
            long movements = count(conn,
                    "SELECT count(*) FROM record_projection_movement"
                            + " WHERE tenant_id = ?", actor.tenantId());
            long failures = count(conn,
                    "SELECT count(*) FROM record_projection_failure"
                            + " WHERE tenant_id = ?", actor.tenantId());
            List<Long> samples;
            synchronized (lagSamplesMs) {
                samples = new ArrayList<>(lagSamplesMs);
            }
            samples.sort(Long::compareTo);
            return new Status(backlog.asOf(), backlog.count(),
                    backlog.oldestAgeSeconds(), documents, history,
                    movements, failures, samples.size(),
                    percentile(samples, 50), percentile(samples, 95),
                    samples.isEmpty() ? 0
                            : samples.get(samples.size() - 1),
                    backlog.count() > 0 || failures > 0
                            || lastExternalError != null);
        });
    }

    @Override
    public AdminResult rebuild(ActorContext actor) {
        requireAdmin(actor);
        UUID runId = startRun(actor, "rebuild");
        try {
            inTx(conn -> {
                for (String table : List.of("record_projection_doc",
                        "record_projection_history",
                        "record_projection_movement",
                        "record_projection_inbox",
                        "record_projection_failure")) {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "DELETE FROM " + table
                                    + " WHERE tenant_id = ?")) {
                        ps.setString(1, actor.tenantId());
                        ps.executeUpdate();
                    }
                }
                resetCursor(conn, actor.tenantId());
                return null;
            });
            // Ảnh chụp nguồn + phát lại chồng lấn an toàn nhờ dedup
            // inbox/khoá tài liệu; vòng lặp tới khi hết tồn đọng
            // hoặc kẹt sự kiện độc (báo trong counts).
            int rounds = 0;
            while (rounds++ < MAX_REBUILD_ROUNDS) {
                int applied = pollTenant(actor.tenantId(),
                        Math.max(1, properties.getBatchSize()));
                Backlog backlog = inTx(conn -> backlog(conn,
                        actor.tenantId()));
                if (backlog.count() == 0 || applied == 0) {
                    break;
                }
            }
            Map<String, Long> counts = inTx(conn -> {
                Map<String, Long> out = new LinkedHashMap<>();
                out.put("documents", count(conn,
                        "SELECT count(*) FROM record_projection_doc"
                                + " WHERE tenant_id = ?",
                        actor.tenantId()));
                out.put("historyEntries", count(conn,
                        "SELECT count(*) FROM record_projection_history"
                                + " WHERE tenant_id = ?",
                        actor.tenantId()));
                out.put("movements", count(conn,
                        "SELECT count(*) FROM record_projection_movement"
                                + " WHERE tenant_id = ?",
                        actor.tenantId()));
                out.put("failures", count(conn,
                        "SELECT count(*) FROM record_projection_failure"
                                + " WHERE tenant_id = ?",
                        actor.tenantId()));
                return out;
            });
            finishRun(runId, "done", counts);
            Backlog backlog = inTx(conn -> backlog(conn, actor.tenantId()));
            return new AdminResult("rebuild", counts, backlog.asOf(),
                    backlog.count());
        } catch (RuntimeException e) {
            finishRun(runId, "failed", Map.of());
            throw e;
        }
    }

    @Override
    public AdminResult desensitize(ActorContext actor) {
        requireAdmin(actor);
        UUID runId = startRun(actor, "desensitize");
        try {
            Map<String, Long> counts = inTx(conn -> {
                Map<String, ProjectionPolicy> policies =
                        definitions.policies(conn, actor.tenantId());
                Map<String, Long> out = new LinkedHashMap<>();
                out.put("documentsCleaned",
                        desensitizeDocuments(conn, actor, policies));
                out.put("historyCleaned",
                        desensitizeHistory(conn, actor, policies));
                out.put("movementsRemoved",
                        desensitizeMovements(conn, actor, policies));
                return out;
            });
            // QA GĐ5 #24: khử nhạy cảm outbox (F10) trước đây
            // không có caller — nối vào cùng endpoint admin này:
            // mọi trường nhạy cảm/suy diễn theo chính sách hiện
            // tại bị gỡ khỏi payload sự kiện đã phát, audit nằm
            // trong event_outbox_redaction của maintenance.
            Map<String, ProjectionPolicy> current = inTx(conn ->
                    definitions.policies(conn, actor.tenantId()));
            var maintenance = new com.example.spike.recordstore
                    .infrastructure.EventOutboxMaintenance(dataSource);
            long outboxScanned = 0;
            long outboxRedacted = 0;
            for (ProjectionPolicy policy : current.values()) {
                for (String field : policy.hiddenFields()) {
                    var result = maintenance.desensitizeField(actor,
                            policy.definition().typeKey(), field,
                            "desensitize theo chinh sach hien tai");
                    outboxScanned += result.scanned();
                    outboxRedacted += result.redacted();
                }
            }
            counts.put("outboxEventsScanned", outboxScanned);
            counts.put("outboxEventsRedacted", outboxRedacted);
            finishRun(runId, "done", counts);
            Backlog backlog = inTx(conn -> backlog(conn, actor.tenantId()));
            return new AdminResult("desensitize", counts, backlog.asOf(),
                    backlog.count());
        } catch (RuntimeException e) {
            finishRun(runId, "failed", Map.of());
            throw e;
        }
    }

    private long desensitizeDocuments(Connection conn, ActorContext actor,
                                      Map<String, ProjectionPolicy> policies)
            throws SQLException {
        long cleaned = 0;
        List<Object[]> rows = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT type_key, record_id, fields::text"
                        + " FROM record_projection_doc"
                        + " WHERE tenant_id = ?")) {
            ps.setString(1, actor.tenantId());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(new Object[] {rs.getString(1),
                            rs.getObject(2, UUID.class),
                            rs.getString(3)});
                }
            }
        }
        for (Object[] row : rows) {
            ProjectionPolicy policy = policies.get((String) row[0]);
            Map<String, Object> before = parseMap((String) row[2]);
            Map<String, Object> after = policy == null ? Map.of()
                    : policy.filterFields(before);
            String searchText = policy == null ? ""
                    : policy.searchText(after);
            if (after.equals(before)) {
                continue;
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE record_projection_doc SET fields = ?::jsonb,"
                            + " search_text = ? WHERE tenant_id = ?"
                            + " AND type_key = ? AND record_id = ?")) {
                ps.setString(1, mapper.writeValueAsString(after));
                ps.setString(2, searchText);
                ps.setString(3, actor.tenantId());
                ps.setString(4, (String) row[0]);
                ps.setObject(5, row[1]);
                cleaned += ps.executeUpdate();
            }
        }
        return cleaned;
    }

    private long desensitizeHistory(Connection conn, ActorContext actor,
                                    Map<String, ProjectionPolicy> policies)
            throws SQLException {
        long cleaned = 0;
        List<Object[]> rows = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT event_id, type_key, changed_fields::text,"
                        + " payload::text FROM record_projection_history"
                        + " WHERE tenant_id = ?")) {
            ps.setString(1, actor.tenantId());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(new Object[] {rs.getString(1),
                            rs.getString(2), rs.getString(3),
                            rs.getString(4)});
                }
            }
        }
        for (Object[] row : rows) {
            ProjectionPolicy policy = policies.get((String) row[1]);
            List<String> changed = policy == null ? List.of()
                    : policy.filterChangedFields(
                            parseStringList((String) row[2]));
            Map<String, Object> payload = policy == null ? Map.of()
                    : policy.filterPayload(parseMap((String) row[3]));
            if (changed.equals(parseStringList((String) row[2]))
                    && payload.equals(parseMap((String) row[3]))) {
                continue;
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE record_projection_history"
                            + " SET changed_fields = ?::jsonb,"
                            + " payload = ?::jsonb WHERE tenant_id = ?"
                            + " AND event_id = ?")) {
                ps.setString(1, mapper.writeValueAsString(changed));
                ps.setString(2, mapper.writeValueAsString(payload));
                ps.setString(3, actor.tenantId());
                ps.setString(4, (String) row[0]);
                cleaned += ps.executeUpdate();
            }
        }
        return cleaned;
    }

    private long desensitizeMovements(Connection conn, ActorContext actor,
                                      Map<String, ProjectionPolicy> policies)
            throws SQLException {
        long removed = 0;
        List<Object[]> rows = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT movement_id, target_type_key, field_key"
                        + " FROM record_projection_movement"
                        + " WHERE tenant_id = ?")) {
            ps.setString(1, actor.tenantId());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(new Object[] {
                            rs.getObject(1, UUID.class), rs.getString(2),
                            rs.getString(3)});
                }
            }
        }
        for (Object[] row : rows) {
            ProjectionPolicy policy = policies.get((String) row[1]);
            if (policy != null && policy.isProjectable((String) row[2])) {
                continue;
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM record_projection_movement"
                            + " WHERE tenant_id = ? AND movement_id = ?")) {
                ps.setString(1, actor.tenantId());
                ps.setObject(2, row[0]);
                removed += ps.executeUpdate();
            }
        }
        return removed;
    }

    @Override
    public AdminResult skipFailure(ActorContext actor, String eventId) {
        requireAdmin(actor);
        UUID runId = startRun(actor, "skip_failure");
        try {
            Map<String, Long> counts = inTx(conn -> {
                String source;
                long seq;
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT source, seq"
                                + " FROM record_projection_failure"
                                + " WHERE tenant_id = ? AND event_id = ?")) {
                    ps.setString(1, actor.tenantId());
                    ps.setString(2, eventId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new RecordStoreException(
                                    ErrorCodes.NOT_FOUND,
                                    "Không tìm thấy sự kiện kẹt");
                        }
                        source = rs.getString(1);
                        seq = rs.getLong(2);
                    }
                }
                claimInbox(conn, actor.tenantId(), eventId);
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO record_projection_skip (tenant_id,"
                                + " event_id, actor_id, at)"
                                + " VALUES (?, ?, ?, ?)"
                                + " ON CONFLICT (tenant_id, event_id)"
                                + " DO NOTHING")) {
                    ps.setString(1, actor.tenantId());
                    ps.setString(2, eventId);
                    ps.setString(3, actor.userId());
                    ps.setObject(4, odt(Instant.now()));
                    ps.executeUpdate();
                }
                Instant at = sourceEventAt(conn, actor.tenantId(), source,
                        seq);
                advanceCursor(conn, actor.tenantId(), source, seq, at);
                try (PreparedStatement ps = conn.prepareStatement(
                        "DELETE FROM record_projection_failure"
                                + " WHERE tenant_id = ? AND event_id = ?")) {
                    ps.setString(1, actor.tenantId());
                    ps.setString(2, eventId);
                    ps.executeUpdate();
                }
                return Map.of("skipped", 1L);
            });
            finishRun(runId, "done", counts);
            pollTenant(actor.tenantId(),
                    Math.max(1, properties.getBatchSize()));
            Backlog backlog = inTx(conn -> backlog(conn, actor.tenantId()));
            return new AdminResult("skip_failure", counts, backlog.asOf(),
                    backlog.count());
        } catch (RuntimeException e) {
            finishRun(runId, "failed", Map.of());
            throw e;
        }
    }

    // ---- Đọc nguồn / cursor / tồn đọng ----

    private List<String> knownTenants() {
        return inTx(conn -> {
            Set<String> tenants = new LinkedHashSet<>();
            String sql = "SELECT tenant_id FROM record_change_log"
                    + " UNION SELECT tenant_id FROM record_movement"
                    + " UNION SELECT substring(consumer_key from 8)"
                    + " FROM record_projection_cursor"
                    + " WHERE consumer_key LIKE 'tenant:%'";
            try (PreparedStatement ps = conn.prepareStatement(sql);
                    ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    tenants.add(rs.getString(1));
                }
            }
            return new ArrayList<>(tenants);
        });
    }

    private List<ChangeEvent> readChanges(String tenantId, int batchSize) {
        return inTx(conn -> {
            long cursor = cursorSeq(conn, tenantId, "change");
            List<ChangeEvent> out = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT seq, record_id, type_key, op,"
                            + " changed_fields::text, payload::text,"
                            + " actor_id, at FROM record_change_log"
                            + " WHERE tenant_id = ? AND seq > ?"
                            + " ORDER BY seq LIMIT ?")) {
                ps.setString(1, tenantId);
                ps.setLong(2, cursor);
                ps.setInt(3, batchSize);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(new ChangeEvent(tenantId, rs.getLong(1),
                                rs.getObject(2, UUID.class),
                                rs.getString(3), rs.getString(4),
                                rs.getString(5), rs.getString(6),
                                rs.getString(7), instant(rs, 8)));
                    }
                }
            }
            return out;
        });
    }

    private List<MovementEvent> readMovements(String tenantId,
                                              int batchSize) {
        return inTx(conn -> {
            long cursor = cursorSeq(conn, tenantId, "movement");
            List<MovementEvent> out = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT seq, id, target_record_id, target_type_key,"
                            + " field_key, delta, balance_after, kind,"
                            + " reason, actor_id, created_at"
                            + " FROM record_movement"
                            + " WHERE tenant_id = ? AND seq > ?"
                            + " ORDER BY seq LIMIT ?")) {
                ps.setString(1, tenantId);
                ps.setLong(2, cursor);
                ps.setInt(3, batchSize);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(new MovementEvent(tenantId, rs.getLong(1),
                                rs.getObject(2, UUID.class),
                                rs.getObject(3, UUID.class),
                                rs.getString(4), rs.getString(5),
                                rs.getBigDecimal(6), rs.getBigDecimal(7),
                                rs.getString(8), rs.getString(9),
                                rs.getString(10), instant(rs, 11)));
                    }
                }
            }
            return out;
        });
    }

    private boolean isSkipped(Connection conn, String tenantId,
                              String eventId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT 1 FROM record_projection_skip"
                        + " WHERE tenant_id = ? AND event_id = ?")) {
            ps.setString(1, tenantId);
            ps.setString(2, eventId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private boolean claimInbox(Connection conn, String tenantId,
                               String eventId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO record_projection_inbox (tenant_id, event_id,"
                        + " applied_at) VALUES (?, ?, ?)"
                        + " ON CONFLICT (tenant_id, event_id) DO NOTHING")) {
            ps.setString(1, tenantId);
            ps.setString(2, eventId);
            ps.setObject(3, odt(Instant.now()));
            return ps.executeUpdate() == 1;
        }
    }

    private void advanceCursor(Connection conn, String tenantId,
                               String source, long seq, Instant at)
            throws SQLException {
        String seqColumn = "change".equals(source) ? "change_seq"
                : "movement_seq";
        String asOfColumn = "change".equals(source) ? "change_as_of"
                : "movement_as_of";
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO record_projection_cursor (consumer_key,"
                        + " change_seq, movement_seq, change_as_of,"
                        + " movement_as_of, updated_at)"
                        + " VALUES (?, 0, 0, NULL, NULL, ?)"
                        + " ON CONFLICT (consumer_key) DO NOTHING")) {
            ps.setString(1, "tenant:" + tenantId);
            ps.setObject(2, odt(Instant.now()));
            ps.executeUpdate();
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE record_projection_cursor SET " + seqColumn
                        + " = GREATEST(" + seqColumn + ", ?), "
                        + asOfColumn + " = CASE WHEN " + seqColumn
                        + " <= ? THEN ? ELSE " + asOfColumn + " END,"
                        + " updated_at = ? WHERE consumer_key = ?")) {
            ps.setLong(1, seq);
            ps.setLong(2, seq);
            ps.setObject(3, at == null ? null : odt(at));
            ps.setObject(4, odt(Instant.now()));
            ps.setString(5, "tenant:" + tenantId);
            ps.executeUpdate();
        }
    }

    private void resetCursor(Connection conn, String tenantId)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO record_projection_cursor (consumer_key,"
                        + " change_seq, movement_seq, updated_at)"
                        + " VALUES (?, 0, 0, ?)"
                        + " ON CONFLICT (consumer_key) DO UPDATE SET"
                        + " change_seq = 0, movement_seq = 0,"
                        + " change_as_of = NULL, movement_as_of = NULL,"
                        + " updated_at = EXCLUDED.updated_at")) {
            ps.setString(1, "tenant:" + tenantId);
            ps.setObject(2, odt(Instant.now()));
            ps.executeUpdate();
        }
    }

    private long cursorSeq(Connection conn, String tenantId, String source)
            throws SQLException {
        String column = "change".equals(source) ? "change_seq"
                : "movement_seq";
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT " + column + " FROM record_projection_cursor"
                        + " WHERE consumer_key = ?")) {
            ps.setString(1, "tenant:" + tenantId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        }
    }

    private Backlog backlog(Connection conn, String tenantId)
            throws SQLException {
        return backlog(conn, tenantId, null);
    }

    /**
     * Tồn đọng trong phạm vi loại actor thấy được ({@code null} =
     * toàn tenant, chỉ đường admin). {@code asOf} là mốc cursor
     * tenant — thời điểm, không phải số lượng dữ liệu người khác.
     */
    private Backlog backlog(Connection conn, String tenantId,
                            List<String> typeScope)
            throws SQLException {
        long changeCursor = cursorSeq(conn, tenantId, "change");
        long movementCursor = cursorSeq(conn, tenantId, "movement");
        Instant changeAsOf = null;
        Instant movementAsOf = null;
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT change_as_of, movement_as_of"
                        + " FROM record_projection_cursor"
                        + " WHERE consumer_key = ?")) {
            ps.setString(1, "tenant:" + tenantId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    changeAsOf = instant(rs, 1);
                    movementAsOf = instant(rs, 2);
                }
            }
        }
        long count = 0;
        Instant oldest = null;
        String changeScope = typeScope == null ? ""
                : " AND type_key = ANY(?)";
        String movementScope = typeScope == null ? ""
                : " AND target_type_key = ANY(?)";
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT count(*), min(at) FROM record_change_log"
                        + " WHERE tenant_id = ? AND seq > ?"
                        + changeScope)) {
            ps.setString(1, tenantId);
            ps.setLong(2, changeCursor);
            if (typeScope != null) {
                ps.setArray(3, conn.createArrayOf("text",
                        typeScope.toArray(new String[0])));
            }
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                count += rs.getLong(1);
                oldest = instant(rs, 2);
            }
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT count(*), min(created_at) FROM record_movement"
                        + " WHERE tenant_id = ? AND seq > ?"
                        + movementScope)) {
            ps.setString(1, tenantId);
            ps.setLong(2, movementCursor);
            if (typeScope != null) {
                ps.setArray(3, conn.createArrayOf("text",
                        typeScope.toArray(new String[0])));
            }
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                count += rs.getLong(1);
                Instant movementOldest = instant(rs, 2);
                if (movementOldest != null && (oldest == null
                        || movementOldest.isBefore(oldest))) {
                    oldest = movementOldest;
                }
            }
        }
        Instant asOf = changeAsOf;
        if (movementAsOf != null
                && (asOf == null || movementAsOf.isBefore(asOf))) {
            asOf = movementAsOf;
        }
        long age = oldest == null ? 0
                : Math.max(0, Duration.between(oldest, Instant.now())
                        .getSeconds());
        return new Backlog(asOf, count, age);
    }

    private void recordFailure(String tenantId, String eventId,
                               String source, long seq,
                               RuntimeException failure) {
        try {
            inTx(conn -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO record_projection_failure"
                                + " (tenant_id, event_id, source, seq,"
                                + " error, attempts, first_failed_at,"
                                + " last_failed_at)"
                                + " VALUES (?, ?, ?, ?, ?, 1, ?, ?)"
                                + " ON CONFLICT (tenant_id, event_id)"
                                + " DO UPDATE SET attempts ="
                                + " record_projection_failure.attempts + 1,"
                                + " error = EXCLUDED.error,"
                                + " last_failed_at ="
                                + " EXCLUDED.last_failed_at")) {
                    Instant now = Instant.now();
                    ps.setString(1, tenantId);
                    ps.setString(2, eventId);
                    ps.setString(3, source);
                    ps.setLong(4, seq);
                    String message = failure.getMessage() == null
                            ? failure.getClass().getSimpleName()
                            : failure.getMessage();
                    ps.setString(5, message.length() <= 2000 ? message
                            : message.substring(0, 2000));
                    ps.setObject(6, odt(now));
                    ps.setObject(7, odt(now));
                    ps.executeUpdate();
                }
                return null;
            });
        } catch (RuntimeException e) {
            LOG.warn("Cannot record projection failure {}: {}", eventId,
                    e.getMessage());
        }
    }

    private Instant sourceEventAt(Connection conn, String tenantId,
                                  String source, long seq)
            throws SQLException {
        String sql = "change".equals(source)
                ? "SELECT at FROM record_change_log"
                        + " WHERE tenant_id = ? AND seq = ?"
                : "SELECT created_at FROM record_movement"
                        + " WHERE tenant_id = ? AND seq = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tenantId);
            ps.setLong(2, seq);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? instant(rs, 1) : Instant.now();
            }
        }
    }

    // ---- Hỗ trợ ----

    private List<String> allowedTypes(ActorContext actor,
                                      Map<String, ProjectionPolicy> policies,
                                      List<String> requested) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, ProjectionPolicy> entry
                : policies.entrySet()) {
            if (!requested.isEmpty()
                    && !requested.contains(entry.getKey())) {
                continue;
            }
            if (ProjectionDefinitions.actorAllowed(actor,
                    entry.getValue().definition())) {
                out.add(entry.getKey());
            }
        }
        return out;
    }

    private void validateFieldFilters(
            SearchQuery query, List<String> allowedTypes,
            Map<String, ProjectionPolicy> policies,
            Map<String, CompiledAccess> access) {
        for (String field : query.fieldEquals().keySet()) {
            boolean projectableSomewhere = allowedTypes.stream()
                    .anyMatch(type -> policies.get(type)
                            .isProjectable(field));
            if (!projectableSomewhere) {
                // Cùng một lỗi cho trường không tồn tại, trường ẩn
                // và trường ngoài allowlist: không xác nhận tồn tại.
                throw new RecordStoreException(
                        ErrorCodes.QUERY_FIELD_NOT_ALLOWED,
                        "Trường lọc không được phép: " + field);
            }
            if (access != null) {
                // Lọc trên trường ẩn là oracle dò giá trị (thiết
                // kế §0.3): loại nào có trường đó mà actor không
                // đọc đồng nhất được thì lỗi nêu trường, không
                // lặng lẽ bỏ điều kiện.
                for (String type : allowedTypes) {
                    ProjectionPolicy policy = policies.get(type);
                    if (policy.definition().field(field) == null) {
                        continue;
                    }
                    if (policy.isHidden(field)) {
                        throw new RecordStoreException(
                                ErrorCodes.QUERY_FIELD_NOT_ALLOWED,
                                "Trường lọc không được phép: " + field);
                    }
                    gate.assertFieldQueryable(access.get(type), field);
                }
            }
        }
    }

    // ---- Cổng phân quyền GĐ5: search/history/export ----

    /**
     * Authorize từng loại cho một thao tác; loại bị cổng từ chối
     * (ném lỗi hoặc không grant nào và không phải admin) vắng mặt
     * khỏi kết quả — bề mặt đa loại không lộ loại nào tồn tại.
     */
    private Map<String, CompiledAccess> authorizeTypes(
            ActorContext actor,
            Map<String, ProjectionPolicy> policies,
            List<String> requested, Operation operation) {
        Map<String, CompiledAccess> out = new LinkedHashMap<>();
        for (Map.Entry<String, ProjectionPolicy> entry
                : policies.entrySet()) {
            if (!requested.isEmpty()
                    && !requested.contains(entry.getKey())) {
                continue;
            }
            CompiledAccess access = authorizeOrNull(actor,
                    entry.getValue().definition(), operation);
            if (access != null) {
                out.put(entry.getKey(), access);
            }
        }
        return out;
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

    /** Hàng nóng tối thiểu để kiểm predicate + mặt nạ trường. */
    record HotRow(UUID id, String typeKey, String status,
                  Map<String, Object> data, String createdBy,
                  String updatedBy, Instant deletedAt) {
    }

    /**
     * Map hàng đưa cho cổng: dữ liệu trường + khoá hệ thống.
     * Giá trị giữ nguyên dạng lưu (decimal là chuỗi) — cổng tự
     * ép kiểu theo định nghĩa khi so predicate.
     */
    static Map<String, Object> rowMap(String typeKey, String status,
                                      Map<String, Object> data,
                                      String createdBy,
                                      String updatedBy, UUID id,
                                      String tenantId) {
        Map<String, Object> row = new LinkedHashMap<>();
        if (data != null) {
            row.putAll(data);
        }
        row.put("id", id == null ? null : id.toString());
        row.put("typeKey", typeKey);
        row.put("status", status);
        row.put("tenantId", tenantId);
        row.put("createdBy", createdBy);
        row.put("updatedBy", updatedBy);
        return row;
    }

    private Map<String, Object> rowMap(HotRow hot) {
        return rowMap(hot.typeKey(), hot.status(), hot.data(),
                hot.createdBy(), hot.updatedBy(), hot.id(), null);
    }

    /** Admin qua cổng, hoặc bất kỳ grant nào khớp hàng. */
    private boolean rowInScope(ActorContext actor,
                               CompiledAccess access, HotRow hot) {
        if (access.admin()) {
            return true;
        }
        Map<String, Object> row = rowMap(hot);
        for (DataGrant grant : access.grants()) {
            if (gate.rowMatches(actor, grant, row)) {
                return true;
            }
        }
        return false;
    }

    private Map<UUID, HotRow> loadHotRows(Connection conn,
                                          String tenantId,
                                          List<UUID> ids)
            throws SQLException {
        Map<UUID, HotRow> out = new LinkedHashMap<>();
        if (ids.isEmpty()) {
            return out;
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, type_key, status, data::text, created_by,"
                        + " updated_by, deleted_at"
                        + " FROM record_instance"
                        + " WHERE tenant_id = ? AND id = ANY(?)")) {
            ps.setString(1, tenantId);
            ps.setArray(2, conn.createArrayOf("uuid",
                    ids.toArray(new UUID[0])));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID id = rs.getObject(1, UUID.class);
                    out.put(id, new HotRow(id, rs.getString(2),
                            rs.getString(3),
                            parseMap(rs.getString(4)),
                            rs.getString(5), rs.getString(6),
                            instant(rs, 7)));
                }
            }
        }
        return out;
    }

    /**
     * Lọc ứng viên chiếu qua cổng trên bản ghi nóng: hàng ngoài
     * predicate, hàng đã biến mất/xoá (khi không includeDeleted)
     * vắng mặt; trường cắt theo quyền đọc trên chính hàng đó;
     * khớp văn bản và fieldEquals kiểm lại trên dữ liệu đã cắt/
     * nóng để trường ẩn không thành oracle qua tồn tại hay tổng.
     */
    private List<Hit> verifyHits(Connection conn, ActorContext actor,
                                 SearchQuery query, List<Hit> candidates,
                                 Map<String, ProjectionPolicy> policies,
                                 Map<String, CompiledAccess> access,
                                 String normalizedText)
            throws SQLException {
        Map<UUID, HotRow> hot = loadHotRows(conn, actor.tenantId(),
                candidates.stream().map(Hit::recordId).toList());
        List<Hit> out = new ArrayList<>();
        for (Hit hit : candidates) {
            HotRow row = hot.get(hit.recordId());
            CompiledAccess typeAccess = access.get(hit.typeKey());
            if (row == null || typeAccess == null
                    || !hit.typeKey().equals(row.typeKey())) {
                continue;
            }
            if (row.deletedAt() != null && !query.includeDeleted()) {
                continue;
            }
            if (!rowInScope(actor, typeAccess, row)) {
                continue;
            }
            ProjectionPolicy policy = policies.get(hit.typeKey());
            Set<String> readable = gate.readableFieldsForRow(actor,
                    typeAccess, rowMap(row));
            Map<String, Object> masked = maskFields(hit.fields(),
                    readable, typeAccess.hiddenFields());
            if (!normalizedText.isBlank() && !matchesText(policy,
                    masked, normalizedText)) {
                continue;
            }
            boolean filterMatches = query.fieldEquals().entrySet()
                    .stream().allMatch(e -> {
                        Object value = row.data().get(e.getKey());
                        return value != null && e.getValue().equals(
                                String.valueOf(value));
                    });
            if (!filterMatches) {
                continue;
            }
            out.add(new Hit(hit.recordId(), hit.typeKey(),
                    hit.status(), masked, hit.updatedAt(),
                    hit.deleted() || row.deletedAt() != null));
        }
        return out;
    }

    /** Giữ trường đọc được, bỏ trường ẩn của cổng; thứ tự giữ nguyên. */
    static Map<String, Object> maskFields(Map<String, Object> fields,
                                          Set<String> readable,
                                          Set<String> hidden) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (fields == null) {
            return out;
        }
        for (Map.Entry<String, Object> entry : fields.entrySet()) {
            if (readable != null && !readable.contains(entry.getKey())) {
                continue;
            }
            if (hidden != null && hidden.contains(entry.getKey())) {
                continue;
            }
            out.put(entry.getKey(), entry.getValue());
        }
        return out;
    }

    private static List<String> maskChangedFields(
            ProjectionPolicy policy, List<String> changed,
            Set<String> readable) {
        List<String> filtered = policy.filterChangedFields(changed);
        if (readable == null) {
            return filtered;
        }
        return filtered.stream().filter(readable::contains).toList();
    }

    private Map<String, Object> maskPayload(ProjectionPolicy policy,
                                            Map<String, Object> payload,
                                            Set<String> readable) {
        Map<String, Object> filtered = policy.filterPayload(payload);
        if (readable == null) {
            return filtered;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        filtered.forEach((side, values) -> {
            if (values instanceof Map<?, ?> map) {
                Map<String, Object> flat = new LinkedHashMap<>();
                map.forEach((k, v) -> flat.put(String.valueOf(k), v));
                out.put(side, maskFields(flat, readable, Set.of()));
            }
        });
        return out;
    }

    // ---- Xuất CSV qua cổng EXPORT ----

    /** Kết quả xuất: nội dung CSV + số dòng + cờ bị cắt trần. */
    public record ExportResult(String csv, int rows, boolean truncated,
                               long policyVersion) {
    }

    /**
     * Xuất CSV tối thiểu một loại qua cổng {@code EXPORT} (thiết
     * kế §3: có read không tự có export). Cùng predicate hàng +
     * mặt nạ trường theo hàng; trường sensitive/suy diễn vắng
     * tuyệt đối kể cả admin; cột là trường không ẩn với actor,
     * ô của hàng không đọc được trường đó để trống. Trần dòng
     * {@link #EXPORT_MAX_ROWS}, trần quét
     * {@link #EXPORT_SCAN_CAP} — chạm trần thì {@code truncated}
     * để giao diện nói thật, không cắt lặng. Vắng cổng = đóng.
     */
    public ExportResult exportCsv(ActorContext actor, String typeKey,
                                  int limit) {
        if (gate == null) {
            throw new RecordStoreException("RECORD_FORBIDDEN",
                    "Xuất dữ liệu chưa được bật cho tenant này");
        }
        int cap = limit <= 0 ? EXPORT_DEFAULT_ROWS
                : Math.min(limit, EXPORT_MAX_ROWS);
        return inTx(conn -> {
            ProjectionPolicy policy = definitions
                    .policy(conn, actor.tenantId(), typeKey)
                    .orElseThrow(() -> new RecordStoreException(
                            ErrorCodes.NOT_FOUND,
                            "Không tìm thấy loại bản ghi"));
            RecordTypeDefinition definition = policy.definition();
            CompiledAccess access = authorizeOrNull(actor, definition,
                    Operation.EXPORT);
            if (access == null) {
                throw new RecordStoreException("RECORD_FORBIDDEN",
                        "Không có quyền xuất loại bản ghi này");
            }
            List<String> columns = exportColumns(definition, policy,
                    access);
            List<List<String>> rows = new ArrayList<>();
            boolean truncated = false;
            int scanned = 0;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, status, data::text, created_by,"
                            + " updated_by FROM record_instance"
                            + " WHERE tenant_id = ? AND type_key = ?"
                            + " AND deleted_at IS NULL"
                            + " ORDER BY created_at, id LIMIT ?")) {
                ps.setString(1, actor.tenantId());
                ps.setString(2, typeKey);
                ps.setInt(3, EXPORT_SCAN_CAP + 1);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        scanned++;
                        if (scanned > EXPORT_SCAN_CAP) {
                            truncated = true;
                            break;
                        }
                        HotRow hot = new HotRow(
                                rs.getObject(1, UUID.class), typeKey,
                                rs.getString(2),
                                parseMap(rs.getString(3)),
                                rs.getString(4), rs.getString(5),
                                null);
                        if (!rowInScope(actor, access, hot)) {
                            continue;
                        }
                        if (rows.size() >= cap) {
                            truncated = true;
                            break;
                        }
                        Set<String> readable = access.admin() ? null
                                : gate.readableFieldsForRow(actor,
                                        access, rowMap(hot));
                        rows.add(exportRow(hot, columns, readable));
                    }
                }
            }
            LOG.info("audit export tenant={} actor={} type={}"
                            + " rows={} truncated={} policyVersion={}",
                    actor.tenantId(), actor.userId(), typeKey,
                    rows.size(), truncated, access.policyVersion());
            List<String> header = new ArrayList<>(
                    List.of("id", "status"));
            header.addAll(columns);
            return new ExportResult(buildCsv(header, rows), rows.size(),
                    truncated, access.policyVersion());
        });
    }

    private static List<String> exportColumns(
            RecordTypeDefinition definition, ProjectionPolicy policy,
            CompiledAccess access) {
        List<String> columns = new ArrayList<>();
        for (FieldDef field : definition.safeFields()) {
            if (field == null || field.name() == null
                    || field.sensitive()
                    || policy.isHidden(field.name())) {
                continue;
            }
            if (!access.admin() && access.hiddenFields() != null
                    && access.hiddenFields().contains(field.name())) {
                continue;
            }
            columns.add(field.name());
        }
        return columns;
    }

    private List<String> exportRow(HotRow hot, List<String> columns,
                                   Set<String> readable) {
        List<String> row = new ArrayList<>();
        row.add(hot.id().toString());
        row.add(hot.status());
        for (String column : columns) {
            if (readable != null && !readable.contains(column)) {
                row.add("");
                continue;
            }
            row.add(cellText(hot.data().get(column)));
        }
        return row;
    }

    private String cellText(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof Map<?, ?> || value instanceof List<?>) {
            return mapper.writeValueAsString(value);
        }
        return String.valueOf(value);
    }

    /** CSV RFC 4180 + chặn formula injection ở ô mở đầu =,+,-,@. */
    static String buildCsv(List<String> header,
                           List<List<String>> rows) {
        StringBuilder out = new StringBuilder();
        appendCsvRow(out, header);
        for (List<String> row : rows) {
            appendCsvRow(out, row);
        }
        return out.toString();
    }

    private static void appendCsvRow(StringBuilder out,
                                     List<String> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(csvCell(cells.get(i)));
        }
        out.append("\r\n");
    }

    static String csvCell(String value) {
        String cell = value == null ? "" : value;
        if (!cell.isEmpty() && "=+-@\t\r".indexOf(cell.charAt(0)) >= 0) {
            cell = "'" + cell;
        }
        if (cell.contains(",") || cell.contains("\"")
                || cell.contains("\n") || cell.contains("\r")) {
            return "\"" + cell.replace("\"", "\"\"") + "\"";
        }
        return cell;
    }

    private void requireAdmin(ActorContext actor) {
        if (!ProjectionDefinitions.isAdmin(actor)) {
            throw new RecordStoreException("RECORD_FORBIDDEN",
                    "Chỉ quản trị tenant thực hiện được thao tác này");
        }
    }

    private UUID startRun(ActorContext actor, String kind) {
        UUID id = UUID.randomUUID();
        inTx(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO record_projection_admin_run (id, kind,"
                            + " tenant_id, status, actor_id, started_at)"
                            + " VALUES (?, ?, ?, 'running', ?, ?)")) {
                ps.setObject(1, id);
                ps.setString(2, kind);
                ps.setString(3, actor.tenantId());
                ps.setString(4, actor.userId());
                ps.setObject(5, odt(Instant.now()));
                ps.executeUpdate();
            }
            return null;
        });
        return id;
    }

    private void finishRun(UUID id, String status,
                           Map<String, Long> counts) {
        try {
            inTx(conn -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE record_projection_admin_run"
                                + " SET status = ?, counts = ?::jsonb,"
                                + " finished_at = ? WHERE id = ?")) {
                    ps.setString(1, status);
                    ps.setString(2, mapper.writeValueAsString(counts));
                    ps.setObject(3, odt(Instant.now()));
                    ps.setObject(4, id);
                    ps.executeUpdate();
                }
                return null;
            });
        } catch (RuntimeException e) {
            LOG.warn("Cannot finish projection admin run: {}",
                    e.getMessage());
        }
    }

    private InstanceRow loadInstance(Connection conn, String tenantId,
                                     UUID recordId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, type_key, status, data::text, row_version,"
                        + " updated_at, deleted_at FROM record_instance"
                        + " WHERE tenant_id = ? AND id = ?")) {
            ps.setString(1, tenantId);
            ps.setObject(2, recordId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return new InstanceRow(rs.getObject(1, UUID.class),
                        rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getLong(5), instant(rs, 6), instant(rs, 7));
            }
        }
    }

    private long count(Connection conn, String sql, String tenantId)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tenantId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private void sampleLag(Instant eventAt) {
        long lag = Math.max(0,
                Duration.between(eventAt, Instant.now()).toMillis());
        synchronized (lagSamplesMs) {
            lagSamplesMs.addLast(lag);
            while (lagSamplesMs.size() > MAX_LAG_SAMPLES) {
                lagSamplesMs.removeFirst();
            }
        }
    }

    private static long percentile(List<Long> sorted, int percent) {
        if (sorted.isEmpty()) {
            return 0;
        }
        int index = (int) Math.ceil(percent / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(index, sorted.size() - 1)));
    }

    private static boolean matchesText(ProjectionPolicy policy,
                                       Map<String, Object> fields,
                                       String normalized) {
        String text = policy.searchText(fields);
        for (String token : normalized.split("\\s+")) {
            if (!text.contains(token)) {
                return false;
            }
        }
        return true;
    }

    private static long versionOf(Map<String, Object> doc) {
        Object value = doc.get("row_version");
        return value instanceof Number number ? number.longValue() : 0;
    }

    private static String escapeLike(String token) {
        return token.replace("\\", "\\\\").replace("%", "\\%")
                .replace("_", "\\_");
    }

    private static void bind(PreparedStatement ps, List<Object> params)
            throws SQLException {
        for (int i = 0; i < params.size(); i++) {
            Object param = params.get(i);
            if (param instanceof String[] array) {
                ps.setArray(i + 1,
                        ps.getConnection().createArrayOf("text", array));
            } else {
                ps.setObject(i + 1, param);
            }
        }
    }

    private Map<String, Object> parseMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> parsed = mapper.convertValue(
                mapper.readTree(json), Map.class);
        return parsed == null ? Map.of() : parsed;
    }

    private List<String> parseStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        @SuppressWarnings("unchecked")
        List<String> parsed = mapper.convertValue(mapper.readTree(json),
                List.class);
        return parsed == null ? List.of() : parsed;
    }

    private static OffsetDateTime odt(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet rs, int column)
            throws SQLException {
        Timestamp timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }

    @FunctionalInterface
    private interface TxWork<T> {
        T run(Connection conn) throws Exception;
    }

    private <T> T inTx(TxWork<T> work) {
        try (Connection conn = dataSource.getConnection()) {
            boolean previous = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                T result = work.run(conn);
                conn.commit();
                return result;
            } catch (Exception e) {
                conn.rollback();
                if (e instanceof RuntimeException runtime) {
                    throw runtime;
                }
                throw new IllegalStateException(e);
            } finally {
                conn.setAutoCommit(previous);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    void shutdown() {
        executor.shutdownNow();
    }

    private record Backlog(Instant asOf, long count,
                           long oldestAgeSeconds) {
    }

    private record InstanceRow(UUID id, String typeKey, String status,
                               String dataJson, long rowVersion,
                               Instant updatedAt, Instant deletedAt) {
    }

    private record ChangeEvent(String tenantId, long seq, UUID recordId,
                               String typeKey, String op,
                               String changedFieldsJson, String payloadJson,
                               String actorId, Instant at) {
        String eventId() {
            return "change:" + seq;
        }
    }

    private record MovementEvent(String tenantId, long seq, UUID movementId,
                                 UUID targetRecordId, String targetTypeKey,
                                 String fieldKey, BigDecimal delta,
                                 BigDecimal balanceAfter, String kind,
                                 String reason, String actorId,
                                 Instant at) {
        String eventId() {
            return "movement:" + movementId;
        }
    }
}
