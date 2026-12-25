package com.example.spike.recordstore.http;

/**
 * Bề mặt HTTP template generic (gd6-design.md §3.5, đội D). File
 * hằng số riêng để không chạm {@code ApiPaths} của đội C.
 */
public final class TemplateApiPaths {

    public static final String BASE = "/api/record-templates";
    public static final String PREVIEW = "/{key}/preview";
    public static final String INSTALL = "/{key}/install";
    public static final String INSTALLS = "/installs";
    public static final String ROLLBACK = "/{key}/rollback";
    public static final String ROLLBACK_PREVIEW =
            "/{key}/rollback/preview";

    private TemplateApiPaths() {
    }
}
