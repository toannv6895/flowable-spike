package com.example.spike.recordstore.http;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Lưu trữ chính sách phân quyền dữ liệu GĐ5 cho bề mặt quản trị
 * HTTP (lát C). Vòng đời như định nghĩa: một draft duy nhất cho
 * mỗi (tenant, policyKey), publish đóng băng version + hash và
 * retire bản published cũ, retire gỡ bản hiện hành là công tắc
 * tắt (mọi authorize sau đó fail-closed ở cổng).
 *
 * <p>Giả định tích hợp ghi rõ cho integrator: bảng
 * {@code data_access_policy} là nguồn sự thật duy nhất mà
 * {@code DataAccessGate} (lát A) đọc bản published; nếu lát A
 * đã có migration/bảng riêng thì store này phải trỏ vào bảng đó,
 * không để hai nguồn chính sách lệch nhau. Grants lưu JSON
 * nguyên văn theo mô hình thiết kế §1 (subject/typeKey/
 * operations/rowPredicate/fields/actions) — cổng là nơi biên
 * dịch và type-check predicate khi publish; store chỉ kiểm
 * hình dạng tối thiểu và trần governor.
 */
interface DataAccessPolicyStore {

    /** Một version chính sách; grantsJson là mảng JSON grant. */
    record PolicyVersion(String policyKey, int version, String status,
                         String grantsJson, String contentHash,
                         String updatedBy, Instant updatedAt) {
    }

    /** Mọi version của tenant, mới nhất trước theo từng policyKey. */
    List<PolicyVersion> list(String tenantId);

    Optional<PolicyVersion> find(String tenantId, String policyKey,
                                 int version);

    Optional<PolicyVersion> findDraft(String tenantId, String policyKey);

    Optional<PolicyVersion> findPublished(String tenantId,
                                          String policyKey);

    /**
     * Ghi draft: tái dùng version draft hiện có, chưa có thì
     * version kế tiếp sau version lớn nhất của policyKey.
     */
    PolicyVersion upsertDraft(String tenantId, String policyKey,
                              String grantsJson, String actorId);

    /**
     * Đóng băng draft thành published (retire bản published cũ
     * cùng giao dịch). Rỗng khi không có draft.
     */
    Optional<PolicyVersion> publish(String tenantId, String policyKey,
                                    String contentHash, String actorId);

    /** Retire bản published hiện hành; false khi không có. */
    boolean retire(String tenantId, String policyKey, String actorId);
}
