package com.example.spike.recordstore.domain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.DataAccessPolicy;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordStoreException;

/**
 * Kiểm tĩnh toàn chính sách khi publish (gd5-design.md §5): trần
 * grant (tổng {@value #MAX_GRANTS}, mỗi loại {@value
 * #MAX_GRANTS_PER_TYPE} — mặt nạ CASE theo hàng của lát B không
 * phình vô hạn), chủ thể/loại/thao tác tường minh, loại tồn tại,
 * trường override tồn tại, predicate qua {@link
 * RowPredicateValidator} (sensitive cấm khi grant có SEARCH/EXPORT).
 * Định nghĩa loại lấy qua hàm tra cứu của caller (bản published
 * trong tenant); không tra được = issue, không publish mù.
 */
public final class DataPolicyValidator {

    public static final int MAX_GRANTS = 512;
    public static final int MAX_GRANTS_PER_TYPE = 64;

    private DataPolicyValidator() {
    }

    public static List<String> validate(
            DataAccessPolicy policy,
            Function<String, RecordTypeDefinition> definitions) {
        List<String> issues = new ArrayList<>();
        if (policy == null) {
            return List.of("Chính sách rỗng");
        }
        if (policy.policyKey() == null || policy.policyKey().isBlank()) {
            issues.add("Chính sách thiếu policyKey");
        }
        List<DataGrant> grants = policy.safeGrants();
        if (grants.size() > MAX_GRANTS) {
            issues.add("Chính sách vượt trần " + MAX_GRANTS + " grant");
        }
        Map<String, Integer> perType = new HashMap<>();
        RowPredicateParser parser = new RowPredicateParser();
        for (int i = 0; i < grants.size(); i++) {
            DataGrant grant = grants.get(i);
            String at = "Grant #" + (i + 1) + ": ";
            if (grant == null) {
                issues.add(at + "rỗng");
                continue;
            }
            if (grant.subjectKind() == null
                    || grant.subjectKey() == null
                    || grant.subjectKey().isBlank()) {
                issues.add(at + "thiếu chủ thể");
            }
            if (grant.operations().isEmpty()) {
                issues.add(at + "thiếu thao tác");
            }
            if (grant.typeKey() == null || grant.typeKey().isBlank()) {
                issues.add(at + "thiếu typeKey");
                continue;
            }
            perType.merge(grant.typeKey(), 1, Integer::sum);
            RecordTypeDefinition definition =
                    definitions == null ? null
                            : definitions.apply(grant.typeKey());
            if (definition == null) {
                issues.add(at + "loại không tồn tại/chưa publish: "
                        + grant.typeKey());
                continue;
            }
            for (String field : grant.fieldOverrides().keySet()) {
                if (definition.field(field) == null) {
                    issues.add(at + "override trường không tồn tại: "
                            + field);
                }
            }
            for (String action : grant.actions()) {
                if (action == null
                        || !action.matches("[A-Za-z][A-Za-z0-9_.-]{0,127}")) {
                    issues.add(at + "tên hành động không hợp lệ: "
                            + action);
                }
            }
            RowPredicate predicate;
            try {
                predicate = parser.parse(grant.rowPredicate());
            } catch (RecordStoreException e) {
                issues.add(at + e.getMessage());
                continue;
            }
            boolean sensitiveForbidden =
                    grant.operations().contains(Operation.SEARCH)
                            || grant.operations()
                                    .contains(Operation.EXPORT);
            for (String issue : RowPredicateValidator.validate(
                    predicate, definition, sensitiveForbidden)) {
                issues.add(at + issue);
            }
        }
        perType.forEach((type, count) -> {
            if (count > MAX_GRANTS_PER_TYPE) {
                issues.add("Loại " + type + " vượt trần "
                        + MAX_GRANTS_PER_TYPE + " grant (" + count + ")");
            }
        });
        return issues;
    }
}
