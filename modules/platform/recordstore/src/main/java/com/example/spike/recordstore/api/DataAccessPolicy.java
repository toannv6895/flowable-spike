package com.example.spike.recordstore.api;

import java.util.List;

/**
 * Chính sách phân quyền dữ liệu một version (gd5-design.md §5).
 * Vòng đời draft → publish đóng băng bất biến + {@code contentHash}
 * SHA-256 trên JSON chuẩn hoá; sửa là version mới. Một bản
 * {@code PUBLISHED} duy nhất cho mỗi (tenant, policyKey) — ràng buộc
 * ở DB (V43) và ở service publish.
 *
 * <p>Cổng phân quyền chỉ đọc chính sách published theo khoá mặc
 * định {@link #DEFAULT_POLICY_KEY}. Khoá khác chỉ lưu được draft
 * thử nghiệm: publish bị chặn rõ (service + HTTP) vì từng
 * publish thành công mà không enforce là bẫy cấu hình làm lộ dữ
 * liệu (CRM 2026-12-24).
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
