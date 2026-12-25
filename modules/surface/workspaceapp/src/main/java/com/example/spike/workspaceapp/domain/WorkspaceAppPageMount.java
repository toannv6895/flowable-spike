package com.example.spike.workspaceapp.domain;

import java.util.List;

/**
 * One page mounted into a Workspace App: the page definition key plus its own
 * runtime url segment, menu label (vi/en), menu order and group
 * restriction (empty = every user who can see the app).
 *
 * <p>Additive fields: menu icon (registry name), menu group label
 * (vi/en, both null = ungrouped) and hidden (removed from the menu only;
 * hidden is presentation, never a permission — deep links still resolve
 * by access).
 */
public record WorkspaceAppPageMount(String pageKey, String urlSegment, String labelVi,
                               String labelEn, int order, List<String> accessPermissions,
                               String icon, String menuGroupVi, String menuGroupEn,
                               boolean hidden, WorkspaceAppAccess access) {

    public static final String DEFAULT_ICON = "layout";

    public WorkspaceAppPageMount {
        // access là nguồn sự thật khi có mặt; accessPermissions legacy
        // suy ra từ chủ thể group để rollback bản cũ giữ nguyên quyền.
        // access vắng (dữ liệu cũ / constructor cũ) suy ngược từ legacy.
        if (access == null) {
            List<WorkspaceAppAccess.Subject> subjects =
                    (accessPermissions == null ? List.<String>of()
                            : accessPermissions).stream()
                            .map(id -> new WorkspaceAppAccess.Subject(
                                    WorkspaceAppAccess.SUBJECT_GROUP, id))
                            .toList();
            access = subjects.isEmpty() ? WorkspaceAppAccess.INHERIT
                    : new WorkspaceAppAccess(
                            WorkspaceAppAccess.MODE_RESTRICTED, subjects,
                            List.of(), List.of());
        }
        accessPermissions = access.legacyGroups();
        if (icon == null || icon.isBlank()) {
            icon = DEFAULT_ICON;
        }
        if (menuGroupVi != null && menuGroupVi.isBlank()) {
            menuGroupVi = null;
        }
        if (menuGroupEn != null && menuGroupEn.isBlank()) {
            menuGroupEn = null;
        }
        if (menuGroupVi == null && menuGroupEn == null) {
            menuGroupEn = null;
        } else if (menuGroupVi == null) {
            menuGroupVi = menuGroupEn;
        } else if (menuGroupEn == null) {
            menuGroupEn = menuGroupVi;
        }
    }

    /** Constructor cũ: icon layout, không nhóm, không ẩn. */
    public WorkspaceAppPageMount(String pageKey, String urlSegment, String labelVi,
                                 String labelEn, int order,
                                 List<String> accessPermissions) {
        this(pageKey, urlSegment, labelVi, labelEn, order, accessPermissions,
                DEFAULT_ICON, null, null, false, null);
    }

    /** Constructor trước access object: quyền suy từ legacy. */
    public WorkspaceAppPageMount(String pageKey, String urlSegment, String labelVi,
                                 String labelEn, int order,
                                 List<String> accessPermissions,
                                 String icon, String menuGroupVi,
                                 String menuGroupEn, boolean hidden) {
        this(pageKey, urlSegment, labelVi, labelEn, order, accessPermissions,
                icon, menuGroupVi, menuGroupEn, hidden, null);
    }

    public boolean hasMenuGroup() {
        return menuGroupVi != null;
    }
}
