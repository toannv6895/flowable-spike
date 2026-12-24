package com.example.spike.recordmodel.api;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Ràng buộc khai báo trên loại bản ghi, thi hành phía server ở mọi
 * đường ghi (tạo/sửa/chuyển trạng thái, gồm bước hành động và nhập
 * Excel đi qua store) — cơ chế generic, không biết miền nghiệp vụ:
 *
 * <ul>
 *   <li>{@code expression}: biểu thức boolean v2 trên chính bản ghi
 *       (vd {@code toDate >= fromDate}, {@code amount > 0}); không
 *       đúng {@code true} (kể cả null) là chặn ghi.</li>
 *   <li>{@code noOverlap}: không có bản ghi khác cùng tenant/loại,
 *       cùng giá trị mọi {@code groupFields}, trạng thái thuộc
 *       {@code statuses}, mà khoảng đóng
 *       [{@code startField}, {@code endField}] giao khoảng của bản
 *       ghi này. Chỉ áp khi trạng thái của bản ghi này thuộc
 *       {@code statuses}.</li>
 *   <li>{@code uniqueWhen}: không có bản ghi khác cùng giá trị mọi
 *       {@code groupFields} ở trạng thái thuộc {@code statuses}
 *       (vd một kỳ một đơn đang hiệu lực). Chỉ áp khi trạng thái
 *       của bản ghi này thuộc {@code statuses}.</li>
 * </ul>
 *
 * <p>Kiểm chồng/trùng chạy dưới khoá advisory theo
 * (tenant, loại, ràng buộc, giá trị nhóm) trong cùng giao dịch ghi
 * nên hai luồng đồng thời không cùng lọt. {@code messages} là thông
 * điệp người dùng theo locale (vi/en); vắng mặt dùng thông điệp
 * mặc định của store.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RecordConstraint(String name, String kind,
                               String expression,
                               List<String> groupFields,
                               String startField, String endField,
                               List<String> statuses,
                               Map<String, String> messages) {

    public static final String EXPRESSION = "expression";
    public static final String NO_OVERLAP = "noOverlap";
    public static final String UNIQUE_WHEN = "uniqueWhen";

    @JsonIgnore
    public List<String> safeGroupFields() {
        return groupFields == null ? List.of() : groupFields;
    }

    @JsonIgnore
    public List<String> safeStatuses() {
        return statuses == null ? List.of() : statuses;
    }

    @JsonIgnore
    public Map<String, String> safeMessages() {
        return messages == null ? Map.of() : messages;
    }

    /** Thông điệp vi ưu tiên, rồi en, rồi null để store dùng mặc định. */
    @JsonIgnore
    public String message() {
        String vi = safeMessages().get("vi");
        if (vi != null && !vi.isBlank()) {
            return vi;
        }
        String en = safeMessages().get("en");
        return en == null || en.isBlank() ? null : en;
    }
}
