package com.example.spike.recordstore.domain;

import java.util.UUID;

/**
 * Nối change log với lần thi hành hành động đang chạy trong cùng
 * giao dịch (GĐ2, ADR-0003): executor gắn {@code executionId} trước
 * khi chạy bước, store đọc khi ghi change log, executor gỡ trong
 * {@code finally} (kể cả rollback). Thi hành đồng bộ trên một
 * thread nên ThreadLocal là đủ và domain không kéo framework;
 * không gắn = ghi CRUD thường, {@code execution_id} null.
 */
public final class ExecutionBinding {

    private static final ThreadLocal<UUID> CURRENT = new ThreadLocal<>();

    private ExecutionBinding() {
    }

    /** Gắn và trả giá trị trước (thi hành lồng nhau khôi phục đúng). */
    public static UUID bind(UUID executionId) {
        UUID previous = CURRENT.get();
        CURRENT.set(executionId);
        return previous;
    }

    public static void restore(UUID previous) {
        if (previous == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(previous);
        }
    }

    public static UUID current() {
        return CURRENT.get();
    }
}
