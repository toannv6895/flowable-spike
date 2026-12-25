package com.example.spike.datasource.application;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.example.spike.datasource.api.AggregateRequest;
import com.example.spike.datasource.api.Capabilities;
import com.example.spike.datasource.api.DataSourceDescriptor;
import com.example.spike.datasource.api.DataSourceException;
import com.example.spike.datasource.api.ErrorCodes;
import com.example.spike.datasource.api.FieldDescriptor;
import com.example.spike.datasource.api.FieldType;
import com.example.spike.datasource.api.FilterNode;
import com.example.spike.datasource.api.FilterOp;
import com.example.spike.datasource.api.QueryRequest;
import com.example.spike.datasource.api.SortKey;

/**
 * Allowlist validation: every field/operator/capability in a
 * request must be declared by the descriptor. Sensitive or
 * permission-hidden fields are barred from every query position
 * (filter/sort/group/measure), not just removed from output.
 */
@Component
public class QueryValidator {

    static final int MAX_FILTER_DEPTH = 8;
    static final int MAX_FILTER_NODES = 100;
    static final int MAX_SORT_KEYS = 5;
    static final int MAX_GROUP_BY = 4;
    static final int MAX_MEASURES = 10;

    private static final Set<FilterOp> TEXT_OPS = EnumSet.of(
            FilterOp.EQ, FilterOp.NE, FilterOp.IN, FilterOp.NOT_IN,
            FilterOp.CONTAINS, FilterOp.STARTS_WITH, FilterOp.ENDS_WITH);
    private static final Set<FilterOp> ORDERED_OPS = EnumSet.of(
            FilterOp.EQ, FilterOp.NE, FilterOp.LT, FilterOp.LTE,
            FilterOp.GT, FilterOp.GTE, FilterOp.IN, FilterOp.NOT_IN,
            FilterOp.RANGE);
    private static final Set<FilterOp> EQUALITY_OPS = EnumSet.of(
            FilterOp.EQ, FilterOp.NE, FilterOp.IN, FilterOp.NOT_IN);

    public void validateQuery(DataSourceDescriptor descriptor,
                              Set<String> visibleFields,
                              QueryRequest request) {
        Capabilities caps = descriptor.capabilities();
        if (!caps.page()) {
            throw capability("page");
        }
        for (String field : request.fields()) {
            requireVisible(descriptor, visibleFields, field);
        }
        if (request.filter() != null) {
            if (!caps.filter()) {
                throw capability("filter");
            }
            validateFilter(descriptor, visibleFields, request.filter(),
                    new int[] {0}, 0);
        }
        if (!request.sort().isEmpty() && !caps.sort()) {
            throw capability("sort");
        }
        validateSort(descriptor, visibleFields, request.sort(), false);
        if (request.search() != null && !request.search().isBlank()
                && !caps.search()) {
            throw capability("search");
        }
    }

    public void validateAggregate(DataSourceDescriptor descriptor,
                                  Set<String> visibleFields,
                                  AggregateRequest request) {
        if (!descriptor.capabilities().aggregate()) {
            throw capability("aggregate");
        }
        if (request.measures().isEmpty()) {
            throw DataSourceException.invalid(
                    "At least one measure is required");
        }
        if (request.groupBy().size() > MAX_GROUP_BY
                || request.measures().size() > MAX_MEASURES) {
            throw DataSourceException.invalid(
                    "Too many groupBy fields or measures");
        }
        for (String field : request.groupBy()) {
            FieldDescriptor declared =
                    requireVisible(descriptor, visibleFields, field);
            if (!declared.groupable() || declared.sensitive()) {
                throw DataSourceException.fieldNotAllowed(field);
            }
        }
        for (AggregateRequest.Measure measure : request.measures()) {
            if (measure.function() == null) {
                throw DataSourceException.invalid("Measure function is required");
            }
            if (measure.function() == AggregateRequest.Function.COUNT
                    && (measure.field() == null
                            || measure.field().isBlank())) {
                continue;
            }
            FieldDescriptor declared = requireVisible(
                    descriptor, visibleFields, measure.field());
            if (declared.sensitive()) {
                throw DataSourceException.fieldNotAllowed(measure.field());
            }
            boolean numeric = declared.type() == FieldType.NUMBER;
            if (measure.function() != AggregateRequest.Function.COUNT
                    && measure.function()
                            != AggregateRequest.Function.COUNT_DISTINCT
                    && (!numeric || !declared.aggregatable())) {
                throw DataSourceException.fieldNotAllowed(measure.field());
            }
        }
        if (request.filter() != null) {
            validateFilter(descriptor, visibleFields, request.filter(),
                    new int[] {0}, 0);
        }
        validateSort(descriptor, visibleFields, request.sort(), true,
                request);
    }

