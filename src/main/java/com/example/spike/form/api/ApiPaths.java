package com.example.spike.form.api;

/** Form REST paths. */
public final class ApiPaths {
    public static final String BASE = "/api/forms";
    public static final String FORM = "/{key}";
    public static final String FORM_VERSIONS = "/{key}/versions";
    public static final String FORM_VALIDATE = "/{key}/validate";

    private ApiPaths() {
    }
}
