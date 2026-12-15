package com.example.spike.form.domain;

/**
 * Scope a form submission was made against: a runtime task, a whole process
 * instance, or a whole case instance. Standalone/start-form submissions have
 * no scope (null scopeType/scopeId on the submission record).
 */
public final class ScopeTypes {
    public static final String TASK = "task";
    public static final String PROCESS = "process";
    public static final String CASE = "case";

    private ScopeTypes() {
    }
}
