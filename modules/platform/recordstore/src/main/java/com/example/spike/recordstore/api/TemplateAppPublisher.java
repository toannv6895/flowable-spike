package com.example.spike.recordstore.api;

import java.util.List;
import java.util.Map;

/**
 * Cổng cài vỏ ứng dụng của gói (marketplace): menu/menu con +
 * placeholder Trang mẫu chi tiết + access + persona mẫu vào
 * Workspace App đích. Chỉ menu/menu con, lá menu trỏ Trang mẫu hoặc
 * placeholder; không target loại khác. Hợp nhất theo id node của
 * gói: node người dùng tự thêm ngoài gói được giữ nguyên khi nâng
 * cấp, node của gói chỉ thay khi installer chứng minh chưa tuỳ biến
 * (hash sổ hạng mục) và gọi với {@code upgrade=true}.
 */
public interface TemplateAppPublisher {

    enum State {
        CREATE, ALREADY_INSTALLED, CONFLICT
    }

    /**
     * Vỏ ứng dụng đóng gói: {@code appShellJson} là app.json đã đổi
     * tên theo hậu tố nhân bản (menu/placeholders/access),
     * {@code personasJson} là personas.json tương ứng.
     */
    record AppShell(String workspaceKey, String workspaceName,
                    String appKey, String appName,
                    Map<String, String> labels, String appShellJson,
                    String personasJson, List<String> personaKeys) {

        public AppShell {
            labels = labels == null ? Map.of() : Map.copyOf(labels);
            personaKeys = personaKeys == null ? List.of()
                    : List.copyOf(personaKeys);
        }
    }

    State state(String tenantId, AppShell shell);

    /** Hash vỏ ứng dụng hiện tại của gói trong tenant, null nếu chưa. */
    String currentHash(String tenantId, AppShell shell);

    /** Hash canonical của nội dung đóng gói, khớp currentHash. */
    default String hashOf(String contentJson) {
        return null;
    }

    State publish(String tenantId, String actor, AppShell shell,
                  boolean upgrade);
}
