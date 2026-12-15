package com.example.spike.serviceregistry.domain;

/** Supported auth profile types (values as stored in definition JSON). */
public final class AuthTypes {
    public static final String NONE = "NONE";
    public static final String BASIC = "BASIC";
    public static final String BEARER = "BEARER";
    public static final String API_KEY = "API_KEY";
    public static final String CUSTOM_HEADER = "CUSTOM_HEADER";
    public static final String OAUTH2 = "OAUTH2";

    private AuthTypes() {
    }
}
