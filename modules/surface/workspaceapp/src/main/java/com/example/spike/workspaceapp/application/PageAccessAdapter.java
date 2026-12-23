package com.example.spike.workspaceapp.application;

import java.util.Set;

import com.example.spike.page.api.PageAccessPort;
import org.springframework.stereotype.Component;

/**
 * Adapter for page's {@link PageAccessPort}: delegates to the
 * workspace-app runtime service, whose tenant/user normalisation is
 * unchanged. No transaction annotation of its own.
 */
@Component
public class PageAccessAdapter implements PageAccessPort {

    private final WorkspaceAppRuntimeService workspaceApps;

    public PageAccessAdapter(WorkspaceAppRuntimeService workspaceApps) {
        this.workspaceApps = workspaceApps;
    }

    @Override
    public boolean canViewPageKey(String tenantId, String userId,
                                  Set<String> groups, String pageKey) {
        return workspaceApps.canViewPageKey(tenantId, userId, groups, pageKey);
    }
}
