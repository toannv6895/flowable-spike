package com.example.spike.dataobject.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Bộ cấp id cũ (Long) cho bản ghi sinh ra phía record sau cắt
 * chuyển, để API cũ vẫn thấy id số nguyên ổn định và rollback chèn
 * lại đúng id đó. Một hàng duy nhất (id = 1), khởi tạo lười từ
 * max(do_instance.id) + 1. Đây là sổ sách adapter, không phải ghi
 * dữ liệu nghiệp vụ vào bảng cũ. Bảng đề xuất V33.
 */
@Entity
@Table(name = "do_legacy_id_counter")
public class LegacyIdCounterEntity {

    @Id
    private Long id;

    @Column(name = "next_value", nullable = false)
    private long nextValue;

    public LegacyIdCounterEntity() {
    }

    public LegacyIdCounterEntity(long nextValue) {
        this.id = 1L;
        this.nextValue = nextValue;
    }

    public long allocate() {
        return nextValue++;
    }

    /** Không bao giờ cấp id <= floor (id cũ đã tồn tại phía legacy). */
    public void ensureAbove(long floor) {
        if (nextValue <= floor) {
            nextValue = floor + 1;
        }
    }

    public Long getId() { return id; }
    public long getNextValue() { return nextValue; }
}
