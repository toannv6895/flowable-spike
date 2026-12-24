package com.example.spike.dataobject.api;

import java.util.List;
import java.util.Map;

/**
 * Công cụ chuyển đổi dataobject cũ sang record core (GĐ1 lát E,
 * gd1-design.md §5.2, cổng E3/E5).
 *
 * <p>Nguyên tắc không thương lượng: <b>một chủ ghi duy nhất</b> theo
 * (tenant, definition) tại mọi thời điểm — không dual-write dữ liệu
 * nghiệp vụ. Dual-read nghĩa là hệ thống đọc được cả hai phía qua
 * cùng API cũ tuỳ trạng thái cắt chuyển, và {@link #verify} đọc cả
 * hai phía để đối soát; khi phục vụ, chỉ phía chủ ghi được đọc,
 * không trộn kết quả hai kho.
 *
 * <p>Đây là hợp đồng đặc quyền cho công cụ vận hành: caller chịu
 * trách nhiệm cổng quyền admin tenant trước khi gọi
 * {@link #apply}/{@link #rollback}/{@link #abort} (như backfill audit
 * của Hub). Không phơi ra REST ở GĐ1.
 */
public interface DataObjectMigrationService {

    /**
     * Trạng thái sở hữu ghi theo (tenant, definition):
     * LEGACY = bảng cũ là chủ; MIGRATING = đang sao chép, ghi bị
     * chặn tường minh cả hai phía, đọc phía cũ; RECORD = recordstore
     * là chủ, bảng cũ chỉ còn bản chụp đọc-only cho rollback;
     * ROLLING_BACK = đang sao chép ngược, ghi bị chặn, đọc phía mới.
     */
    enum CutoverState {
        LEGACY, MIGRATING, RECORD, ROLLING_BACK
    }

    /** Một bản ghi bẩn/lệch, phân loại theo lớp lỗi, không sửa ngầm. */
    record DirtyInstance(long legacyId, String errorClass, String detail) {
    }

    /**
     * Báo cáo một lần chạy khô/chuyển đổi/lùi/đối soát. Danh sách
     * {@code dirty} bị cắt ở trần hiển thị, {@code dirtyTotal} là số
     * thật. {@code transformations} đếm mọi giá trị bị biến đổi theo
     * loại (vd number → chuỗi thập phân) — thiếu dòng báo cáo cho một
     * biến đổi là lỗi cổng E5. Checksum tính trên JSON chuẩn hoá
     * (khoá sắp xếp, số chuẩn hoá scale, null khác thiếu trường).
     */
    record MigrationReport(String tenantId, String definitionKey,
                           CutoverState state, boolean dryRun,
                           long legacyCount, long recordCount,
                           long migratedCount,
                           List<DirtyInstance> dirty, long dirtyTotal,
                           List<String> warnings,
                           Map<String, Long> transformations,
                           String legacyChecksum, String recordChecksum,
                           boolean checksumMatch,
                           List<Long> excludedLegacyIds,
                           String message) {
    }

    /** Trạng thái hiện tại; không có cờ = LEGACY (mặc định cũ). */
    CutoverState state(String tenantId, String definitionKey);

    /**
     * Chạy khô: chuyển đổi định nghĩa trong bộ nhớ, quét toàn bộ
     * instance cũ, phân loại bẩn, đếm biến đổi, checksum. Không ghi
     * bất cứ thứ gì, chạy được cả khi recordstore chưa có.
     */
    MigrationReport dryRun(String tenantId, String definitionKey);

    /**
     * Cắt chuyển: chạy khô lại, chặn nếu còn bẩn (trừ khi
     * {@code excludeDirty} tường minh — bản ghi bẩn ở lại bảng cũ,
     * biến mất khỏi API cũ cho tới rollback), dựng cờ MIGRATING
     * (chặn ghi), publish định nghĩa record, sao chép theo lô với
     * ánh xạ id ghi trước (chạy lại được sau sự cố), đối soát
     * checksum rồi mới lật cờ RECORD. Gọi lại khi đang MIGRATING là
     * tiếp tục; khi đã RECORD là đối soát idempotent.
     */
    MigrationReport apply(String tenantId, String definitionKey,
                          String actorId, boolean excludeDirty);

    /**
     * Lùi cờ về LEGACY với mất mát bằng 0: dựng cờ ROLLING_BACK
     * (chặn ghi), sao chép ngược mọi thay đổi sau cắt chuyển về bảng
     * cũ (tạo mới nhận id cũ đã cấp, xoá mềm thành xoá hàng cũ, sửa
     * ghi đè), đối soát checksum rồi mới lật cờ. Dữ liệu phía record
     * được giữ nguyên cho lần cắt chuyển sau.
     */
    MigrationReport rollback(String tenantId, String definitionKey,
                             String actorId);

    /**
     * Huỷ một lần cắt chuyển đang dở (MIGRATING → LEGACY). Bản ghi
     * đã sao chép phía record thành mồ côi không chủ; ánh xạ id được
     * giữ để lần apply sau tiếp tục đúng chỗ.
     */
    MigrationReport abort(String tenantId, String definitionKey,
                          String actorId);

    /**
     * Đối soát dual-read: đọc cả hai phía, so đếm + checksum từng
     * bản ghi theo ánh xạ id, liệt kê lệch theo lớp. Không ghi.
     */
    MigrationReport verify(String tenantId, String definitionKey);
}
