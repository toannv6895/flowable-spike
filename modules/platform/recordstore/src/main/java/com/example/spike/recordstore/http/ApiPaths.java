package com.example.spike.recordstore.http;

/**
 * Bề mặt HTTP bản ghi (gd1-design §5.1). Định nghĩa loại bản ghi ở
 * {@code /api/records/definitions/**} thuộc recordmodel (lát C);
 * recordstore chỉ sở hữu instances/query/aggregate/children/
 * relations/history. Decimal/integer trong {@code data} truyền dạng
 * chuỗi JSON.
 */
public final class ApiPaths {

    public static final String BASE = "/api/records";
    public static final String INSTANCES = "/{typeKey}/instances";
    public static final String INSTANCE = "/{typeKey}/instances/{id}";
    public static final String RESTORE = "/{typeKey}/instances/{id}/restore";
    public static final String HISTORY = "/{typeKey}/instances/{id}/history";
    public static final String CHILDREN =
            "/{typeKey}/instances/{id}/children/{childField}";
    public static final String RELATIONS =
            "/{typeKey}/instances/{id}/relations/{relationKey}";
    public static final String QUERY = "/{typeKey}/query";
    public static final String MY_ACCESS = "/{typeKey}/my-access";
    public static final String AGGREGATE = "/{typeKey}/aggregate";
    public static final String TRANSITION =
            "/{typeKey}/instances/{id}/transitions/{name}";
    public static final String MOVEMENTS =
            "/{typeKey}/instances/{id}/movements";
    public static final String BALANCES =
            "/{typeKey}/instances/{id}/balances";
    public static final String ROLLUP_SOURCES =
            "/{typeKey}/instances/{id}/rollups/{field}/sources";
    public static final String RECONCILIATION_RUNS =
            "/reconciliation/runs";
    public static final String RECONCILIATION_REPAIR =
            "/reconciliation/findings/{findingId}/repair";
    /** Xuất CSV một loại qua cổng EXPORT (GĐ5 lát C). */
    public static final String EXPORT = "/{typeKey}/export";
    /** Excel nhập/xuất qua cổng GĐ5 (GĐ6 đội C, gd6-design §3.3). */
    public static final String EXCEL_TEMPLATE =
            "/{typeKey}/excel/template";
    public static final String EXCEL_EXPORT =
            "/{typeKey}/excel/export";
    public static final String EXCEL_JOB =
            "/{typeKey}/excel/jobs/{jobId}";
    public static final String EXCEL_JOB_DOWNLOAD =
            "/{typeKey}/excel/jobs/{jobId}/download";
    public static final String EXCEL_IMPORT_PREVIEW =
            "/{typeKey}/excel/import/preview";
    public static final String EXCEL_IMPORT_CONFIRM =
            "/{typeKey}/excel/import/{previewId}/confirm";
    /** Quản trị chính sách phân quyền dữ liệu (GĐ5, chỉ admin). */
    public static final String DATA_ACCESS_POLICIES =
            "/data-access-policies";
    public static final String DATA_ACCESS_POLICY =
            "/data-access-policies/{policyKey}";
    public static final String DATA_ACCESS_POLICY_DRAFT =
            "/data-access-policies/{policyKey}/draft";
    public static final String DATA_ACCESS_POLICY_PUBLISH =
            "/data-access-policies/{policyKey}/publish";
    public static final String DATA_ACCESS_POLICY_RETIRE =
            "/data-access-policies/{policyKey}/retire";
    public static final String DATA_ACCESS_POLICY_SIMULATE =
            "/data-access-policies/simulate";

    private ApiPaths() {
    }
}
