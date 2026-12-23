package com.example.spike.design.application;

import java.util.Optional;

import com.example.spike.design.api.DesignApps;
import com.example.spike.design.infrastructure.persistence.DesignAppRepository;
import com.example.spike.design.infrastructure.persistence.DesignModelRepository;
import org.springframework.stereotype.Component;

/** Adapter for the workspace-app design lookup (step 6b B5). */
@Component
public class DesignAppsAdapter implements DesignApps {

    private final DesignAppRepository apps;
    private final DesignModelRepository models;

    public DesignAppsAdapter(DesignAppRepository apps,
                             DesignModelRepository models) {
        this.apps = apps;
        this.models = models;
    }

    @Override
    public Optional<AppRef> latestApp(String tenant, String appKey) {
        return apps.findFirstByTenantIdAndAppKeyOrderByVersionDesc(
                        tenant, appKey)
                .map(app -> new AppRef(app.getTenantId(),
                        app.getAppKey(), app.getName(),
                        app.getWorkspaceKey()));
    }

    @Override
    public boolean modelExists(String tenant, String modelType,
                               String modelKey) {
        return models
                .findFirstByTenantIdAndModelTypeAndModelKeyOrderByVersionDesc(
                        tenant, modelType, modelKey)
                .isPresent();
    }
}
