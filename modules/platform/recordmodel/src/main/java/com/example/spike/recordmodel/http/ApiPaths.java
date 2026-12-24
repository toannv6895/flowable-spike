package com.example.spike.recordmodel.http;

/**
 * Bề mặt định nghĩa dưới {@code /api/records/definitions}
 * (gd1-design.md §5.1). Phần bản ghi
 * {@code /api/records/{typeKey}/instances...} thuộc lát recordstore,
 * không khai ở đây để tránh trùng mapping.
 */
public final class ApiPaths {

    public static final String BASE = "/api/records/definitions";
    public static final String DEFINITION = "/{key}";
    public static final String VALIDATE = "/{key}/validate";
    public static final String PUBLISH = "/{key}/publish";
    public static final String VERSIONS = "/{key}/versions";
    public static final String DIRTY_CHECK = "/{key}/dirty-check";

    private ApiPaths() {
    }
}
