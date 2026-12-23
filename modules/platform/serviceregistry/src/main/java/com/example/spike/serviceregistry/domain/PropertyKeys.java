package com.example.spike.serviceregistry.domain;

/** Configuration property keys and secret reference conventions. */
public final class PropertyKeys {
    public static final String ALLOWED_HOSTS = "sr.allowed-hosts";
    public static final String SECRETS_PREFIX = "sr.secrets.";
    public static final String SECRET_ENV_PREFIX = "SR_SECRET_";
    public static final String SECRET_REF_PREFIX = "secret://";
    public static final String CUSTOMER_SERVICE_BASE_URL = "spike.customer-service.base-url";
    public static final String CUSTOMER_SERVICE_BASE_URL_DEFAULT = "http://localhost:18080";

    private PropertyKeys() {
    }
}
