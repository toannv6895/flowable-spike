package com.example.spike.inspect.api;

/** Inspect REST paths (all gated access-inspect/design/admin). */
public final class ApiPaths {
    public static final String BASE = "/api/inspect";
    public static final String INSTANCES = BASE + "/instances";
    public static final String INSTANCE = INSTANCES + "/{type}/{id}";
    public static final String VARIABLES = INSTANCE + "/variables";
    public static final String VARIABLE = VARIABLES + "/{name}";
    public static final String EVALUATE = INSTANCE + "/evaluate";
    public static final String TRIGGER = INSTANCE + "/trigger";
    public static final String STEP = INSTANCE + "/step";
    public static final String BREAKPOINTS = INSTANCE + "/breakpoints";
    public static final String BREAKPOINT =
            BREAKPOINTS + "/{activityId}";
    public static final String DEFINITIONS = BASE + "/definitions";
    public static final String TEST_RUNS = BASE + "/test-runs";
    public static final String TEST_MODELS = BASE + "/test-models";
    public static final String TEST_MODEL_RUN =
            TEST_MODELS + "/{key}/run";
    public static final String TEST_MODEL_BULK_RUN =
            TEST_MODELS + "/bulk-run";
    public static final String TEST_MODEL_EXPORT =
            TEST_MODELS + "/{key}/export";
    public static final String TEST_MODEL_IMPORT =
            TEST_MODELS + "/import";
    public static final String SKIP_ACTIVITY =
            INSTANCE + "/skip-activity";
    public static final String EVENT_SUBSCRIPTIONS =
            INSTANCE + "/event-subscriptions";
    public static final String FORM_DEBUG = INSTANCE + "/form-debug";
    public static final String RECORDINGS = BASE + "/recordings";
    public static final String RECORDING = RECORDINGS + "/{id}";
    public static final String RECORDING_FINISH =
            RECORDING + "/finish";
    public static final String RECORDING_ACTIONS =
            RECORDING + "/actions";

    private ApiPaths() {
    }
}
