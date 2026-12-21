package com.example.spike.page.application;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.page.domain.ErrorCodes;
import com.example.spike.page.domain.PageDefaults;
import com.example.spike.page.domain.PageException;
import com.example.spike.page.domain.PageFields;
import com.example.spike.page.domain.ProblemIds;
import com.example.spike.page.domain.ValidationProblem;
import com.example.spike.page.infrastructure.persistence.PageDefinitionEntity;
import com.example.spike.page.infrastructure.persistence.PageDefinitionRepository;
import com.example.spike.platform.seed.SeedDefinitionSync;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Versioned page definition management, mirroring the form definition
 * service: the stored document is the submitted content enriched with
 * version, tenantId and deployedAt; every deploy creates a new version under
 * the caller's tenant and other tenants cannot see it (404). Seeds
 * {@code slaDefinitionsPage} (datatable over the slaDefinitions datasource)
 * in the default tenant.
 */
@Service
public class PageDefinitionService {

    private final PageDefinitionRepository repository;
    private final PageDefinitionValidator validator;
    private final PageDefinitionConverter converter = new PageDefinitionConverter();
    private final ObjectMapper objectMapper = new ObjectMapper();

    public PageDefinitionService(PageDefinitionRepository repository,
                                 PageDefinitionValidator validator) {
        this.repository = repository;
        this.validator = validator;
        seedSample();
    }

    public List<ValidationProblem> validate(JsonNode content) {
        return validator.validate(content);
    }

