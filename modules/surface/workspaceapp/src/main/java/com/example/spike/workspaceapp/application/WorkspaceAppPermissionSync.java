package com.example.spike.workspaceapp.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataAccessErrorCodes;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.FieldAccess;
import com.example.spike.recordstore.api.ManagedDataGrantSync;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.security.api.RbacAccess;
import com.example.spike.security.api.RbacModels;
import com.example.spike.workspaceapp.domain.ErrorCodes;
import com.example.spike.workspaceapp.domain.WorkspaceAppAccess;
import com.example.spike.workspaceapp.domain.WorkspaceAppException;
import com.example.spike.workspaceapp.domain.WorkspaceAppPageMount;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Đồng bộ Permissions khi lưu Workspace App, trong cùng transaction
 * với lần lưu: materialize role/gán RBAC managed cho chủ thể
 * user/group (nguồn {@code workspace-app:<appKey>[:<pageKey>]}),
 * gỡ managed cũ không còn khai báo (kể cả trang đã gỡ mount), và
 * đồng bộ rowAccess thành grant managed trong chính sách dữ liệu
 * published. Chủ thể role không materialize — đánh giá động qua gán
 * của role đó lúc runtime.
 *
 * <p>Thiếu cổng đồng bộ khi cấu hình thật sự cần (có chủ thể
 * user/group hoặc rowAccess, ở bản cũ hay bản mới) là lỗi rõ làm
 * lần lưu thất bại, không lưu lặng như thể đã đồng bộ. Cấu hình
 * inherit thuần tuý không cần cổng nào.
 */
@Component
public class WorkspaceAppPermissionSync {

    private RbacAccess rbac;
    private ManagedDataGrantSync dataGrants;

    @Autowired(required = false)
    void setRbac(RbacAccess rbac) {
        this.rbac = rbac;
    }

    @Autowired(required = false)
    void setDataGrants(ManagedDataGrantSync dataGrants) {
        this.dataGrants = dataGrants;
    }

    /** Nguồn managed của cấp app / cấp trang. */
    public static String source(String appKey, String pageKey) {
        return pageKey == null ? "workspace-app:" + appKey
                : "workspace-app:" + appKey + ":" + pageKey;
    }

    /** Khoá role managed ổn định, không va chạm giữa app/trang. */
    public static String managedRoleKey(String appKey, String pageKey) {
        String base = pageKey == null ? appKey : appKey + "-" + pageKey;
        String slug = base.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        if (slug.isEmpty() || !Character.isLetter(slug.charAt(0))) {
            slug = "app-" + slug;
        }
        String hash = sha256(appKey + "\0"
                + (pageKey == null ? "" : pageKey)).substring(0, 8);
        String prefix = "wsapp-";
        int maxSlug = 64 - prefix.length() - 1 - hash.length();
        if (slug.length() > maxSlug) {
            slug = slug.substring(0, maxSlug).replaceAll("-+$", "");
        }
        return prefix + slug + "-" + hash;
    }

    public void sync(String tenantId, String appKey, String actorUser,
                     Set<String> actorGroups,
                     WorkspaceAppAccess oldAccess,
                     List<WorkspaceAppPageMount> oldPages,
                     WorkspaceAppAccess newAccess,
                     List<WorkspaceAppPageMount> newPages) {
        syncRbac(tenantId, appKey, actorUser, oldAccess, oldPages,
                newAccess, newPages);
        syncRowAccess(tenantId, appKey, actorUser, actorGroups,
                oldAccess, oldPages, newAccess, newPages);
    }

    // --- RBAC managed role/assignment ---

    private void syncRbac(String tenantId, String appKey,
                          String actorUser,
                          WorkspaceAppAccess oldAccess,
                          List<WorkspaceAppPageMount> oldPages,
                          WorkspaceAppAccess newAccess,
                          List<WorkspaceAppPageMount> newPages) {
        boolean needed = hasSyncSubjects(newAccess)
                || hasSyncSubjects(oldAccess)
                || newPages.stream().anyMatch(
                        m -> hasSyncSubjects(m.access()))
                || oldPages.stream().anyMatch(
                        m -> hasSyncSubjects(m.access()));
        if (!needed) {
            return;
        }
        if (rbac == null) {
            throw new WorkspaceAppException(ErrorCodes.FORBIDDEN, 403,
                    "RBAC sync is not available; access subjects "
                            + "cannot be materialized");
        }
        rbac.syncManagedAccess(tenantId, actorUser,
                new RbacAccess.ManagedAccessSync(source(appKey, null),
                        managedRoleKey(appKey, null),
                        "Workspace App " + appKey,
                        List.of(new RbacModels.Grant(
                                WorkspaceAppPermissions.APP_VIEW,
                                RbacModels.EFFECT_ALLOW,
                                new RbacModels.Scope("app", appKey))),
                        managedSubjects(newAccess),
                        assignmentScopes(newAccess,
                                new RbacModels.Scope("app", appKey))));
        Set<String> newPageKeys = new java.util.HashSet<>();
        for (WorkspaceAppPageMount mount : newPages) {
            newPageKeys.add(mount.pageKey());
            syncPageRbac(tenantId, appKey, actorUser, mount,
                    mount.access());
        }
        for (WorkspaceAppPageMount mount : oldPages) {
            if (!newPageKeys.contains(mount.pageKey())
                    && hasSyncSubjects(mount.access())) {
                // Trang đã gỡ mount: gỡ gán managed của nguồn đó.
                syncPageRbac(tenantId, appKey, actorUser, mount,
                        WorkspaceAppAccess.INHERIT);
            }
        }
    }

