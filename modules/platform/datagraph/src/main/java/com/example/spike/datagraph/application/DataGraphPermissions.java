package com.example.spike.datagraph.application;

import java.util.List;

import org.springframework.stereotype.Component;

import com.example.spike.security.api.PermissionContribution;
import com.example.spike.security.api.RbacModels.PermissionDef;

/**
 * Đăng ký permission datagraph vào RBAC registry:
 * {@code datagraph:graph:view|create|update|publish} và
 * {@code datagraph:node:view-sensitive} (mở mask node restricted).
 * Publish là hành động nhạy cảm theo luật registry.
 */
@Component
public class DataGraphPermissions implements PermissionContribution {

    public static final String VIEW = "datagraph:graph:view";
    public static final String CREATE = "datagraph:graph:create";
    public static final String UPDATE = "datagraph:graph:update";
    public static final String PUBLISH = "datagraph:graph:publish";
    public static final String VIEW_SENSITIVE =
            "datagraph:node:view-sensitive";

    @Override
    public List<PermissionDef> permissions() {
        return List.of(
                new PermissionDef(VIEW, "Xem graph dữ liệu"),
                new PermissionDef(CREATE, "Tạo graph dữ liệu"),
                new PermissionDef(UPDATE,
                        "Sửa node/version graph dữ liệu"),
                new PermissionDef(PUBLISH,
                        "Phát hành version graph dữ liệu"),
                new PermissionDef(VIEW_SENSITIVE,
                        "Xem node graph nhạy cảm", true));
    }
}
