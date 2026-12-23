package com.example.spike.masterdata.api;

public final class ApiPaths {
    public static final String BASE = "/api/master-data";
    public static final String COLLECTIONS = "/collections";
    public static final String COLLECTION = "/collections/{key}";
    public static final String ITEMS = "/collections/{key}/items";
    public static final String AUTOCOMPLETE = "/collections/{key}/autocomplete";
    public static final String FAVORITE = "/collections/{key}/items/{itemId}/favorite";
    public static final String IMPORT = "/import";

    private ApiPaths() {
    }
}
