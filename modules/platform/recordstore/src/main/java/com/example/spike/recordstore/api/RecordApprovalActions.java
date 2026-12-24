package com.example.spike.recordstore.api;

import java.util.UUID;

/**
 * Cổng chạy hành động khai báo đã publish cho bề mặt duyệt
 * (Work): cùng executor, cổng phân quyền và idempotency như API
 * hành động thường — bề mặt duyệt không có đường tắt ghi bản ghi.
 */
public interface RecordApprovalActions {

    DataActionResult execute(ActorContext actor, String actionKey,
                             UUID targetId, String idempotencyKey);
}
