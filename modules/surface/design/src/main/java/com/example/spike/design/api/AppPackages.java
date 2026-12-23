package com.example.spike.design.api;

import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;

/**
 * App-package read/snapshot/deploy for governance (step 6b B5
 * contract). Consumer modules are allowlisted in
 * ArchitectureRatchetTest (design, governance). Behaviour and
 * error shape are the app-package service's, unchanged.
 */
public interface AppPackages {

    Map<String, Object> deploy(String tenantId, String appKey,
                               String workspaceKey, String actor);

    List<ModelRef> appModelRefs(String tenantId, String appKey,
                                String workspaceKey);

    String appWorkspace(String tenantId, String appKey,
                        String workspaceKey);

    JsonNode snapshotModel(String tenantId, String type,
                           String refKey);

    Integer deployModelSnapshot(String tenantId, String type,
                                String refKey, JsonNode snapshot,
                                String actor);

    Map<String, JsonNode> deployedSnapshots(String tenantId,
                                            String appKey,
                                            String workspaceKey);

    /**
     * Latest-version reference of every app in every tenant, for
     * the governance legacy-owner reconciler (apps created before
     * explicit owner bootstrap existed).
     */
    List<AppRef> listAppRefs();

    record AppRef(String tenantId, String workspaceKey,
                  String appKey) {
    }

    record ModelRef(String type, String key, String refKey,
                    String name, int registryVersion,
                    String workspaceKey, String appKey) {
    }
}
