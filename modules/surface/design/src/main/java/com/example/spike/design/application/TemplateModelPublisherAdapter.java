package com.example.spike.design.application;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.example.spike.design.api.AppPackages;
import com.example.spike.recordstore.api.TemplateContentHash;
import com.example.spike.recordstore.api.TemplateModelPublisher;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Adapter publish model đóng gói của marketplace ở bề mặt Design:
 * deploy qua snapshot/deploy của app-package (module sở hữu tự
 * validate + version hoá), đăng ký model vào workspace/app của gói.
 * Trùng mã khác nội dung là CONFLICT; chỉ publish đè khi installer
 * đã chứng minh chưa tuỳ biến (upgrade=true).
 */
@Component
public class TemplateModelPublisherAdapter
        implements TemplateModelPublisher {

    private final ObjectProvider<AppPackages> appPackages;
    private final DesignRegistryService registry;
    private final ObjectMapper mapper = new ObjectMapper();

    public TemplateModelPublisherAdapter(
            ObjectProvider<AppPackages> appPackages,
            DesignRegistryService registry) {
        this.appPackages = appPackages;
        this.registry = registry;
    }

    @Override
    public State state(String tenantId, Model model) {
        JsonNode current = currentSnapshot(tenantId, model);
        if (current == null) {
            return State.CREATE;
        }
        String wanted = hashOf(model.definitionJson());
        return wanted != null && wanted.equals(
                TemplateContentHash.of(current))
                ? State.ALREADY_INSTALLED : State.CONFLICT;
    }

    @Override
    public String currentHash(String tenantId, Model model) {
        JsonNode current = currentSnapshot(tenantId, model);
        return current == null ? null : TemplateContentHash.of(current);
    }

    @Override
    public String hashOf(String contentJson) {
        return TemplateContentHash.of(contentJson);
    }

    @Override
    public State publish(String tenantId, String actor, Model model,
                         boolean upgrade) {
        State current = state(tenantId, model);
        if (current == State.CONFLICT && !upgrade) {
            return current;
        }
        if (current == State.CREATE || upgrade) {
            AppPackages packages = appPackages.getIfAvailable();
            if (packages == null) {
                throw new IllegalStateException(
                        "App-package chưa sẵn sàng để deploy model "
                                + model.modelType() + "/" + model.key());
            }
            JsonNode definition = mapper.readTree(
                    model.definitionJson());
            packages.deployModelSnapshot(tenantId, model.modelType(),
                    model.key(), definition, actor);
        }
        if (model.hasWorkspaceApp()) {
            registry.ensureWorkspaceApp(tenantId,
                    model.workspaceKey(), model.workspaceName(),
                    model.appKey(), model.appName(), actor);
            registry.assignModelToApp(tenantId, model.modelType(),
                    model.key(), model.workspaceKey(), model.appKey(),
                    actor);
        }
        return current;
    }

    private JsonNode currentSnapshot(String tenantId, Model model) {
        AppPackages packages = appPackages.getIfAvailable();
        if (packages == null) {
            return null;
        }
        try {
            return packages.snapshotModel(tenantId, model.modelType(),
                    model.key());
        } catch (RuntimeException missing) {
            return null;
        }
    }
}
