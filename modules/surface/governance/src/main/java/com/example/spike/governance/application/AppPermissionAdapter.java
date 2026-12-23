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
    public void bootstrapOwner(String tenant, String user,
                               Set<String> groups,
                               String workspaceKey, String appKey,
                               String source) {
        runBootstrap(() -> governance.bootstrapOwner(
                new EngineAccess.Identity(user, tenant, groups),
                workspaceKey, appKey, source),
                tenant, workspaceKey, appKey);
    }

    @Override
    public void bootstrapConfiguredOwner(String tenant,
                                         String workspaceKey,
                                         String appKey,
                                         String source) {
        runBootstrap(() -> governance.bootstrapConfiguredOwner(
                tenant, workspaceKey, appKey, source),
                tenant, workspaceKey, appKey);
    }

    private void runBootstrap(Runnable bootstrap, String tenant,
                              String workspaceKey, String appKey) {
        try {
            bootstrap.run();
        } catch (RuntimeException failure) {
            // Cross-node race: another node created the owner
            // assignment first and this transaction lost on the
            // unique constraint. Owner exists -> success; anything
            // else is a real failure and propagates.
            boolean ownerExists;
            try {
                ownerExists = governance.hasAnyAssignment(tenant,
                        workspaceKey, appKey);
            } catch (RuntimeException checkFailure) {
                ownerExists = false;
            }
            if (!ownerExists) {
                throw failure;
            }
        }
    }

    @Override
    public boolean hasAppPermission(String tenant, String user,
                                    Set<String> groups,
                                    String workspaceKey,
                                    String appKey,
                                    String permission) {
        return governance.hasAppPermission(
                new EngineAccess.Identity(user, tenant, groups),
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
