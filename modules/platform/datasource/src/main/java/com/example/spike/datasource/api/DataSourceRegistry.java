package com.example.spike.datasource.api;

import java.util.List;

/**
 * Consumer door for Grid/Page/Report/Form: catalog, describe,
 * query and aggregate with permission and masking enforced
 * server-side before rows reach any renderer.
 */
public interface DataSourceRegistry {

    /** Sources the actor may see; forbidden sources are absent. */
    List<DataSourceDescriptor> catalog(DataSourceActor actor);

    DataSourceDescriptor describe(DataSourceActor actor, String sourceId);

    QueryResult query(DataSourceActor actor, String sourceId,
                      QueryRequest request);

    AggregateResult aggregate(DataSourceActor actor, String sourceId,
                              AggregateRequest request);
}
