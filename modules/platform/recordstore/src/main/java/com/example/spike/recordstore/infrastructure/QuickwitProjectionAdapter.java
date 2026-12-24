package com.example.spike.recordstore.infrastructure;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Adapter chỉ mục ngoài (Quickwit) cho lớp chiếu bản ghi. Chỉ dùng
 * khi cấu hình bật tường minh; mặc định chiếu cục bộ tương đương
 * trong PostgreSQL. Tài liệu mang {@code event_id} ổn định và
 * {@code row_version}: phát lại tạo bản trùng, đọc khử trùng theo
 * bản ghi giữ version mới nhất (cùng mẫu chiếu audit). Mọi truy vấn
 * bắt buộc predicate tenant + loại do tầng core sinh, không nhận
 * tenant từ tham số người dùng.
 */
@Component
@Profile("postgres")
public class QuickwitProjectionAdapter {

    public static class ProjectionIndexException extends RuntimeException {
        public ProjectionIndexException(String message) {
            super(message);
        }

        public ProjectionIndexException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final ProjectionProperties properties;
    private final ProjectionIndexTransport transport;
    private final ObjectMapper mapper = new ObjectMapper();
    private volatile boolean indexEnsured;

    public QuickwitProjectionAdapter(ProjectionProperties properties,
                                     ProjectionIndexTransport transport) {
        this.properties = properties;
        this.transport = transport;
    }

    public boolean enabled() {
        return properties.isExternalEnabled();
    }

    /** Nạp NDJSON tài liệu chiếu; lỗi ném để caller ghi suy giảm. */
    public void ingest(List<Map<String, Object>> documents) {
        if (documents.isEmpty()) {
            return;
        }
        ensureIndex();
        StringBuilder ndjson = new StringBuilder();
        for (Map<String, Object> doc : documents) {
            ndjson.append(mapper.writeValueAsString(doc)).append('\n');
        }
        ProjectionIndexTransport.Response response = send("POST",
                "/api/v1/" + properties.getExternalIndex()
                        + "/ingest?commit=wait_for",
                ndjson.toString(), "application/x-ndjson");
        if (!response.is2xx()) {
            indexEnsured = false;
            throw new ProjectionIndexException(
                    "ingest failed: HTTP " + response.status());
        }
        JsonNode body = parse(response.body());
        if (body.path("num_rejected_docs").asLong(0) > 0) {
            throw new ProjectionIndexException("ingest rejected docs");
        }
    }

    /**
     * Tìm trên chỉ mục ngoài. Trả tài liệu thô (chưa khử trùng/lọc
     * chính sách — tầng trên làm cả hai trước khi trả người dùng).
     */
    public List<Map<String, Object>> search(String tenantId,
                                            List<String> typeKeys,
                                            String normalizedText,
                                            String status,
                                            boolean includeDeleted,
                                            int maxHits) {
        ensureIndex();
        StringBuilder query = new StringBuilder();
        query.append("tenant_id:").append(escape(tenantId));
        if (!typeKeys.isEmpty()) {
            query.append(" AND type_key:(");
            for (int i = 0; i < typeKeys.size(); i++) {
                if (i > 0) {
                    query.append(" OR ");
                }
                query.append(escape(typeKeys.get(i)));
            }
            query.append(')');
        }
        if (status != null && !status.isBlank()) {
            query.append(" AND status:").append(escape(status));
        }
        if (!includeDeleted) {
            query.append(" AND deleted:false");
        }
        if (normalizedText != null && !normalizedText.isBlank()) {
            for (String token : normalizedText.split("\\s+")) {
                query.append(" AND search_text:")
                        .append(escape(token));
            }
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("query", query.toString());
        body.put("max_hits", Math.max(1, maxHits));
        body.put("sort_by", "-updated_at");
        ProjectionIndexTransport.Response response = send("POST",
                "/api/v1/" + properties.getExternalIndex() + "/search",
                mapper.writeValueAsString(body), "application/json");
        if (!response.is2xx()) {
            indexEnsured = false;
            throw new ProjectionIndexException(
                    "search failed: HTTP " + response.status());
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (JsonNode hit : parse(response.body()).path("hits")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> doc = mapper.convertValue(hit,
                    Map.class);
            out.add(doc);
        }
        return out;
    }

    void ensureIndex() {
        if (indexEnsured) {
            return;
        }
        String index = properties.getExternalIndex();
        ProjectionIndexTransport.Response existing = send("GET",
                "/api/v1/indexes/" + index, null, null);
        if (existing.is2xx()) {
            indexEnsured = true;
            return;
        }
        if (existing.status() != 404) {
            throw new ProjectionIndexException(
                    "index lookup failed: HTTP " + existing.status());
        }
        ProjectionIndexTransport.Response created = send("POST",
                "/api/v1/indexes",
                mapper.writeValueAsString(indexConfig("0.9")),
                "application/json");
        if (!created.is2xx()) {
            created = send("POST", "/api/v1/indexes",
                    mapper.writeValueAsString(indexConfig("0.7")),
                    "application/json");
        }
        if (!created.is2xx()) {
            throw new ProjectionIndexException(
                    "index create failed: HTTP " + created.status());
        }
        indexEnsured = true;
    }

    Map<String, Object> indexConfig(String version) {
        List<Map<String, Object>> fields = new ArrayList<>();
        for (String raw : List.of("event_id", "tenant_id", "type_key",
                "record_id", "status")) {
            fields.add(rawField(raw));
        }
        fields.add(Map.of("name", "deleted", "type", "bool",
                "fast", true, "stored", true));
        fields.add(Map.of("name", "row_version", "type", "u64",
                "fast", true, "stored", true));
        fields.add(Map.of("name", "updated_at", "type", "datetime",
                "input_formats", List.of("rfc3339"),
                "output_format", "rfc3339", "precision", "milliseconds",
                "fast", true, "stored", true));
        fields.add(Map.of("name", "search_text", "type", "text",
                "tokenizer", "default", "record", "position",
                "stored", true));
        fields.add(Map.of("name", "fields", "type", "json",
                "tokenizer", "raw", "stored", true));
        Map<String, Object> docMapping = new LinkedHashMap<>();
        docMapping.put("mode", "strict");
        docMapping.put("timestamp_field", "updated_at");
        docMapping.put("tag_fields", List.of("tenant_id", "type_key"));
        docMapping.put("field_mappings", fields);
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("version", version);
        config.put("index_id", properties.getExternalIndex());
        config.put("doc_mapping", docMapping);
        config.put("indexing_settings", Map.of(
                "commit_timeout_secs", 10,
                "resources", Map.of("heap_size", 268435456)));
        return config;
    }

    private static Map<String, Object> rawField(String name) {
        Map<String, Object> field = new LinkedHashMap<>();
        field.put("name", name);
        field.put("type", "text");
        field.put("tokenizer", "raw");
        field.put("fast", true);
        field.put("stored", true);
        return field;
    }

    private ProjectionIndexTransport.Response send(String method,
                                                   String path,
                                                   String body,
                                                   String contentType) {
        try {
            return transport.send(method, path, body, contentType,
                    properties.getExternalTimeoutMs());
        } catch (Exception e) {
            throw new ProjectionIndexException(
                    "index transport failed: " + e.getMessage(), e);
        }
    }

    private JsonNode parse(String body) {
        try {
            return mapper.readTree(body == null ? "{}" : body);
        } catch (RuntimeException e) {
            throw new ProjectionIndexException("invalid index JSON", e);
        }
    }

    static String escape(String value) {
        return value.replaceAll("([+\\-!(){}\\[\\]^\"~*?:\\\\/])",
                "\\\\$1");
    }
}
