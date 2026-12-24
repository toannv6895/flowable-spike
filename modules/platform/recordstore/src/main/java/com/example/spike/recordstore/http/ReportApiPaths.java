package com.example.spike.recordstore.http;

/**
 * Bề mặt HTTP báo cáo + mẫu in (gd6-design §3.4). File hằng số
 * riêng của đội B để không chạm {@code ApiPaths.java} của đội C.
 */
public final class ReportApiPaths {

    public static final String REPORTS_BASE = "/api/record-reports";
    public static final String REPORT_DEFINITIONS = "/definitions";
    public static final String REPORT_DEFINITION = "/definitions/{key}";
    public static final String REPORT_VALIDATE =
            "/definitions/{key}/validate";
    public static final String REPORT_PUBLISH =
            "/definitions/{key}/publish";
    public static final String REPORT_VERSIONS =
            "/definitions/{key}/versions";
    public static final String REPORT_RUN = "/{key}/run";
    public static final String REPORT_EXPORT = "/{key}/export";

    public static final String PRINT_BASE = "/api/record-print-templates";
    public static final String PRINT_TEMPLATE = "/{key}";
    public static final String PRINT_VALIDATE = "/{key}/validate";
    public static final String PRINT_PUBLISH = "/{key}/publish";
    public static final String PRINT_RENDER =
            "/{key}/render/{typeKey}/{id}";

    private ReportApiPaths() {
    }
}
