package com.example.spike.dataobject.api;

import java.time.Instant;
import java.util.Map;

/**
 * Telemetry API cũ dataobject (cổng E3, kiểm kê consumer P3.1): đếm
 * mọi lời gọi qua lớp service — REST, form datasource/query-table,
 * dataObjectTask BPMN/CMMN, design/hub nội bộ — theo tenant, thao
 * tác, consumer, trạng thái chủ ghi và kết quả. Đây là số liệu để
 * quyết tiêu chí tắt API cũ (G3.2), không phải log nghiệp vụ: không
 * chứa dữ liệu instance, không chứa user id.
 *
 * <p>Bộ đếm nằm trong bộ nhớ tiến trình (mất khi khởi động lại);
 * {@code since} cho biết cửa sổ đo. Bền hoá/flush định kỳ là việc
 * integrator khi chốt tiêu chí tắt — ghi rõ trong gd1-devE.md,
 * không hứa ngầm.
 */
public interface LegacyApiTelemetry {

    /** Khoá đếm; outcome là "ok" hoặc error code của lần gọi lỗi. */
    record CounterKey(String tenantId, String operation, String consumer,
                      String ownerState, String outcome) {
    }

    /**
     * Ảnh chụp bộ đếm. {@code systemActorCalls} đếm riêng lời gọi
     * không có principal (nội bộ/engine) phải đi qua actor hệ thống
     * có tên ở adapter — chỉ số theo dõi lỗ identity rỗng (E4).
     */
    record Snapshot(Instant since, long totalCalls,
                    long systemActorCalls,
                    Map<CounterKey, Long> counters) {
    }

    Snapshot snapshot();

    /** Xoá bộ đếm, bắt đầu cửa sổ đo mới (vận hành/test). */
    void reset();
}
