package com.example.spike.datasource.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.example.spike.datasource.api.AggregateRequest;
import com.example.spike.datasource.api.AggregateResult;
import com.example.spike.datasource.api.DataSourceActor;
import com.example.spike.datasource.api.DataSourceDescriptor;
import com.example.spike.datasource.api.DataSourceException;
import com.example.spike.datasource.api.DataSourcePermissionGate;
import com.example.spike.datasource.api.DataSourceProvider;
import com.example.spike.datasource.api.DataSourceRegistry;
import com.example.spike.datasource.api.ErrorCodes;
import com.example.spike.datasource.api.FieldDescriptor;
import com.example.spike.datasource.api.QueryRequest;
import com.example.spike.datasource.api.QueryResult;

/**
 * Registry: aggregates provider descriptors, enforces source and
 * field permission plus masking, validates the query contract,
 * then dispatches to a pushdown provider or the bounded row
 * engine. Duplicate source ids across providers fail closed.
 */
@Service
public class DataSourceRegistryService implements DataSourceRegistry {

    /** Hard scan cap for row providers; exceeding it is an error. */
    static final int SCAN_CAP = 5000;
    static final String UNMASK_PERMISSION = "datasource:field:unmask";

    private final List<DataSourceProvider> providers;
    private final ObjectProvider<DataSourcePermissionGate> gateProvider;
    private final QueryValidator validator;
    private final RowQueryEngine engine;
    private final MaskingPolicy maskingPolicy;

    public DataSourceRegistryService(
            List<DataSourceProvider> providers,
            ObjectProvider<DataSourcePermissionGate> gateProvider,
            QueryValidator validator, RowQueryEngine engine,
            MaskingPolicy maskingPolicy) {
        this.providers = providers == null ? List.of() : providers;
        this.gateProvider = gateProvider;
        this.validator = validator;
        this.engine = engine;
        this.maskingPolicy = maskingPolicy;
    }

    @Override
    public List<DataSourceDescriptor> catalog(DataSourceActor actor) {
        List<DataSourceDescriptor> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (DataSourceProvider provider : providers) {
            for (DataSourceDescriptor descriptor : provider.list(actor)) {
                if (!seen.add(descriptor.id())) {
                    throw new DataSourceException(
                            ErrorCodes.INVALID_QUERY, 500,
                            "Duplicate data source id: " + descriptor.id());
                }
                if (allowed(actor, descriptor.requiredPermission())) {
                    out.add(visibleDescriptor(actor, descriptor));
                }
            }
        }
        out.sort(Comparator.comparing(DataSourceDescriptor::kind)
                .thenComparing(DataSourceDescriptor::label));
        return out;
    }

    @Override
    public DataSourceDescriptor describe(DataSourceActor actor,
                                         String sourceId) {
        return visibleDescriptor(actor, resolve(actor, sourceId).descriptor());
    }

    @Override
    public QueryResult query(DataSourceActor actor, String sourceId,
                             QueryRequest request) {
        Resolved resolved = resolve(actor, sourceId);
        DataSourceDescriptor descriptor = resolved.descriptor();
        Set<String> visible = visibleFieldKeys(actor, descriptor);
        validator.validateQuery(descriptor, visible, request);
        int limit = cappedLimit(descriptor, request.page().limit());
        List<FieldDescriptor> projection = projection(
                descriptor, visible, request.fields());
        Optional<QueryResult> pushed = resolved.provider()
                .query(actor, descriptor, request);
        QueryResult result;
        if (pushed.isPresent()) {
            result = pushed.get();
        } else {
            List<Map<String, Object>> rows = load(
                    actor, resolved, request.parameters());
            result = engine.query(descriptor, projection, rows, request,
                    limit);
        }
        boolean unmask = allowed(actor, UNMASK_PERMISSION);
        List<Map<String, Object>> masked = result.rows().stream()
                .map(row -> maskingPolicy.apply(row, projection, unmask))
                .toList();
        return new QueryResult(result.sourceId(), masked,
                projection.stream().map(FieldDescriptor::key).toList(),
                unmask ? List.of()
                        : projection.stream().filter(FieldDescriptor::sensitive)
                                .map(FieldDescriptor::key).toList(),
                result.total(), result.offset(), limit, result.hasMore(),
                result.nextCursor());
    }

