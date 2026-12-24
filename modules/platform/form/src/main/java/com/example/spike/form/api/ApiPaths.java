package com.example.spike.form.api;

/** Form REST paths. */
public final class ApiPaths {
    public static final String BASE = "/api/forms";
    public static final String FORM = "/{key}";
    public static final String FORM_VERSIONS = "/{key}/versions";
    public static final String FORM_VALIDATE = "/{key}/validate";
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
    public static final String ACTION_CREATE_INSTANCE = "/actions/create-instance";
    public static final String ACTION_USER_EVENT = "/actions/user-event";
    public static final String FILES = "/files";
    public static final String FILE = "/files/{fileId}";
    /** DOC-06 Document Gallery content-store query. */
    public static final String GALLERY = "/gallery";

    private ApiPaths() {
    }
}
