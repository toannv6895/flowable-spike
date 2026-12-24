package com.example.spike.recordstore.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.AggregateQuery;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.ReportDefinition;
import com.example.spike.recordstore.api.ReportRunRequest;
import com.example.spike.recordstore.api.ReportRunResult;
import com.example.spike.recordstore.domain.FieldTypes;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Báo cáo khai báo (GĐ6 đội B, gd6-design §3.4): định nghĩa
 * version hoá draft → publish đóng băng hash; chạy bằng quyền
 * người xem qua cổng AGGREGATE của {@link RecordStore#aggregate}
 * (tổng sau predicate; groupBy/filter trên trường thiếu quyền bị
 * cổng chối, measure thiếu quyền bị che null theo cột — CRM lát
 * B). Chia sẻ báo cáo không chia sẻ dữ liệu.
 * Soạn/publish chỉ admin/designer (quyền thiết kế tách quyền dữ
 * liệu); liệt kê/đọc định nghĩa chỉ khi actor thấy loại nguồn.
 */
@Service
@Profile("postgres")
public class RecordReportService {

    private static final Logger LOG =
            LoggerFactory.getLogger(RecordReportService.class);
    static final String ADMIN_GROUP = "admin";
    static final String DESIGNER_GROUP = "designer";
    private static final Set<String> FUNCTIONS =
            Set.of("count", "sum", "avg", "min", "max");
    private static final Set<String> BUCKETS =
            Set.of("day", "week", "month", "quarter", "year");
    private static final Set<String> SYSTEM_GROUP_FIELDS =
            Set.of("status", "createdBy", "updatedBy", "businessKey");

    /** Lưu trữ định nghĩa báo cáo (V54), một draft + một published. */
    public interface ReportDefinitionRepository {
        Optional<ReportDefinition> findDraft(String tenantId, String key);

        Optional<ReportDefinition> findPublished(String tenantId,
                                                 String key);

        List<ReportDefinition> findCurrent(String tenantId);

        List<ReportDefinition> findVersions(String tenantId, String key);

        int maxVersion(String tenantId, String key);

        ReportDefinition upsertDraft(ReportDefinition draft,
                                     String actorId, Instant now);

        boolean markPublished(ReportDefinition published, String actorId,
                              Instant now);
    }

    public record ValidationReport(boolean publishable,
                                   List<String> issues) {
    }

    private final ReportDefinitionRepository repository;
    private final RecordStore store;
    private final DataAccessGate gate;
    private final ObjectMapper mapper = new ObjectMapper();

    public RecordReportService(ReportDefinitionRepository repository,
                               RecordStore store, DataAccessGate gate) {
        this.repository = repository;
        this.store = store;
        this.gate = gate;
    }

    public List<ReportDefinition> list(ActorContext actor) {
        return repository.findCurrent(actor.tenantId()).stream()
                .filter(def -> canSeeSource(actor, def))
                .toList();
    }

    public ReportDefinition get(ActorContext actor, String key) {
        ReportDefinition def = repository
                .findDraft(actor.tenantId(), key)
                .or(() -> repository.findPublished(actor.tenantId(), key))
                .orElseThrow(() -> notFound());
        if (!canSeeSource(actor, def)) {
            throw notFound();
        }
        return def;
    }

    /**
     * Draft/published tách riêng cho cài template (cùng package):
     * cài gói phải phân biệt published đúng nội dung (đã cài, giữ
     * nguyên draft đang soạn bản mới) với draft trùng mã khác nội
     * dung (xung đột, không ghi đè) — list/get gộp draft-trước
     * không đủ. Chỉ admin/designer như soạn/publish báo cáo.
     */
    Optional<ReportDefinition> draftOf(ActorContext actor,
                                   String key) {
        requireDesigner(actor);
        return repository.findDraft(actor.tenantId(), key);
    }

    Optional<ReportDefinition> publishedOf(ActorContext actor,
                                       String key) {
        requireDesigner(actor);
        return repository.findPublished(actor.tenantId(), key);
    }

    public ReportDefinition saveDraft(ActorContext actor,
                                      ReportDefinition draft) {
        requireDesigner(actor);
        String key = requireKey(draft == null ? null : draft.reportKey());
        int version = repository.findDraft(actor.tenantId(), key)
                .map(ReportDefinition::version)
                .orElseGet(() -> repository.maxVersion(actor.tenantId(),
                        key) + 1);
        ReportDefinition normalized = new ReportDefinition(
                actor.tenantId(), key, version,
                ReportDefinition.Status.DRAFT, draft.labels(),
                trim(draft.sourceTypeKey()), trim(draft.groupByField()),
                draft.measures(), draft.filter(), trim(draft.timeField()),
                lower(draft.timeBucket()), lower(draft.chartType()), null);
        ReportDefinition saved = repository.upsertDraft(normalized,
                actor.userId(), Instant.now());
        LOG.info("audit record-report draft tenant={} actor={} key={}",
                actor.tenantId(), actor.userId(), key);
        return saved;
    }

    public ValidationReport validate(ActorContext actor, String key) {
        ReportDefinition draft = requireDraft(actor, key);
        List<String> issues = issues(actor, draft);
        return new ValidationReport(issues.isEmpty(), issues);
    }

    public ReportDefinition publish(ActorContext actor, String key) {
        requireDesigner(actor);
        ReportDefinition draft = requireDraft(actor, key);
        List<String> issues = issues(actor, draft);
        if (!issues.isEmpty()) {
            throw invalid("Báo cáo chưa publish được: "
                    + String.join("; ", issues));
        }
        ReportDefinition published = new ReportDefinition(
                draft.tenantId(), draft.reportKey(), draft.version(),
                ReportDefinition.Status.PUBLISHED, draft.labels(),
                draft.sourceTypeKey(), draft.groupByField(),
                draft.measures(), draft.filter(), draft.timeField(),
                draft.timeBucket(), draft.chartType(), contentHash(draft));
        if (!repository.markPublished(published, actor.userId(),
                Instant.now())) {
            throw invalid("Draft vừa bị publish bởi thao tác khác, "
                    + "nạp lại");
        }
        LOG.info("audit record-report publish tenant={} actor={} key={} "
                        + "version={}", actor.tenantId(), actor.userId(),
                key, published.version());
        return published;
    }

    public List<ReportDefinition> versions(ActorContext actor,
                                           String key) {
        get(actor, key);
        return repository.findVersions(actor.tenantId(), key);
    }

    /**
     * Chạy báo cáo published bằng quyền người xem. Chiều thời gian
     * gom theo ngày từ aggregate rồi gộp kỳ ở đây (avg gộp từ
     * sum+count nội bộ, không trung bình của trung bình).
     */
    public ReportRunResult run(ActorContext actor, String key,
                               ReportRunRequest request) {
        ReportDefinition def = repository
                .findPublished(actor.tenantId(), key)
                .orElseThrow(() -> notFound());
        RecordTypeDefinition source = store
                .definition(actor, def.sourceTypeKey())
                .orElseThrow(() -> notFound());
        CompiledAccess access = gate.authorize(actor, source,
                Operation.AGGREGATE);
        RecordQuery.FilterNode filter = combineFilter(def.filter(),
                request == null ? null : request.filter());
        boolean timeBucket = def.timeField() != null
                && def.timeBucket() != null;
        String groupField = timeBucket ? def.timeField()
                : def.groupByField();
        List<AggregateQuery.Measure> measures = new ArrayList<>();
        for (ReportDefinition.Measure measure : def.measures()) {
            String function = lower(measure.function());
            if (timeBucket && "avg".equals(function)) {
                measures.add(new AggregateQuery.Measure(
                        AggregateQuery.AggregateFunction.SUM,
                        measure.field()));
                measures.add(new AggregateQuery.Measure(
                        AggregateQuery.AggregateFunction.COUNT,
                        measure.field()));
            } else {
                measures.add(new AggregateQuery.Measure(
                        AggregateQuery.AggregateFunction.valueOf(
                                function.toUpperCase(Locale.ROOT)),
                        measure.field()));
            }
        }
        AggregateQuery.AggregateResult raw = store.aggregate(actor,
                def.sourceTypeKey(),
                new AggregateQuery(groupField, measures, filter));
        // Che measure thiếu quyền ở cả tầng báo cáo (không chỉ
        // tin store): alias bị che luôn null + cột masked=true.
        java.util.Set<String> maskedAliases = new java.util.HashSet<>();
        for (ReportDefinition.Measure measure : def.measures()) {
            if (measure.field() != null && !measure.field().isBlank()
                    && !access.readableFieldsUniform()
                            .contains(measure.field())) {
                maskedAliases.add(alias(lower(measure.function()),
                        measure.field()));
            }
        }
        List<Map<String, Object>> rows = timeBucket
                ? bucketRows(def, raw.rows(), groupField, maskedAliases)
                : normalizeRows(def, raw.rows(), groupField,
                        maskedAliases);
        boolean truncated = raw.rows().size() >= ReportLimits.MAX_GROUP_ROWS;
        LOG.info("audit record-report run tenant={} actor={} key={} "
                        + "version={} rows={} policyVersion={}",
                actor.tenantId(), actor.userId(), key, def.version(),
                rows.size(), access.policyVersion());
        return new ReportRunResult(def.reportKey(), def.version(),
                def.sourceTypeKey(), groupField,
                columns(def, source, access),
                rows, access.policyVersion(), truncated, Instant.now());
    }

    /**
     * Xuất kết quả đã qua cổng của lần chạy này. Hợp đồng §3.4
     * chốt Excel qua writer đội C ({@code RecordExcelService});
     * writer chưa có trong cây B nên v1 xuất CSV chống formula
     * injection, integrator thay writer khi đội C vào — ngữ nghĩa
     * quyền/audit không đổi, không truy vấn lại vòng quyền.
     */
    public byte[] exportCsv(ActorContext actor, String key,
                            ReportRunRequest request, String locale) {
        ReportRunResult result = run(actor, key, request);
        StringBuilder csv = new StringBuilder("\uFEFF");
        List<String> header = result.columns().stream()
                .map(column -> label(column.labels(), locale,
                        column.key()))
                .toList();
        csv.append(joinCsv(header)).append("\r\n");
        for (Map<String, Object> row : result.rows()) {
            List<String> cells = result.columns().stream()
                    .map(column -> cellText(row.get(column.key())))
                    .toList();
            csv.append(joinCsv(cells)).append("\r\n");
        }
        LOG.info("audit record-report export tenant={} actor={} key={} "
                        + "rows={}", actor.tenantId(), actor.userId(),
                key, result.rows().size());
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    // ---- validation ----

    private List<String> issues(ActorContext actor,
                                ReportDefinition draft) {
        List<String> issues = new ArrayList<>();
        if (draft.sourceTypeKey() == null) {
            issues.add("Chưa chọn loại bản ghi nguồn");
            return issues;
        }
        Optional<RecordTypeDefinition> source = store
                .definition(actor, draft.sourceTypeKey());
        if (source.isEmpty()) {
            issues.add("Loại bản ghi nguồn không tồn tại hoặc ngoài "
                    + "phạm vi");
            return issues;
        }
        RecordTypeDefinition def = source.get();
        boolean timeBucket = draft.timeField() != null
                || draft.timeBucket() != null;
        if (timeBucket) {
            if (draft.timeField() == null || draft.timeBucket() == null
                    || !BUCKETS.contains(draft.timeBucket())) {
                issues.add("Chiều thời gian cần trường ngày và kỳ "
                        + "ngày/tuần/tháng/quý/năm");
            } else {
                FieldDef field = def.field(draft.timeField());
                if (field == null || field.sensitive()
                        || FieldTypes.storageKind(field)
                                != FieldTypes.StorageKind.DATE
                                && FieldTypes.storageKind(field)
                                != FieldTypes.StorageKind.TIMESTAMP) {
                    issues.add("Trường thời gian phải là trường ngày "
                            + "không nhạy cảm");
                } else if (!groupable(field)) {
                    issues.add("Trường thời gian chưa khai tổng hợp/"
                            + "chỉ mục, không gom kỳ được");
                }
            }
        } else if (draft.groupByField() == null) {
            issues.add("Chưa chọn chiều nhóm");
        } else if (!SYSTEM_GROUP_FIELDS.contains(draft.groupByField())) {
            FieldDef field = def.field(draft.groupByField());
            if (field == null) {
                issues.add("Chiều nhóm không có trong loại nguồn");
            } else if (field.sensitive()) {
                issues.add("Chiều nhóm không được là trường nhạy cảm");
            } else if (!groupable(field)) {
                issues.add("Chiều nhóm chưa khai tổng hợp/chỉ mục, "
                        + "không gom được");
            }
        }
        if (draft.measures().isEmpty()) {
            issues.add("Báo cáo cần ít nhất một chỉ tiêu");
        }
        if (draft.measures().size() > ReportLimits.MAX_MEASURES) {
            issues.add("Báo cáo tối đa " + ReportLimits.MAX_MEASURES
                    + " chỉ tiêu");
        }
        for (ReportDefinition.Measure measure : draft.measures()) {
            String function = lower(measure.function());
            if (function == null || !FUNCTIONS.contains(function)) {
                issues.add("Chỉ tiêu chỉ gồm đếm/tổng/trung bình/"
                        + "nhỏ nhất/lớn nhất");
                continue;
            }
            if ("count".equals(function)
                    && (measure.field() == null
                            || measure.field().isBlank())) {
                continue;
            }
            FieldDef field = measure.field() == null ? null
                    : def.field(measure.field());
            if (field == null) {
                issues.add("Chỉ tiêu trỏ tới trường không có trong "
                        + "loại nguồn");
            } else if (!"count".equals(function)
                    && (!FieldTypes.isPromoted(field)
                            || FieldTypes.storageKind(field)
                                    != FieldTypes.StorageKind.NUMERIC)) {
                issues.add("Chỉ tiêu số cần trường số đã khai tổng hợp");
            }
        }
        if (draft.filter() != null) {
            try {
                // Lọc trên trường nhạy cảm publish được; lúc chạy
                // cổng AGGREGATE chối nếu actor thiếu quyền đọc
                // đồng nhất trường đó (không oracle cho người thiếu).
                filterNode(draft.filter());
            } catch (RecordStoreException e) {
                issues.add("Bộ lọc chưa đúng: " + e.getMessage());
            }
        }
        return issues;
    }

    private boolean groupable(FieldDef field) {
        return field.effectiveKind() != FieldKind.CHILD_COLLECTION
                && field.effectiveKind() != FieldKind.RELATION
                && (FieldTypes.isPromoted(field) || field.indexed());
    }

    // ---- rows ----

    private List<ReportRunResult.Column> columns(ReportDefinition def,
                                                 RecordTypeDefinition source,
                                                 CompiledAccess access) {
        List<ReportRunResult.Column> columns = new ArrayList<>();
        String groupField = def.timeField() != null
                && def.timeBucket() != null ? def.timeField()
                : def.groupByField();
        FieldDef group = source.field(groupField);
        columns.add(new ReportRunResult.Column(groupField,
                group == null ? Map.of("vi", groupField, "en", groupField)
                        : group.safeLabels(),
                "group"));
        for (ReportDefinition.Measure measure : def.measures()) {
            String function = lower(measure.function());
            FieldDef field = measure.field() == null ? null
                    : source.field(measure.field());
            Map<String, String> labels = measure.labels().isEmpty()
                    ? defaultMeasureLabels(function, field,
                            measure.field())
                    : measure.labels();
            boolean masked = measure.field() != null
                    && !measure.field().isBlank()
                    && !access.readableFieldsUniform()
                            .contains(measure.field());
            columns.add(new ReportRunResult.Column(
                    alias(function, measure.field()), labels, function,
                    masked));
        }
        return columns;
    }

    private Map<String, String> defaultMeasureLabels(String function,
                                                     FieldDef field,
                                                     String fieldName) {
        Map<String, String> vi = Map.of("count", "Số lượng", "sum",
                "Tổng", "avg", "Trung bình", "min", "Nhỏ nhất", "max",
                "Lớn nhất");
        Map<String, String> en = Map.of("count", "Count", "sum", "Sum",
                "avg", "Average", "min", "Min", "max", "Max");
        String fieldVi = field == null ? fieldName
                : field.safeLabels().getOrDefault("vi",
                        fieldName == null ? "" : fieldName);
        String fieldEn = field == null ? fieldName
                : field.safeLabels().getOrDefault("en",
                        fieldName == null ? "" : fieldName);
        return Map.of(
                "vi", vi.getOrDefault(function, function)
                        + (fieldVi == null || fieldVi.isBlank()
                                ? "" : " " + fieldVi),
                "en", en.getOrDefault(function, function)
                        + (fieldEn == null || fieldEn.isBlank()
                                ? "" : " " + fieldEn));
    }

    private List<Map<String, Object>> normalizeRows(
            ReportDefinition def, List<Map<String, Object>> raw,
            String groupField, java.util.Set<String> maskedAliases) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> rawRow : raw) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put(groupField, rawRow.get(groupField));
            for (ReportDefinition.Measure measure : def.measures()) {
                String key = alias(lower(measure.function()),
                        measure.field());
                row.put(key, maskedAliases.contains(key) ? null
                        : decimalText(rawRow.get(key)));
            }
            rows.add(row);
        }
        return rows;
    }

    private List<Map<String, Object>> bucketRows(
            ReportDefinition def, List<Map<String, Object>> raw,
            String groupField, java.util.Set<String> maskedAliases) {
        Map<String, Map<String, Object>> byBucket = new LinkedHashMap<>();
        Map<String, Map<String, BigDecimal[]>> sums =
                new LinkedHashMap<>();
        for (Map<String, Object> rawRow : raw) {
            String bucket = bucketOf(def.timeBucket(),
                    rawRow.get(groupField));
            Map<String, Object> row = byBucket.computeIfAbsent(bucket,
                    b -> {
                        Map<String, Object> created =
                                new LinkedHashMap<>();
                        created.put(groupField, b);
                        return created;
                    });
            Map<String, BigDecimal[]> acc =
                    sums.computeIfAbsent(bucket, b -> new LinkedHashMap<>());
            for (ReportDefinition.Measure measure : def.measures()) {
                String function = lower(measure.function());
                String key = alias(function, measure.field());
                BigDecimal[] pair = acc.computeIfAbsent(key,
                        k -> new BigDecimal[] { null, BigDecimal.ZERO });
                if ("avg".equals(function)) {
                    BigDecimal sum = decimal(rawRow.get(
                            alias("sum", measure.field())));
                    BigDecimal count = decimal(rawRow.get(
                            alias("count", measure.field())));
                    pair[0] = add(pair[0], sum);
                    pair[1] = pair[1].add(count == null
                            ? BigDecimal.ZERO : count);
                } else {
                    BigDecimal value = decimal(rawRow.get(key));
                    pair[0] = switch (function) {
                        case "min" -> pair[0] == null ? value
                                : value == null ? pair[0]
                                        : pair[0].min(value);
                        case "max" -> pair[0] == null ? value
                                : value == null ? pair[0]
                                        : pair[0].max(value);
                        default -> add(pair[0], value);
                    };
                }
                row.put(key, null);
            }
        }
        for (Map.Entry<String, Map<String, Object>> entry
                : byBucket.entrySet()) {
            Map<String, BigDecimal[]> acc = sums.get(entry.getKey());
            for (ReportDefinition.Measure measure : def.measures()) {
                String function = lower(measure.function());
                String key = alias(function, measure.field());
                BigDecimal[] pair = acc.get(key);
                BigDecimal value = pair == null ? null : pair[0];
                if ("avg".equals(function) && pair != null
                        && pair[1].signum() != 0 && value != null) {
                    value = value.divide(pair[1], 10,
                            RoundingMode.HALF_UP).stripTrailingZeros();
                } else if ("avg".equals(function)) {
                    value = null;
                }
                entry.getValue().put(key, maskedAliases.contains(key)
                        ? null : decimalText(value));
            }
        }
        return new ArrayList<>(byBucket.values());
    }

    static String bucketOf(String bucket, Object groupValue) {
        if (groupValue == null) {
            return null;
        }
        String text = groupValue.toString();
        LocalDate date;
        try {
            date = LocalDate.parse(text.length() >= 10
                    ? text.substring(0, 10) : text);
        } catch (DateTimeParseException e) {
            return text;
        }
        return switch (bucket) {
            case "week" -> {
                WeekFields iso = WeekFields.ISO;
                yield date.get(iso.weekBasedYear()) + "-W"
                        + String.format("%02d",
                                date.get(iso.weekOfWeekBasedYear()));
            }
            case "month" -> text.substring(0, 7);
            case "quarter" -> date.getYear() + "-Q"
                    + ((date.getMonthValue() - 1) / 3 + 1);
            case "year" -> String.valueOf(date.getYear());
            default -> date.toString();
        };
    }

    // ---- filter AST (cùng hình dạng FilterJsonParser) ----

    private RecordQuery.FilterNode combineFilter(
            Map<String, Object> definitionFilter,
            Map<String, Object> requestFilter) {
        // Bộ lọc trạng thái tường minh của người chạy thay mặc
        // định trạng thái của định nghĩa (vd báo cáo mặc định chỉ
        // đã duyệt, người xem chọn chờ duyệt thì xem chờ duyệt,
        // không AND thành rỗng). Các lọc khác vẫn AND.
        Map<String, Object> effectiveDefinition = definitionFilter;
        if (requestFilter != null
                && filterFields(requestFilter).contains("status")
                && definitionFilter != null) {
            effectiveDefinition = stripFieldClauses(
                    definitionFilter, "status");
        }
        RecordQuery.FilterNode first = effectiveDefinition == null
                || effectiveDefinition.isEmpty() ? null
                : filterNode(effectiveDefinition);
        RecordQuery.FilterNode second = requestFilter == null
                || requestFilter.isEmpty() ? null
                : filterNode(requestFilter);
        if (first == null) {
            return second;
        }
        if (second == null) {
            return first;
        }
        return new RecordQuery.FilterNode.And(List.of(first, second));
    }


    /** Bỏ các lá lọc trên một trường khỏi AST (giữ phần còn lại). */
    @SuppressWarnings("unchecked")
    static Map<String, Object> stripFieldClauses(
            Map<String, Object> node, String field) {
        if (node == null || node.isEmpty()) {
            return null;
        }
        if (field.equals(node.get("field"))) {
            return null;
        }
        for (String key : List.of("and", "or")) {
            if (node.get(key) instanceof List<?> children) {
                List<Map<String, Object>> kept = new ArrayList<>();
                for (Object child : children) {
                    if (child instanceof Map<?, ?> map) {
                        Map<String, Object> stripped =
                                stripFieldClauses(
                                        (Map<String, Object>) map,
                                        field);
                        if (stripped != null) {
                            kept.add(stripped);
                        }
                    }
                }
                if (kept.isEmpty()) {
                    return null;
                }
                return kept.size() == 1 ? kept.get(0)
                        : Map.of(key, kept);
            }
        }
        return node;
    }

    static RecordQuery.FilterNode filterNode(Map<String, Object> node) {
        if (node == null || node.isEmpty()) {
            throw invalid("Bộ lọc trống");
        }
        if (node.containsKey("and")) {
            return new RecordQuery.FilterNode.And(children(node.get("and")));
        }
        if (node.containsKey("or")) {
            return new RecordQuery.FilterNode.Or(children(node.get("or")));
        }
        if (node.containsKey("not")) {
            return new RecordQuery.FilterNode.Not(
                    filterNode(asMap(node.get("not"))));
        }
        String op = text(node.get("op"));
        if (op == null) {
            throw invalid("Bộ lọc thiếu toán tử");
        }
        String normalized = op.trim().toLowerCase(Locale.ROOT);
        if (normalized.equals("childexists")) {
            String childField = text(node.get("childField"));
            if (childField == null) {
                throw invalid("Bộ lọc dòng con thiếu trường con");
            }
            Object inner = node.get("filter");
            return new RecordQuery.FilterNode.ChildExists(childField,
                    inner == null ? null : filterNode(asMap(inner)));
        }
        String field = text(node.get("field"));
        if (field == null) {
            throw invalid("Bộ lọc thiếu trường");
        }
        return switch (normalized) {
            case "isnull" -> new RecordQuery.FilterNode.IsNull(field,
                    false);
            case "isnotnull" -> new RecordQuery.FilterNode.IsNull(field,
                    true);
            case "referenceeq" -> new RecordQuery.FilterNode.ReferenceEq(
                    field, uuid(node.get("value")));
            case "eq", "ne", "lt", "lte", "gt", "gte", "in", "range",
                    "contains", "startswith" ->
                    new RecordQuery.FilterNode.Comparison(field,
                            filterOp(normalized), node.get("value"));
            default -> throw invalid("Toán tử lọc không hỗ trợ");
        };
    }

    private static List<RecordQuery.FilterNode> children(Object value) {
        if (!(value instanceof List<?> list) || list.isEmpty()) {
            throw invalid("Bộ lọc VÀ/HOẶC cần ít nhất một điều kiện");
        }
        List<RecordQuery.FilterNode> out = new ArrayList<>();
        for (Object item : list) {
            out.add(filterNode(asMap(item)));
        }
        return out;
    }

    private static List<String> filterFields(Map<String, Object> node) {
        List<String> fields = new ArrayList<>();
        collectFields(node, fields);
        return fields;
    }

    private static void collectFields(Object node, List<String> fields) {
        if (node instanceof Map<?, ?> map) {
            Object field = map.get("field");
            if (field instanceof String name) {
                fields.add(name);
            }
            map.values().forEach(value -> collectFields(value, fields));
        } else if (node instanceof List<?> list) {
            list.forEach(value -> collectFields(value, fields));
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        if (value instanceof Map<?, ?>) {
            return (Map<String, Object>) value;
        }
        throw invalid("Bộ lọc chưa đúng hình dạng");
    }

    private static RecordQuery.FilterOp filterOp(String normalized) {
        return switch (normalized) {
            case "eq" -> RecordQuery.FilterOp.EQ;
            case "ne" -> RecordQuery.FilterOp.NE;
            case "lt" -> RecordQuery.FilterOp.LT;
            case "lte" -> RecordQuery.FilterOp.LTE;
            case "gt" -> RecordQuery.FilterOp.GT;
            case "gte" -> RecordQuery.FilterOp.GTE;
            case "in" -> RecordQuery.FilterOp.IN;
            case "range" -> RecordQuery.FilterOp.RANGE;
            case "contains" -> RecordQuery.FilterOp.CONTAINS;
            default -> RecordQuery.FilterOp.STARTS_WITH;
        };
    }

    private static UUID uuid(Object value) {
        try {
            return UUID.fromString(String.valueOf(value));
        } catch (RuntimeException e) {
            throw invalid("Bộ lọc tham chiếu cần mã bản ghi đích");
        }
    }

    // ---- helpers ----

    private boolean canSeeSource(ActorContext actor,
                                 ReportDefinition def) {
        return isDesigner(actor)
                || (def.sourceTypeKey() != null && store
                        .definition(actor, def.sourceTypeKey())
                        .isPresent());
    }

    private ReportDefinition requireDraft(ActorContext actor, String key) {
        return repository.findDraft(actor.tenantId(), key)
                .orElseThrow(() -> invalid(
                        "Không có bản nháp báo cáo để kiểm tra/publish"));
    }

    static boolean isDesigner(ActorContext actor) {
        return actor != null && (actor.groups().contains(ADMIN_GROUP)
                || actor.groups().contains(DESIGNER_GROUP));
    }

    static void requireDesigner(ActorContext actor) {
        if (!isDesigner(actor)) {
            throw new RecordStoreException(ErrorCodes.ACCESS_FORBIDDEN,
                    "Chỉ người thiết kế hoặc quản trị soạn được báo cáo/"
                            + "mẫu in");
        }
    }

    static String requireKey(String key) {
        String trimmed = trim(key);
        if (trimmed == null || trimmed.length() > ReportLimits.MAX_KEY_LENGTH
                || !trimmed.matches("[A-Za-z][A-Za-z0-9_-]*")) {
            throw invalid("Mã phải bắt đầu bằng chữ, gồm chữ/số/_/- "
                    + "và tối đa " + ReportLimits.MAX_KEY_LENGTH
                    + " ký tự");
        }
        return trimmed;
    }

    String contentHash(ReportDefinition def) {
        try {
            Map<String, Object> content = mapper.convertValue(def,
                    new TypeReference<Map<String, Object>>() {
                    });
            content.remove("contentHash");
            content.remove("status");
            content.remove("version");
            content.remove("tenantId");
            byte[] json = mapper.writeValueAsBytes(sortDeep(content));
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256").digest(json));
        } catch (Exception e) {
            throw invalid("Không đóng băng được nội dung báo cáo");
        }
    }

    /** Sắp khoá sâu để hash không phụ thuộc thứ tự map đầu vào. */
    private static Object sortDeep(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new java.util.TreeMap<>();
            map.forEach((k, v) -> sorted.put(String.valueOf(k),
                    sortDeep(v)));
            return sorted;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(RecordReportService::sortDeep)
                    .toList();
        }
        return value;
    }

    static String alias(String function, String field) {
        return function + (field == null || field.isBlank()
                ? "" : "_" + field);
    }

    private static BigDecimal decimal(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        try {
            return new BigDecimal(value.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static BigDecimal add(BigDecimal left, BigDecimal right) {
        if (left == null) {
            return right;
        }
        return right == null ? left : left.add(right);
    }

    private static Object decimalText(Object value) {
        BigDecimal decimal = decimal(value);
        return decimal == null ? value
                : decimal.stripTrailingZeros().toPlainString();
    }

    private static String cellText(Object value) {
        if (value == null) {
            return "";
        }
        String text = value.toString();
        // Chống formula injection: ô chuỗi mở đầu = + - @ tab/CR.
        if (!text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0
                && decimal(text) == null) {
            text = "'" + text;
        }
        return text;
    }

    private static String joinCsv(List<String> cells) {
        List<String> quoted = new ArrayList<>();
        for (String cell : cells) {
            quoted.add("\"" + cell.replace("\"", "\"\"") + "\"");
        }
        return String.join(",", quoted);
    }

    private static String label(Map<String, String> labels,
                                String locale, String fallback) {
        String value = labels.get(locale == null ? "vi" : locale);
        if (value == null || value.isBlank()) {
            value = labels.get("vi");
        }
        if (value == null || value.isBlank()) {
            value = labels.get("en");
        }
        return value == null || value.isBlank() ? fallback : value;
    }

    static String trim(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    static String lower(String value) {
        String trimmed = trim(value);
        return trimmed == null ? null
                : trimmed.toLowerCase(Locale.ROOT);
    }

    private static String text(Object value) {
        return value instanceof String string && !string.isBlank()
                ? string : null;
    }

    static RecordStoreException invalid(String message) {
        return new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                message);
    }

    static RecordStoreException notFound() {
        return new RecordStoreException(ErrorCodes.NOT_FOUND,
                "Không tìm thấy báo cáo");
    }
}
