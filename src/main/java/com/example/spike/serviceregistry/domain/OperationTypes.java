package com.example.spike.serviceregistry.domain;

/** Operation kinds, mirroring the Enterprise service model vocabulary. */
public final class OperationTypes {
    public static final String LOOKUP = "lookup";
    public static final String SEARCH = "search";
    public static final String CREATE = "create";
    public static final String UPDATE = "update";
    public static final String DELETE = "delete";
    public static final String EXECUTE = "execute";

    private OperationTypes() {
    }
}
