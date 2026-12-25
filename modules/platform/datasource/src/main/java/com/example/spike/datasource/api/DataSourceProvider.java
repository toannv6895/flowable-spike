package com.example.spike.datasource.api;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Provider SPI implemented by the module that owns the data.
 * Row providers implement {@link #load} with a hard scan cap:
 * exceeding it is an explicit error, never a silent cut.
 * Pushdown providers override query/aggregate and declare
 * {@link Capabilities#pushedDown()}.
 */
public interface DataSourceProvider {

    /** Sources visible to this actor's tenant (dynamic allowed). */
    List<DataSourceDescriptor> list(DataSourceActor actor);

    default Optional<DataSourceDescriptor> describe(
            DataSourceActor actor, String sourceId) {
        return list(actor).stream()
                .filter(d -> d.id().equals(sourceId)).findFirst();
    }

    /**
     * Bounded rows for filter/sort/page/aggregate in the registry
     * engine. Implementations must refuse (SCAN_CAP_EXCEEDED)
     * rather than truncate when more than {@code scanCap} rows
     * would be needed.
     */
    default List<Map<String, Object>> load(
            DataSourceActor actor, String sourceId,
            Map<String, Object> parameters, int scanCap) {
        throw new DataSourceException(
                ErrorCodes.CAPABILITY_NOT_SUPPORTED, 400,
                "Source does not support row loading: " + sourceId);
    }

    /** Pushdown query; empty means the registry engine runs. */
    default Optional<QueryResult> query(
            DataSourceActor actor, DataSourceDescriptor descriptor,
            QueryRequest request) {
        return Optional.empty();
    }

    /** Pushdown aggregate; empty means the registry engine runs. */
    default Optional<AggregateResult> aggregate(
            DataSourceActor actor, DataSourceDescriptor descriptor,
            AggregateRequest request) {
        return Optional.empty();
    }
}
