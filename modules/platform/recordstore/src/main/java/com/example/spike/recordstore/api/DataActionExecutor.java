package com.example.spike.recordstore.api;

import java.time.Instant;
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
     * Chạy thử không ghi: mọi bước chạy thật trong một giao dịch
     * (guard/assert/quyền/khoá hàng như thi hành thật) rồi rollback
     * toàn bộ — không execution record, không change log, không
     * tiêu khoá idempotency (khoá trong lệnh được bỏ qua). Kết quả
     * {@code status=DRY_RUN, dryRun=true} là tập ghi dự báo theo
     * dữ liệu lúc xem trước; bước bị chặn ném cùng lỗi như thi
     * hành thật.
     */
    DataActionResult dryRun(ActorContext actor, DataActionCommand command);

    /**
     * Tra execution của tenant mình: admin tenant hoặc chính actor
     * đã chạy; ngoài phạm vi/không tồn tại cùng trả rỗng.
     */
    Optional<DataActionResult> execution(ActorContext actor,
                                         UUID executionId);

    /**
     * Dọn retention execution (GĐ2-B): xoá tối đa {@code batchSize}
     * hàng {@code succeeded} có {@code expires_at <= now} theo thứ
     * tự hết hạn, {@code SKIP LOCKED} để nhiều job chạy song song
     * không chặn nhau. Không xoá hàng chưa succeeded (running/
     * effect_pending/effect_unknown khi các trạng thái đó có mặt)
     * và không xoá change log. Sau khi xoá, cùng khoá idempotency
     * chạy lại thành lần chạy mới (giới hạn đã ghi ở thiết kế).
     * Trả số hàng đã xoá; caller lặp tới khi nhỏ hơn batchSize.
     */
    default int purgeExpiredExecutions(Instant now, int batchSize) {
        throw new RecordStoreException(ErrorCodes.REQUIRES_POSTGRES,
                "Dọn retention execution cần PostgreSQL");
    }
}