    private void syncPageRbac(String tenantId, String appKey,
                              String actorUser,
                              WorkspaceAppPageMount mount,
                              WorkspaceAppAccess access) {
        RbacModels.Scope pageScope = new RbacModels.Scope("page",
                appKey + "/" + mount.pageKey());
        rbac.syncManagedAccess(tenantId, actorUser,
                new RbacAccess.ManagedAccessSync(
                        source(appKey, mount.pageKey()),
                        managedRoleKey(appKey, mount.pageKey()),
                        "Workspace App " + appKey + " / "
                                + mount.pageKey(),
                        List.of(new RbacModels.Grant(
                                WorkspaceAppPermissions.PAGE_VIEW,
                                RbacModels.EFFECT_ALLOW, pageScope)),
                        managedSubjects(access),
                        assignmentScopes(access, pageScope)));
    }

    private static boolean hasSyncSubjects(WorkspaceAppAccess access) {
        return access != null && !access.syncSubjects().isEmpty();
    }

    private static List<RbacAccess.ManagedSubject> managedSubjects(
            WorkspaceAppAccess access) {
        if (access == null || !access.restricted()) {
            return List.of();
        }
        return access.syncSubjects().stream()
                .map(s -> new RbacAccess.ManagedSubject(s.type(), s.id()))
                .toList();
    }

    private static List<RbacModels.Scope> assignmentScopes(
            WorkspaceAppAccess access, RbacModels.Scope fallback) {
        if (access == null || access.scopes().isEmpty()) {
            return List.of(fallback);
        }
        return access.scopes().stream().map(scope ->
                "tenant".equals(scope.type()) ? RbacModels.Scope.tenant()
                        : new RbacModels.Scope(scope.type(), scope.key()))
                .toList();
    }

    // --- rowAccess -> DataAccessPolicy published ---

    private void syncRowAccess(String tenantId, String appKey,
                               String actorUser,
                               Set<String> actorGroups,
                               WorkspaceAppAccess oldAccess,
                               List<WorkspaceAppPageMount> oldPages,
                               WorkspaceAppAccess newAccess,
                               List<WorkspaceAppPageMount> newPages) {
        boolean needed = hasRowAccess(newAccess) || hasRowAccess(oldAccess)
                || newPages.stream().anyMatch(
                        m -> hasRowAccess(m.access()))
                || oldPages.stream().anyMatch(
                        m -> hasRowAccess(m.access()));
        if (!needed) {
            return;
        }
        if (dataGrants == null) {
            throw new WorkspaceAppException(ErrorCodes.FORBIDDEN, 403,
                    "Data policy sync is not available; rowAccess "
                            + "cannot be materialized");
        }
        Map<String, List<DataGrant>> desired = new LinkedHashMap<>();
        desired.put(source(appKey, null),
                rowGrants(source(appKey, null), newAccess));
        Set<String> newPageKeys = new java.util.HashSet<>();
        for (WorkspaceAppPageMount mount : newPages) {
            newPageKeys.add(mount.pageKey());
            desired.put(source(appKey, mount.pageKey()), rowGrants(
                    source(appKey, mount.pageKey()), mount.access()));
        }
        for (WorkspaceAppPageMount mount : oldPages) {
            if (!newPageKeys.contains(mount.pageKey())) {
                desired.put(source(appKey, mount.pageKey()), List.of());
            }
        }
        String actor = actorUser == null || actorUser.isBlank()
                ? "system" : actorUser;
        try {
            dataGrants.syncManagedGrants(new ActorContext(tenantId,
                    actor, actorGroups == null ? Set.of() : actorGroups,
                    ActorContext.Source.UI), desired);
        } catch (RecordStoreException e) {
            int status = DataAccessErrorCodes.DATA_ACCESS_DENIED.equals(
                    e.errorCode()) ? 403 : 400;
            throw new WorkspaceAppException(e.errorCode(), status,
                    e.getMessage());
        }
    }

    private static boolean hasRowAccess(WorkspaceAppAccess access) {
        return access != null && access.hasRowAccess();
    }

    /**
     * Grant hàng cho từng chủ thể × rowAccess. Trường mặc định READ
     * (rowAccess chỉ khai thao tác + predicate hàng; quyền trường
     * chi tiết vẫn thuộc chính sách dữ liệu của admin qua grant
     * riêng). Chủ thể role thành TENANT_ROLE theo khoá role.
     */
    private static List<DataGrant> rowGrants(String source,
                                             WorkspaceAppAccess access) {
        if (!hasRowAccess(access)) {
            return List.of();
        }
        List<DataGrant> grants = new ArrayList<>();
        for (WorkspaceAppAccess.Subject subject : access.subjects()) {
            DataGrant.SubjectKind kind = switch (subject.type()) {
                case WorkspaceAppAccess.SUBJECT_USER ->
                        DataGrant.SubjectKind.USER;
                case WorkspaceAppAccess.SUBJECT_GROUP ->
                        DataGrant.SubjectKind.GROUP;
                default -> DataGrant.SubjectKind.TENANT_ROLE;
            };
            for (WorkspaceAppAccess.RowAccess row : access.rowAccess()) {
                Set<Operation> operations = new java.util.LinkedHashSet<>();
                row.operations().forEach(op -> operations.add(
                        Operation.valueOf(op.toUpperCase(Locale.ROOT))));
                grants.add(new DataGrant(kind, subject.id(),
                        row.typeKey(), operations, row.predicate(),
                        FieldAccess.READ, Map.of(), Set.of(), source));
            }
        }
        return grants;
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256").digest(
                            value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
