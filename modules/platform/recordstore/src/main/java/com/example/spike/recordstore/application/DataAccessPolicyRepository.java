package com.example.spike.recordstore.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.example.spike.recordstore.api.DataAccessPolicy;

/**
 * Lưu trữ chính sách phân quyền (V43 {@code data_access_policy}):
 * một draft và một published cho mỗi (tenant, policyKey), version
 * đóng băng bất biến sau publish.
 */
public interface DataAccessPolicyRepository {

    Optional<DataAccessPolicy> findDraft(String tenantId, String policyKey);

    Optional<DataAccessPolicy> findPublished(String tenantId,
                                             String policyKey);

    List<DataAccessPolicy> findVersions(String tenantId, String policyKey);

    int maxVersion(String tenantId, String policyKey);

    DataAccessPolicy upsertDraft(DataAccessPolicy draft, String actorId,
                                 Instant now);

    /**
     * Đóng băng draft thành published (bản published cũ → retired)
     * trong một giao dịch. Trả false nếu draft không còn ở trạng
     * thái draft (publish đua).
     */
    boolean markPublished(DataAccessPolicy published, String actorId,
                          Instant now);

    /** Gỡ bản published hiện hành → retired (cổng quay về legacy). */
    boolean markRetired(String tenantId, String policyKey, String actorId,
                        Instant now);
}
