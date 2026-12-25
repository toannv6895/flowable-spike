package com.example.spike.design.application;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.example.spike.design.api.WorkspaceAppConfigPort;
import com.example.spike.recordstore.api.TemplateContentHash;
import com.example.spike.recordstore.api.TemplateAppPublisher;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Adapter cài vỏ ứng dụng của gói: bảo đảm workspace/app tồn tại
 * trong Design registry rồi hợp nhất menu/menu con + placeholder +
 * access + persona vào cấu hình Workspace App qua port. Node người
 * dùng tự thêm ngoài gói được giữ nguyên ở tầng Workspace App.
 */
@Component
public class TemplateAppPublisherAdapter
        implements TemplateAppPublisher {

    private final DesignRegistryService registry;
    private final ObjectProvider<WorkspaceAppConfigPort> workspaceApps;
    private final ObjectMapper mapper = new ObjectMapper();

    public TemplateAppPublisherAdapter(
            DesignRegistryService registry,
            ObjectProvider<WorkspaceAppConfigPort> workspaceApps) {
        this.registry = registry;
        this.workspaceApps = workspaceApps;
    }

    @Override
    public State state(String tenantId, AppShell shell) {
        WorkspaceAppConfigPort port = workspaceApps.getIfAvailable();
        if (port == null) {
            return State.CONFLICT;
        }
        return parseState(port.templateAppState(tenantId,
                shell.appKey(), shell.appShellJson(),
                shell.personasJson()));
    }

    @Override
    public String currentHash(String tenantId, AppShell shell) {
        WorkspaceAppConfigPort port = workspaceApps.getIfAvailable();
        return port == null ? null
                : port.templateAppHash(tenantId, shell.appKey());
    }

    @Override
    public String hashOf(String contentJson) {
        return TemplateContentHash.of(contentJson);
    }

    @Override
    public State publish(String tenantId, String actor, AppShell shell,
                         boolean upgrade) {
        WorkspaceAppConfigPort port = workspaceApps.getIfAvailable();
        if (port == null) {
            throw new IllegalStateException(
                    "Workspace App chưa sẵn sàng");
        }
        registry.ensureWorkspaceApp(tenantId, shell.workspaceKey(),
                shell.workspaceName(), shell.appKey(), shell.appName(),
                actor);
        return parseState(port.applyTemplateApp(tenantId, actor,
                shell.workspaceKey(), shell.appKey(),
                shell.appShellJson(), shell.personasJson(), upgrade));
    }

    private static State parseState(String value) {
        if (value == null) {
            return State.CONFLICT;
        }
        try {
            return State.valueOf(value);
        } catch (IllegalArgumentException e) {
            return State.CONFLICT;
        }
    }

    /** Nội dung sổ hạng mục khớp installer (appShell + personas). */
    String ledgerContent(AppShell shell) {
        ObjectNode node = mapper.createObjectNode();
        node.set("appShell", mapper.readTree(shell.appShellJson()));
        node.set("personas", mapper.readTree(shell.personasJson()));
        return mapper.writeValueAsString(node);
    }
}
