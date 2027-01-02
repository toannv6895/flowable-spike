package com.example.spike.recordstore.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.example.spike.datasource.api.AggregateRequest;
import com.example.spike.datasource.api.AggregateResult;
import com.example.spike.datasource.api.Capabilities;
import com.example.spike.datasource.api.DataSourceActor;
import com.example.spike.datasource.api.DataSourceDescriptor;
import com.example.spike.datasource.api.DataSourceException;
import com.example.spike.datasource.api.DataSourceKind;
import com.example.spike.datasource.api.DataSourceProvider;
import com.example.spike.datasource.api.ErrorCodes;
import com.example.spike.datasource.api.FieldDescriptor;
import com.example.spike.datasource.api.FieldType;
import com.example.spike.datasource.api.FilterNode;
import com.example.spike.datasource.api.Masking;
import com.example.spike.datasource.api.QueryRequest;
import com.example.spike.datasource.api.QueryResult;
import com.example.spike.datasource.api.SortKey;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordDefinitionService;
import com.example.spike.recordmodel.api.RecordModelException;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.AggregateQuery;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordView;

/**
 * Custom Record Type sources (ADR-0013), pushdown through
 * {@link RecordStore}: filter/sort/keyset page and single
 * group-by aggregate run in the database under the store's
 * tenant/ABAC predicate. Multi-group aggregate falls back to
 * the bounded row engine. Sensitive fields are masked by the
 * registry and barred from query positions by validation.
 */
@Component
public class RecordDataSourceProvider implements DataSourceProvider {

    static final String PREFIX = "record:";
    private static final int STORE_PAGE_CAP = 200;

    private final RecordStore store;
    private final RecordDefinitionService definitions;

    public RecordDataSourceProvider(RecordStore store,
                                    RecordDefinitionService definitions) {
        this.store = store;
        this.definitions = definitions;
    }

    @Override
    public List<DataSourceDescriptor> list(DataSourceActor actor) {
        try {
            return definitions.listCurrent(actor.tenantId()).stream()
                .filter(def -> def.status()
                        == RecordTypeDefinition.DefinitionStatus.PUBLISHED)
                    .map(def -> descriptor(actor, def)).toList();
        } catch (RecordModelException e) {
            // Record definitions need PostgreSQL; on the H2 dev profile
            // the catalog simply has no record sources instead of
            // failing every other source with it.
            if (com.example.spike.recordmodel.api.ErrorCodes.REQUIRES_POSTGRES.equals(e.errorCode())) {
                return List.of();
            }
            throw e;
        }
    }

    @Override
    public Optional<DataSourceDescriptor> describe(DataSourceActor actor,
                                                   String sourceId) {
        String typeKey = typeKey(sourceId);
        if (typeKey == null) {
            return Optional.empty();
        }
        try {
            return definitions.published(actor.tenantId(), typeKey)
                    .map(def -> descriptor(actor, def));
        } catch (RecordModelException e) {
            if (com.example.spike.recordmodel.api.ErrorCodes.REQUIRES_POSTGRES.equals(e.errorCode())) {
                return Optional.empty();
            }
            throw e;
        }
    }

    @Override
    public Optional<QueryResult> query(DataSourceActor actor,
            DataSourceDescriptor descriptor, QueryRequest request) {
        String typeKey = typeKey(descriptor.id());
        RecordQuery.FilterNode filter = convert(request.filter());
        filter = withSearch(descriptor, filter, request.search());
        List<RecordQuery.SortKey> sort = request.sort().stream()
                .map(key -> new RecordQuery.SortKey(key.field(),
                        key.ascending())).toList();
        int limit = Math.min(request.page().limit(),
                descriptor.maxPageSize());
        String cursor = request.page().cursor();
        Integer offset = cursor == null || cursor.isBlank()
                ? request.page().offset() : null;
        RecordPage page = store.query(actorContext(actor), typeKey,
                new RecordQuery(filter, sort, cursor, limit, offset));
        List<Map<String, Object>> rows = page.items().stream()
                .map(view -> maskRow(actor.groups().contains("data-steward")
                        ? java.util.Set.of()
                        : descriptor.fields().stream()
                                .filter(FieldDescriptor::sensitive)
                                .map(FieldDescriptor::key)
                                .collect(java.util.stream.Collectors
                                        .toSet()),
                        row(view)))
                .toList();
        int effectiveOffset = offset == null ? 0 : offset;
        boolean hasMore = page.nextCursor() != null;
        return Optional.of(new QueryResult(descriptor.id(), rows,
                List.of(), List.of(), page.totalCount(), effectiveOffset,
                limit, hasMore, page.nextCursor()));
    }

