package com.example.spike.form.application;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.domain.FormDefaults;
import com.example.spike.form.domain.FormException;
import com.example.spike.form.domain.FormFields;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.form.domain.ValidationProblem;
import com.example.spike.form.infrastructure.persistence.FormDefinitionEntity;
import com.example.spike.form.infrastructure.persistence.FormDefinitionRepository;
import com.example.spike.platform.seed.SeedDefinitionSync;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Versioned form definition management. The stored document is the submitted
 * content (unknown fields preserved for the future form engine) enriched with
 * version, tenantId and deployedAt. Every deploy creates a new version under
 * the caller's tenant; other tenants cannot see it (404).
 */
@Service
public class FormDefinitionService {

    private final FormDefinitionRepository repository;
    private final FormDefinitionValidator validator;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public FormDefinitionService(FormDefinitionRepository repository, FormDefinitionValidator validator) {
        this.repository = repository;
        this.validator = validator;
        seedSamples();
    }

    public List<ValidationProblem> validate(JsonNode content) {
        return validator.validate(content);
    }

    @Transactional
    public JsonNode deploy(String tenantId, JsonNode content) {
        List<ValidationProblem> problems = validator.validate(content);
        if (!problems.isEmpty()) {
            throw new FormException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Form definition is invalid", problems);
        }
        String tenant = effectiveTenant(tenantId);
        String key = content.get(FormFields.KEY).asString();
        int nextVersion = repository
                .findFirstByTenantIdAndFormKeyOrderByVersionDesc(tenant, key)
                .map(e -> e.getVersion() + 1)
                .orElse(1);
        return store(tenant, key, nextVersion, content, false);
    }

    /**
     * PUT semantics: deploy a new version under the path key. A missing key in
     * the body is filled from the path; a different key is rejected.
     */
    @Transactional
    public JsonNode deployForKey(String tenantId, String key, JsonNode content) {
        if (content != null && content.isObject()) {
            JsonNode bodyKey = content.get(FormFields.KEY);
            if (bodyKey == null || bodyKey.isNull()) {
                ObjectNode copy = ((ObjectNode) content).deepCopy();
                copy.put(FormFields.KEY, key);
                return deploy(tenantId, copy);
            }
            if (bodyKey.isString() && !key.equals(bodyKey.asString())) {
                throw new FormException(ErrorCodes.DEFINITION_INVALID, 400,
                        "Form definition key does not match the path key",
                        List.of(ValidationProblem.of(ProblemIds.KEY_MISMATCH,
                                "Body key " + bodyKey.asString() + " does not match path key " + key)));
            }
        }
        return deploy(tenantId, content);
    }

    public JsonNode getRequired(String tenantId, String key, Integer version) {
        String tenant = effectiveTenant(tenantId);
        var entity = version != null
                ? repository.findByTenantIdAndFormKeyAndVersion(tenant, key, version)
                : repository.findFirstByTenantIdAndFormKeyOrderByVersionDesc(tenant, key);
        return entity.map(this::toView)
                .orElseThrow(() -> notFound(tenant, key));
    }

    public List<JsonNode> list(String tenantId) {
        Map<String, JsonNode> latest = new LinkedHashMap<>();
        // Ordered by key asc, version desc: the first row per key is its latest.
        repository.findByTenantIdOrderByFormKeyAscVersionDesc(effectiveTenant(tenantId))
                .forEach(e -> latest.putIfAbsent(e.getFormKey(), toView(e)));
        return List.copyOf(latest.values());
    }

    public List<JsonNode> versions(String tenantId, String key) {
        String tenant = effectiveTenant(tenantId);
        List<JsonNode> versions = repository
                .findByTenantIdAndFormKeyOrderByVersionDesc(tenant, key).stream()
                .map(this::toView)
                .toList();
        if (versions.isEmpty()) {
            throw notFound(tenant, key);
        }
        return versions;
    }

