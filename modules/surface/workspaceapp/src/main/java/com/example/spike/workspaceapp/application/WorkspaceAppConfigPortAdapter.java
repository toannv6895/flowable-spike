package com.example.spike.workspaceapp.application;

import java.util.Map;

import com.example.spike.design.api.WorkspaceAppConfigPort;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/** Adapter for the app-package config port (step 6b B5). */
@Component
public class WorkspaceAppConfigPortAdapter
        implements WorkspaceAppConfigPort {

    private final WorkspaceAppConfigService configService;

    public WorkspaceAppConfigPortAdapter(
            WorkspaceAppConfigService configService) {
        this.configService = configService;
    }

    @Override
    public Map<String, Object> snapshot(String tenantId,
                                        String appKey) {
        return configService.snapshot(tenantId, appKey);
    }

    @Override
    public void restoreSnapshot(String tenantId, String appKey,
                                JsonNode snapshot) {
        configService.restoreSnapshot(tenantId, appKey, snapshot);
    }

    @Override
    public void ensurePageMount(String tenantId, String appKey,
                                String pageKey,
                                Map<String, String> labels) {
        configService.ensurePageMount(tenantId, appKey, pageKey,
                labels);
    }
}