    @Override
    public AggregateResult aggregate(DataSourceActor actor, String sourceId,
                                     AggregateRequest request) {
        Resolved resolved = resolve(actor, sourceId);
        DataSourceDescriptor descriptor = resolved.descriptor();
        Set<String> visible = visibleFieldKeys(actor, descriptor);
        validator.validateAggregate(descriptor, visible, request);
        int limit = cappedLimit(descriptor, request.page().limit());
        Optional<AggregateResult> pushed = resolved.provider()
                .aggregate(actor, descriptor, request);
        if (pushed.isPresent()) {
            return pushed.get();
        }
        List<Map<String, Object>> rows = load(
                actor, resolved, request.parameters());
        return engine.aggregate(descriptor, rows, request, limit);
    }

    private List<Map<String, Object>> load(
            DataSourceActor actor, Resolved resolved,
            Map<String, Object> parameters) {
        List<Map<String, Object>> rows = resolved.provider().load(
                actor, resolved.descriptor().id(), parameters, SCAN_CAP);
        if (rows == null) {
            return List.of();
        }
        if (rows.size() > SCAN_CAP) {
            throw new DataSourceException(ErrorCodes.SCAN_CAP_EXCEEDED,
                    400, "Data source exceeds the scan cap; "
                            + "narrow the source definition");
        }
        return new ArrayList<>(rows);
    }

    private record Resolved(DataSourceProvider provider,
                            DataSourceDescriptor descriptor) {
    }

    private Resolved resolve(DataSourceActor actor, String sourceId) {
        if (sourceId == null || sourceId.isBlank()) {
            throw DataSourceException.notFound("");
        }
        for (DataSourceProvider provider : providers) {
            Optional<DataSourceDescriptor> found =
                    provider.describe(actor, sourceId);
            if (found.isPresent()) {
                if (!allowed(actor, found.get().requiredPermission())) {
                    throw DataSourceException.forbidden();
                }
                return new Resolved(provider, found.get());
            }
        }
        throw DataSourceException.notFound(sourceId);
    }

    private DataSourceDescriptor visibleDescriptor(
            DataSourceActor actor, DataSourceDescriptor descriptor) {
        Set<String> visible = visibleFieldKeys(actor, descriptor);
        List<FieldDescriptor> fields = descriptor.fields().stream()
                .filter(f -> visible.contains(f.key())).toList();
        return new DataSourceDescriptor(descriptor.id(), descriptor.kind(),
                descriptor.label(), descriptor.description(), fields,
                descriptor.capabilities(), descriptor.requiredPermission(),
                descriptor.maxPageSize(), descriptor.version());
    }

    private Set<String> visibleFieldKeys(DataSourceActor actor,
                                         DataSourceDescriptor descriptor) {
        Set<String> visible = new LinkedHashSet<>();
        for (FieldDescriptor field : descriptor.fields()) {
            if (allowed(actor, field.requiredPermission())) {
                visible.add(field.key());
            }
        }
        return visible;
    }

    private List<FieldDescriptor> projection(
            DataSourceDescriptor descriptor, Set<String> visible,
            List<String> requested) {
        if (requested.isEmpty()) {
            return descriptor.fields().stream()
                    .filter(f -> visible.contains(f.key())).toList();
        }
        return requested.stream()
                .map(key -> descriptor.field(key).orElseThrow(
                        () -> DataSourceException.fieldNotAllowed(key)))
                .toList();
    }

    private int cappedLimit(DataSourceDescriptor descriptor, int limit) {
        return Math.min(Math.max(1, limit), descriptor.maxPageSize());
    }

    private boolean allowed(DataSourceActor actor, String permission) {
        if (permission == null || permission.isBlank()) {
            return true;
        }
        DataSourcePermissionGate gate = gateProvider.getIfAvailable();
        if (gate != null) {
            return gate.allowed(actor, permission);
        }
        return actor.admin();
    }
}
