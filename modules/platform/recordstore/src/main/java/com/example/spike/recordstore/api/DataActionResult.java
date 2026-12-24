package com.example.spike.recordstore.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Kết quả một lần thi hành hành động. {@code replayed=true} nghĩa là
 * kết quả đọc lại từ execution đã commit (trùng khoá idempotency +
 * cùng payload), bước không chạy lại. Trace không chứa giá trị
 * trường; diff trước/sau nằm ở change log theo {@code executionId}.
 */
public record DataActionResult(UUID executionId, String actionKey,
                               int actionVersion, Status status,
                               boolean replayed, RecordRef target,
                               List<RecordRef> created,
                               List<RecordRef> updated,
                               List<RecordRef> deleted,
                               List<TransitionRef> transitions,
                               List<StepTrace> trace,
                               Instant startedAt, Instant finishedAt) {

    /**
     * RUNNING chỉ tồn tại trong giao dịch thi hành (hàng execution
     * chèn trước, commit cùng hiệu ứng); lần chạy bị chặn rollback
     * toàn bộ nên không để lại hàng FAILED và không tiêu khoá.
     */
    public enum Status { RUNNING, SUCCEEDED }

    public record RecordRef(String typeKey, UUID id, String status,
                            long rowVersion) {
    }

    public record TransitionRef(String typeKey, UUID id,
                                String fromStatus, String toStatus) {
    }

    /** outcome: APPLIED | SKIPPED. */
    public record StepTrace(String stepId, String kind, String outcome,
                            UUID recordId) {
    }

    public DataActionResult asReplayed() {
        return new DataActionResult(executionId, actionKey, actionVersion,
                status, true, target, created, updated, deleted,
                transitions, trace, startedAt, finishedAt);
    }
}
