package com.example.spike.datasource.api;

/**
 * Source families. System kinds are owned by platform/surface
 * modules; custom kinds are tenant-defined definitions. The kind
 * never carries a URL, SQL text or credential.
 */
public enum DataSourceKind {
    SYSTEM_CASE,
    SYSTEM_TASK,
    SYSTEM_PROCESS,
    SYSTEM_USER,
    SYSTEM_ORG,
    SYSTEM_DOCUMENT,
    SYSTEM_AUDIT,
    RECORD_TYPE,
    DATA_OBJECT,
    DICTIONARY,
    MASTER_DATA,
    API,
    FILE
}
