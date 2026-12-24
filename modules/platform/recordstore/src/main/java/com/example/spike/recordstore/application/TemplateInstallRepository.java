package com.example.spike.recordstore.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.example.spike.recordstore.api.TemplateInstallResult;

/**
 * Lịch sử + claim cài template theo (tenant, templateKey, version,
 * hậu tố nhân bản) — bảng {@code record_template_install} (V52).
 * Claim là hàng rào đua publish/cài song song: đúng một lần cài
 * giữ claim tại một thời điểm, lần còn lại nhận IN_PROGRESS thay
 * vì ghi đè lẫn nhau.
 */
public interface TemplateInstallRepository {

    record InstallRecord(String tenantId, String templateKey,
                         int version, String cloneSuffix, String status,
                         String claimToken, String installedBy,
                         Instant updatedAt, String stepsJson) {
    }

    Optional<InstallRecord> find(String tenantId, String templateKey,
                                 int version, String cloneSuffix);

    List<InstallRecord> list(String tenantId);

    /**
     * Thử giữ claim cài đặt. Trả true nếu giữ được (hàng mới, hàng
     * đã xong, hoặc claim cũ đã quá hạn bỏ dở); false nếu một lần
     * cài khác đang chạy.
     */
    boolean claim(String tenantId, String templateKey, int version,
                  String cloneSuffix, String claimToken, String actorId,
                  Instant now, Instant staleBefore);

    /** Chốt kết quả; chỉ chủ claim hiện tại ghi được. */
    boolean finish(String tenantId, String templateKey, int version,
                   String cloneSuffix, String claimToken,
                   TemplateInstallResult result, String stepsJson,
                   Instant now);
}
