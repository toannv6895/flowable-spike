package com.example.spike.serviceregistry.domain;

/** Supported service definition types (values as stored in definition JSON). */
public final class ServiceTypes {
    public static final String REST = "REST";
    public static final String DATABASE = "DATABASE";
    public static final String SCRIPT = "SCRIPT";
    public static final String BEAN = "BEAN";
    public static final String EXPRESSION = "EXPRESSION";

    private ServiceTypes() {
    }
}
