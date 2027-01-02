package com.example.spike.dataobject.application;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.example.spike.dataobject.api.DataObjectDefinition;
import com.example.spike.dataobject.api.DataObjectDefinitionService;
import com.example.spike.dataobject.api.DataObjectException;
import com.example.spike.dataobject.api.DataObjectInstance;
import com.example.spike.dataobject.api.DataObjectInstanceService;
import com.example.spike.dataobject.api.DataObjectMigrationService.CutoverState;
import com.example.spike.dataobject.api.ErrorCodes;
import com.example.spike.dataobject.api.GridDataQuery;
import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.datadictionary.api.DataDictionaryService;
import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.recordstore.api.AggregateQuery;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Q2 S4/S5/S9: grid query pushdown + server field metadata.
 *
 * <p>LEGACY definitions: predicates, sort, offset/cursor paging and
 * group/aggregate run as SQL over {@code do_instance} (JSON text
 * extraction, numeric cast when the dictionary or the filter value
 * is numeric). RECORD definitions: RecordStore query/aggregate
 * (its own DB pushdown + allowlist). Service-backed definitions and
 * operators the record allowlist cannot express fall back to a
 * bounded in-memory scan: above {@link GridDataQuery#SCAN_CAP}
 * rows the query is rejected {@code GRID_QUERY_TOO_BROAD} instead
 * of scanning without limit, with a warning naming the fallback.
 *
 * <p>Masked (dictionary {@code sensitive}) fields are decided
 * server-side: filtering/sorting/grouping/aggregating on them is
 * rejected (value oracle), and schema reports masked/editable.
 * A caller in group {@code data-steward} sees sensitive fields.
 */
@Service
public class GridDataQueryService implements GridDataQuery {

    static final String UNMASK_GROUP = "data-steward";
    private static final Pattern FIELD = Pattern.compile(
            "[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*");
    private static final Set<String> NUMERIC_TYPES = Set.of(
            "integer", "long", "double", "decimal", "float");

    private final DataObjectDefinitionService definitions;
    private final DataObjectInstanceService instances;
    private final DataDictionaryService dictionaries;
    private final CutoverStateService cutover;
    private final DataObjectRecordAdapter adapter;
    private final ObjectProvider<RecordStore> recordStore;
    private final JdbcTemplate jdbc;
    private final CurrentUserContext userContext;
    private final ObjectMapper mapper = new ObjectMapper();
    private volatile Boolean postgres;

    public GridDataQueryService(DataObjectDefinitionService definitions,
                                DataObjectInstanceService instances,
                                DataDictionaryService dictionaries,
                                CutoverStateService cutover,
                                DataObjectRecordAdapter adapter,
                                ObjectProvider<RecordStore> recordStore,
                                JdbcTemplate jdbc,
                                CurrentUserContext userContext) {
        this.definitions = definitions;
        this.instances = instances;
        this.dictionaries = dictionaries;
        this.cutover = cutover;
        this.adapter = adapter;
        this.recordStore = recordStore;
        this.jdbc = jdbc;
        this.userContext = userContext;
    }

    private record Ctx(String tenant, DataObjectDefinition definition,
                       Map<String, DataDictionaryDefinition.FieldDef> fields,
                       DataDictionaryDefinition dictionary,
                       Set<String> masked, List<Warning> warnings) {
    }

    private Ctx ctx(String definitionKey) {
        String tenant = userContext.tenantOrDefault();
        DataObjectDefinition definition = definitions.getRequired(tenant, definitionKey);
        checkAllowed(definition);
        Map<String, DataDictionaryDefinition.FieldDef> fields = new LinkedHashMap<>();
        DataDictionaryDefinition dictionary = null;
        if (definition.dictionaryKey() != null && definition.typeName() != null) {
            try {
                dictionary = dictionaries.getRequired(tenant, definition.dictionaryKey());
                var type = dictionary.type(definition.typeName());
                if (type != null) {
                    type.safeFields().forEach(f -> fields.put(f.name(), f));
                }
            } catch (RuntimeException ignored) {
                // No dictionary: fields unknown, pushdown still works on JSON.
            }
        }
        Set<String> groups = groups();
        Set<String> masked = new java.util.HashSet<>();
        if (!groups.contains(UNMASK_GROUP) && dictionary != null
                && definition.typeName() != null) {
            // QA Q2 vong 2: taint propagation — computed/default doc
            // truong sensitive (truc tiep/gian tiep, de quy) thi bi
            // mask nhu truong goc; moi be mat grid deu qua set nay
            // (schema/effectiveMasked/filter/sort/group/aggregate/
            // keyword/lookup/header/pivot/tree/export/batch).
            // Caller data-steward thay sensitive thi khong mask.
            var type = dictionary.type(definition.typeName());
            if (type != null) {
                masked.addAll(type.taintedFieldNames(dictionary));
            }
        }
        return new Ctx(tenant, definition, fields, dictionary, masked,
                new ArrayList<>());
    }

    private Set<String> groups() {
        var principal = userContext.get();
        return principal == null || principal.groups() == null
                ? Set.of() : principal.groups();
    }

    private void checkAllowed(DataObjectDefinition definition) {
        var principal = userContext.get();
        if (principal == null || definition.safeAllowedGroups().isEmpty()) {
            return;
        }
        boolean allowed = definition.safeAllowedGroups().stream()
                .anyMatch(principal.groups()::contains);
        if (!allowed) {
            throw new DataObjectException(ErrorCodes.FORBIDDEN, 403,
                    "User is not in an allowed group for data object "
                            + definition.key());
        }
    }

    @Override
    public Schema schema(String definitionKey) {
        Ctx ctx = ctx(definitionKey);
        List<Field> out = new ArrayList<>();
        for (var field : ctx.fields().values()) {
            List<String> enumValues = null;
            if (ctx.dictionary() != null) {
                var enumType = ctx.dictionary().type(field.typeRef());
                if (enumType != null && enumType.enumValues() != null) {
                    enumValues = enumType.enumValues();
                }
            }
            boolean masked = ctx.masked().contains(field.name());
            boolean computed = field.computedExpression() != null
                    && !field.computedExpression().isBlank();
            String label = field.labels() == null ? field.name()
                    : field.labels().getOrDefault("vi",
                            field.labels().getOrDefault("en", field.name()));
            out.add(new Field(field.name(), label, field.typeRef(),
                    field.required(), enumValues, field.minValue(),
                    field.maxValue(), field.pattern(), masked,
                    !masked && !computed, computed, field.uniqueOrFalse(),
                    !masked && (field.searchable() == null
                            || field.searchable()),
                    field.indexedOrFalse()));
        }
        return new Schema(definitionKey, ctx.definition().version(), out);
    }

    @Override
    public long count(String definitionKey, List<Filter> filters,
                      String keyword, List<String> searchFields) {
        Result result = query(new Request(definitionKey, filters, keyword,
                searchFields, List.of(), 0, 1, null, List.of(), List.of()));
        return result.total();
    }

    @Override
    public Result query(Request request) {
        Ctx ctx = ctx(request.definitionKey());
        validateFields(ctx, request);
        if (ctx.definition().serviceBacked()) {
            return boundedScan(ctx, request,
                    "service-backed source cannot push down");
        }
        CutoverState state = cutover.state(ctx.tenant(), request.definitionKey());
        if (state == CutoverState.RECORD) {
            Result record = recordQuery(ctx, request);
            if (record != null) {
                return record;
            }
            return boundedScan(ctx, request,
                    "operator/keyword outside record query allowlist");
        }
        return legacySql(ctx, request);
    }

    private void validateFields(Ctx ctx, Request request) {
        List<String> used = new ArrayList<>();
        request.filters().forEach(f -> used.add(f.field()));
        request.sorts().forEach(s -> used.add(s.field()));
        used.addAll(request.groupBy());
        request.measures().forEach(m -> {
            if (m.field() != null) {
                used.add(m.field());
            }
        });
        for (String field : request.searchFields()) {
            if (field == null || !FIELD.matcher(field).matches()
                    || ctx.masked().contains(field.split("\\.")[0])) {
                throw new DataObjectException("GRID_VALIDATION", 400,
                        "Invalid or masked search field " + field);
            }
        }
        for (String field : used) {
            if (field == null || !FIELD.matcher(field).matches()) {
                throw new DataObjectException("GRID_VALIDATION", 400,
                        "Invalid grid field " + field);
            }
            String root = field.split("\\.")[0];
            if (ctx.masked().contains(root)) {
                throw new DataObjectException("GRID_VALIDATION", 400,
                        "Field " + root + " is masked and cannot be filtered, "
                                + "sorted, grouped or aggregated");
            }
            var def = ctx.fields().get(root);
            if (def != null && Boolean.FALSE.equals(def.searchable())
                    && !def.indexedOrFalse()
                    && request.filters().stream()
                            .anyMatch(f -> f.field().equals(field))) {
                throw new DataObjectException("GRID_VALIDATION", 400,
                        "Field " + root + " is not searchable");
            }
            if (def == null || !def.indexedOrFalse()) {
                ctx.warnings().add(new Warning("FIELD_NOT_INDEXED",
                        "Trường " + field + " chưa có chỉ mục; truy vấn vẫn "
                                + "chạy ở cơ sở dữ liệu nhưng có thể chậm"));
            }
        }
    }

    // ---------- legacy SQL pushdown ----------

    private boolean postgres() {
        if (postgres == null) {
            try {
                String product = jdbc.execute((java.sql.Connection c) ->
                        c.getMetaData().getDatabaseProductName());
                postgres = product != null
                        && product.toLowerCase(Locale.ROOT).contains("postgres");
            } catch (Exception e) {
                postgres = false;
            }
        }
        return postgres;
    }

    private String expr(String field) {
        return switch (field) {
            case "id" -> "id";
            case "version" -> "version";
            case "externalId" -> "external_id";
            case "businessKey" -> "business_key";
            case "definitionKey" -> "definition_key";
            default -> postgres()
                    ? "(data_json::jsonb #>> '{" + field.replace('.', ',') + "}')"
                    : h2JsonExpr(field);
        };
    }

    /**
     * H2 (dev/test only; production is PostgreSQL jsonb) has no
     * JSON_VALUE/->> in 2.4, so extract flat fields by regexp.
     * Nested paths use the leaf name on H2; PG is exact.
     */
    static String h2JsonExpr(String field) {
        String leaf = field.substring(field.lastIndexOf('.') + 1);
        String token = "REGEXP_REPLACE(data_json, '.*\"" + leaf
                + "\"[[:space:]]*:[[:space:]]*(\"[^\"]*\"|[^,}\\]]+).*', '$1')";
        return "(CASE WHEN data_json REGEXP '\"" + leaf
                + "\"[[:space:]]*:' THEN CASE WHEN " + token
                + " = 'null' THEN NULL ELSE REGEXP_REPLACE(" + token
                + ", '^\"|\"$', '') END END)";
    }

    private boolean numericField(Ctx ctx, String field, JsonNode value) {
        var def = ctx.fields().get(field.split("\\.")[0]);
        if (def != null && NUMERIC_TYPES.contains(def.typeRef())) {
            return true;
        }
        return value != null && value.isNumber();
    }

    private String numericExpr(String field) {
        String e = expr(field);
        if ("id".equals(field) || "version".equals(field)) {
            return e;
        }
        return postgres()
                ? "(CASE WHEN " + e + " ~ '^-?[0-9]+(\\.[0-9]+)?$' THEN "
                        + e + "::numeric END)"
                : "(CASE WHEN " + e + " REGEXP '^-?[0-9]+(\\.[0-9]+)?$' "
                        + "THEN CAST(" + e + " AS DECIMAL(38,10)) END)";
    }

    private String comparable(Ctx ctx, String field, JsonNode value) {
        return numericField(ctx, field, value) ? numericExpr(field) : expr(field);
    }

    private Object param(Ctx ctx, String field, JsonNode value) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (numericField(ctx, field, value)) {
            try {
                return new BigDecimal(value.asString());
            } catch (NumberFormatException e) {
                return value.asString();
            }
        }
        return value.asString();
    }

    private String where(Ctx ctx, Request request, List<Object> params) {
        StringBuilder sql = new StringBuilder(
                " WHERE tenant_id = ? AND definition_key = ?");
        params.add(ctx.tenant());
        params.add(request.definitionKey());
        for (Filter filter : request.filters()) {
            sql.append(" AND ").append(filterSql(ctx, filter, params));
        }
        if (request.keyword() != null && !request.keyword().isBlank()) {
            String needle = "%" + escapeLike(
                    request.keyword().toLowerCase(Locale.ROOT)) + "%";
            if (request.searchFields().isEmpty()
                    && ctx.fields().isEmpty()) {
                // No dictionary: no field is known sensitive, legacy
                // full-text behaviour is kept.
                sql.append(" AND LOWER(data_json) LIKE ? ESCAPE '\\'");
                params.add(needle);
                ctx.warnings().add(new Warning("KEYWORD_FULL_SCAN",
                        "Tìm theo từ khoá không khai trường tìm kiếm; "
                                + "quét toàn văn ở cơ sở dữ liệu"));
            } else {
                // QA Q2: default keyword search runs over declared
                // non-masked fields only; searching the whole
                // data_json made masked values a keyword oracle.
                List<String> keywordFields = request.searchFields()
                        .isEmpty()
                        ? ctx.fields().keySet().stream()
                                .filter(f -> !ctx.masked().contains(f))
                                .toList()
                        : request.searchFields();
                if (keywordFields.isEmpty()) {
                    sql.append(" AND (1=0)");
                    return sql.toString();
                }
                sql.append(" AND (");
                for (int i = 0; i < keywordFields.size(); i++) {
                    String field = keywordFields.get(i);
                    if (!FIELD.matcher(field).matches()
                            || ctx.masked().contains(field.split("\\.")[0])) {
                        throw new DataObjectException("GRID_VALIDATION", 400,
                                "Invalid or masked search field " + field);
                    }
                    if (i > 0) {
                        sql.append(" OR ");
                    }
                    sql.append("LOWER(").append(expr(field))
                            .append(") LIKE ? ESCAPE '\\'");
                    params.add(needle);
                }
                sql.append(")");
            }
        }
        return sql.toString();
    }

    private String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%")
                .replace("_", "\\_");
    }

    private String filterSql(Ctx ctx, Filter filter, List<Object> params) {
        String field = filter.field();
        if ("id".equals(field) && ("eq".equals(filter.operator())
                || "in".equals(filter.operator()))) {
            // Selection keys are external/business keys, not numeric ids.
            List<Object> keys = new ArrayList<>();
            if ("in".equals(filter.operator())) {
                if (filter.value() != null && filter.value().isArray()) {
                    filter.value().forEach(v -> keys.add(v.asString()));
                }
            } else if (filter.value() != null && !filter.value().isNull()) {
                keys.add(filter.value().asString());
            }
            if (keys.isEmpty()) {
                return "(1=0)";
            }
            String placeholders = String.join(",",
                    java.util.Collections.nCopies(keys.size(), "?"));
            params.addAll(keys);
            params.addAll(keys);
            params.addAll(keys);
            return "(CAST(id AS VARCHAR) IN (" + placeholders
                    + ") OR external_id IN (" + placeholders
                    + ") OR business_key IN (" + placeholders + "))";
        }
        String e = expr(field);
        String c = comparable(ctx, field, filter.value());
        return switch (filter.operator()) {
            case "eq" -> {
                if (filter.value() == null || filter.value().isNull()) {
                    yield "(" + e + " IS NULL)";
                }
                params.add(param(ctx, field, filter.value()));
                yield "(" + c + " = ?)";
            }
            case "ne" -> {
                if (filter.value() == null || filter.value().isNull()) {
                    yield "(" + e + " IS NOT NULL)";
                }
                params.add(param(ctx, field, filter.value()));
                yield "(" + c + " IS NULL OR " + c + " <> ?)";
            }
            case "gt", "gte", "lt", "lte" -> {
                params.add(param(ctx, field, filter.value()));
                String op = switch (filter.operator()) {
                    case "gt" -> ">";
                    case "gte" -> ">=";
                    case "lt" -> "<";
                    default -> "<=";
                };
                yield "(" + c + " " + op + " ?)";
            }
            case "contains", "notContains", "startsWith", "endsWith" -> {
                String value = filter.value() == null ? ""
                        : filter.value().asString().toLowerCase(Locale.ROOT);
                String pattern = switch (filter.operator()) {
                    case "startsWith" -> escapeLike(value) + "%";
                    case "endsWith" -> "%" + escapeLike(value);
                    default -> "%" + escapeLike(value) + "%";
                };
                params.add(pattern);
                String like = "LOWER(" + e + ") LIKE ? ESCAPE '\\'";
                yield "notContains".equals(filter.operator())
                        ? "(" + e + " IS NULL OR NOT (" + like + "))"
                        : "(" + like + ")";
            }
            case "in", "notIn" -> {
                List<Object> values = new ArrayList<>();
                if (filter.value() != null && filter.value().isArray()) {
                    filter.value().forEach(v -> values.add(param(ctx, field, v)));
                }
                if (values.isEmpty()) {
                    yield "in".equals(filter.operator()) ? "(1=0)" : "(1=1)";
                }
                params.addAll(values);
                String placeholders = String.join(",",
                        java.util.Collections.nCopies(values.size(), "?"));
                yield "in".equals(filter.operator())
                        ? "(" + c + " IN (" + placeholders + "))"
                        : "(" + c + " IS NULL OR " + c + " NOT IN ("
                                + placeholders + "))";
            }
            case "between" -> {
                JsonNode value = filter.value();
                params.add(param(ctx, field, value.get(0)));
                params.add(param(ctx, field, value.get(1)));
                yield "(" + c + " BETWEEN ? AND ?)";
            }
            case "empty" -> "(" + e + " IS NULL OR " + e + " = '' OR "
                    + e + " = '[]' OR " + e + " = '{}')";
            case "notEmpty" -> "(" + e + " IS NOT NULL AND " + e
                    + " <> '' AND " + e + " <> '[]' AND " + e + " <> '{}')";
            default -> throw new DataObjectException("GRID_VALIDATION", 400,
                    "Unsupported operator " + filter.operator());
        };
    }

    private Result legacySql(Ctx ctx, Request request) {
        List<Object> params = new ArrayList<>();
        String where = where(ctx, request, params);
        Long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM do_instance" + where, Long.class,
                params.toArray());
        long totalCount = total == null ? 0 : total;

        List<Map<String, Object>> groups = List.of();
        Map<String, Object> summary = Map.of();
        if (!request.groupBy().isEmpty()) {
            groups = legacyGroups(ctx, request, where, params);
        }
        if (!request.measures().isEmpty()) {
            summary = legacySummary(ctx, request, where, params);
        }

        List<Object> pageParams = new ArrayList<>(params);
        StringBuilder sql = new StringBuilder(
                "SELECT id, version, external_id, business_key, data_json "
                        + "FROM do_instance").append(where);
        if (request.cursor() != null && !request.cursor().isBlank()) {
            sql.append(" AND ").append(cursorSql(ctx, request, pageParams));
        }
        sql.append(" ORDER BY ").append(orderBy(ctx, request));
        sql.append(postgres() ? " LIMIT ? OFFSET ?" : " LIMIT ? OFFSET ?");
        pageParams.add(request.limit() + 1);
        pageParams.add(request.cursor() == null ? request.offset() : 0);
        List<Row> rows = jdbc.query(sql.toString(), (rs, i) -> new Row(
                rs.getLong("id"), rs.getInt("version"),
                rs.getString("external_id"), rs.getString("business_key"),
                parse(rs.getString("data_json"))), pageParams.toArray());
        boolean hasMore = rows.size() > request.limit();
        if (hasMore) {
            rows = rows.subList(0, request.limit());
        }
        String nextCursor = hasMore && !rows.isEmpty()
                ? encodeCursor(request, rows.get(rows.size() - 1)) : null;
        return new Result(rows, totalCount, false, nextCursor, hasMore,
                groups, summary, List.copyOf(ctx.warnings()), true);
    }

    private String orderBy(Ctx ctx, Request request) {
        List<String> parts = new ArrayList<>();
        for (Sort sort : request.sorts()) {
            String c = comparable(ctx, sort.field(), null);
            parts.add("(" + expr(sort.field()) + " IS NULL)");
            parts.add(c + (sort.descending() ? " DESC" : " ASC"));
        }
        parts.add("id ASC");
        return String.join(", ", parts);
    }

    private String fingerprint(Request request) {
        String material = request.definitionKey() + "|" + request.filters()
                + "|" + request.sorts() + "|" + request.keyword()
                + "|" + request.searchFields();
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(material.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(java.util.Arrays.copyOf(hash, 12));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private int decodeCursorOffset(Request request) {
        JsonNode cursor;
        try {
            cursor = mapper.readTree(Base64.getUrlDecoder()
                    .decode(request.cursor()));
        } catch (Exception e) {
            throw new DataObjectException("GRID_VALIDATION", 400,
                    "cursor is malformed");
        }
        if (!cursor.isObject() || cursor.path("v").asInt(0) != 2
                || !fingerprint(request).equals(cursor.path("fp").asString())) {
            throw new DataObjectException("GRID_VALIDATION", 400,
                    "cursor does not belong to this query view");
        }
        return cursor.path("off").asInt(0);
    }

    private String encodeCursor(Request request, Row last) {
        return encodeCursor(request, last, -1);
    }

    private String encodeCursor(Request request, Row last, int offset) {
        ObjectNode cursor = mapper.createObjectNode();
        cursor.put("v", 2);
        cursor.put("fp", fingerprint(request));
        ArrayNode tuple = cursor.putArray("tuple");
        for (Sort sort : request.sorts()) {
            JsonNode value = path(last.data(), sort.field());
            if (value == null && "id".equals(sort.field())) {
                tuple.add(last.id());
            } else {
                tuple.add(value == null ? mapper.nullNode() : value.deepCopy());
            }
        }
        cursor.put("id", last.id());
        if (offset >= 0) {
            cursor.put("off", offset);
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                cursor.toString().getBytes(StandardCharsets.UTF_8));
    }

    private String cursorSql(Ctx ctx, Request request, List<Object> params) {
        JsonNode cursor;
        try {
            cursor = mapper.readTree(Base64.getUrlDecoder()
                    .decode(request.cursor()));
        } catch (Exception e) {
            throw new DataObjectException("GRID_VALIDATION", 400,
                    "cursor is malformed");
        }
        if (!cursor.isObject() || cursor.path("v").asInt(0) != 2
                || !fingerprint(request).equals(cursor.path("fp").asString())) {
            throw new DataObjectException("GRID_VALIDATION", 400,
                    "cursor does not belong to this query view");
        }
        JsonNode tuple = cursor.get("tuple");
        List<Sort> sorts = request.sorts();
        if (tuple == null || tuple.size() != sorts.size()) {
            throw new DataObjectException("GRID_VALIDATION", 400,
                    "cursor is malformed");
        }
        // Keyset expansion: (s1 > v1) OR (s1 = v1 AND s2 > v2) ... OR
        // (all equal AND id > lastId), nulls sort last in both directions.
        List<String> alternatives = new ArrayList<>();
        for (int i = 0; i < sorts.size(); i++) {
            List<String> conjuncts = new ArrayList<>();
            for (int j = 0; j < i; j++) {
                conjuncts.add(equalSql(ctx, sorts.get(j).field(),
                        tuple.get(j), params));
            }
            conjuncts.add(afterSql(ctx, sorts.get(i), tuple.get(i), params));
            alternatives.add("(" + String.join(" AND ", conjuncts) + ")");
        }
        List<String> tail = new ArrayList<>();
        for (int j = 0; j < sorts.size(); j++) {
            tail.add(equalSql(ctx, sorts.get(j).field(), tuple.get(j), params));
        }
        tail.add("id > ?");
        params.add(cursor.path("id").asLong());
        alternatives.add("(" + String.join(" AND ", tail) + ")");
        return "(" + String.join(" OR ", alternatives) + ")";
    }

    private String equalSql(Ctx ctx, String field, JsonNode value,
                            List<Object> params) {
        if (value == null || value.isNull()) {
            return "(" + expr(field) + " IS NULL)";
        }
        params.add(param(ctx, field, value));
        return "(" + comparable(ctx, field, value) + " = ?)";
    }

    private String afterSql(Ctx ctx, Sort sort, JsonNode value,
                            List<Object> params) {
        String e = expr(sort.field());
        if (value == null || value.isNull()) {
            return "(1=0)"; // nulls last: nothing sorts after a null
        }
        params.add(param(ctx, sort.field(), value));
        String op = sort.descending() ? "<" : ">";
        return "(" + e + " IS NULL OR " + comparable(ctx, sort.field(), value)
                + " " + op + " ?)";
    }

    private String aggregateExpr(Ctx ctx, Measure measure) {
        String fn = measure.function() == null ? "count"
                : measure.function().toLowerCase(Locale.ROOT);
        if ("count".equals(fn) && (measure.field() == null
                || measure.field().isBlank())) {
            return "COUNT(*)";
        }
        String field = measure.field();
        return switch (fn) {
            case "count" -> "COUNT(" + expr(field) + ")";
            case "countdistinct" -> "COUNT(DISTINCT " + expr(field) + ")";
            case "sum" -> "COALESCE(SUM(" + numericExpr(field) + "),0)";
            case "avg" -> "AVG(" + numericExpr(field) + ")";
            case "min" -> "MIN(" + comparable(ctx, field, null) + ")";
            case "max" -> "MAX(" + comparable(ctx, field, null) + ")";
            default -> throw new DataObjectException("GRID_VALIDATION", 400,
                    "Unsupported aggregate " + fn);
        };
    }

    private List<Map<String, Object>> legacyGroups(Ctx ctx, Request request,
                                                   String where,
                                                   List<Object> params) {
        List<String> select = new ArrayList<>();
        List<String> groupCols = new ArrayList<>();
        for (int i = 0; i < request.groupBy().size(); i++) {
            String field = request.groupBy().get(i);
            select.add(expr(field) + " AS g" + i);
            groupCols.add(expr(field));
        }
        List<Measure> measures = request.measures().isEmpty()
                ? List.of(new Measure(null, "count", "count"))
                : request.measures();
        for (int i = 0; i < measures.size(); i++) {
            select.add(aggregateExpr(ctx, measures.get(i)) + " AS m" + i);
        }
        String sql = "SELECT " + String.join(", ", select)
                + " FROM do_instance" + where
                + " GROUP BY " + String.join(", ", groupCols)
                + " ORDER BY " + String.join(", ", groupCols)
                + " LIMIT 1001";
        List<Map<String, Object>> out = jdbc.query(sql, (rs, rowNum) -> {
            Map<String, Object> group = new LinkedHashMap<>();
            Map<String, Object> key = new LinkedHashMap<>();
            for (int i = 0; i < request.groupBy().size(); i++) {
                key.put(request.groupBy().get(i), rs.getString("g" + i));
            }
            group.put("key", key);
            Map<String, Object> measureValues = new LinkedHashMap<>();
            for (int i = 0; i < measures.size(); i++) {
                Measure measure = measures.get(i);
                String alias = measure.alias() == null || measure.alias().isBlank()
                        ? measure.function() + "_" + measure.field()
                        : measure.alias();
                measureValues.put(alias, rs.getObject("m" + i));
                if ("count".equals(measure.function())) {
                    group.put("count", rs.getObject("m" + i));
                }
            }
            if (!group.containsKey("count")) {
                group.put("count", measureValues.values().stream()
                        .findFirst().orElse(0));
            }
            group.put("measures", measureValues);
            return group;
        }, params.toArray());
        if (out.size() > 1000) {
            throw new DataObjectException("GRID_TOO_LARGE", 413,
                    "group result exceeds 1000 groups");
        }
        return out;
    }

    private Map<String, Object> legacySummary(Ctx ctx, Request request,
                                              String where,
                                              List<Object> params) {
        List<String> select = new ArrayList<>();
        for (int i = 0; i < request.measures().size(); i++) {
            select.add(aggregateExpr(ctx, request.measures().get(i))
                    + " AS m" + i);
        }
        return jdbc.queryForObject("SELECT " + String.join(", ", select)
                + " FROM do_instance" + where, (rs, rowNum) -> {
            Map<String, Object> summary = new LinkedHashMap<>();
            for (int i = 0; i < request.measures().size(); i++) {
                Measure measure = request.measures().get(i);
                String alias = measure.alias() == null || measure.alias().isBlank()
                        ? measure.function() + "_" + measure.field()
                        : measure.alias();
                summary.put(alias, rs.getObject("m" + i));
            }
            return summary;
        }, params.toArray());
    }

    // ---------- record pushdown ----------

    private Result recordQuery(Ctx ctx, Request request) {
        RecordStore store = recordStore.getIfAvailable();
        if (store == null || request.keyword() != null
                && !request.keyword().isBlank()) {
            return null;
        }
        RecordQuery.FilterNode filter = null;
        List<RecordQuery.FilterNode> nodes = new ArrayList<>();
        for (Filter f : request.filters()) {
            RecordQuery.FilterNode node = recordFilter(f);
            if (node == null) {
                return null;
            }
            nodes.add(node);
        }
        if (!nodes.isEmpty()) {
            filter = nodes.size() == 1 ? nodes.get(0)
                    : new RecordQuery.FilterNode.And(nodes);
        }
        List<RecordQuery.SortKey> sorts = request.sorts().stream()
                .map(s -> new RecordQuery.SortKey(s.field(), !s.descending()))
                .toList();
        try {
            var actor = adapter.actor(ctx.tenant(), ctx.definition());
            int recordOffset = request.cursor() == null
                    ? request.offset() : decodeCursorOffset(request);
            RecordPage page = store.query(actor, request.definitionKey(),
                    new RecordQuery(filter, sorts, null,
                            request.limit() + 1, recordOffset));
            List<Row> rows = new ArrayList<>();
            for (var view : page.items()) {
                if (view.deletedAt() != null) {
                    continue;
                }
                long legacyId = adapter.legacyId(ctx.tenant(),
                        ctx.definition(), view);
                DataObjectInstance instance = adapter.toInstance(ctx.tenant(),
                        ctx.definition(), view, legacyId);
                rows.add(new Row(legacyId, instance.version(),
                        instance.externalId(), instance.businessKey(),
                        instance.data()));
            }
            boolean hasMore = rows.size() > request.limit();
            if (rows.size() > request.limit()) {
                rows = rows.subList(0, request.limit());
            }
            List<Map<String, Object>> groups = List.of();
            Map<String, Object> summary = Map.of();
            if (request.groupBy().size() == 1 && !request.measures().isEmpty()) {
                groups = recordGroups(ctx, request, filter);
            } else if (!request.groupBy().isEmpty()) {
                return null;
            }
            if (!request.measures().isEmpty() && request.groupBy().isEmpty()) {
                summary = recordSummary(ctx, request, filter);
            }
            String nextCursor = hasMore && !rows.isEmpty()
                    ? encodeCursor(request, rows.get(rows.size() - 1),
                            recordOffset + request.limit())
                    : null;
            return new Result(rows, page.totalCount(), false,
                    nextCursor, hasMore, groups, summary,
                    List.copyOf(ctx.warnings()), true);
        } catch (RecordStoreException e) {
            ctx.warnings().add(new Warning("RECORD_PUSHDOWN_FALLBACK",
                    "RecordStore từ chối pushdown (" + e.errorCode()
                            + "); dùng quét có trần"));
            return null;
        }
    }

    private RecordQuery.FilterNode recordFilter(Filter filter) {
        JsonNode value = filter.value();
        Object scalar = value == null || value.isNull()
                || value.isArray() || value.isObject() ? null
                : value.isNumber() ? value.decimalValue().toPlainString()
                : value.asString();
        return switch (filter.operator()) {
            case "eq" -> value == null || value.isNull()
                    ? new RecordQuery.FilterNode.IsNull(filter.field(), false)
                    : new RecordQuery.FilterNode.Comparison(filter.field(),
                            RecordQuery.FilterOp.EQ, scalar);
            case "ne" -> new RecordQuery.FilterNode.Comparison(filter.field(),
                    RecordQuery.FilterOp.NE, scalar);
            case "gt" -> new RecordQuery.FilterNode.Comparison(filter.field(),
                    RecordQuery.FilterOp.GT, scalar);
            case "gte" -> new RecordQuery.FilterNode.Comparison(filter.field(),
                    RecordQuery.FilterOp.GTE, scalar);
            case "lt" -> new RecordQuery.FilterNode.Comparison(filter.field(),
                    RecordQuery.FilterOp.LT, scalar);
            case "lte" -> new RecordQuery.FilterNode.Comparison(filter.field(),
                    RecordQuery.FilterOp.LTE, scalar);
            case "contains" -> new RecordQuery.FilterNode.Comparison(
                    filter.field(), RecordQuery.FilterOp.CONTAINS, scalar);
            case "startsWith" -> new RecordQuery.FilterNode.Comparison(
                    filter.field(), RecordQuery.FilterOp.STARTS_WITH, scalar);
            case "empty" -> new RecordQuery.FilterNode.IsNull(
                    filter.field(), false);
            case "notEmpty" -> new RecordQuery.FilterNode.IsNull(
                    filter.field(), true);
            case "in" -> {
                List<Object> values = new ArrayList<>();
                if (value != null && value.isArray()) {
                    value.forEach(v -> values.add(v.isNumber()
                            ? v.decimalValue().toPlainString() : v.asString()));
                }
                yield new RecordQuery.FilterNode.Comparison(filter.field(),
                        RecordQuery.FilterOp.IN, values);
            }
            case "between" -> value != null && value.isArray()
                    && value.size() == 2
                    ? new RecordQuery.FilterNode.Comparison(filter.field(),
                            RecordQuery.FilterOp.RANGE,
                            List.of(value.get(0).asString(),
                                    value.get(1).asString()))
                    : null;
            default -> null;
        };
    }

    private List<Map<String, Object>> recordGroups(Ctx ctx, Request request,
                                                   RecordQuery.FilterNode filter) {
        RecordStore store = recordStore.getIfAvailable();
        var actor = adapter.actor(ctx.tenant(), ctx.definition());
        List<AggregateQuery.Measure> measures = request.measures().stream()
                .map(m -> new AggregateQuery.Measure(
                        AggregateQuery.AggregateFunction.valueOf(
                                m.function().toUpperCase(Locale.ROOT)),
                        m.field()))
                .toList();
        var result = store.aggregate(actor, request.definitionKey(),
                new AggregateQuery(request.groupBy().get(0), measures, filter));
        return result.rows();
    }

    private Map<String, Object> recordSummary(Ctx ctx, Request request,
                                              RecordQuery.FilterNode filter) {
        // Summary without groupBy: aggregate over a constant group is not
        // in the record contract; bounded scan computes it exactly.
        Result scan = boundedScan(ctx, new Request(request.definitionKey(),
                request.filters(), null, List.of(), List.of(), 0, 1, null,
                List.of(), request.measures()), "summary aggregate");
        return scan.summary();
    }

    // ---------- bounded fallback ----------

    private Result boundedScan(Ctx ctx, Request request, String reason) {
        List<DataObjectInstance> all = instances.listAll(request.definitionKey());
        if (all.size() > SCAN_CAP) {
            throw new DataObjectException("GRID_QUERY_TOO_BROAD", 400,
                    "Query cannot push down (" + reason + ") and the set has "
                            + all.size() + " rows, above the scan cap "
                            + SCAN_CAP + "; narrow the filter");
        }
        ctx.warnings().add(new Warning("IN_MEMORY_FALLBACK",
                "Truy vấn không đẩy xuống được (" + reason
                        + "); quét có trần " + SCAN_CAP + " dòng"));
        List<Row> rows = all.stream()
                .filter(i -> matches(ctx, i, request))
                .map(i -> new Row(i.id(), i.version(), i.externalId(),
                        i.businessKey(), i.data()))
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        rows.sort((a, b) -> {
            for (Sort sort : request.sorts()) {
                int cmp = compareValues(path(a.data(), sort.field()),
                        path(b.data(), sort.field()));
                if (cmp != 0) {
                    return sort.descending() ? -cmp : cmp;
                }
            }
            return Long.compare(a.id(), b.id());
        });
        long total = rows.size();
        Map<String, Object> summary = summaryOf(rows, request.measures());
        List<Map<String, Object>> groups = groupsOf(rows, request);
        int from = request.cursor() == null
                ? Math.min(request.offset(), rows.size())
                : cursorOffset(request, rows);
        int to = Math.min(from + request.limit(), rows.size());
        List<Row> page = rows.subList(from, to);
        boolean hasMore = to < rows.size();
        return new Result(page, total, false,
                hasMore && !page.isEmpty()
                        ? encodeCursor(request, page.get(page.size() - 1))
                        : null,
                hasMore, groups, summary, List.copyOf(ctx.warnings()), false);
    }

    private int cursorOffset(Request request, List<Row> rows) {
        JsonNode cursor;
        try {
            cursor = mapper.readTree(Base64.getUrlDecoder()
                    .decode(request.cursor()));
        } catch (Exception e) {
            throw new DataObjectException("GRID_VALIDATION", 400,
                    "cursor is malformed");
        }
        if (!fingerprint(request).equals(cursor.path("fp").asString())) {
            throw new DataObjectException("GRID_VALIDATION", 400,
                    "cursor does not belong to this query view");
        }
        long lastId = cursor.path("id").asLong();
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).id() == lastId) {
                return i + 1;
            }
        }
        return rows.size();
    }

    private boolean matches(Ctx ctx, DataObjectInstance instance,
                            Request request) {
        JsonNode data = instance.data();
        for (Filter filter : request.filters()) {
            JsonNode value = path(data, filter.field());
            if (!matchOne(value, filter)) {
                return false;
            }
        }
        if (request.keyword() != null && !request.keyword().isBlank()) {
            String needle = request.keyword().toLowerCase(Locale.ROOT);
            if (request.searchFields().isEmpty()
                    && ctx.fields().isEmpty()) {
                return data != null && data.toString()
                        .toLowerCase(Locale.ROOT).contains(needle);
            }
            List<String> keywordFields = request.searchFields().isEmpty()
                    ? ctx.fields().keySet().stream()
                            .filter(f -> !ctx.masked().contains(f)).toList()
                    : request.searchFields();
            return keywordFields.stream().anyMatch(field -> {
                JsonNode value = path(data, field);
                return value != null && !value.isNull()
                        && value.asString().toLowerCase(Locale.ROOT)
                                .contains(needle);
            });
        }
        return true;
    }

    private boolean matchOne(JsonNode value, Filter filter) {
        JsonNode expected = filter.value();
        boolean empty = value == null || value.isNull()
                || value.isString() && value.asString().isBlank();
        return switch (filter.operator()) {
            case "empty" -> empty;
            case "notEmpty" -> !empty;
            case "eq" -> expected == null || expected.isNull() ? empty
                    : !empty && compareValues(value, expected) == 0;
            case "ne" -> empty || compareValues(value, expected) != 0;
            case "gt" -> !empty && compareValues(value, expected) > 0;
            case "gte" -> !empty && compareValues(value, expected) >= 0;
            case "lt" -> !empty && compareValues(value, expected) < 0;
            case "lte" -> !empty && compareValues(value, expected) <= 0;
            case "contains" -> !empty && value.asString()
                    .toLowerCase(Locale.ROOT).contains(
                            expected.asString().toLowerCase(Locale.ROOT));
            case "notContains" -> empty || !value.asString()
                    .toLowerCase(Locale.ROOT).contains(
                            expected.asString().toLowerCase(Locale.ROOT));
            case "startsWith" -> !empty && value.asString()
                    .toLowerCase(Locale.ROOT).startsWith(
                            expected.asString().toLowerCase(Locale.ROOT));
            case "endsWith" -> !empty && value.asString()
                    .toLowerCase(Locale.ROOT).endsWith(
                            expected.asString().toLowerCase(Locale.ROOT));
            case "in" -> {
                boolean found = false;
                if (expected != null && expected.isArray()) {
                    for (JsonNode entry : expected) {
                        if (!empty && compareValues(value, entry) == 0) {
                            found = true;
                        }
                    }
                }
                yield found;
            }
            case "notIn" -> {
                boolean found = false;
                if (expected != null && expected.isArray()) {
                    for (JsonNode entry : expected) {
                        if (!empty && compareValues(value, entry) == 0) {
                            found = true;
                        }
                    }
                }
                yield !found;
            }
            case "between" -> !empty && expected != null
                    && expected.size() == 2
                    && compareValues(value, expected.get(0)) >= 0
                    && compareValues(value, expected.get(1)) <= 0;
            default -> false;
        };
    }

    static int compareValues(JsonNode a, JsonNode b) {
        boolean aEmpty = a == null || a.isNull();
        boolean bEmpty = b == null || b.isNull();
        if (aEmpty || bEmpty) {
            return aEmpty == bEmpty ? 0 : aEmpty ? 1 : -1;
        }
        BigDecimal an = decimal(a);
        BigDecimal bn = decimal(b);
        if (an != null && bn != null) {
            return an.compareTo(bn);
        }
        return a.asString().compareTo(b.asString());
    }

    private static BigDecimal decimal(JsonNode value) {
        if (value.isNumber()) {
            return value.decimalValue();
        }
        if (value.isString()) {
            try {
                return new BigDecimal(value.asString().trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private Map<String, Object> summaryOf(List<Row> rows,
                                          List<Measure> measures) {
        if (measures.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        for (Measure measure : measures) {
            String alias = measure.alias() == null || measure.alias().isBlank()
                    ? measure.function() + "_" + measure.field()
                    : measure.alias();
            summary.put(alias, measureValue(rows, measure));
        }
        return summary;
    }

    private Object measureValue(List<Row> rows, Measure measure) {
        String fn = measure.function() == null ? "count"
                : measure.function().toLowerCase(Locale.ROOT);
        List<BigDecimal> numbers = new ArrayList<>();
        java.util.Set<String> distinct = new java.util.HashSet<>();
        long present = 0;
        for (Row row : rows) {
            JsonNode value = measure.field() == null ? null
                    : path(row.data(), measure.field());
            if (value != null && !value.isNull()) {
                present++;
                distinct.add(value.asString());
                BigDecimal number = decimal(value);
                if (number != null) {
                    numbers.add(number);
                }
            }
        }
        return switch (fn) {
            case "count" -> measure.field() == null ? (long) rows.size() : present;
            case "countdistinct" -> (long) distinct.size();
            case "sum" -> numbers.stream().reduce(BigDecimal.ZERO,
                    BigDecimal::add);
            case "avg" -> numbers.isEmpty() ? null
                    : numbers.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
                            .divide(BigDecimal.valueOf(numbers.size()), 10,
                                    java.math.RoundingMode.HALF_UP);
            case "min" -> numbers.stream().min(BigDecimal::compareTo)
                    .orElse(null);
            case "max" -> numbers.stream().max(BigDecimal::compareTo)
                    .orElse(null);
            default -> null;
        };
    }

    private List<Map<String, Object>> groupsOf(List<Row> rows, Request request) {
        if (request.groupBy().isEmpty()) {
            return List.of();
        }
        Map<List<String>, List<Row>> buckets = new LinkedHashMap<>();
        for (Row row : rows) {
            List<String> key = request.groupBy().stream()
                    .map(field -> {
                        JsonNode value = path(row.data(), field);
                        return value == null || value.isNull() ? null
                                : value.asString();
                    })
                    .toList();
            buckets.computeIfAbsent(key, k -> new ArrayList<>()).add(row);
        }
        if (buckets.size() > 1000) {
            throw new DataObjectException("GRID_TOO_LARGE", 413,
                    "group result exceeds 1000 groups");
        }
        List<Measure> measures = request.measures().isEmpty()
                ? List.of(new Measure(null, "count", "count"))
                : request.measures();
        List<Map<String, Object>> out = new ArrayList<>();
        buckets.forEach((key, bucket) -> {
            Map<String, Object> group = new LinkedHashMap<>();
            Map<String, Object> keyMap = new LinkedHashMap<>();
            for (int i = 0; i < request.groupBy().size(); i++) {
                keyMap.put(request.groupBy().get(i), key.get(i));
            }
            group.put("key", keyMap);
            group.put("count", (long) bucket.size());
            group.put("measures", summaryOf(bucket, measures));
            out.add(group);
        });
        return out;
    }

    static JsonNode path(JsonNode data, String field) {
        JsonNode current = data;
        for (String part : field.split("\\.")) {
            if (current == null || !current.isObject()) {
                return null;
            }
            current = current.get(part);
        }
        return current;
    }

    private JsonNode parse(String json) {
        try {
            return mapper.readTree(json);
        } catch (Exception e) {
            throw new DataObjectException(ErrorCodes.DEFINITION_CORRUPT, 500,
                    "Stored instance data is corrupt");
        }
    }
}
