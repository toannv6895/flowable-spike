package com.example.spike.recordstore.domain;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.SubjectAttributes;

/**
 * Giải thuộc tính chủ thể cho predicate: allowlist đóng băng
 * {@code userId, groups, region, employeeId, managerId, orgUnit}.
 * {@code userId}/{@code groups} lấy từ actor (ghi đè provider);
 * còn lại từ {@link SubjectAttributes}, chỉ nhận chuỗi không rỗng.
 * Ngoài allowlist/sai kiểu/provider lỗi = vắng mặt = fail-closed.
 */
public final class SubjectAttributeResolver {

    public static final Set<String> ALLOWLIST = Set.of(
            "userId", "groups", "region", "employeeId", "managerId",
            "orgUnit");

    /** Thuộc tính tập hợp: chỉ dùng được với {@code in}. */
    public static final Set<String> SET_ATTRIBUTES = Set.of("groups");

    private final SubjectAttributes provider;

    public SubjectAttributeResolver(SubjectAttributes provider) {
        this.provider = provider == null
                ? SubjectAttributes.empty() : provider;
    }

    public Map<String, Object> resolve(ActorContext actor) {
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> provided;
        try {
            provided = provider.attributes(actor);
        } catch (RuntimeException e) {
            // Fail-closed: mất thuộc tính chỉ đóng hàng, không mở.
            provided = null;
        }
        if (provided != null) {
            for (String key : ALLOWLIST) {
                if (key.equals("userId") || key.equals("groups")) {
                    continue;
                }
                Object value = provided.get(key);
                if (value instanceof String text && !text.isBlank()) {
                    out.put(key, text.trim());
                }
            }
        }
        out.put("userId", actor.userId());
        out.put("groups", new LinkedHashSet<>(actor.groups()));
        return Map.copyOf(out);
    }

    /** Giá trị tập hợp của một thuộc tính, rỗng nếu vắng/sai kiểu. */
    @SuppressWarnings("unchecked")
    public static Set<String> asSet(Object value) {
        if (value instanceof Collection<?> collection) {
            Set<String> out = new LinkedHashSet<>();
            for (Object item : collection) {
                if (item instanceof String text && !text.isBlank()) {
                    out.add(text);
                }
            }
            return out;
        }
        return Set.of();
    }
}
