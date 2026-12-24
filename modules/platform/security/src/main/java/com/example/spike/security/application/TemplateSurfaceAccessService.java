package com.example.spike.security.application;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.example.spike.security.api.TemplateSurfaceAccessPort;
import com.example.spike.identity.api.CanonicalMembership;
import com.example.spike.security.api.RbacException;
import com.example.spike.security.api.RbacModels;
import com.example.spike.security.api.RbacModels.Grant;
import com.example.spike.security.api.RbacModels.RoleDefinition;
import com.example.spike.security.api.RbacModels.Scope;
import com.example.spike.security.application.RbacStore.RoleRow;

/**
 * Impl cổng bề mặt template (HR fix A 2026-12-24): gói template
 * khai group + permission bề mặt, cài gói (admin tenant) tạo role
 * {@code tpl-<template>-<group>} đúng tập permission đó và gán
 * cho group ở scope tenant — nhân viên/quản lý vào được Work/bản
 * ghi ngay sau cài, không nối tay RBAC, không cần group legacy
 * {@code access-forms}.
 *
 * <p>Fail-closed: permission phải có trong registry, không
 * wildcard, và chỉ thuộc allowlist bề mặt người dùng cuối
 * (data/work/dashboard + đọc danh bạ/tổ chức); gói không tự cấp
 * được quyền Hub/Design/Inspect/quản trị danh tính. Role đã tồn
 * tại khác nội dung (admin đã sửa hoặc gói đổi permission) là
 * CONFLICT, không ghi đè — admin xử lý tường minh trên màn vai
 * trò. ABAC dữ liệu vẫn quyết định từng loại/hàng/trường sau
 * cổng bề mặt này.
 */
