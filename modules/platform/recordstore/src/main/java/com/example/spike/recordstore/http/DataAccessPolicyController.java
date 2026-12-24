package com.example.spike.recordstore.http;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Quản trị chính sách phân quyền dữ liệu GĐ5 (lát C, thiết kế
 * §7): CRUD draft/publish/retire/list + mô phỏng actor mẫu ×
 * loại. Chỉ admin tenant; tenant luôn từ danh tính đã xác thực,
 * không từ tham số. Lỗi sanitized: nêu vị trí/trường sai, không
 * echo payload, không raw id thừa.
 *
 * <p>Mô phỏng chạy qua {@link DataAccessGate} trên chính sách
 * <em>đã publish</em> (hợp đồng cổng không có authorize bản
 * draft) — mô phỏng draft là partial ghi rõ, không giả lập bằng
 * logic thứ hai lệch cổng thật.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class DataAccessPolicyController {

    private static final Logger LOG =
            LoggerFactory.getLogger(DataAccessPolicyController.class);
    private static final String ADMIN_GROUP = "admin";
    private static final int MAX_GRANTS = 512;
    private static final int MAX_PREDICATE_LENGTH = 4_000;
    private static final Set<String> SUBJECT_KINDS = Set.of("group",
            "user", "orgUnit", "tenantRole", "automation", "agent");
    private static final Set<String> OPERATIONS = Set.of("read",
            "create", "update", "delete", "transition", "export",
            "aggregate", "search");

    private final ObjectProvider<DataAccessPolicyStore> stores;
    private final ObjectProvider<DataAccessGate> gates;
    private final RecordStore recordStore;
    private final ActorFactory actors;
    private final ObjectMapper mapper = new ObjectMapper();

    public DataAccessPolicyController(
            ObjectProvider<DataAccessPolicyStore> stores,
            ObjectProvider<DataAccessGate> gates,
            RecordStore recordStore, ActorFactory actors) {
        this.stores = stores;
        this.gates = gates;
        this.recordStore = recordStore;
        this.actors = actors;
    }

    public record DraftRequest(JsonNode grants) {
    }

    public record SimulateRequest(String userId, List<String> groups,
                                  String typeKey, String operation) {
    }

    @GetMapping(ApiPaths.DATA_ACCESS_POLICIES)
    public List<Map<String, Object>> list(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        ActorContext actor = requireAdmin(user, tenant, groups);
        return store().list(actor.tenantId()).stream()
                .map(this::summary).toList();
    }

    @GetMapping(ApiPaths.DATA_ACCESS_POLICY)
    public Map<String, Object> get(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String policyKey,
            @RequestParam(required = false) Integer version) {
        ActorContext actor = requireAdmin(user, tenant, groups);
        DataAccessPolicyStore store = store();
        var found = version != null
                ? store.find(actor.tenantId(), policyKey, version)
                : store.findDraft(actor.tenantId(), policyKey)
                        .or(() -> store.findPublished(actor.tenantId(),
                                policyKey));
        var policy = found.orElseThrow(() -> notFound());
        Map<String, Object> out = summary(policy);
        out.put("grants", mapper.readTree(policy.grantsJson()));
        return out;
    }

    @PutMapping(ApiPaths.DATA_ACCESS_POLICY_DRAFT)
    public Map<String, Object> saveDraft(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String policyKey,
            @RequestBody(required = false) DraftRequest request) {
        ActorContext actor = requireAdmin(user, tenant, groups);
        requirePolicyKey(policyKey);
        String grantsJson = validateGrants(
                request == null ? null : request.grants());
        var saved = store().upsertDraft(actor.tenantId(), policyKey,
                grantsJson, actor.userId());
        LOG.info("audit data-access-policy draft tenant={} actor={}"
                        + " policy={} version={}",
                actor.tenantId(), actor.userId(), policyKey,
                saved.version());
        Map<String, Object> out = summary(saved);
        out.put("grants", mapper.readTree(saved.grantsJson()));
        return out;
    }

    @PostMapping(ApiPaths.DATA_ACCESS_POLICY_PUBLISH)
    public Map<String, Object> publish(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String policyKey) {
        ActorContext actor = requireAdmin(user, tenant, groups);
        DataAccessPolicyStore store = store();
        var draft = store.findDraft(actor.tenantId(), policyKey)
                .orElseThrow(() -> notFound());
        validateGrants(mapper.readTree(draft.grantsJson()));
        var published = store.publish(actor.tenantId(), policyKey,
                contentHash(draft.grantsJson()), actor.userId())
                .orElseThrow(() -> notFound());
        LOG.info("audit data-access-policy publish tenant={} actor={}"
                        + " policy={} version={}",
                actor.tenantId(), actor.userId(), policyKey,
                published.version());
        return summary(published);
    }

    @PostMapping(ApiPaths.DATA_ACCESS_POLICY_RETIRE)
    public Map<String, Object> retire(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String policyKey) {
        ActorContext actor = requireAdmin(user, tenant, groups);
        if (!store().retire(actor.tenantId(), policyKey,
                actor.userId())) {
            throw notFound();
        }
        LOG.info("audit data-access-policy retire tenant={} actor={}"
                        + " policy={}",
                actor.tenantId(), actor.userId(), policyKey);
        return Map.of("policyKey", policyKey, "status", "retired");
    }

    /**
     * Mô phỏng: actor mẫu (cùng tenant) × loại × thao tác →
     * grant khớp + trường thấy được theo chính sách đã publish.
     */
    @PostMapping(ApiPaths.DATA_ACCESS_POLICY_SIMULATE)
    public Map<String, Object> simulate(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) SimulateRequest request) {
        ActorContext admin = requireAdmin(user, tenant, groups);
        if (request == null || blank(request.userId())
                || blank(request.typeKey())) {
            throw invalid("Thiếu userId hoặc typeKey của actor mẫu");
        }
        Operation operation = parseOperation(request.operation());
        DataAccessGate gate = gates.getIfAvailable();
        if (gate == null) {
            throw new RecordHttpException("RECORD_STORE_UNAVAILABLE",
                    503, "Cổng phân quyền chưa sẵn sàng");
        }
        RecordTypeDefinition definition = recordStore
                .definition(admin, request.typeKey())
                .orElseThrow(() -> new RecordHttpException(
                        "RECORD_NOT_FOUND", 404,
                        "Không tìm thấy loại bản ghi"));
        ActorContext sample = new ActorContext(admin.tenantId(),
                request.userId().trim(),
                request.groups() == null ? Set.of()
                        : request.groups().stream()
                                .filter(g -> g != null && !g.isBlank())
                                .collect(java.util.stream.Collectors
                                        .toSet()),
                ActorContext.Source.API);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("typeKey", request.typeKey());
        out.put("operation", operation.name().toLowerCase());
        CompiledAccess access;
        try {
            access = gate.authorize(sample, definition, operation);
        } catch (RecordStoreException denied) {
            access = null;
        }
        boolean allowed = access != null && (access.admin()
                || (access.grants() != null
                        && !access.grants().isEmpty()));
        out.put("allowed", allowed);
        if (!allowed) {
            out.put("admin", false);
            out.put("grants", List.of());
            out.put("readableFields", List.of());
            out.put("hiddenFields", List.of());
            return out;
        }
        out.put("admin", access.admin());
        out.put("policyVersion", access.policyVersion());
        out.put("readableFields", sorted(access
                .readableFieldsUniform()));
        out.put("hiddenFields", sorted(access.hiddenFields()));
        out.put("grants", access.grants() == null ? List.of()
                : access.grants().stream()
                        .map(grant -> mapper.convertValue(grant,
                                Map.class))
                        .toList());
        return out;
    }

    // ---- Kiểm hình dạng grant (cổng type-check sâu khi publish) ----

    /**
     * Kiểm tối thiểu + chuẩn hoá JSON. Lỗi nêu chỉ số grant và
     * trường sai, không echo giá trị người dùng gửi.
     */
    String validateGrants(JsonNode grants) {
        if (grants == null || !grants.isArray()) {
            throw invalid("grants phải là mảng");
        }
        if (grants.size() > MAX_GRANTS) {
            throw invalid("grants vượt trần " + MAX_GRANTS);
        }
        for (int i = 0; i < grants.size(); i++) {
            JsonNode grant = grants.get(i);
            String at = "grants[" + i + "]";
            if (grant == null || !grant.isObject()) {
                throw invalid(at + " phải là object");
            }
            JsonNode subject = grant.get("subject");
            if (subject == null || !subject.isObject()
                    || !SUBJECT_KINDS.contains(
                            text(subject, "kind"))
                    || blank(text(subject, "key"))) {
                throw invalid(at + ".subject không hợp lệ");
            }
            if (blank(text(grant, "typeKey"))) {
                throw invalid(at + ".typeKey trống");
            }
            JsonNode operations = grant.get("operations");
            if (operations == null || !operations.isArray()
                    || operations.isEmpty()) {
                throw invalid(at + ".operations trống");
            }
            for (JsonNode operation : operations) {
                if (!operation.isTextual() || !OPERATIONS.contains(
                        operation.asText())) {
                    throw invalid(at + ".operations có thao tác lạ");
                }
            }
            JsonNode predicate = grant.get("rowPredicate");
            if (predicate != null && !predicate.isNull()
                    && (!predicate.isTextual() || predicate.asText()
                            .length() > MAX_PREDICATE_LENGTH)) {
                throw invalid(at + ".rowPredicate không hợp lệ");
            }
            JsonNode fields = grant.get("fields");
            if (fields != null && !fields.isNull()
                    && !fields.isObject()) {
                throw invalid(at + ".fields phải là object");
            }
            JsonNode actions = grant.get("actions");
            if (actions != null && !actions.isNull()) {
                if (!actions.isArray()) {
                    throw invalid(at + ".actions phải là mảng");
                }
                for (JsonNode action : actions) {
                    if (!action.isTextual()
                            || blank(action.asText())) {
                        throw invalid(at + ".actions có phần tử lạ");
                    }
                }
            }
        }
        return mapper.writeValueAsString(grants);
    }

    private Map<String, Object> summary(
            DataAccessPolicyStore.PolicyVersion policy) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("policyKey", policy.policyKey());
        out.put("version", policy.version());
        out.put("status", policy.status());
        out.put("contentHash", policy.contentHash());
        JsonNode grants = mapper.readTree(policy.grantsJson());
        out.put("grantCount", grants != null && grants.isArray()
                ? grants.size() : 0);
        out.put("updatedBy", policy.updatedBy());
        out.put("updatedAt", policy.updatedAt() == null ? null
                : policy.updatedAt().toString());
        return out;
    }

    private ActorContext requireAdmin(String user, String tenant,
                                      String groups) {
        ActorContext actor = actors.actor(user, tenant, groups);
        if (!actor.groups().contains(ADMIN_GROUP)) {
            throw new RecordHttpException("RECORD_FORBIDDEN", 403,
                    "Chỉ quản trị tenant thực hiện được thao tác này");
        }
        return actor;
    }

    private DataAccessPolicyStore store() {
        DataAccessPolicyStore store = stores.getIfAvailable();
        if (store == null) {
            throw new RecordHttpException("RECORD_STORE_UNAVAILABLE",
                    503, "Kho chính sách chưa sẵn sàng");
        }
        return store;
    }

    private static void requirePolicyKey(String policyKey) {
        if (blank(policyKey) || policyKey.length() > 128
                || !policyKey.matches("[A-Za-z0-9][A-Za-z0-9_.-]*")) {
            throw invalid("policyKey không hợp lệ");
        }
    }

    private static Operation parseOperation(String raw) {
        if (blank(raw)) {
            return Operation.READ;
        }
        try {
            return Operation.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw invalid("operation không hợp lệ");
        }
    }

    private static List<String> sorted(Set<String> values) {
        return values == null ? List.of()
                : new ArrayList<>(new TreeSet<>(values));
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || !value.isTextual() ? null
                : value.asText();
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String contentHash(String grantsJson) {
        try {
            return "sha256:" + HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256").digest(grantsJson
                            .getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static RecordHttpException invalid(String message) {
        return new RecordHttpException("RECORD_VALIDATION_FAILED",
                400, message);
    }

    private static RecordHttpException notFound() {
        return new RecordHttpException("RECORD_NOT_FOUND", 404,
                "Không tìm thấy chính sách");
    }

    @ExceptionHandler(RecordHttpException.class)
    public ResponseEntity<Map<String, String>> handleHttp(
            RecordHttpException e) {
        return ResponseEntity.status(e.status()).body(Map.of(
                "errorCode", e.errorCode(),
                "message", e.getMessage() == null ? ""
                        : e.getMessage()));
    }

    @ExceptionHandler(RecordStoreException.class)
    public ResponseEntity<Map<String, String>> handleStore(
            RecordStoreException e) {
        HttpStatus status = "RECORD_NOT_FOUND".equals(e.errorCode())
                ? HttpStatus.NOT_FOUND
                : "RECORD_FORBIDDEN".equals(e.errorCode())
                        ? HttpStatus.FORBIDDEN
                        : HttpStatus.BAD_REQUEST;
        return ResponseEntity.status(status).body(Map.of(
                "errorCode", e.errorCode(),
                "message", e.getMessage() == null ? ""
                        : e.getMessage()));
    }
}
