package com.example.spike.dataobject.api;

import java.util.List;

/**
 * Public contract of the data object module for definition management:
 * deploy with versioning, resolve, list, delete. Other modules depend
 * on this interface and the published types in this package only —
 * never on data object internals.
 */
public interface DataObjectDefinitionService {

    DataObjectDefinition deploy(DataObjectDefinition definition);

    DataObjectDefinition getRequired(String tenantId, String key);

    List<DataObjectDefinition> list(String tenantId);

    void delete(String tenantId, String key);
}