@Component
public class TemplateSurfaceAccessService
        implements TemplateSurfaceAccessPort {

    static final String ROLE_PREFIX = "tpl-";
    private static final Set<String> ALLOWED_PREFIXES = Set.of(
            "data:", "work:", "dashboard:");
    private static final Set<String> ALLOWED_EXACT = Set.of(
            "identity:org:view", "identity:user:view",
            "identity:group:view");

    private final RbacStore store;
    private final PermissionRegistry registry;
    private final CanonicalMembership membership;

    public TemplateSurfaceAccessService(RbacStore store,
                                        PermissionRegistry registry,
                                        CanonicalMembership membership) {
        this.store = store;
        this.registry = registry;
        this.membership = membership;
    }

    /** Khoá role sinh từ gói + group, ổn định qua các lần cài. */
    static String roleKey(String templateKey, String group) {
        return ROLE_PREFIX + sanitize(templateKey) + "-"
                + sanitize(group);
    }

    private static String sanitize(String value) {
        String cleaned = value == null ? ""
                : value.trim().toLowerCase(java.util.Locale.ROOT)
                        .replaceAll("[^a-z0-9-]", "-")
                        .replaceAll("-+", "-")
                        .replaceAll("^-|-$", "");
        if (cleaned.isBlank()) {
            throw RbacException.invalid(
                    "Khoá template/group không hợp lệ");
        }
        return cleaned;
    }

    @Override
    @Transactional(readOnly = true)
    public State state(String tenantId, SurfaceGrant grant) {
        validate(grant);
        // Claim group chỉ có hiệu lực khi group là canonical
        // active; thiếu định nghĩa thì cài sẽ tạo, inactive là
        // xung đột (không tự kích hoạt group admin đã tắt).
        var canonical = membership == null ? null
                : membership.findGroupIncludingInactive(tenantId,
                        CanonicalMembership.KIND_GROUP,
                        grant.group().trim());
        if (canonical != null && !canonical.active()) {
            return State.CONFLICT;
        }
        boolean groupMissing = canonical == null;
        String roleKey = roleKey(grant.templateKey(), grant.group());
        var published = store.findByStatus(tenantId, roleKey,
                RbacModels.STATUS_PUBLISHED);
        if (published.isEmpty()) {
            return store.maxVersion(tenantId, roleKey) > 0
                    ? State.CONFLICT : State.CREATE;
        }
        if (!samePermissions(published.get().definition(), grant)) {
            return State.CONFLICT;
        }
        if (groupMissing) {
            return State.CREATE;
        }
        return assigned(tenantId, roleKey, grant.group())
                ? State.ALREADY_INSTALLED : State.MERGE;
    }

    @Override
    @Transactional
    public synchronized State ensure(String tenantId, String actor,
                                     SurfaceGrant grant) {
        validate(grant);
        String roleKey = roleKey(grant.templateKey(), grant.group());
        State current = state(tenantId, grant);
        if (current == State.CONFLICT
                || current == State.ALREADY_INSTALLED) {
            return current;
        }
        if (membership != null && !membership.ensureGroup(tenantId,
                grant.group().trim(),
                grant.labels().getOrDefault("vi",
                        grant.labels().getOrDefault("en",
                                grant.group())))) {
            return State.CONFLICT;
        }
        Instant now = Instant.now();
        if (current == State.CREATE
                && store.findByStatus(tenantId, roleKey,
                        RbacModels.STATUS_PUBLISHED).isEmpty()) {
            RoleDefinition definition = definition(grant);
            store.insertRole(new RoleRow(tenantId, roleKey, 1,
                    RbacModels.STATUS_PUBLISHED,
                    RbacRoleService.contentHash(roleKey, definition),
                    definition, actor, actor, actor, now, now, now));
        }
        if (!assigned(tenantId, roleKey, grant.group())) {
            store.insertAssignment(tenantId, roleKey,
                    RbacModels.SUBJECT_GROUP, grant.group().trim(),
                    Scope.tenant(), actor, now, null,
                    "template:" + grant.templateKey());
        }
        return current;
    }

    private boolean assigned(String tenantId, String roleKey,
                             String group) {
        return store.listAssignments(tenantId, roleKey).stream()
                .anyMatch(a -> RbacModels.SUBJECT_GROUP
                        .equals(a.subjectType())
                        && group.trim().equals(a.subjectId())
                        && Scope.tenant().equals(a.scope())
                        && a.activeAt(Instant.now()));
    }

    private static boolean samePermissions(RoleDefinition definition,
                                           SurfaceGrant grant) {
        if (definition == null || definition.grants() == null) {
            return false;
        }
        Set<String> existing = new TreeSet<>();
        for (Grant g : definition.grants()) {
            if (!RbacModels.EFFECT_ALLOW.equals(g.effect())
                    || g.scope() == null || !g.scope().tenantScope()) {
                return false;
            }
            existing.add(g.permission());
        }
        return existing.equals(new TreeSet<>(grant.permissions()));
    }

    private static RoleDefinition definition(SurfaceGrant grant) {
        String name = grant.labels().getOrDefault("vi",
                grant.labels().getOrDefault("en",
                        "Bề mặt " + grant.group()));
        List<Grant> grants = grant.permissions().stream()
                .sorted(Comparator.naturalOrder())
                .map(p -> new Grant(p, RbacModels.EFFECT_ALLOW,
                        Scope.tenant()))
                .toList();
        return new RoleDefinition(name,
                "Quyền bề mặt của gói " + grant.templateKey()
                        + " cho group " + grant.group()
                        + " (cài template tự cấp; ABAC dữ liệu vẫn áp)",
                grants);
    }

    private void validate(SurfaceGrant grant) {
        if (grant == null || grant.templateKey() == null
                || grant.templateKey().isBlank()
                || grant.group() == null || grant.group().isBlank()
                || grant.permissions().isEmpty()) {
            throw RbacException.invalid(
                    "Khai báo bề mặt template thiếu group/permission");
        }
        for (String permission : grant.permissions()) {
            boolean allowed = permission != null
                    && (ALLOWED_EXACT.contains(permission)
                            || ALLOWED_PREFIXES.stream().anyMatch(
                                    permission::startsWith));
            if (!allowed || permission.contains("*")
                    || !registry.isRegistered(permission)) {
                throw RbacException.invalid(
                        "Permission bề mặt không được phép cấp qua "
                                + "template: " + permission);
            }
        }
    }
}
