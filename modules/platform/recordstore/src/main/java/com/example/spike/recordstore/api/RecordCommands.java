package com.example.spike.recordstore.api;

import java.util.Map;
import java.util.UUID;

/**
 * Hình dạng lệnh ghi để executor hành động GĐ2 bọc lại, không phải
 * CRUD rời. Giá trị client gửi cho trường computed bị bỏ qua, server
 * luôn tính lại; sửa {@code status} qua CRUD bị từ chối ngay GĐ1.
 */
public final class RecordCommands {

    private RecordCommands() {
    }

    /**
     * {@code clientId} UUIDv7 do client sinh tuỳ chọn: trùng id cùng
     * payload = replay nguyên kết quả, trùng id khác payload = 409.
     */
    public record CreateRecordCommand(String typeKey, UUID clientId,
                                      UUID parentId, String businessKey,
                                      String externalId,
                                      Map<String, Object> data) {
    }

    /**
     * Kết quả tạo kèm cờ replay: {@code replayed=true} khi clientId
     * đã tồn tại cùng payload (kể cả thua race đồng thời), bề mặt
     * HTTP trả 200 thay vì 201 mà không check-then-act.
     */
    public record CreateOutcome(RecordView view, boolean replayed) {
    }

    /** {@code rowVersion} bắt buộc: thiếu 400, lệch 409 kèm bản hiện tại. */
    public record UpdateRecordCommand(UUID id, long rowVersion,
                                      Map<String, Object> data) {
    }

    /** Xoá mềm; hành vi reference đích theo onDelete của định nghĩa. */
    public record DeleteRecordCommand(UUID id, long rowVersion) {
    }

    public record RestoreRecordCommand(UUID id) {
    }

    /**
     * Chuyển trạng thái theo cạnh đã khai trên định nghĩa (GĐ2):
     * {@code rowVersion} bắt buộc, cạnh không khớp trạng thái hiện
     * tại = {@code RECORD_INVALID_TRANSITION}, guard sai = cùng mã
     * kèm lý do. Chiếm trạng thái nguyên tử trong giao dịch.
     */
    public record TransitionRecordCommand(UUID id, long rowVersion,
                                          String transitionName,
                                          boolean viaAction) {

        /** Gọi trực tiếp (HTTP/CRUD): cạnh actionOnly bị chặn. */
        public TransitionRecordCommand(UUID id, long rowVersion,
                                       String transitionName) {
            this(id, rowVersion, transitionName, false);
        }
    }
}
