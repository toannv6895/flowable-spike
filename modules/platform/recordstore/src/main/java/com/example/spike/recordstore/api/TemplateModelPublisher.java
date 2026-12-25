package com.example.spike.recordstore.api;

import java.util.Map;

/**
 * Cổng publish model đóng gói của template (marketplace): định nghĩa
 * snapshot của module sở hữu (BPMN/CMMN/DMN/Report/Data Object/Data
 * Dictionary/Master Data/Service Registry/SLA/Notification/Query/
 * Action/Dashboard) deploy qua đúng validator + kho của module đó ở
 * bề mặt Design, theo thứ tự phụ thuộc app-package. Không ghi đè
 * lặng: trùng mã khác nội dung là {@link State#CONFLICT} trừ khi
 * installer đã chứng minh hạng mục chưa bị tuỳ biến sau khi cài
 * (hash sổ hạng mục) và gọi {@link #publish} với {@code upgrade=true}.
 */
public interface TemplateModelPublisher {

    enum State {
        CREATE, ALREADY_INSTALLED, CONFLICT
    }

    /**
     * Một model đóng gói. {@code definitionJson} là snapshot của
     * module sở hữu; {@code workspaceKey}/{@code appKey} là app đích
     * của gói để đăng ký model vào đúng ứng dụng (null = không gắn).
     */
    record Model(String modelType, String key,
                 Map<String, String> labels, String definitionJson,
                 String workspaceKey, String workspaceName,
                 String appKey, String appName) {

        public Model {
            labels = labels == null ? Map.of() : Map.copyOf(labels);
        }

        public boolean hasWorkspaceApp() {
            return workspaceKey != null && !workspaceKey.isBlank()
                    && appKey != null && !appKey.isBlank();
        }
    }

    /** Trạng thái so với tenant đích, không ghi. */
    State state(String tenantId, Model model);

    /** Hash nội dung hiện tại trong tenant, null khi chưa có. */
    String currentHash(String tenantId, Model model);

    /**
     * Publish qua module sở hữu. {@code upgrade=false}: trùng mã
     * khác nội dung trả CONFLICT, không ghi. {@code upgrade=true}:
     * chỉ installer gọi sau khi kiểm hash chưa tuỳ biến (nâng cấp /
     * rollback), publish nội dung mới thành version mới.
     */
    /** Hash canonical của nội dung đóng gói, khớp currentHash. */
    default String hashOf(String contentJson) {
        return null;
    }

    State publish(String tenantId, String actor, Model model,
                  boolean upgrade);
}
