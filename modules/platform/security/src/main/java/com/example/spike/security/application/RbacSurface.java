package com.example.spike.security.application;

import com.example.spike.security.api.RbacModels;

/**
 * Bề mặt enforce RBAC (lát 2, own-decision): thứ tự bật enforce
 * Hub → Design → Work → Inspect, mỗi bề mặt một cờ cấu hình
 * {@code spike.rbac.enforce.<key>} fail-closed. Khoá bề mặt cũng
 * là scope gán role hệ thống ({@code surface:<key>}) để mapping
 * group cũ chỉ mở đúng bề mặt group đó vốn mở.
 */
public enum RbacSurface {

    HUB("hub"),
    DESIGN("design"),
    WORK("work"),
    INSPECT("inspect");

    private final String key;

    RbacSurface(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }

    /** Scope đường yêu cầu của bề mặt này. */
    public RbacModels.Scope scope() {
        return new RbacModels.Scope("surface", key);
    }
}
