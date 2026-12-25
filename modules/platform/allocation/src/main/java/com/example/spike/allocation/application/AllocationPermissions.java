package com.example.spike.allocation.application;

import java.util.List;

import org.springframework.stereotype.Component;

import com.example.spike.security.api.PermissionContribution;
import com.example.spike.security.api.RbacModels.PermissionDef;

/** Đăng ký permission allocation vào registry RBAC (ADR-0014). */
@Component
public class AllocationPermissions implements PermissionContribution {

    public static final String POOL_VIEW = "allocation:pool:view";
    public static final String POOL_UPDATE = "allocation:pool:update";
    public static final String RESERVATION_VIEW =
            "allocation:reservation:view";
    public static final String RESERVATION_CREATE =
            "allocation:reservation:create";
    public static final String RESERVATION_UPDATE =
            "allocation:reservation:update";
    public static final String MATCHING_VIEW = "allocation:matching:view";
    public static final String MATCHING_CREATE =
            "allocation:matching:create";
    public static final String MATCHING_UPDATE =
            "allocation:matching:update";

    @Override
    public List<PermissionDef> permissions() {
        return List.of(
                new PermissionDef(POOL_VIEW, "Xem pool phân bổ"),
                new PermissionDef(POOL_UPDATE, "Quản trị pool phân bổ"),
                new PermissionDef(RESERVATION_VIEW, "Xem giữ chỗ"),
                new PermissionDef(RESERVATION_CREATE, "Tạo giữ chỗ"),
                new PermissionDef(RESERVATION_UPDATE,
                        "Tiêu thụ/giải phóng giữ chỗ"),
                new PermissionDef(MATCHING_VIEW, "Xem cấn trừ"),
                new PermissionDef(MATCHING_CREATE, "Tạo cấn trừ"),
                new PermissionDef(MATCHING_UPDATE, "Đảo cấn trừ"));
    }
}