    @Transactional
    public void delete(String tenantId, String key) {
        String tenant = effectiveTenant(tenantId);
        if (repository.findFirstByTenantIdAndFormKeyOrderByVersionDesc(tenant, key).isEmpty()) {
            throw notFound(tenant, key);
        }
        repository.deleteByTenantIdAndFormKey(tenant, key);
    }

    private JsonNode store(String tenant, String key, int version, JsonNode content,
                           boolean seed) {
        Instant deployedAt = Instant.now();
        ObjectNode stored = ((ObjectNode) content).deepCopy();
        if (seed) {
            SeedDefinitionSync.stampSeed(stored);
        } else {
            SeedDefinitionSync.markUserOwned(stored);
        }
        if (!stored.hasNonNull(FormFields.OUTCOMES)) {
            stored.set(FormFields.OUTCOMES, objectMapper.createArrayNode());
        }
        stored.put(FormFields.VERSION, version);
        stored.put(FormFields.TENANT_ID, tenant);
        stored.put(FormFields.DEPLOYED_AT, deployedAt.toString());
        repository.save(new FormDefinitionEntity(tenant, key, version, toJson(stored), deployedAt));
        return stored;
    }

    private JsonNode toView(FormDefinitionEntity entity) {
        JsonNode node = fromJson(entity.getDefinitionJson());
        if (node instanceof ObjectNode object) {
            object.put(FormFields.VERSION, entity.getVersion());
            object.put(FormFields.TENANT_ID, entity.getTenantId());
            object.put(FormFields.DEPLOYED_AT, entity.getDeployedAt().toString());
        }
        return node;
    }

    private FormException notFound(String tenant, String key) {
        return new FormException(ErrorCodes.DEFINITION_NOT_FOUND, 404,
                "Form definition " + key + " not found in tenant " + tenant);
    }

