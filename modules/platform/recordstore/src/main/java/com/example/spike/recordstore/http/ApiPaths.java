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

    private ApiPaths() {
    }
}
