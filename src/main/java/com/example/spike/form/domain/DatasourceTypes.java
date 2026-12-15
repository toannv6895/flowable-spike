package com.example.spike.form.domain;

import java.util.Set;

/**
 * Component datasource kinds. Canonical schema uses {@code type}
 * ({@code {"type":"masterData","collectionKey":"..."}} /
 * {@code {"type":"serviceRegistry","serviceKey":"...","operationKey":"...","parameters":{...}}});
 * the legacy {@code kind} field with the same values is still accepted.
 * Optional {@code labelField}/{@code valueField} name the source fields mapped
 * to the normalized {@code {label, value}} items.
 */
public final class DatasourceTypes {
    public static final String STATIC = "static";
    public static final String MASTER_DATA = "masterData";
    public static final String SERVICE_REGISTRY = "serviceRegistry";

    public static final Set<String> VALUES = Set.of(STATIC, MASTER_DATA, SERVICE_REGISTRY);

    private DatasourceTypes() {
    }
}
