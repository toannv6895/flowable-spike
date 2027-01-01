package com.example.spike.recordstore.application;

import java.util.List;

import org.springframework.stereotype.Component;

import com.example.spike.security.api.PermissionContribution;
import com.example.spike.security.api.RbacModels.PermissionDef;

/**
 * Permission marketplace đăng ký vào registry RBAC dùng chung
 * (module:resource:action), thay kiểm tra group literal: xem catalog,
 * xem trước diff, cài/nâng cấp/hoàn tác là ba quyền riêng để designer
 * xem trước được nhưng không cài, auditor/reader chỉ xem.
 */
@Component
public class MarketplacePermissions
        implements PermissionContribution {

    public static final String VIEW = "marketplace:template:view";
    public static final String PREVIEW =
            "marketplace:template:preview";
    public static final String INSTALL =
            "marketplace:template:install";

    @Override
    public List<PermissionDef> permissions() {
        return List.of(
                new PermissionDef(VIEW, "Xem mẫu có sẵn"),
                new PermissionDef(PREVIEW,
                        "Xem trước cài mẫu có sẵn"),
                new PermissionDef(INSTALL,
                        "Cài, nâng cấp, hoàn tác mẫu có sẵn"));
    }
}