    @Override
    public Optional<AggregateResult> aggregate(DataSourceActor actor,
            DataSourceDescriptor descriptor, AggregateRequest request) {
        if (request.groupBy().size() != 1
                || request.measures().stream().anyMatch(m -> m.function()
                        == AggregateRequest.Function.COUNT_DISTINCT)) {
            return Optional.empty();
        }
        String groupBy = request.groupBy().get(0);
        List<AggregateQuery.Measure> measures = request.measures().stream()
                .map(m -> new AggregateQuery.Measure(
                        AggregateQuery.AggregateFunction.valueOf(
                                m.function().name()),
                        m.field())).toList();
        AggregateQuery.AggregateResult raw = store.aggregate(
                actorContext(actor), typeKey(descriptor.id()),
                new AggregateQuery(groupBy, measures,
                        convert(request.filter())));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> rawRow : raw.rows()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put(groupBy, rawRow.get(groupBy));
            for (AggregateRequest.Measure measure : request.measures()) {
                String rawAlias = measure.function().name()
                        .toLowerCase(Locale.ROOT)
                        + (measure.field() == null
                                ? "" : "_" + measure.field());
                Object value = rawRow.containsKey(rawAlias)
                        ? rawRow.get(rawAlias)
                        : rawRow.get(measure.effectiveAlias());
                if (value == null
                        && measure.function()
                                == AggregateRequest.Function.COUNT) {
                    value = rawRow.get("count");
                }
                row.put(measure.effectiveAlias(), value);
            }
            rows.add(row);
        }
        int offset = request.page().effectiveOffset();
        int limit = Math.min(request.page().limit(),
                descriptor.maxPageSize());
        List<Map<String, Object>> page = offset >= rows.size()
                ? List.of()
                : rows.subList(offset,
                        Math.min(rows.size(), offset + limit));
        boolean hasMore = offset + page.size() < rows.size();
        return Optional.of(new AggregateResult(descriptor.id(),
                new ArrayList<>(page), rows.size(), offset, limit,
                hasMore, hasMore
                        ? String.valueOf(offset + page.size()) : null));
    }

    @Override
    public List<Map<String, Object>> load(DataSourceActor actor,
            String sourceId, Map<String, Object> parameters, int scanCap) {
        String typeKey = typeKey(sourceId);
        java.util.Set<String> loadTainted =
                actor.groups().contains("data-steward")
                ? java.util.Set.of()
                : definitions.published(actor.tenantId(), typeKey)
                        .map(RecordTypeDefinition::taintedFieldNames)
                        .orElse(java.util.Set.of());
        if (typeKey == null) {
            throw DataSourceException.notFound(sourceId);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        String cursor = null;
        while (rows.size() <= scanCap) {
            int limit = Math.min(STORE_PAGE_CAP,
                    scanCap + 1 - rows.size());
            RecordPage page = store.query(actorContext(actor), typeKey,
                    new RecordQuery(null, List.of(), cursor, limit, null));
            if (page.totalCount() > scanCap) {
                throw new DataSourceException(
                        ErrorCodes.SCAN_CAP_EXCEEDED, 400,
                        "Record source exceeds the scan cap; "
                                + "use filter/aggregate pushdown");
            }
            page.items().forEach(view -> rows.add(
                    maskRow(loadTainted, row(view))));
            cursor = page.nextCursor();
            if (cursor == null || page.items().isEmpty()) {
                break;
            }
        }
        if (rows.size() > scanCap) {
            throw new DataSourceException(ErrorCodes.SCAN_CAP_EXCEEDED,
                    400, "Record source exceeds the scan cap");
        }
        return rows;
    }

    private DataSourceDescriptor descriptor(DataSourceActor actor,
                                            RecordTypeDefinition def) {
        List<FieldDescriptor> fields = new ArrayList<>(List.of(
                FieldDescriptor.text("id", "Mã bản ghi"),
                FieldDescriptor.text("status", "Trạng thái"),
                FieldDescriptor.text("businessKey", "Khoá nghiệp vụ"),
                FieldDescriptor.text("externalId", "Mã ngoài"),
                FieldDescriptor.text("createdBy", "Người tạo"),
                FieldDescriptor.dateTime("createdAt", "Ngày tạo"),
                FieldDescriptor.text("updatedBy", "Người cập nhật"),
                FieldDescriptor.dateTime("updatedAt", "Cập nhật cuối"),
                FieldDescriptor.number("rowVersion", "Phiên bản dòng")));
        java.util.Set<String> tainted =
                def.taintedFieldNames();
        for (FieldDef field : def.safeFields()) {
            if (field.effectiveKind() != FieldKind.SCALAR
                    && field.effectiveKind() != FieldKind.REFERENCE) {
                continue;
            }
            FieldType type = fieldType(field.typeRef());
            FieldDescriptor descriptor = new FieldDescriptor(
                    field.name(), label(field), type,
                    true, true, true,
                    field.aggregatable() || type == FieldType.NUMBER,
                    Masking.NONE, null);
            // QA Q2 vong 3: mask ca truong computed taint tu
            // sensitive (pay8 = pay4*2), khong chi sensitive truc
            // tiep; steward thay day du.
            if (!actor.groups().contains("data-steward")
                    && tainted.contains(field.name())) {
                descriptor = descriptor.fullMask();
            }
            fields.add(descriptor);
        }
        String label = def.labels() == null ? def.typeKey()
                : def.labels().getOrDefault("vi",
                        def.labels().getOrDefault("en", def.typeKey()));
        return new DataSourceDescriptor(PREFIX + def.typeKey(),
                DataSourceKind.RECORD_TYPE, label, "", fields,
                Capabilities.pushedDown(), "data:record:view", 200,
                def.version());
    }

    private String label(FieldDef field) {
        if (field.labels() == null) {
            return field.name();
        }
        return field.labels().getOrDefault("vi",
                field.labels().getOrDefault("en", field.name()));
    }

    private FieldType fieldType(String typeRef) {
        String type = typeRef == null ? ""
                : typeRef.toLowerCase(Locale.ROOT);
        if (type.contains("decimal") || type.contains("money")
                || type.contains("number") || type.contains("integer")
                || type.contains("long") || type.contains("double")
                || type.contains("int")) {
            return FieldType.NUMBER;
        }
        if (type.contains("bool")) {
            return FieldType.BOOLEAN;
        }
        if (type.contains("datetime") || type.contains("timestamp")
                || type.contains("instant")) {
            return FieldType.DATETIME;
        }
        if (type.contains("date")) {
            return FieldType.DATE;
        }
        return FieldType.STRING;
    }

    /** Mask truong sensitive/taint trong row cho actor khong phai
     *  steward, truoc khi registry ap masking/unmask-permission. */
    private Map<String, Object> maskRow(java.util.Set<String> masked,
                                        Map<String, Object> row) {
        if (masked.isEmpty()) {
            return row;
        }
        Map<String, Object> copy = new LinkedHashMap<>(row);
        masked.forEach(field -> {
            if (copy.containsKey(field)) {
                copy.put(field, "***");
            }
        });
        return copy;
    }

    private Map<String, Object> row(RecordView view) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", view.id() == null ? null : view.id().toString());
        row.put("status", view.status());
        row.put("businessKey", view.businessKey());
        row.put("externalId", view.externalId());
        row.put("createdBy", view.createdBy());
        row.put("createdAt", view.createdAt());
        row.put("updatedBy", view.updatedBy());
        row.put("updatedAt", view.updatedAt());
        row.put("rowVersion", view.rowVersion());
        if (view.data() != null) {
            view.data().forEach(row::putIfAbsent);
        }
        return row;
    }

    private RecordQuery.FilterNode withSearch(
            DataSourceDescriptor descriptor,
            RecordQuery.FilterNode filter, String search) {
        if (search == null || search.isBlank()) {
            return filter;
        }
        List<RecordQuery.FilterNode> contains = descriptor.fields()
                .stream()
                .filter(f -> f.filterable() && !f.sensitive()
                        && f.type() == FieldType.STRING)
                .map(f -> (RecordQuery.FilterNode)
                        new RecordQuery.FilterNode.Comparison(f.key(),
                                RecordQuery.FilterOp.CONTAINS, search))
                .toList();
        if (contains.isEmpty()) {
            throw DataSourceException.invalid(
                    "Search is not supported for this record type");
        }
        RecordQuery.FilterNode searchNode =
                new RecordQuery.FilterNode.Or(contains);
        return filter == null ? searchNode
                : new RecordQuery.FilterNode.And(
                        List.of(filter, searchNode));
    }

    private RecordQuery.FilterNode convert(FilterNode node) {
        if (node == null) {
            return null;
        }
        return switch (node) {
            case FilterNode.And and -> new RecordQuery.FilterNode.And(
                    and.children().stream().map(this::convert).toList());
            case FilterNode.Or or -> new RecordQuery.FilterNode.Or(
                    or.children().stream().map(this::convert).toList());
            case FilterNode.Not not -> new RecordQuery.FilterNode.Not(
                    convert(not.child()));
            case FilterNode.IsNull isNull ->
                    new RecordQuery.FilterNode.IsNull(isNull.field(),
                            isNull.negated());
            case FilterNode.Comparison comparison ->
                    new RecordQuery.FilterNode.Comparison(
                            comparison.field(), convertOp(comparison),
                            comparison.value());
        };
    }

    private RecordQuery.FilterOp convertOp(
            FilterNode.Comparison comparison) {
        return switch (comparison.op()) {
            case EQ -> RecordQuery.FilterOp.EQ;
            case NE -> RecordQuery.FilterOp.NE;
            case LT -> RecordQuery.FilterOp.LT;
            case LTE -> RecordQuery.FilterOp.LTE;
            case GT -> RecordQuery.FilterOp.GT;
            case GTE -> RecordQuery.FilterOp.GTE;
            case IN -> RecordQuery.FilterOp.IN;
            case RANGE -> RecordQuery.FilterOp.RANGE;
            case CONTAINS -> RecordQuery.FilterOp.CONTAINS;
            case STARTS_WITH -> RecordQuery.FilterOp.STARTS_WITH;
            case NOT_IN, ENDS_WITH -> throw new DataSourceException(
                    ErrorCodes.OPERATOR_NOT_ALLOWED, 400,
                    "Operator is not supported for record pushdown: "
                            + comparison.op());
        };
    }

    private ActorContext actorContext(DataSourceActor actor) {
        return new ActorContext(actor.tenantId(), actor.userId(),
                actor.groups(), ActorContext.Source.API);
    }

    private String typeKey(String sourceId) {
        if (sourceId == null || !sourceId.startsWith(PREFIX)
                || sourceId.length() == PREFIX.length()) {
            return null;
        }
        return sourceId.substring(PREFIX.length());
    }
}
