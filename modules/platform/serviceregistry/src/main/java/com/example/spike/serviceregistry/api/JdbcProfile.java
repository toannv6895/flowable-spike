package com.example.spike.serviceregistry.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * External JDBC profile (Q3): the app-admin-owned binding record
 * that fixes destination + secret reference for DATABASE
 * services, mirroring the OAuth client registry pattern. The
 * record carries only a {@code secret://} reference, never a
 * raw password. Read-only is the default: {@code writeEnabled}
 * must be turned on explicitly per profile. Pool size, query
 * timeout and row cap are per tenant/profile bounds.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record JdbcProfile(
        String key,
        String jdbcUrl,
        String username,
        String secretRef,
        Integer poolSize,
        Integer timeoutMs,
        Integer rowCap,
        Boolean writeEnabled,
        long version) {

    public static final int DEFAULT_POOL_SIZE = 5;
    public static final int MAX_POOL_SIZE = 20;
    public static final int DEFAULT_TIMEOUT_MS = 5000;
    public static final int MAX_TIMEOUT_MS = 30000;
    public static final int DEFAULT_ROW_CAP = 1000;
    public static final int MAX_ROW_CAP = 10000;

    public int effectivePoolSize() {
        return poolSize == null ? DEFAULT_POOL_SIZE : poolSize;
    }

    public int effectiveTimeoutMs() {
        return timeoutMs == null ? DEFAULT_TIMEOUT_MS : timeoutMs;
    }

    public int effectiveRowCap() {
        return rowCap == null ? DEFAULT_ROW_CAP : rowCap;
    }

    public boolean effectiveWriteEnabled() {
        return Boolean.TRUE.equals(writeEnabled);
    }
}