    private void validateSort(DataSourceDescriptor descriptor,
                              Set<String> visibleFields,
                              List<SortKey> sort, boolean aggregate) {
        validateSort(descriptor, visibleFields, sort, aggregate, null);
    }

    private void validateSort(DataSourceDescriptor descriptor,
                              Set<String> visibleFields,
                              List<SortKey> sort, boolean aggregate,
                              AggregateRequest request) {
        if (sort.size() > MAX_SORT_KEYS) {
            throw DataSourceException.invalid("Too many sort keys");
        }
        for (SortKey key : sort) {
            if (aggregate && request != null
                    && (request.groupBy().contains(key.field())
                            || request.measures().stream().anyMatch(m ->
                                    m.effectiveAlias().equals(key.field())))) {
                continue;
            }
            FieldDescriptor declared =
                    requireVisible(descriptor, visibleFields, key.field());
            if (!declared.sortable() || declared.sensitive()) {
                throw DataSourceException.fieldNotAllowed(key.field());
            }
        }
    }

    private void validateFilter(DataSourceDescriptor descriptor,
                                Set<String> visibleFields,
                                FilterNode node, int[] count, int depth) {
        if (node == null) {
            return;
        }
        if (depth > MAX_FILTER_DEPTH || ++count[0] > MAX_FILTER_NODES) {
            throw DataSourceException.invalid("Filter is too complex");
        }
        switch (node) {
            case FilterNode.And and -> and.children().forEach(child ->
                    validateFilter(descriptor, visibleFields, child,
                            count, depth + 1));
            case FilterNode.Or or -> or.children().forEach(child ->
                    validateFilter(descriptor, visibleFields, child,
                            count, depth + 1));
            case FilterNode.Not not -> validateFilter(
                    descriptor, visibleFields, not.child(), count, depth + 1);
            case FilterNode.IsNull isNull -> requireFilterable(
                    descriptor, visibleFields, isNull.field());
            case FilterNode.Comparison comparison -> {
                FieldDescriptor declared = requireFilterable(
                        descriptor, visibleFields, comparison.field());
                if (comparison.op() == null
                        || !opsFor(declared.type()).contains(comparison.op())) {
                    throw new DataSourceException(
                            ErrorCodes.OPERATOR_NOT_ALLOWED, 400,
                            "Operator is not allowed for field: "
                                    + comparison.field());
                }
                validateValueShape(comparison);
            }
        }
    }

    private void validateValueShape(FilterNode.Comparison comparison) {
        Object value = comparison.value();
        switch (comparison.op()) {
            case IN, NOT_IN -> {
                if (!(value instanceof List<?> list) || list.isEmpty()
                        || list.size() > 200) {
                    throw DataSourceException.invalid(
                            "IN requires a non-empty list of at most 200 values");
                }
            }
            case RANGE -> {
                if (!(value instanceof List<?> list) || list.size() != 2) {
                    throw DataSourceException.invalid(
                            "RANGE requires [from, to]");
                }
            }
            default -> {
                if (value == null) {
                    throw DataSourceException.invalid(
                            "Filter value is required; use IsNull for null checks");
                }
            }
        }
    }

    private FieldDescriptor requireFilterable(
            DataSourceDescriptor descriptor, Set<String> visibleFields,
            String field) {
        FieldDescriptor declared =
                requireVisible(descriptor, visibleFields, field);
        if (!declared.filterable() || declared.sensitive()) {
            throw DataSourceException.fieldNotAllowed(field);
        }
        return declared;
    }

    private FieldDescriptor requireVisible(
            DataSourceDescriptor descriptor, Set<String> visibleFields,
            String field) {
        if (field == null || !visibleFields.contains(field)) {
            throw DataSourceException.fieldNotAllowed(
                    field == null ? "" : field);
        }
        return descriptor.field(field)
                .orElseThrow(() -> DataSourceException.fieldNotAllowed(field));
    }

    private Set<FilterOp> opsFor(FieldType type) {
        return switch (type) {
            case STRING, ENUM, REFERENCE -> TEXT_OPS;
            case NUMBER, DATE, DATETIME -> ORDERED_OPS;
            case BOOLEAN, JSON -> EQUALITY_OPS;
        };
    }

    private DataSourceException capability(String name) {
        return new DataSourceException(
                ErrorCodes.CAPABILITY_NOT_SUPPORTED, 400,
                "Capability is not supported by this data source: " + name);
    }
}
