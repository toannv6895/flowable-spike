package com.example.spike.recordstore.api;

import java.time.Instant;
import java.util.List;

/**
 * Kết quả một lần cài template (GĐ6 §3.5). Idempotent theo
 * (tenant, templateKey, version, hậu tố nhân bản): cài lại khi mọi
 * thành phần đã đúng nội dung trả {@link Status#ALREADY_INSTALLED}
 * và không publish version mới. Lỗi giữa chừng trả
 * {@link Status#PARTIAL} kèm bước lỗi; chạy lại tiếp tục phần còn
 * thiếu, không nhân đôi.
 */
public record TemplateInstallResult(String templateKey, int version,
                                    String cloneSuffix, Status status,
                                    List<Step> steps,
                                    String installedBy,
                                    Instant installedAt) {

    public enum Status {
        INSTALLED, ALREADY_INSTALLED, PARTIAL, BLOCKED, IN_PROGRESS
    }

    public enum StepOutcome {
        CREATED, ALREADY_INSTALLED, MERGED, CONFLICT, DEFERRED,
        SKIPPED, FAILED
    }

    public record Step(String kind, String key, StepOutcome outcome,
                       String detail) {
    }

    public TemplateInstallResult {
        steps = steps == null ? List.of() : List.copyOf(steps);
    }
}
