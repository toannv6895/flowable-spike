package com.example.spike.recordstore.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Hợp đồng GĐ4 lớp chiếu tìm kiếm/lịch sử (thiết kế
 * {@code core-gd4-design/05-chieu-tim-kiem.md} + QA F9–F11).
 *
 * <p>Chiếu là bản suy ra rebuildable từ PostgreSQL/outbox, không
 * phải nguồn sự thật: đường nóng vẫn đọc bản ghi gốc. Mọi truy vấn
 * gắn tenant của actor và quyền mức loại; trường nhạy cảm và trường
 * suy diễn từ trường nhạy cảm (taint) vắng cả tên lẫn giá trị ở mọi
 * bề mặt, lọc theo chính sách <em>hiện tại</em> kể cả dữ liệu đã
 * chiếu trước khi trường bị đánh dấu nhạy cảm.
 *
 * <p>{@code asOf} là mốc liên tục: thời điểm sự kiện mới nhất đã
 * chiếu mà không có sự kiện chưa chiếu nào già hơn bị bỏ qua; kèm
 * số lượng/độ tuổi tồn đọng để giao diện diễn đạt trung thực
 * ("kết quả cập nhật tới …", còn N thay đổi đang chờ). Tên công
 * nghệ chiếu không xuất hiện trong hợp đồng này.
 */
public interface ProjectionApi {

    SearchResult search(ActorContext actor, SearchQuery query);

    HistoryResult history(ActorContext actor, String typeKey,
                          UUID recordId, int limit);

    /** Trạng thái vận hành; chỉ quản trị tenant. */
    Status status(ActorContext actor);

    /** Xoá chiếu của tenant và dựng lại từ nguồn; chỉ quản trị. */
    AdminResult rebuild(ActorContext actor);

    /**
     * Khử nhạy cảm hồi tố (F10): quét chiếu theo chính sách hiện
     * tại, gỡ trường nhạy cảm/suy diễn đã lọt vào trước đây, ghi
     * audit số lượng. Đọc đã lọc theo chính sách hiện tại nên hiệu
     * lực không chờ job này.
     */
    AdminResult desensitize(ActorContext actor);

    /** Bỏ qua tường minh một sự kiện kẹt; chỉ quản trị, có audit. */
    AdminResult skipFailure(ActorContext actor, String eventId);

    record SearchQuery(String text, List<String> typeKeys, String status,
                       Map<String, String> fieldEquals,
                       boolean includeDeleted, int page, int size) {
        public SearchQuery {
            typeKeys = typeKeys == null ? List.of() : List.copyOf(typeKeys);
            fieldEquals = fieldEquals == null ? Map.of()
                    : Map.copyOf(fieldEquals);
            page = Math.max(0, page);
            size = size <= 0 ? 20 : Math.min(size, 200);
        }
    }

    record Hit(UUID recordId, String typeKey, String status,
               Map<String, Object> fields, Instant updatedAt,
               boolean deleted) {
    }

    /**
     * {@code degraded}: lớp chiếu đang suy giảm (tồn đọng hoặc
     * đường chiếu chính không khả dụng, kết quả từ bản dự phòng) —
     * giao diện phải hiện nhãn, không trả kết quả cũ lặng lẽ.
     */
    record SearchResult(long total, List<Hit> hits, Instant asOf,
                        long backlogCount, long oldestBacklogAgeSeconds,
                        boolean degraded) {
    }

    record HistoryEntry(String kind, String eventId, String op,
                        String fieldKey, String delta,
                        String balanceAfter, String actorId,
                        List<String> changedFields,
                        Map<String, Object> payload, Instant at) {
    }

    /**
     * Lịch sử hợp nhất cửa sổ nóng + chiếu, khử trùng theo mã biến
     * động/sự kiện (F11: chồng lấn archive không đếm đôi);
     * {@code movementTotals} là tổng delta theo trường trên tập đã
     * khử trùng.
     */
    record HistoryResult(List<HistoryEntry> entries,
                         Map<String, String> movementTotals,
                         Instant asOf, long backlogCount) {
    }

    record Status(Instant asOf, long backlogCount,
                  long oldestBacklogAgeSeconds, long documents,
                  long historyEntries, long movements,
                  long failures, long lagSamples, long lagP50Ms,
                  long lagP95Ms, long lagMaxMs, boolean degraded) {
    }

    record AdminResult(String kind, Map<String, Long> counts,
                       Instant asOf, long backlogCount) {
    }
}
