package com.example.spike.security.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.spike.security.api.RbacException;
import com.example.spike.security.api.RbacModels;
import com.example.spike.security.api.RbacModels.AssignmentView;
import com.example.spike.security.api.RbacModels.Grant;
import com.example.spike.security.application.RbacStore.PendingSubjectGrantView;
import com.example.spike.security.api.RbacModels.PermissionDef;
import com.example.spike.security.api.RbacModels.PublishApprovalView;
import com.example.spike.security.application.RbacFeatureAccessService.ChangesRequest;
import com.example.spike.security.application.RbacFeatureAccessService.ChangesResult;
import com.example.spike.security.application.RbacFeatureAccessService.RoleChange;
import com.example.spike.security.application.RbacFeatureAccessService.SubjectChange;
import com.example.spike.security.application.RbacStore.RoleRow;
import com.example.spike.security.domain.RbacDecisionEngine;

/**
 * Ma trận RBAC theo tính năng/action (lát matrix 2026-12-24,
 * own-decision): một lượt đọc toàn tenant cho màn hình ma trận
 * — hàng là permission (feature = khoá bỏ segment action cuối,
 * action = segment cuối), ô role là effect published/draft
 * allow/deny/none (kèm wildcard/locked/nguồn), ô group/user là
 * effect hiệu lực qua mọi đường gán còn hạn kèm provenance.
 * Ghi theo ô đi qua đúng đường feature-centric
 * ({@link RbacFeatureAccessService#changes}) theo từng hàng,
 * kiểm tra toàn bộ trước khi áp và một transaction cho cả lô:
 * không có engine/bảng grant thứ hai.
 */
@Service
public class RbacMatrixService {

    private static final int MAX_CELLS = 200;

    private final RbacStore store;
    private final PermissionRegistry registry;
    private final RbacFeatureAccessService featureService;

    public RbacMatrixService(RbacStore store,
                             PermissionRegistry registry,
                             RbacFeatureAccessService featureService) {
        this.store = store;
        this.registry = registry;
        this.featureService = featureService;
    }

    // ---- hợp đồng ma trận -------------------------------------------

    /** Bộ lọc hàng: module/feature/từ khoá/nhạy cảm/effect. */
    public record MatrixQuery(String module, String feature,
                              String q, boolean sensitiveOnly,
                              String effect) {
    }

    public record RoleColumn(String roleKey, String displayName,
                             boolean system, boolean managed,
                             int assignmentCount) {
    }

    public record SubjectColumn(String subjectType,
                                String subjectId) {
    }

    /** Ô role trên một hàng permission. */
    public record RoleCell(String roleKey, String effect,
                           String publishedEffect,
                           String draftEffect, boolean wildcard,
                           boolean locked, String source,
                           int assignmentCount,
                           Long pendingApprovalId) {
    }

    /** Ô group/user trên một hàng permission (chỉ ô có đường). */
    public record SubjectCell(String subjectType, String subjectId,
                              String effect, String detailedEffect,
                              String directEffect,
                              List<String> viaRoleKeys,
                              Instant expiresAt) {
    }

    /** Gán chủ thể đang chờ duyệt hai người trên hàng này. */
    public record PendingSubject(String subjectType,
                                 String subjectId, String effect,
                                 long approvalId,
                                 long pendingGrantId,
                                 String requestedBy,
                                 Instant expiresAt) {
    }

    /** Một hàng ma trận: một permission. */
    public record Row(String permission, String module,
                      String feature, String action,
                      String description, boolean sensitive,
                      String featRoleKey, String featDenyRoleKey,
                      List<RoleCell> roleCells,
                      List<SubjectCell> groupCells,
                      List<SubjectCell> userCells,
                      List<PendingSubject> pendingSubjects) {
    }

    /** Ma trận đầy đủ của tenant sau lọc. */
    public record Matrix(String tenantId, int total,
                         List<String> features,
                         List<String> actions,
                         List<RoleColumn> roles,
                         List<SubjectColumn> groups,
                         List<SubjectColumn> users,
                         List<Row> rows,
                         List<PendingSubjectGrantView>
                                 pendingSubjectGrants) {
    }

