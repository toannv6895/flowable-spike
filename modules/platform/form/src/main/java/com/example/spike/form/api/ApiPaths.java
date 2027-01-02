package com.example.spike.form.api;

/** Form REST paths. */
public final class ApiPaths {
    public static final String BASE = "/api/forms";
    public static final String FORM = "/{key}";
    public static final String FORM_VERSIONS = "/{key}/versions";
    public static final String FORM_VALIDATE = "/{key}/validate";
    public static final String FORM_PUBLISH = "/{key}/publish";
    public static final String FORM_SUBMIT = "/{key}/submit";
    public static final String FORM_SUBMISSIONS = "/{key}/submissions";
    public static final String TASK_FORM = "/tasks/{taskId}";
    public static final String TASK_SUBMIT = "/tasks/{taskId}/submit";
    public static final String PROCESS_INSTANCE_FORM = "/process-instances/{processInstanceId}";
    public static final String PROCESS_INSTANCE_SUBMIT = "/process-instances/{processInstanceId}/submit";
    public static final String CASE_INSTANCE_FORM = "/case-instances/{caseInstanceId}";
    public static final String CASE_INSTANCE_SUBMIT = "/case-instances/{caseInstanceId}/submit";
    public static final String DATASOURCE_MASTER_DATA = "/datasources/master-data/{collectionKey}";
    public static final String DATASOURCE_DATA_OBJECT = "/datasources/data-object/{definitionKey}";
    public static final String DATASOURCE_SERVICE_REGISTRY = "/datasources/service-registry";
    public static final String DATASOURCE_AUTOCOMPLETE = "/datasources/autocomplete";
    public static final String START_FORM = "/start/{processDefinitionKey}";
    public static final String START_FORM_SUBMIT = "/start/{processDefinitionKey}/submit";
    public static final String QUERY_TABLE = "/query-table";
    /** Grid backend (2026-12-25): header values, pivot, tree, export,
     *  batch edit, master-detail save and presence. */
    public static final String GRID_HEADER_VALUES = "/grid/header-values";
    public static final String GRID_PIVOT = "/grid/pivot";
    public static final String GRID_TREE_CHILDREN = "/grid/tree-children";
    public static final String GRID_EXPORT = "/grid/export";
    public static final String GRID_BATCH_EDIT = "/grid/batch-edit";
    public static final String GRID_MASTER_DETAIL = "/grid/master-detail";
    public static final String GRID_PRESENCE = "/grid/presence";
    public static final String GRID_PRESENCE_LIST = "/grid/presence/list";
    public static final String GRID_PRESENCE_RELEASE = "/grid/presence/release";
    public static final String GRID_EXPORT_JOBS = "/grid/export-jobs";
    public static final String GRID_EXPORT_JOB = "/grid/export-jobs/{jobId}";
    public static final String GRID_EXPORT_JOB_DOWNLOAD = "/grid/export-jobs/{jobId}/download";
    public static final String GRID_SCHEMA = "/grid/schema/{definitionKey}";
    public static final String ACTION_CREATE_INSTANCE = "/actions/create-instance";
    public static final String ACTION_USER_EVENT = "/actions/user-event";
    public static final String FILES = "/files";
    public static final String FILE = "/files/{fileId}";
    /** DOC-06 Document Gallery content-store query. */
    public static final String GALLERY = "/gallery";

    private ApiPaths() {
    }
}
