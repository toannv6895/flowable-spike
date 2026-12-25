package com.example.spike.form.api;

import java.util.Set;

/**
 * Component datasource kinds. Canonical schema uses {@code type}
 * ({@code {"type":"masterData","collectionKey":"..."}} /
 * {@code {"type":"serviceRegistry","serviceKey":"...","operationKey":"...","parameters":{...}}});
 * the legacy {@code kind} field with the same values is still accepted.
 * Optional {@code labelField}/{@code valueField} name the source fields mapped
 * to the normalized {@code {label, value}} items.
 */
public final class DatasourceTypes {
    public static final String STATIC = "static";
    public static final String MASTER_DATA = "masterData";
    public static final String SERVICE_REGISTRY = "serviceRegistry";
    /**
     * Data object instances: {@code {type:"dataObject", definitionKey,
     * labelField?, valueField?}}, resolved via
     * {@code GET /api/forms/datasources/data-object/{definitionKey}}.
     */
    public static final String DATA_OBJECT = "dataObject";
    /** Dictionary enum type: {type:"dictionary", dictionaryKey, typeName}. */
    public static final String DICTIONARY = "dictionary";
    /** Core-generic record type catalog: {type:"record", typeKey}. */
    public static final String RECORD = "record";
    /** Registry contract (ADR-0013): {type:"registry", sourceId, fields?}. */
    public static final String REGISTRY = "registry";
    /** Page datatable datasource: rows are the tenant's SLA definitions. */
    public static final String SLA_DEFINITIONS = "slaDefinitions";
    public static final String QUERY = "query";
    public static final String TASKS = "tasks";
    public static final String CASES = "cases";
    public static final String PROCESSES = "processes";
    /** Query model (model types đợt 1): {type:"queryModel", queryKey,
     *  sourceIndex?}; frontend POSTs the query endpoint directly. */
    public static final String QUERY_MODEL = "queryModel";

    public static final Set<String> VALUES = Set.of(STATIC, MASTER_DATA, SERVICE_REGISTRY,
            DATA_OBJECT, DICTIONARY, RECORD, REGISTRY);
    /** Datasource types a page datatable may use (form components use VALUES). */
    public static final Set<String> PAGE_VALUES = Set.of(STATIC, MASTER_DATA, SERVICE_REGISTRY,
            SLA_DEFINITIONS, DATA_OBJECT, DICTIONARY, RECORD, QUERY, TASKS, CASES,
            PROCESSES, QUERY_MODEL, REGISTRY);

    private DatasourceTypes() {
    }
}
