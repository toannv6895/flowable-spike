package com.example.spike.design.api;

import java.util.Map;

import tools.jackson.databind.JsonNode;

/**
 * Driven port (step 6b B5): workspace-app config snapshot/restore
 * app-package deploy calls, implemented by workspaceapp.
 * Consumer modules are allowlisted in ArchitectureRatchetTest
 * (design, workspaceapp).
 */
public interface WorkspaceAppConfigPort {

    Map<String, Object> snapshot(String tenantId, String appKey);

    void restoreSnapshot(String tenantId, String appKey,
                         JsonNode snapshot);

    /**
     * Gắn một Trang mẫu của gói template vào Workspace App đích
     * (idempotent, không ghi đè cấu hình người dùng đã sửa).
     * Mặc định no-op cho fake/test cũ.
     */
    default void ensurePageMount(String tenantId, String appKey,
                                 String pageKey,
                                 Map<String, String> labels) {
    }

    /**
     * Trạng thái vỏ ứng dụng của gói template trong tenant:
     * CREATE / ALREADY_INSTALLED / CONFLICT (đã tuỳ biến hoặc khác
     * nội dung). Mặc định CONFLICT cho fake/test cũ (fail-closed).
     */
    default String templateAppState(String tenantId, String appKey,
                                    String appShellJson,
                                    String personasJson) {
        return "CONFLICT";
    }

    /** Hash vỏ ứng dụng của gói đã cài, null khi chưa cài. */
    default String templateAppHash(String tenantId, String appKey) {
        return null;
    }

    /**
     * Hợp nhất menu/menu con + placeholder + access + persona của
     * gói vào cấu hình ứng dụng. Node người dùng tự thêm ngoài gói
     * được giữ nguyên; chỉ thay node của gói khi {@code upgrade}
     * (installer đã chứng minh chưa tuỳ biến).
     */
    default String applyTemplateApp(String tenantId, String actor,
                                    String workspaceKey, String appKey,
                                    String appShellJson,
                                    String personasJson,
                                    boolean upgrade) {
        return "CONFLICT";
    }
}
