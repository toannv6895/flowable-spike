package com.example.spike.content.api;

import java.util.Set;

/**
 * Whether a caller is related to an engine scope (task assignee/owner/
 * candidate, case/process starter), for form-file download gating.
 * Consumer modules are allowlisted in ArchitectureRatchetTest (form).
 */
public interface ContentScopeService {

    boolean isRelated(String tenant, String scopeType, String scopeId,
                      String userId, Set<String> groups);
}