    private JsonNode fromJson(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            throw new FormException(ErrorCodes.DEFINITION_INVALID, 500,
                    "Stored form definition cannot be parsed: " + e.getMessage());
        }
    }

    private String toJson(JsonNode node) {
        try {
            return objectMapper.writeValueAsString(node);
        } catch (Exception e) {
            throw new FormException(ErrorCodes.DEFINITION_INVALID, 500,
                    "Form definition cannot be serialized: " + e.getMessage());
        }
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? FormDefaults.DEFAULT_TENANT : tenantId;
    }

    private void seedSamples() {
        seedSync(FormDefaults.SEED_PROCESS_FORM_KEY, """
                {"key":"loanProcessOverview","name":{"vi":"Tổng quan quy trình vay","en":"Loan process overview"},
                 "components":[
                   {"id":"h1","type":"heading","label":{"vi":"Tổng quan quy trình vay","en":"Loan process overview"}},
                   {"id":"l1","type":"label","text":{"vi":"Cập nhật thông tin tổng quan của quy trình.","en":"Update the overall process information."}},
                   {"id":"d1","type":"divider"},
                   {"id":"p1","type":"textarea","variable":"processNote","label":{"vi":"Ghi chú quy trình","en":"Process note"}},
                   {"id":"p2","type":"select","variable":"priority","label":{"vi":"Mức ưu tiên","en":"Priority"},
                    "datasource":{"type":"static","options":[
                      {"label":{"vi":"Thấp","en":"Low"},"value":"low"},{"label":{"vi":"Bình thường","en":"Normal"},"value":"normal"},
                      {"label":{"vi":"Cao","en":"High"},"value":"high"}]}},
                   {"id":"d2","type":"divider"}],
                 "outcomes":[
                   {"value":"save","label":{"vi":"Lưu","en":"Save"},"primary":true}]}
                """);
        seedSync(FormDefaults.SEED_CASE_FORM_KEY, """
                {"key":"loanCaseOverview","name":{"vi":"Tổng quan hồ sơ vay","en":"Loan case overview"},
                 "components":[
                   {"id":"h1","type":"heading","label":{"vi":"Tổng quan hồ sơ vay","en":"Loan case overview"}},
                   {"id":"l1","type":"label","text":{"vi":"Cập nhật thông tin tổng quan của hồ sơ.","en":"Update the overall case information."}},
                   {"id":"d1","type":"divider"},
                   {"id":"p1","type":"textarea","variable":"caseNote","label":{"vi":"Ghi chú hồ sơ","en":"Case note"}},
                   {"id":"p2","type":"select","variable":"casePriority","label":{"vi":"Mức ưu tiên hồ sơ","en":"Case priority"},
                    "datasource":{"type":"static","options":[
                      {"label":{"vi":"Thấp","en":"Low"},"value":"low"},{"label":{"vi":"Bình thường","en":"Normal"},"value":"normal"},
                      {"label":{"vi":"Cao","en":"High"},"value":"high"}]}},
                   {"id":"d2","type":"divider"}],
                 "outcomes":[
                   {"value":"save","label":{"vi":"Lưu","en":"Save"},"primary":true}]}
                """);
        // Seed mirrors frontend schema.ts loanForm: every label/placeholder/
        // outcome carries vi + en LocalizedText.
        seedSync(FormDefaults.SEED_FORM_KEY, """
                {"key":"loanApplication","name":{"vi":"Đơn vay","en":"Loan application"},
                 "components":[
                   {"id":"c0badge","type":"badge","label":{"vi":"Trạng thái","en":"Status"},
                    "text":{"vi":"Hồ sơ mẫu","en":"Sample application"},"level":"info"},
                   {"id":"c0progress","type":"progress",
                    "label":{"vi":"Mức hoàn thiện hồ sơ","en":"Application completeness"},"value":40},
                   {"id":"c0image","type":"image",
                    "label":{"vi":"Ảnh minh họa khoản vay","en":"Loan illustration"},
                    "src":"data:image/svg+xml;utf8,%3Csvg xmlns=%22http://www.w3.org/2000/svg%22 width=%22320%22 height=%22120%22%3E%3Crect width=%22320%22 height=%22120%22 fill=%22%232563eb%22/%3E%3Ctext x=%2216%22 y=%2264%22 fill=%22white%22 font-size=%2220%22%3ELoan%3C/text%3E%3C/svg%3E"},
                   {"id":"c1","span":6,"type":"text","variable":"applicant",
                    "label":{"vi":"Người vay","en":"Applicant"},"required":true,
                    "placeholder":{"vi":"Họ và tên","en":"Full name"}},
                   {"id":"c2","span":6,"type":"number","variable":"amount",
                    "label":{"vi":"Số tiền","en":"Amount"},"required":true,
                    "validations":[
                      {"type":"min","value":0,
                       "message":{"vi":"Số tiền không được âm",
                                  "en":"Amount must not be negative"}}]},
                   {"id":"c3","span":6,"type":"select","variable":"loanType",
                    "label":{"vi":"Loại khoản vay","en":"Loan type"},"required":true,
                    "datasource":{"type":"masterData","collectionKey":"businessTypes"}},
                   {"id":"c6","span":6,"type":"date","variable":"disbursementDate",
                    "label":{"vi":"Ngày giải ngân","en":"Disbursement date"}},
                   {"id":"c7","span":6,"type":"radio","variable":"channel",
                    "label":{"vi":"Kênh nộp","en":"Channel"},
                    "datasource":{"type":"static","options":[
                      {"label":{"vi":"Chi nhánh","en":"Branch"},"value":"branch"},
                      {"label":{"vi":"Trực tuyến","en":"Online"},"value":"online"}]}},
                   {"id":"c8","span":6,"type":"switch","variable":"hasDebt",
                    "label":{"vi":"Có nợ hiện hữu","en":"Has existing debt"}},
                   {"id":"c9","type":"textarea","variable":"debtDetails",
                    "label":{"vi":"Chi tiết khoản nợ","en":"Debt details"},
                    "visibleWhen":{"op":"and","conditions":[
                      {"op":"eq","variable":"hasDebt","value":true},
                      {"op":"notEmpty","variable":"applicant"}]},
                    "requiredWhen":{"op":"eq","variable":"hasDebt","value":true}},
                   {"id":"c10","span":6,"type":"userPicker","variable":"approver",
                    "label":{"vi":"Người phê duyệt","en":"Approver"}},
                   {"id":"c11","span":6,"type":"file","variable":"document",
                    "label":{"vi":"Tài liệu kèm theo","en":"Supporting document"},"maxSize":5000000},
                   {"id":"c12","type":"subform","variable":"guarantors",
                    "label":{"vi":"Người bảo lãnh","en":"Guarantors"},"repeat":true,
                    "components":[
                      {"id":"c12a","span":6,"type":"text","variable":"name",
                       "label":{"vi":"Tên người bảo lãnh","en":"Guarantor name"},"required":true},
                      {"id":"c12b","span":6,"type":"number","variable":"guaranteedAmount",
                       "label":{"vi":"Số tiền bảo lãnh","en":"Guaranteed amount"},
                       "validations":[
                         {"type":"min","value":0,
                          "message":{"vi":"Số tiền bảo lãnh không được âm",
                                     "en":"Guaranteed amount must not be negative"}}]}]},
                   {"id":"c13","type":"checkbox","variable":"confirmed",
                    "label":{"vi":"Người vay xác nhận thông tin là đúng",
                             "en":"Applicant confirms information is correct"},"required":true},
                   {"id":"c4","type":"textarea","variable":"collateral",
                    "label":{"vi":"Mô tả tài sản thế chấp","en":"Collateral description"},
                    "visibleWhen":{"op":"gt","variable":"amount","value":100000},
                    "requiredWhen":{"op":"gt","variable":"amount","value":100000},
                    "placeholder":{"vi":"Bắt buộc với khoản vay trên 100,000",
                                   "en":"Required for loans over 100,000"}},
                   {"id":"c5","type":"hidden","variable":"outcome","label":""}],
                 "outcomes":[
                   {"value":"approve","label":{"vi":"Phê duyệt","en":"Approve"},"primary":true},
                   {"value":"reject","label":{"vi":"Từ chối","en":"Reject"},"ignoreValidation":true}]}
                """);
    }

    /**
     * Inserts the seed, or stores it as a new version when the stored row
     * is an older seed (or a pre-hash legacy seed), so seed changes reach
     * existing databases. A user-saved definition is never overwritten;
     * see {@link SeedDefinitionSync} for the decision and its tradeoff.
     */
    private void seedSync(String key, String json) {
        ObjectNode seed = (ObjectNode) fromJson(json);
        if (!seed.hasNonNull(FormFields.OUTCOMES)) {
            seed.set(FormFields.OUTCOMES, objectMapper.createArrayNode());
        }
        var existing = repository.findFirstByTenantIdAndFormKeyOrderByVersionDesc(
                FormDefaults.DEFAULT_TENANT, key);
        SeedDefinitionSync.Decision decision;
        try {
            JsonNode existingContent = existing
                    .map(e -> fromJson(e.getDefinitionJson()))
                    .orElse(null);
            decision = SeedDefinitionSync.decide(existingContent, seed);
        } catch (RuntimeException e) {
            // Corrupt stored seed row: self-heal with the current seed
            // (new version) instead of failing startup.
            decision = existing.isPresent()
                    ? SeedDefinitionSync.Decision.UPDATE
                    : SeedDefinitionSync.Decision.INSERT;
        }
        switch (decision) {
            case INSERT -> store(FormDefaults.DEFAULT_TENANT, key, 1, seed, true);
            case UPDATE -> store(FormDefaults.DEFAULT_TENANT, key,
                    existing.orElseThrow().getVersion() + 1, seed, true);
            case SKIP -> { }
        }
    }
}
