package com.example.spike.recordstore.domain;

import java.util.List;
import java.util.Set;

import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.FieldAccess;
import com.example.spike.recordstore.api.Operation;

/**
 * Fallback khi tenant chưa publish chính sách GĐ5: grant tổng hợp
 * tường minh từ {@code allowedGroups} của loại (thiết kế §7) —
 * mỗi nhóm một grant READ/CREATE/UPDATE/DELETE/TRANSITION, predicate
 * true, trường mặc định WRITE (hành vi cũ). {@code allowedGroups}
 * rỗng = chỉ nhóm {@code admin} (fail-closed giữ nguyên từ GĐ1).
 *
 * <p>EXPORT/AGGREGATE/SEARCH không có trong legacy: bề mặt mới cần
 * grant tường minh trong chính sách published (admin vẫn bypass
 * theo luật admin, trừ ngoại lệ sensitive). Đây là điểm integrator
 * phải tuyên bố khi bật cổng: aggregate/search của non-admin đóng
 * cho tới khi publish chính sách.
 */
public final class LegacyDataPolicy {

    public static final String POLICY_KEY = "legacy:allowedGroups";
    public static final int POLICY_VERSION = 0;
    public static final String ADMIN_GROUP = "admin";

    public static final Set<Operation> LEGACY_OPERATIONS = Set.of(
            Operation.READ, Operation.CREATE, Operation.UPDATE,
            Operation.DELETE, Operation.TRANSITION);

    private LegacyDataPolicy() {
    }

    public static List<DataGrant> grantsFor(
            RecordTypeDefinition definition) {
        List<String> groups = definition.safeAllowedGroups();
        List<String> subjects = groups.isEmpty()
                ? List.of(ADMIN_GROUP) : groups;
        return subjects.stream()
                .map(group -> new DataGrant(
                        DataGrant.SubjectKind.GROUP, group,
                        definition.typeKey(), LEGACY_OPERATIONS, null,
                        FieldAccess.WRITE, java.util.Map.of(), Set.of()))
                .toList();
    }
}
