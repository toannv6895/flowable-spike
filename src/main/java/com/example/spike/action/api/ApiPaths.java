package com.example.spike.action.api;

/** Action model API paths (local /api prefix is own-decision). */
public final class ApiPaths {
    public static final String ACTION_MODELS =
            "/api/platform-api/action-models";
    public static final String ACTION_MODEL = ACTION_MODELS + "/{key}";
    public static final String ACTION_EXECUTE =
            ACTION_MODEL + "/execute";
    /** Work menu of available actions. */
    public static final String WORK_ACTIONS = "/api/work/actions";

    private ApiPaths() {
    }
}
