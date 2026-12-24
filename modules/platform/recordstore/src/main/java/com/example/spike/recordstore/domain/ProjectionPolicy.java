package com.example.spike.recordstore.domain;

import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.RecordTypeDefinition;

/**
 * Chính sách chiếu theo loại bản ghi (QA GĐ4 F9/F10).
 *
 * <p>Trường vào chiếu khi {@code projectable} và không nhạy cảm và
 * không <em>suy diễn</em> từ trường nhạy cảm (taint): computed đọc
 * trường nhạy cảm, rollup lấy nguồn là trường nhạy cảm của loại
 * nguồn, và chuỗi suy diễn nhiều bước đều bị coi là nhạy cảm. Phát
 * hiện tham chiếu trong biểu thức là bảo thủ (khớp tên trường theo
 * ranh giới từ): dương tính giả chỉ làm trường vắng khỏi chiếu —
 * phía an toàn — không bao giờ rò.
 *
 * <p>Chính sách luôn tính từ định nghĩa published <em>hiện tại</em>:
 * trường vừa bị đánh dấu nhạy cảm lập tức vắng khỏi kết quả đọc,
 * lịch sử và replay, kể cả tài liệu đã chiếu trước đó (F10).
 */
public final class ProjectionPolicy {

    private final RecordTypeDefinition definition;
    private final Set<String> hidden;
    private final Set<String> projectable;
    private final Set<String> searchable;

    private ProjectionPolicy(RecordTypeDefinition definition,
                             Set<String> hidden,
                             Set<String> projectable,
                             Set<String> searchable) {
        this.definition = definition;
        this.hidden = hidden;
        this.projectable = projectable;
        this.searchable = searchable;
    }

    /**
     * @param definitionOf tra định nghĩa published hiện tại theo
     *                     typeKey (cùng tenant) cho rollup xuyên loại;
     *                     trả null khi không có — rollup khi đó bị
     *                     coi là ẩn (fail-closed).
     */
    public static ProjectionPolicy of(
            RecordTypeDefinition definition,
            Function<String, RecordTypeDefinition> definitionOf) {
        Set<String> hidden = new LinkedHashSet<>();
        for (FieldDef field : definition.fields()) {
            if (field.sensitive()) {
                hidden.add(field.name());
            }
        }
        // Taint lan truyền tới điểm cố định: computed/rollup đọc
        // trường ẩn thì chính nó ẩn, rồi trường đọc nó cũng ẩn.
        boolean changed = true;
        while (changed) {
            changed = false;
            for (FieldDef field : definition.fields()) {
                if (hidden.contains(field.name())) {
                    continue;
                }
                if (tainted(field, hidden, definitionOf)) {
                    hidden.add(field.name());
                    changed = true;
                }
            }
        }
        Set<String> projectable = new LinkedHashSet<>();
        Set<String> searchable = new LinkedHashSet<>();
        for (FieldDef field : definition.fields()) {
            if (field.projectable() && !hidden.contains(field.name())) {
                projectable.add(field.name());
                if (field.searchable()) {
                    searchable.add(field.name());
                }
            }
        }
        return new ProjectionPolicy(definition, Set.copyOf(hidden),
                Set.copyOf(projectable), Set.copyOf(searchable));
    }

    private static boolean tainted(
            FieldDef field, Set<String> hidden,
            Function<String, RecordTypeDefinition> definitionOf) {
        if (referencesHidden(expressionOf(field), hidden)) {
            return true;
        }
        if (field.rollup() != null) {
            String sourceField = field.rollup().sourceField();
            String filter = field.rollup().filter();
            if (referencesHidden(filter, hidden)) {
                return true;
            }
            if (sourceField != null && !sourceField.isBlank()) {
                RecordTypeDefinition source = definitionOf == null ? null
                        : definitionOf.apply(
                                field.rollup().sourceTypeKey());
                if (source == null) {
                    return true;
                }
                ProjectionPolicy sourcePolicy = of(source, definitionOf);
                if (sourcePolicy.isHidden(sourceField)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String expressionOf(FieldDef field) {
        StringBuilder out = new StringBuilder();
        if (field.computedExpression() != null
                && field.computedExpression().source() != null) {
            out.append(field.computedExpression().source()).append('\n');
        }
        if (field.requiredWhen() != null
                && field.requiredWhen().source() != null) {
            out.append(field.requiredWhen().source());
        }
        return out.toString();
    }

    static boolean referencesHidden(String expression, Set<String> hidden) {
        if (expression == null || expression.isBlank() || hidden.isEmpty()) {
            return false;
        }
        for (String name : hidden) {
            Pattern pattern = Pattern.compile(
                    "(?<![A-Za-z0-9_])" + Pattern.quote(name)
                            + "(?![A-Za-z0-9_])");
            if (pattern.matcher(expression).find()) {
                return true;
            }
        }
        return false;
    }

    public RecordTypeDefinition definition() {
        return definition;
    }

    /** Nhạy cảm hoặc suy diễn từ nhạy cảm: vắng cả tên lẫn giá trị. */
    public boolean isHidden(String fieldName) {
        return hidden.contains(fieldName);
    }

    public Set<String> hiddenFields() {
        return hidden;
    }

    public boolean isProjectable(String fieldName) {
        return projectable.contains(fieldName);
    }

    /** Lọc một map dữ liệu xuống allowlist chiếu hiện tại. */
    public Map<String, Object> filterFields(Map<String, Object> data) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (data == null) {
            return out;
        }
        for (String name : projectable) {
            if (data.containsKey(name) && data.get(name) != null) {
                out.put(name, data.get(name));
            }
        }
        return out;
    }

    /** Lọc payload lịch sử {before, after} theo chính sách hiện tại. */
    public Map<String, Object> filterPayload(Map<String, Object> payload) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (payload == null) {
            return out;
        }
        for (Map.Entry<String, Object> entry : payload.entrySet()) {
            if (entry.getValue() instanceof Map<?, ?> nested) {
                Map<String, Object> flat = new LinkedHashMap<>();
                nested.forEach((k, v) -> flat.put(String.valueOf(k), v));
                out.put(entry.getKey(), filterFields(flat));
            }
        }
        return out;
    }

    /** Tên trường ẩn cũng không lộ qua danh sách trường đã đổi (F9). */
    public List<String> filterChangedFields(List<String> changedFields) {
        if (changedFields == null) {
            return List.of();
        }
        return changedFields.stream()
                .filter(name -> !hidden.contains(name))
                .toList();
    }

    /** Văn bản tìm kiếm toàn văn: chỉ trường searchable đã qua lọc. */
    public String searchText(Map<String, Object> filteredFields) {
        StringBuilder out = new StringBuilder();
        for (String name : searchable) {
            Object value = filteredFields.get(name);
            if (value != null) {
                out.append(' ').append(String.valueOf(value));
            }
        }
        return normalize(out.toString());
    }

    /**
     * Chuẩn hoá tìm kiếm: thường hoá, bỏ dấu tiếng Việt (đ→d) để
     * truy vấn không dấu khớp văn bản có dấu và ngược lại.
     */
    public static String normalize(String text) {
        if (text == null) {
            return "";
        }
        String lowered = text.toLowerCase(Locale.ROOT)
                .replace('đ', 'd');
        String stripped = Normalizer.normalize(lowered,
                Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return stripped.replaceAll("\\s+", " ").trim();
    }
}
