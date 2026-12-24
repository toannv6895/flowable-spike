package com.example.spike.recordstore.domain;

import java.util.UUID;

import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Nối change log với lần thi hành hành động đang chạy trong cùng
 * giao dịch (GĐ2, ADR-0003): executor gắn {@code executionId} vào
 * resource của giao dịch Spring, store đọc khi ghi change log.
 * Không gắn = ghi CRUD thường, {@code execution_id} null. Binding
 * theo giao dịch, không ThreadLocal trần: rollback/commit là hết.
 */
public final class ExecutionBinding {

    private static final Object KEY = new Object();

    private ExecutionBinding() {
    }

    public static void bind(UUID executionId) {
        TransactionSynchronizationManager.bindResource(KEY, executionId);
    }

    public static void unbind() {
        TransactionSynchronizationManager.unbindResourceIfPossible(KEY);
    }

    public static UUID current() {
        Object value = TransactionSynchronizationManager.getResource(KEY);
        return value instanceof UUID id ? id : null;
    }
}