    @Transactional
    public JsonNode deploy(String tenantId, JsonNode content) {
        List<ValidationProblem> problems = validator.validate(content);
        if (!problems.isEmpty()) {
            throw new PageException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Page definition is invalid", problems);
        }
        String tenant = effectiveTenant(tenantId);
        String key = content.get(PageFields.KEY).asString();
        content = converter.toUnified(content);
        int nextVersion = repository
                .findFirstByTenantIdAndPageKeyOrderByVersionDesc(tenant, key)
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
            JsonNode bodyKey = content.get(PageFields.KEY);
            if (bodyKey == null || bodyKey.isNull()) {
                ObjectNode copy = ((ObjectNode) content).deepCopy();
                copy.put(PageFields.KEY, key);
                return deploy(tenantId, copy);
            }
            if (bodyKey.isString() && !key.equals(bodyKey.asString())) {
                throw new PageException(ErrorCodes.DEFINITION_INVALID, 400,
                        "Page definition key does not match the path key",
                        List.of(ValidationProblem.of(ProblemIds.KEY_MISMATCH,
                                "Body key " + bodyKey.asString() + " does not match path key " + key)));
            }
        }
        return deploy(tenantId, content);
    }

    public JsonNode getRequired(String tenantId, String key, Integer version) {
        String tenant = effectiveTenant(tenantId);
        var entity = version != null
                ? repository.findByTenantIdAndPageKeyAndVersion(tenant, key, version)
                : repository.findFirstByTenantIdAndPageKeyOrderByVersionDesc(tenant, key);
        return entity.map(this::toView)
                .orElseThrow(() -> notFound(tenant, key));
    }

    public List<JsonNode> list(String tenantId) {
        Map<String, JsonNode> latest = new LinkedHashMap<>();
        // Ordered by key asc, version desc: the first row per key is its latest.
        repository.findByTenantIdOrderByPageKeyAscVersionDesc(effectiveTenant(tenantId))
                .forEach(e -> latest.putIfAbsent(e.getPageKey(), toView(e)));
        return List.copyOf(latest.values());
    }

    public List<JsonNode> versions(String tenantId, String key) {
        String tenant = effectiveTenant(tenantId);
        List<JsonNode> versions = repository
                .findByTenantIdAndPageKeyOrderByVersionDesc(tenant, key).stream()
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
        if (repository.findFirstByTenantIdAndPageKeyOrderByVersionDesc(tenant, key).isEmpty()) {
            throw notFound(tenant, key);
        }
        repository.deleteByTenantIdAndPageKey(tenant, key);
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
        stored.put(PageFields.VERSION, version);
        stored.put(PageFields.TENANT_ID, tenant);
        stored.put(PageFields.DEPLOYED_AT, deployedAt.toString());
        repository.save(new PageDefinitionEntity(tenant, key, version, toJson(stored), deployedAt));
        return stored;
    }

    private JsonNode toView(PageDefinitionEntity entity) {
        // Legacy stored versions read back as the unified schema.
        JsonNode node = converter.toUnified(fromJson(entity.getDefinitionJson()));
        if (node instanceof ObjectNode object) {
            object.put(PageFields.VERSION, entity.getVersion());
            object.put(PageFields.TENANT_ID, entity.getTenantId());
            object.put(PageFields.DEPLOYED_AT, entity.getDeployedAt().toString());
        }
        return node;
    }

    private PageException notFound(String tenant, String key) {
        return new PageException(ErrorCodes.DEFINITION_NOT_FOUND, 404, ProblemIds.PAGE_NOT_FOUND,
                "Page definition " + key + " not found in tenant " + tenant);
    }

    private JsonNode fromJson(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            throw new PageException(ErrorCodes.DEFINITION_INVALID, 500,
                    "Stored page definition cannot be parsed: " + e.getMessage());
        }
    }

    private String toJson(JsonNode node) {
        try {
            return objectMapper.writeValueAsString(node);
        } catch (Exception e) {
            throw new PageException(ErrorCodes.DEFINITION_INVALID, 500,
                    "Page definition cannot be serialized: " + e.getMessage());
        }
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? PageDefaults.DEFAULT_TENANT : tenantId;
    }

    private void seedSample() {
        seedSync(PageDefaults.SEED_PAGE_KEY, sampleJson());
        seedSync("operationsDashboard", dashboardJson());
        seedSync("loanCasePage", casePageJson());
        seedSync("validationEventDemoPage", validationEventDemoJson());
    }

    /**
     * Inserts the seed, or stores it as a new version when the stored row
     * is an older seed (or a pre-hash legacy seed), so seed changes reach
     * existing databases. A user-saved definition is never overwritten;
     * see {@link SeedDefinitionSync} for the decision and its tradeoff.
     */
    private void seedSync(String key, String json) {
        JsonNode seed = converter.toUnified(fromJson(json));
        var existing = repository.findFirstByTenantIdAndPageKeyOrderByVersionDesc(
                PageDefaults.DEFAULT_TENANT, key);
        SeedDefinitionSync.Decision decision;
        try {
            JsonNode existingContent = existing
                    .map(e -> converter.toUnified(fromJson(e.getDefinitionJson())))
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
            case INSERT -> store(PageDefaults.DEFAULT_TENANT, key, 1, seed, true);
            case UPDATE -> store(PageDefaults.DEFAULT_TENANT, key,
                    existing.orElseThrow().getVersion() + 1, seed, true);
            case SKIP -> { }
        }
    }

    private String dashboardJson() {
        // Unified Page/Form seed: filter inputs write $temp, tabs, a
        // datatable bound to the filter, KPI/chart server aggregate, a
        // create-instance button and a repeat subform.
        return """
                {"key":"operationsDashboard","modelType":"page","schemaVersion":2,
                 "name":{"vi":"Bảng điều khiển vận hành","en":"Operations dashboard"},
                 "favorite":true,"outcomes":[],
                 "components":[
                   {"id":"title","type":"heading","span":12,
                    "label":{"vi":"Vận hành khoản vay — {{$currentUser.id}}",
                             "en":"Loan operations — {{$currentUser.id}}"}},
                   {"id":"filterType","type":"radio","span":6,"variable":"slaType",
                    "label":{"vi":"Loại SLA","en":"SLA type"},
                    "datasource":{"type":"static","options":[
                      {"label":{"vi":"Tất cả","en":"All"},"value":""},
                      {"label":"completion","value":"completion"}]}},
                   {"id":"filterKeyword","type":"text","span":6,"variable":"keyword",
                    "label":{"vi":"Tìm kiếm","en":"Search"}},
                   {"id":"kpiTasks","type":"kpi","span":4,
                    "label":{"vi":"Task đang mở","en":"Open tasks"},
                    "aggregate":"count","pageDatasource":{"type":"tasks"},
                    "pollingSeconds":30},
                   {"id":"kpiCases","type":"kpi","span":4,
                    "label":{"vi":"Case đang chạy","en":"Running cases"},
                    "aggregate":"count","pageDatasource":{"type":"cases"}},
                   {"id":"kpiSla","type":"kpi","span":4,
                    "label":{"vi":"Định nghĩa SLA","en":"SLA definitions"},
                    "aggregate":"count","pageDatasource":{"type":"slaDefinitions"},
                    "parameters":{"slaType":"{{$temp.slaType}}"}},
                   {"id":"chartCases","type":"chart","span":6,"chartType":"bar",
                    "label":{"vi":"Case theo định nghĩa","en":"Cases by definition"},
                    "labelField":"definitionKey",
                    "pageDatasource":{"type":"cases"}},
                   {"id":"chartTasks","type":"chart","span":6,"chartType":"line",
                    "label":{"vi":"Task theo ngày tạo","en":"Tasks by creation day"},
                    "labelField":"createDay",
                    "pageDatasource":{"type":"tasks"}},
                   {"id":"createCase","type":"createInstanceButton","span":6,"variant":"primary",
                    "label":{"vi":"Tạo case khoản vay","en":"Create loan case"},
                    "instanceKind":"case","definitionKey":"loanCaseSample"},
                   {"id":"notes","type":"subform","span":6,"variable":"notes",
                    "repeat":true,
                    "label":{"vi":"Ghi chú nhanh","en":"Quick notes"},
                    "components":[
                      {"id":"noteText","type":"text","span":12,"variable":"note",
                       "label":{"vi":"Ghi chú","en":"Note"}}]},
                   {"id":"mainTabs","type":"tabs","span":12,
                    "label":{"vi":"Dữ liệu","en":"Data"},
                    "tabs":[
                      {"label":{"vi":"SLA","en":"SLA"},"components":[
                        {"id":"chartSla","type":"chart","span":6,"chartType":"bar",
                         "label":{"vi":"SLA theo loại","en":"SLA by type"},
                         "labelField":"slaType","valueField":"version",
                         "pageDatasource":{"type":"slaDefinitions"}},
                        {"id":"slaTable","type":"datatable","span":12,"exportCsv":true,
                         "label":{"vi":"Định nghĩa SLA","en":"SLA definitions"},
                         "pageDatasource":{"type":"slaDefinitions"},
                         "parameters":{"slaType":"{{$temp.slaType}}"},
                         "groupBy":"slaType","selectable":"multiple",
                         "selectionVariable":"selectedSla","showTotal":true,
                         "showRefresh":true,"pageSize":5,
                         "pageSizeOptions":[5,10,20],
                         "noDataMessage":{"vi":"Chưa có định nghĩa SLA",
                                          "en":"No SLA definitions"},
                         "expandableFields":["key","businessCalendarType",
                           "timezone","completionDueDateValue",
                           "completionDueDateTimeUnit"],
                         "conditionalRules":[
                           {"field":"slaType","operator":"eq",
                            "value":"completion","background":"#f6ffed"}],
                         "columns":[
                           {"name":"key","label":"Key","sortable":true,
                            "filterable":true,"width":220},
                           {"name":"name","label":{"vi":"Tên","en":"Name"},
                            "filterable":true},
                           {"name":"slaType","label":{"vi":"Loại SLA","en":"SLA type"},
                            "cellType":"badge","filterable":true,
                            "badgeColors":{"completion":"green","response":"gold"}},
                           {"name":"version","label":{"vi":"Phiên bản","en":"Version"},
                            "cellType":"number","align":"right","width":110},
                           {"name":"timezone","label":{"vi":"Múi giờ","en":"Timezone"},
                            "hidden":true},
                           {"name":"businessCalendarType",
                            "label":{"vi":"Lịch","en":"Calendar"},"hidden":true}]}]},
                      {"label":{"vi":"Task","en":"Tasks"},"components":[
                        {"id":"taskTable","type":"datatable","span":12,
                         "label":{"vi":"Task","en":"Tasks"},
                         "pageDatasource":{"type":"tasks"},
                         "rowClickScopeType":"task","rowClickIdField":"id",
                         "columns":[
                           {"name":"name","label":{"vi":"Task","en":"Task"}},
                           {"name":"assignee","label":{"vi":"Người xử lý","en":"Assignee"}}]}]}]}]}
                """;
    }


    /**
     * Validation/event demo page: regex + email + min/max rules with
     * custom messages, a server-recomputed total, onChange assign+reload,
     * and a confirm + permissionGroups + responseMapping button whose
     * actions[] creates a loan case. Seed-synced on existing databases
     * too (see seedSync); the Workspace App mount only lands on a fresh
     * config.
     */
    private String validationEventDemoJson() {
        return """
                {"key":"validationEventDemoPage","modelType":"page","schemaVersion":2,
                 "name":{"vi":"Demo validation & sự kiện","en":"Validation & event demo"},
                 "favorite":false,"outcomes":[],
                 "components":[
                   {"id":"title","type":"heading","span":12,
                    "label":{"vi":"Tạo khoản vay","en":"Create a loan"}},
                   {"id":"loanCode","type":"text","span":6,"variable":"loanCode",
                    "required":true,
                    "label":{"vi":"Mã khoản vay","en":"Loan code"},
                    "placeholder":"LN-1234",
                    "validations":[
                      {"type":"pattern","pattern":"^LN-[0-9]{4}$",
                       "message":{"vi":"Mã khoản vay phải có dạng LN-1234",
                                  "en":"Loan code must look like LN-1234"}}],
                    "onChange":[
                      {"kind":"assign","targetVariable":"$temp.loanCodeLabel",
                       "expression":"'Mã: ' + loanCode"},
                      {"kind":"reload","targetComponentId":"loanTable"}]},
                   {"id":"email","type":"text","span":6,"variable":"applicantEmail",
                    "label":{"vi":"Email người vay","en":"Applicant email"},
                    "validations":[
                      {"type":"email",
                       "message":{"vi":"Email không hợp lệ","en":"Invalid email"}}]},
                   {"id":"principal","type":"number","span":4,"variable":"principal",
                    "required":true,"defaultValue":10000000,
                    "label":{"vi":"Số tiền vay","en":"Principal"},
                    "validations":[
                      {"type":"min","value":1000000,
                       "message":{"vi":"Vay tối thiểu 1.000.000",
                                  "en":"Minimum principal is 1,000,000"}},
                      {"type":"max","value":500000000}]},
                   {"id":"fee","type":"number","span":4,"variable":"fee",
                    "defaultValue":"{{round(principal * 0.01)}}",
                    "label":{"vi":"Phí hồ sơ","en":"Processing fee"},
                    "validations":[
                      {"type":"min","value":0,
                       "message":{"vi":"Phí hồ sơ không được âm",
                                  "en":"Processing fee must not be negative"}}]},
                   {"id":"total","type":"number","span":4,"variable":"totalAmount",
                    "computed":"principal + fee",
                    "label":{"vi":"Tổng phải trả","en":"Total payable"}},
                   {"id":"term","type":"number","span":6,"variable":"termMonths",
                    "defaultValue":12,
                    "label":{"vi":"Kỳ hạn (tháng)","en":"Term (months)"},
                    "validations":[
                      {"type":"min","value":3},{"type":"max","value":60},
                      {"type":"custom","condition":"value % 3 == 0",
                       "message":{"vi":"Kỳ hạn phải là bội số của 3 tháng",
                                  "en":"Term must be a multiple of 3 months"}}],
                    "onChange":[
                      {"kind":"assign","targetVariable":"$temp.termLabel",
                       "expression":"termMonths >= 12 ? 'Dài hạn' : 'Ngắn hạn'"}]},
                   {"id":"createLoan","type":"button","span":6,"variant":"primary",
                    "label":{"vi":"Tạo case khoản vay","en":"Create loan case"},
                    "confirm":{"title":{"vi":"Xác nhận tạo case","en":"Create case?"},
                               "message":{"vi":"Tạo case cho mã {{loanCode}}?",
                                          "en":"Create a case for {{loanCode}}?"}},
                    "permissionGroups":["approvers"],
                    "responseMapping":{"createdCaseId":"id"},
                    "actions":[
                      {"kind":"createInstance","instanceKind":"case",
                       "definitionKey":"loanCaseSample",
                       "responseMapping":{"createdCaseId":"id"},
                       "navigationUrl":"#/loan/validation-event"}]},
                   {"id":"loanCodeLabel","type":"textDisplay","span":4,
                    "variable":"loanCodeLabel",
                    "label":{"vi":"Mã đã nhập","en":"Entered code"}},
                   {"id":"termLabel","type":"textDisplay","span":4,
                    "variable":"termLabel",
                    "label":{"vi":"Loại kỳ hạn","en":"Term type"}},
                   {"id":"createdCase","type":"textDisplay","span":4,
                    "variable":"createdCaseId",
                    "label":{"vi":"Case đã tạo","en":"Created case"}},
                   {"id":"loanTable","type":"datatable","span":12,
                    "label":{"vi":"Case khoản vay","en":"Loan cases"},
                    "pageDatasource":{"type":"cases"},
                    "rowClickScopeType":"case","rowClickIdField":"id",
                    "columns":[
                      {"name":"id","label":"ID"},
                      {"name":"name","label":{"vi":"Tên","en":"Name"}}]}]}
                """;
    }

    private String casePageJson() {
        return """
                {"key":"loanCasePage",
                 "name":{"vi":"Trang case khoản vay","en":"Loan case page"},
                 "scopeType":"case","scopeFormKey":"loanCaseOverview",
                 "components":[
                   {"id":"title","type":"heading","span":12,
                    "label":{"vi":"Chi tiết case","en":"Case detail"}},
                   {"id":"detail","type":"detail","span":8,
                    "label":{"vi":"Biến của case","en":"Case variables"}},
                   {"id":"caseTasks","type":"list","span":4,
                    "label":{"vi":"Task của case","en":"Case tasks"},
                    "datasource":{"type":"tasks"},
                    "columns":[{"field":"name","label":{"vi":"Task","en":"Task"}},
                               {"field":"assignee","label":{"vi":"Người xử lý","en":"Assignee"}}]}]}
                """;
    }

    private String sampleJson() {
        return """
                {"key":"slaDefinitionsPage","name":"SLA definitions",
                 "description":"Datatable over the tenant SLA definitions",
                 "components":[
                   {"id":"title","type":"heading","label":"SLA definitions"},
                   {"id":"slaTable","type":"datatable","label":"SLA definitions",
                    "datasource":{"type":"slaDefinitions"},
                    "columns":[
                      {"field":"key","label":"Key"},
                      {"field":"name","label":"Name"},
                      {"field":"version","label":"Version"},
                      {"field":"slaType","label":"Type"},
                      {"field":"businessCalendarType","label":"Calendar"},
                      {"field":"completionDueDateValue","label":"Completion due"},
                      {"field":"completionDueDateTimeUnit","label":"Unit"}]}]}
                """;
    }
}
