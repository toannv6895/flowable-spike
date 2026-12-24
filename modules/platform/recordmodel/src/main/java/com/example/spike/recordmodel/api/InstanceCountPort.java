package com.example.spike.recordmodel.api;

/**
 * Cổng đếm instance hiện có của một loại bản ghi, dùng để quyết định
 * publish breaking có bị từ chối hay không (gd1-design.md §2).
 *
 * <p>recordmodel không phụ thuộc recordstore (chiều phụ thuộc là
 * recordstore → recordmodel) nên việc đếm đi qua cổng này: bản cài
 * mặc định của recordmodel đếm trực tiếp bảng {@code record_instance}
 * (Flyway V32) bằng JDBC; lát recordstore có thể thay bằng bản đếm
 * qua kho của nó mà không đổi hợp đồng.
 *
 * <p>Đếm cả bản ghi đã xoá mềm: dữ liệu lịch sử vẫn là dữ liệu mà
 * thay đổi breaking có thể làm sai lệch. Không đếm được (bảng chưa
 * có, profile không phải PostgreSQL) thì ném
 * {@link RecordModelException} mã {@code RECORD_INSTANCE_COUNT_UNAVAILABLE}
 * — tuyệt đối không trả 0 khi không biết.
 */
public interface InstanceCountPort {

    long countInstances(String tenantId, String typeKey);
}
