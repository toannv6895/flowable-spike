package com.example.spike.recordstore.api;

import java.util.List;

/**
 * Chính sách phân quyền dữ liệu một version (gd5-design.md §5).
 * Vòng đời draft → publish đóng băng bất biến + {@code contentHash}
 * SHA-256 trên JSON chuẩn hoá; sửa là version mới. Một bản
 * {@code PUBLISHED} duy nhất cho mỗi (tenant, policyKey) — ràng buộc
 * ở DB (V43) và ở service publish.
 *
 * <p>Cổng phân quyền đọc chính sách published theo khoá mặc định
 * {@link #DEFAULT_POLICY_KEY}; khoá khác dành cho mô phỏng/thử
 * nghiệm, không tự áp vào đường dữ liệu.
 */
public record DataAccessPolicy(String tenantId, String policyKey,
                               int version, Status status,
                               List<DataGrant> grants,
                               String contentHash) {

    public enum Status { DRAFT, PUBLISHED, RETIRED }

    /** Khoá chính sách áp vào đường dữ liệu của tenant. */
    public static final String DEFAULT_POLICY_KEY = "record-data";

    public DataAccessPolicy {
        grants = grants == null ? List.of() : List.copyOf(grants);
        status = status == null ? Status.DRAFT : status;
    }

    public List<DataGrant> safeGrants() {
        return grants;
    }
}
