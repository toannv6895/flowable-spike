package com.example.spike.work.api;

/** Work REST paths. */
public final class ApiPaths {
    public static final String BASE = "/api/work";
    public static final String TASKS = "/tasks";
    public static final String TASK_CLAIM = "/tasks/{taskId}/claim";
    public static final String TASK_COMMENTS = "/tasks/{taskId}/comments";
    public static final String TASK_DOCUMENTS = "/tasks/{taskId}/documents";
    public static final String PROCESS_INSTANCES = "/process-instances";
    public static final String CASE_INSTANCES = "/case-instances";
    public static final String SAMPLE_PROCESS_DEPLOY = "/sample-process/deploy";
    public static final String SAMPLE_CASE_DEPLOY = "/sample-case/deploy";
    public static final String SAMPLE_CASE_START = "/sample-case/start";

    private ApiPaths() {
    }
}
