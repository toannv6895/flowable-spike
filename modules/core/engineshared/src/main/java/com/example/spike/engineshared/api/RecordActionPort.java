package com.example.spike.engineshared.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Driven port (lát B2 field-first, ADR-0009): service task
 * BPMN/CMMN mang field {@code actionKey} chạy hành động khai báo
 * core generic đã publish của đúng tenant qua port này; core
 * (bpmn/cmmn/dmn/engineshared) không phụ thuộc platform, impl ở
 * platform/recordstore gọi executor hành động khai báo (movement/
 * rollup đi qua bước khai báo của hành động, không đường riêng).
 *
 * <p>Fail-closed: tenant rỗng, actionKey không tồn tại trong
 * tenant, đích không thuộc tenant hoặc đầu vào sai đều ném
 * {@link RecordPortException}; không chạy chéo tenant, không bỏ
 * qua im lặng. {@code idempotencyKey} bắt buộc do delegate dựng
 * từ mẫu field {@code idempotency}: trùng khóa cùng payload là
 * replay kết quả cũ, bước không chạy lại.
 *
 * <p>Consumer allowlist ở ArchitectureRatchetTest
 * (engineshared, recordstore).
 */
public interface RecordActionPort {

    record Command(String tenantId, String actionKey,
                   UUID targetRecordId,
                   Map<String, Object> input,
                   String idempotencyKey,
                   String correlationId) {

        public Map<String, Object> safeInput() {
            return input == null ? Map.of() : input;
        }
    }

    record Result(String executionId, String actionKey,
                  int actionVersion, boolean replayed,
                  String targetTypeKey, String targetRecordId,
                  List<String> createdIds,
                  List<String> updatedIds,
                  List<String> deletedIds) {
    }

    Result execute(Command command);
}
