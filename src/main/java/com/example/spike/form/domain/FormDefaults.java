package com.example.spike.form.domain;

/** Module defaults: tenant, permission, seed form and validation statuses. */
public final class FormDefaults {
    public static final String DEFAULT_TENANT = "default";
    public static final String PERMISSION_ACCESS_FORMS = "access-forms";
    /** Admin passes every gate, including the Work/access-forms one. */
    public static final String PERMISSION_ADMIN = "admin";
    /** Human 403 message; internal permission names stay off the UI. */
    public static final String FORBIDDEN_MESSAGE =
            "You do not have permission to do this. "
                    + "Ask an administrator for access.";
    public static final String SEED_FORM_KEY = "loanApplication";
    /** Seed form attached at process scope to the sample process. */
    public static final String SEED_PROCESS_FORM_KEY = "loanProcessOverview";
    /** Seed form attached at case scope to the sample case. */
    public static final String SEED_CASE_FORM_KEY = "loanCaseOverview";
    /** Process variable the chosen outcome is written to on task completion. */
    public static final String OUTCOME_VARIABLE = "outcome";
    /**
     * Prefix of the namespaced outcome variable a process/case scope form
     * submit writes ({@code outcome_<formKey>}, formKey sanitized to
     * [A-Za-z0-9_]), so a scope submit never overwrites the shared
     * {@code outcome} variable gateways branch on.
     */
    public static final String OUTCOME_VARIABLE_PREFIX = "outcome_";
    public static final String SYSTEM_ACTOR = "system";
    public static final String VALIDATION_STATUS_VALID = "valid";
    public static final String VALIDATION_STATUS_ERROR = "error";
    /** File upload defaults; overridable via spike.form.files.* properties. */
    public static final String FILE_DIRECTORY_PROPERTY = "spike.form.files.directory";
    public static final String FILE_MAX_SIZE_PROPERTY = "spike.form.files.max-size-bytes";
    public static final String FILE_ALLOWED_EXTENSIONS_PROPERTY = "spike.form.files.allowed-extensions";
    public static final String DEFAULT_FILE_DIRECTORY = "./data/form-files";
    public static final long DEFAULT_FILE_MAX_SIZE_BYTES = 10L * 1024 * 1024;
    public static final String DEFAULT_FILE_ALLOWED_EXTENSIONS =
            "pdf,png,jpg,jpeg,gif,txt,csv,doc,docx,xls,xlsx";
    /** Byte storage selection: filesystem (default) or s3 (AWS deploy). */
    public static final String FILE_STORAGE_PROPERTY = "spike.form.files.storage";
    public static final String FILE_STORAGE_FILESYSTEM = "filesystem";
    public static final String FILE_STORAGE_S3 = "s3";
    public static final String FILE_S3_BUCKET_PROPERTY = "spike.form.files.s3.bucket";
    public static final String FILE_S3_PREFIX_PROPERTY = "spike.form.files.s3.prefix";
    public static final String FILE_S3_REGION_PROPERTY = "spike.form.files.s3.region";
    public static final String FILE_S3_ENDPOINT_PROPERTY = "spike.form.files.s3.endpoint";
    public static final String DEFAULT_FILE_S3_PREFIX = "form-files";

    private FormDefaults() {
    }
}