    /**
     * Một ô ghi: đúng một trong {@code roleKey} hoặc cặp
     * {@code subjectType}/{@code subjectId}, effect
     * allow/deny/none.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CellChange(String permission, String roleKey,
                             String subjectType, String subjectId,
                             String effect) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CellsRequest(String reason, Instant expiresAt,
                               List<CellChange> cells) {
    }

    public record CellsResult(List<ChangesResult> results,
                              int appliedCount, int pendingCount) {
    }

    // ---- đọc ma trận --------------------------------------------------

    @Transactional(readOnly = true)
    public Matrix matrix(String tenantId, MatrixQuery query) {
        MatrixQuery filter = query == null
                ? new MatrixQuery(null, null, null, false, null)
                : query;
        if (filter.effect() != null
                && !filter.effect().isBlank()
                && !"allow".equals(filter.effect())
                && !"deny".equals(filter.effect())
                && !"none".equals(filter.effect())) {
            throw RbacException.invalid(
                    "effect lọc phải là allow, deny hoặc none");
        }
        Map<String, RoleRow> published = new TreeMap<>();
        Map<String, RoleRow> draft = new TreeMap<>();
        Map<String, RoleRow> latest = new TreeMap<>();
        for (RoleRow row : store.listRoles(tenantId)) {
            if (RbacModels.STATUS_PUBLISHED.equals(row.status())) {
                published.put(row.roleKey(), row);
            } else if (RbacModels.STATUS_DRAFT.equals(row.status())) {
                draft.put(row.roleKey(), row);
            }
            RoleRow current = latest.get(row.roleKey());
            if (current == null
                    || row.version() > current.version()) {
                latest.put(row.roleKey(), row);
            }
        }
        Instant now = Instant.now();
        List<AssignmentView> assignments =
                store.listAllAssignments(tenantId).stream()
                        .filter(a -> a.activeAt(now)).toList();
        Map<String, Integer> assignmentCounts = new LinkedHashMap<>();
        for (AssignmentView assignment : assignments) {
            assignmentCounts.merge(assignment.roleKey(), 1,
                    Integer::sum);
        }
        Map<String, PublishApprovalView> pendingApprovals =
                new LinkedHashMap<>();
        for (PublishApprovalView approval : store
                .listPublishApprovals(tenantId,
                        RbacModels.APPROVAL_PENDING)) {
            pendingApprovals.putIfAbsent(approval.roleKey(),
                    approval);
        }
        List<PendingSubjectGrantView> pendingGrants = store
                .listPendingSubjectGrants(tenantId,
                        RbacStore.PENDING_GRANT_PENDING);
        Map<String, List<PendingSubject>> pendingByPermission =
                new LinkedHashMap<>();
        for (PendingSubjectGrantView grant : pendingGrants) {
            pendingByPermission
                    .computeIfAbsent(grant.permission(),
                            k -> new ArrayList<>())
                    .add(new PendingSubject(grant.subjectType(),
                            grant.subjectId(), grant.effect(),
                            grant.approvalId(), grant.id(),
                            grant.requestedBy(),
                            grant.expiresAt()));
        }

        List<RoleColumn> roleColumns = new ArrayList<>();
        for (String roleKey : latest.keySet()) {
            RoleRow nameRow = published.getOrDefault(roleKey,
                    draft.getOrDefault(roleKey, latest.get(roleKey)));
            roleColumns.add(new RoleColumn(roleKey,
                    nameRow.definition().displayName(),
                    RbacFeatureAccessService.isSystemRole(roleKey),
                    RbacFeatureAccessService.isManagedRole(roleKey),
                    assignmentCounts.getOrDefault(roleKey, 0)));
        }

        List<Row> rows = new ArrayList<>();
        Set<String> features = new TreeSet<>();
        Set<String> actions = new TreeSet<>();
        Set<SubjectColumn> groupColumns = new TreeSet<>(
                Comparator.comparing(SubjectColumn::subjectId));
        Set<SubjectColumn> userColumns = new TreeSet<>(
                Comparator.comparing(SubjectColumn::subjectId));
        for (PermissionDef def : registry.permissions()) {
            String key = def.key();
            String feature = featureOf(key);
            String action = def.action();
            if (!matchesFilter(filter, def, feature)) {
                continue;
            }
            Row row = row(key, def, feature, action, latest,
                    published, draft, assignments,
                    assignmentCounts, pendingApprovals,
                    pendingByPermission.getOrDefault(key,
                            List.of()));
            if (!matchesEffect(filter.effect(), row)) {
                continue;
            }
            rows.add(row);
            features.add(feature);
            actions.add(action);
            row.groupCells().forEach(cell -> groupColumns.add(
                    new SubjectColumn("group", cell.subjectId())));
            row.userCells().forEach(cell -> userColumns.add(
                    new SubjectColumn("user", cell.subjectId())));
        }
        return new Matrix(tenantId, rows.size(),
                List.copyOf(features), List.copyOf(actions),
                List.copyOf(roleColumns), List.copyOf(groupColumns),
                List.copyOf(userColumns), List.copyOf(rows),
                pendingGrants);
    }

    private Row row(String key, PermissionDef def, String feature,
                    String action, Map<String, RoleRow> latest,
                    Map<String, RoleRow> published,
                    Map<String, RoleRow> draft,
                    List<AssignmentView> assignments,
                    Map<String, Integer> assignmentCounts,
                    Map<String, PublishApprovalView> pendingApprovals,
                    List<PendingSubject> pendingSubjects) {
        String featRoleKey = RbacFeatureAccessService
                .featRoleKey(key);
        String featDenyRoleKey = RbacFeatureAccessService
                .featDenyRoleKey(key);
        List<RoleCell> roleCells = new ArrayList<>();
        for (String roleKey : latest.keySet()) {
            RoleRow publishedRow = published.get(roleKey);
            String publishedEffect = RbacFeatureAccessService
                    .effectOf(publishedRow, key);
            boolean wildcard = RbacFeatureAccessService
                    .hasTenantWildcard(publishedRow, key);
            boolean system = RbacFeatureAccessService
                    .isSystemRole(roleKey);
            PublishApprovalView pending = pendingApprovals
                    .get(roleKey);
            roleCells.add(new RoleCell(roleKey,
                    RbacFeatureAccessService
                            .plainEffect(publishedEffect),
                    publishedEffect,
                    RbacFeatureAccessService.effectOf(
                            draft.get(roleKey), key),
                    wildcard,
                    RbacFeatureAccessService.isManagedRole(roleKey)
                            || system && wildcard,
                    RbacFeatureAccessService.sourceOf(publishedRow,
                            key),
                    assignmentCounts.getOrDefault(roleKey, 0),
                    pending == null ? null : pending.id()));
        }
        // Ô chủ thể: mọi đường gán còn hạn qua role published.
        Map<String, List<RbacFeatureAccessService.Via>> vias =
                new TreeMap<>();
        Map<String, String> directEffects = new LinkedHashMap<>();
        for (AssignmentView assignment : assignments) {
            RoleRow role = published.get(assignment.roleKey());
            if (role == null || role.definition().grants() == null) {
                continue;
            }
            List<RbacFeatureAccessService.Via> matched =
                    new ArrayList<>();
            for (Grant grant : role.definition().grants()) {
                if (RbacDecisionEngine.permissionMatches(
                        grant.permission(), key)) {
                    matched.add(
                            new RbacFeatureAccessService.Via(
                                    assignment.roleKey(),
                                    assignment.id(), grant.effect(),
                                    grant.permission(),
                                    grant.scope(),
                                    assignment.scope(),
                                    assignment.expiresAt(),
                                    assignment.reason()));
                }
            }
            if (matched.isEmpty()) {
                continue;
            }
            String subjectKey = assignment.subjectType() + "\0"
                    + assignment.subjectId();
            vias.computeIfAbsent(subjectKey, k -> new ArrayList<>())
                    .addAll(matched);
            if (assignment.scope().tenantScope()
                    && featDenyRoleKey.equals(
                            assignment.roleKey())) {
                directEffects.put(subjectKey, "deny");
            } else if (assignment.scope().tenantScope()
                    && featRoleKey.equals(assignment.roleKey())) {
                directEffects.putIfAbsent(subjectKey, "allow");
            }
        }
        List<SubjectCell> groupCells = new ArrayList<>();
        List<SubjectCell> userCells = new ArrayList<>();
        for (Map.Entry<String,
                List<RbacFeatureAccessService.Via>> entry
                : vias.entrySet()) {
            String[] parts = entry.getKey().split("\0", 2);
            String detailed = RbacFeatureAccessService
                    .subjectEffect(entry.getValue(), key);
            Instant expiresAt = entry.getValue().stream()
                    .map(RbacFeatureAccessService.Via::expiresAt)
                    .filter(java.util.Objects::nonNull)
                    .min(Comparator.naturalOrder()).orElse(null);
            SubjectCell cell = new SubjectCell(parts[0], parts[1],
                    RbacFeatureAccessService.plainEffect(detailed),
                    detailed,
                    directEffects.getOrDefault(entry.getKey(),
                            "none"),
                    entry.getValue().stream()
                            .map(RbacFeatureAccessService.Via
                                    ::roleKey)
                            .distinct().sorted().toList(),
                    expiresAt);
            if (RbacModels.SUBJECT_GROUP.equals(parts[0])) {
                groupCells.add(cell);
            } else {
                userCells.add(cell);
            }
        }
        Comparator<SubjectCell> bySubject = Comparator
                .comparing(SubjectCell::subjectId);
        groupCells.sort(bySubject);
        userCells.sort(bySubject);
        return new Row(key, def.module(), feature, action,
                def.description(), def.sensitive(), featRoleKey,
                featDenyRoleKey, List.copyOf(roleCells),
                List.copyOf(groupCells), List.copyOf(userCells),
                List.copyOf(pendingSubjects));
    }

    private static String featureOf(String key) {
        int cut = key.lastIndexOf(':');
        return cut < 0 ? key : key.substring(0, cut);
    }

    private static boolean matchesFilter(MatrixQuery filter,
                                         PermissionDef def,
                                         String feature) {
        if (filter.module() != null && !filter.module().isBlank()
                && !def.module().equals(filter.module().trim())) {
            return false;
        }
        if (filter.feature() != null && !filter.feature().isBlank()
                && !feature.equals(filter.feature().trim())) {
            return false;
        }
        if (filter.sensitiveOnly() && !def.sensitive()) {
            return false;
        }
        if (filter.q() != null && !filter.q().isBlank()) {
            String needle = filter.q().trim().toLowerCase();
            return def.key().toLowerCase().contains(needle)
                    || def.description() != null
                            && def.description().toLowerCase()
                                    .contains(needle);
        }
        return true;
    }

    private static boolean matchesEffect(String effect, Row row) {
        if (effect == null || effect.isBlank()) {
            return true;
        }
        boolean anyAllow = row.roleCells().stream().anyMatch(
                cell -> "allow".equals(cell.effect()))
                || row.groupCells().stream().anyMatch(
                        cell -> "allow".equals(cell.effect()))
                || row.userCells().stream().anyMatch(
                        cell -> "allow".equals(cell.effect()));
        boolean anyDeny = row.roleCells().stream().anyMatch(
                cell -> "deny".equals(cell.effect()))
                || row.groupCells().stream().anyMatch(
                        cell -> "deny".equals(cell.effect()))
                || row.userCells().stream().anyMatch(
                        cell -> "deny".equals(cell.effect()));
        return switch (effect) {
            case "allow" -> anyAllow;
            case "deny" -> anyDeny;
            default -> !anyAllow && !anyDeny;
        };
    }

    // ---- ghi theo ô ---------------------------------------------------

    /** Lô ô có chạm permission/role nhạy cảm (cần step-up). */
    @Transactional(readOnly = true)
    public boolean requiresStepUp(String tenantId,
                                  CellsRequest request) {
        for (Map.Entry<String, ChangesRequest> entry
                : groupCells(request).entrySet()) {
            if (featureService.requiresStepUp(tenantId,
                    entry.getKey(), entry.getValue())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Áp lô ô trong một transaction: kiểm tra mọi hàng trước,
     * rồi áp từng hàng qua đường feature-centric. Phần nhạy cảm
     * chờ duyệt hai người nằm ở pending của từng hàng, phần còn
     * lại áp ngay; lỗi bất kỳ rollback toàn lô.
     */
    @Transactional
    public CellsResult applyCells(String tenantId, String actor,
                                  Set<String> actorGroups,
                                  CellsRequest request) {
        Map<String, ChangesRequest> grouped = groupCells(request);
        for (Map.Entry<String, ChangesRequest> entry
                : grouped.entrySet()) {
            featureService.validateChanges(tenantId, actor,
                    actorGroups, entry.getKey(), entry.getValue());
        }
        List<ChangesResult> results = new ArrayList<>();
        int applied = 0;
        int pending = 0;
        for (Map.Entry<String, ChangesRequest> entry
                : grouped.entrySet()) {
            ChangesResult result = featureService.changes(tenantId,
                    actor, actorGroups, entry.getKey(),
                    entry.getValue());
            results.add(result);
            applied += result.applied().size();
            pending += result.pendingApprovals().size();
        }
        audit(tenantId, actor, "cells=" + request.cells().size()
                + " permissions=" + grouped.keySet()
                + " applied=" + applied + " pending=" + pending
                + (request.reason() == null ? ""
                        : " reason=" + request.reason().trim()));
        return new CellsResult(List.copyOf(results), applied,
                pending);
    }

    private Map<String, ChangesRequest> groupCells(
            CellsRequest request) {
        if (request == null || request.cells() == null
                || request.cells().isEmpty()) {
            throw RbacException.invalid("cells bắt buộc");
        }
        if (request.cells().size() > MAX_CELLS) {
            throw RbacException.invalid(
                    "Tối đa " + MAX_CELLS + " ô mỗi lô");
        }
        Map<String, List<RoleChange>> roleChanges =
                new LinkedHashMap<>();
        Map<String, List<SubjectChange>> subjectChanges =
                new LinkedHashMap<>();
        Set<String> seen = new LinkedHashSet<>();
        for (CellChange cell : request.cells()) {
            if (cell == null || cell.permission() == null
                    || !registry.isRegistered(
                            cell.permission().trim())) {
                throw RbacException.invalid(
                        "permission của ô chưa đăng ký");
            }
            String permission = cell.permission().trim();
            String effect = cell.effect();
            if (!"allow".equals(effect) && !"deny".equals(effect)
                    && !"none".equals(effect)) {
                throw RbacException.invalid(
                        "effect của ô phải là allow, deny hoặc none");
            }
            boolean roleCell = cell.roleKey() != null
                    && !cell.roleKey().isBlank();
            boolean subjectCell = cell.subjectType() != null
                    && !cell.subjectType().isBlank();
            if (roleCell == subjectCell) {
                throw RbacException.invalid(
                        "Mỗi ô đúng một role hoặc một chủ thể");
            }
            String cellKey = permission + "\0" + (roleCell
                    ? "role\0" + cell.roleKey().trim()
                    : cell.subjectType() + "\0"
                            + (cell.subjectId() == null ? ""
                                    : cell.subjectId().trim()));
            if (!seen.add(cellKey)) {
                throw RbacException.invalid("cells trùng ô");
            }
            if (roleCell) {
                roleChanges.computeIfAbsent(permission,
                        k -> new ArrayList<>())
                        .add(new RoleChange(cell.roleKey().trim(),
                                effect));
            } else {
                subjectChanges.computeIfAbsent(permission,
                        k -> new ArrayList<>())
                        .add(new SubjectChange(cell.subjectType(),
                                cell.subjectId(), null, null, null,
                                effect));
            }
        }
        Map<String, ChangesRequest> grouped = new LinkedHashMap<>();
        Set<String> permissions = new LinkedHashSet<>();
        permissions.addAll(roleChanges.keySet());
        permissions.addAll(subjectChanges.keySet());
        for (String permission : permissions) {
            grouped.put(permission, new ChangesRequest(
                    request.reason(), request.expiresAt(),
                    roleChanges.getOrDefault(permission, List.of()),
                    subjectChanges.getOrDefault(permission,
                            List.of())));
        }
        return grouped;
    }

    private void audit(String tenantId, String actor,
                       String detail) {
        // Audit đi qua feature service để không tăng cạnh
        // security->audit (ratchet kiến trúc).
        featureService.auditMatrixChange(tenantId, actor, detail);
    }
}
