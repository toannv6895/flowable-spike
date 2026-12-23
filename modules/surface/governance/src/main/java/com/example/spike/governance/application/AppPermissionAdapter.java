package com.example.spike.governance.application;

import java.util.Set;

import com.example.spike.design.api.AppPermissionPort;
import com.example.spike.engineshared.api.EngineAccess;
import org.springframework.stereotype.Component;

/**
 * Adapter for the Design app-permission port (step 6b B5):
 * rebuilds the modeling identity from primitives and delegates
 * to governance verbatim.
 */
@Component
public class AppPermissionAdapter implements AppPermissionPort {

    private final GovernanceService governance;

    public AppPermissionAdapter(GovernanceService governance) {
        this.governance = governance;
    }

    @Override
    public void requireAppPermission(String tenant, String user,
                                     Set<String> groups,
                                     String workspaceKey,
                                     String appKey,
                                     String permission) {
        governance.requireAppPermission(
                new EngineAccess.Identity(user, tenant,
                        groups),
                workspaceKey, appKey, permission);
    }

    @Override
    public boolean approvalRequired(String tenant,
                                    String workspaceKey,
                                    String appKey) {
        return governance.approvalRequired(tenant, workspaceKey,
                appKey);
    }
}
