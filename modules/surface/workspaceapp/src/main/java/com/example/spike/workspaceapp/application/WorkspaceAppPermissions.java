package com.example.spike.workspaceapp.application;

import java.util.List;

import com.example.spike.security.api.PermissionContribution;
import com.example.spike.security.api.RbacModels.PermissionDef;
import org.springframework.stereotype.Component;

/**
 * Đăng ký permission bề mặt Workspace App vào registry RBAC: xem
 * ứng dụng / nhóm menu / trang đã gắn, quyết định theo đường scope
 * tenant &gt; app &gt; menu &gt; page (xem
 * {@link WorkspaceAppAccessPolicy}).
 */
@Component
public class WorkspaceAppPermissions implements PermissionContribution {

    public static final String APP_VIEW = "workspace:app:view";
    public static final String MENU_VIEW = "workspace:menu:view";
    public static final String PAGE_VIEW = "workspace:page:view";

    @Override
    public List<PermissionDef> permissions() {
        return List.of(
                new PermissionDef(APP_VIEW, "Xem ứng dụng Workspace"),
                new PermissionDef(MENU_VIEW,
                        "Xem nhóm menu Workspace App"),
                new PermissionDef(PAGE_VIEW,
                        "Xem trang Workspace App"));
    }
}
