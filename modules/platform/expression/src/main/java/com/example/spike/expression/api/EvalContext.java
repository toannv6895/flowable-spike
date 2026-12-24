package com.example.spike.expression.api;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Ngữ cảnh đánh giá: {@code $record}/{@code $input} là map trường →
 * giá trị (decimal dạng {@link java.math.BigDecimal} hoặc chuỗi thập
 * phân, không float), {@code $currentUser} là userId, {@code $now}
 * tiêm đồng hồ để test và hai phía khớp nhau.
 */
public record EvalContext(Map<String, Object> record,
                          Map<String, Object> input,
                          String currentUserId,
                          Instant now,
                          ZoneId zone,
                          Map<String, List<Map<String, Object>>> childCollections,
                          Map<String, Object> variables) {

    /** Tương thích GĐ1/GĐ2: không biến ngữ cảnh mở rộng GĐ3. */
    public EvalContext(Map<String, Object> record,
                       Map<String, Object> input, String currentUserId,
                       Instant now, ZoneId zone,
                       Map<String, List<Map<String, Object>>> childCollections) {
        this(record, input, currentUserId, now, zone, childCollections,
                Map.of());
    }

    public EvalContext {
        // Không Map.copyOf: trường null tường minh là ngữ nghĩa cốt
        // lõi (null lan truyền), Map.copyOf ném NPE với value null.
        record = record == null ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(record));
        input = input == null ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(input));
        childCollections = childCollections == null
                ? Map.of() : Collections.unmodifiableMap(
                        new LinkedHashMap<>(childCollections));
        zone = zone == null ? ZoneId.of("Asia/Ho_Chi_Minh") : zone;
        // Biến GĐ3: balanceBefore/balanceAfter/delta (BigDecimal),
        // target/source/item (map trường). Giá trị null tường minh
        // giữ nguyên ngữ nghĩa null lan truyền.
        variables = variables == null ? Map.of()
                : Collections.unmodifiableMap(
                        new LinkedHashMap<>(variables));
    }
}
