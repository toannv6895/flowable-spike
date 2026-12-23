package com.example.spike.identity.directory;

import java.util.List;

import com.example.spike.identity.directory.DirectoryModel.DirectoryGroup;
import com.example.spike.identity.directory.DirectoryModel.DirectorySnapshot;
import com.example.spike.identity.directory.DirectoryModel.DirectoryUser;

/**
 * Read-only external IDM query (Flowable Enterprise model: SSO proves who
 * logged in, the directory lists who can be assigned). Implementations:
 * local/config, Microsoft Entra via Graph, WSO2 via SCIM2 query, LDAP/AD,
 * and the SCIM-provisioned read model. Providers never write back to the IdP.
 */
public interface IdentityDirectoryProvider {
    /** Source tag stored on synced profiles, e.g. microsoft-graph. */
    String source();

    List<DirectoryUser> listUsers(String tenantId);

    List<DirectoryGroup> listGroups(String tenantId);

    /**
     * Staged fetch for the sync engine. Default = full snapshot from
     * listUsers/listGroups; adapters with delta APIs override and return
     * {@code complete=false} plus a new watermark for incremental runs.
     */
    default DirectorySnapshot snapshot(String tenantId, String watermark,
                                       boolean fullReconcile) {
        return DirectorySnapshot.full(listUsers(tenantId), listGroups(tenantId));
    }
}
