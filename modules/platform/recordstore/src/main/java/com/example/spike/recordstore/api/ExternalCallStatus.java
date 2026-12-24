package com.example.spike.recordstore.api;

/**
 * Trạng thái journal gọi ngoài (GĐ4 lát D, thiết kế 03 §2).
 * Máy trạng thái đóng băng:
 * PREPARED -CAS-> SENT -> CONFIRMED | FAILED_FINAL | UNKNOWN |
 * PREPARED (chứng minh chưa gửi); UNKNOWN -> RECONCILED |
 * SENT (đối soát chứng minh chưa nhận + gửi lại an toàn).
 * Không có cạnh retry tự động nào ra khỏi UNKNOWN (F5/F6) và
 * không replay trực tiếp bất kỳ trạng thái nào (F3).
 */
public enum ExternalCallStatus {
    PREPARED, SENT, CONFIRMED, UNKNOWN, FAILED_FINAL, RECONCILED;

    public boolean isTerminal() {
        return this == CONFIRMED || this == FAILED_FINAL
                || this == RECONCILED;
    }
}
