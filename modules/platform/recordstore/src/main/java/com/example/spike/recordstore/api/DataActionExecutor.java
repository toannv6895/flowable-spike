package com.example.spike.recordstore.api;

import java.util.Optional;
import java.util.UUID;

/**
 * Executor hành động khai báo GĐ2 (ADR-0003): một giao dịch cho một
 * lần thi hành — execution record + mọi bước + change log commit
 * hoặc rollback cùng nhau; assert/guard hỏng không để lại hiệu ứng
 * và không tiêu khoá idempotency.
 *
 * <p>Phân quyền giao nhau fail-closed: quyền gọi
 * ({@code callerGroups}) VÀ sàn loại GĐ1 trên mọi loại bị chạm.
 * Profile không phải postgres nhận stub ném
 * {@code RECORD_STORE_REQUIRES_POSTGRES}.
 */
public interface DataActionExecutor {

    DataActionResult execute(ActorContext actor, DataActionCommand command);

    /**
     * Tra execution của tenant mình: admin tenant hoặc chính actor
     * đã chạy; ngoài phạm vi/không tồn tại cùng trả rỗng.
     */
    Optional<DataActionResult> execution(ActorContext actor,
                                         UUID executionId);
}
