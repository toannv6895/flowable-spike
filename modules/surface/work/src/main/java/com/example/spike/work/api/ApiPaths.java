package com.example.spike.work.api;

/** Work REST paths. */
public final class ApiPaths {
    public static final String BASE = "/api/work";
    public static final String TASKS = "/tasks";
    public static final String TASK_CLAIM = "/tasks/{taskId}/claim";
    public static final String NEXT_WORK = "/tasks/next";
    public static final String TASK_DETAIL = "/tasks/{taskId}";
    public static final String TASK_ACTIONS = "/tasks/{taskId}/actions";
    public static final String TASK_APPROVAL = "/tasks/{taskId}/approval";
    public static final String TASK_APPROVAL_DECISION =
            "/tasks/{taskId}/approval/{decision}";
    public static final String RECORD_APPROVAL_SYNC =
            "/record-approvals/sync";
    public static final String TASK_SUBTASKS = "/tasks/{taskId}/subtasks";
    public static final String TASK_WATCHERS = "/tasks/{taskId}/watchers";
    public static final String TASK_DOCUMENT_CONTENT = "/tasks/{taskId}/documents/{documentId}/content";
    public static final String TASK_COMMENTS = "/tasks/{taskId}/comments";
    public static final String TASK_COMMENT = "/tasks/{taskId}/comments/{commentId}";
    public static final String TASK_DOCUMENTS = "/tasks/{taskId}/documents";
    public static final String PROCESS_INSTANCES = "/process-instances";
    public static final String INSTANCES = "/instances";
    public static final String CASE_INSTANCES = "/case-instances";
    public static final String DEFINITIONS = "/definitions";
    public static final String DEFINITION_START = "/definitions/{kind}/{key}/start";
    public static final String SAMPLE_PROCESS_DEPLOY = "/sample-process/deploy";
    public static final String SAMPLE_CASE_DEPLOY = "/sample-case/deploy";
    public static final String SAMPLE_CASE_START = "/sample-case/start";

    private ApiPaths() {
    }
}
