package com.example.spike.recordstore.http;

/**
 * Bề mặt HTTP hành động khai báo (gd2-design §7): tiền tố riêng
 * {@code /api/record-actions/**} tránh nhập nhằng
 * {@code typeKey=actions} dưới {@code /api/records/**}.
 */
public final class DataActionApiPaths {

    public static final String BASE = "/api/record-actions";
    public static final String DEFINITIONS = "/definitions";
    public static final String DEFINITION = "/definitions/{key}";
    public static final String VALIDATE = "/definitions/{key}/validate";
    public static final String PUBLISH = "/definitions/{key}/publish";
    public static final String RETIRE = "/definitions/{key}/retire";
    public static final String VERSIONS = "/definitions/{key}/versions";
    public static final String EXECUTE = "/{key}/execute";
    public static final String DRY_RUN = "/{key}/dry-run";
    public static final String EXECUTION = "/executions/{executionId}";
    public static final String AVAILABLE = "/available";

    private DataActionApiPaths() {
    }
}
