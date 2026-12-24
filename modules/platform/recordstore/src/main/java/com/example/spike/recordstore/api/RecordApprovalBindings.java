package com.example.spike.recordstore.api;

import java.util.List;
import java.util.Optional;

/**
 * Kho khai báo duyệt generic theo tenant. Ghi chỉ admin/designer
 * tenant (kiểm ở lớp http + service); đọc cho bề mặt Work đồng bộ
 * việc duyệt. Khai báo là dữ liệu định nghĩa, không phải dữ liệu
 * bản ghi — không đi qua cổng hàng/trường của bản ghi.
 */
public interface RecordApprovalBindings {

    List<RecordApprovalBinding> list(String tenantId);

    /** Tenant có khai báo duyệt (cho vòng đồng bộ nền). */
    default java.util.List<String> tenants() {
        return java.util.List.of();
    }

    Optional<RecordApprovalBinding> find(String tenantId,
                                         String bindingKey);

    RecordApprovalBinding upsert(ActorContext actor,
                                 RecordApprovalBinding binding);
}
