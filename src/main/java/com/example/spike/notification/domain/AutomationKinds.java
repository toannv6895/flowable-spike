package com.example.spike.notification.domain;

/**
 * Lifecycle automation presets (sr:reference automationKind), executed by the
 * {@code lifecycleAutomationTask} delegate. Values are the shared contract
 * with the editor; do not rename without syncing the frontend props.
 */
public final class AutomationKinds {
    public static final String EMAIL = "email";
    public static final String GENERATE_DOCUMENT = "generateDocument";
    public static final String SEARCH_DUPLICATE = "searchDuplicate";
    public static final String UPDATE_VARIABLES = "updateVariables";

    private AutomationKinds() {
    }
}
