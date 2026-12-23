package com.example.spike.form.api;

import java.util.Set;

/**
 * Identity + access-forms gate for page/work surfaces (step 4
 * contract). Consumer modules are allowlisted in
 * ArchitectureRatchetTest (page, work); the remaining modules still
 * use the concrete access control until the shared web module at
 * step 6. Identity semantics are the header stand-in semantics:
 * user/tenant are not trimmed (blank becomes null), groups are split,
 * trimmed, deduped, a header-derived identity is never system, and
 * the effective tenant defaults to {@code default}.
 */
public interface FormAccessService {

    interface Identity {
        String userId();

        String tenantId();

        Set<String> groups();

        boolean isSystem();

        boolean isUnauthenticated();

        String effectiveTenant();
    }

    Identity identity(String user, String tenant, String groupsHeader);

    boolean hasAccessForms(Identity identity);

    void requireAccessForms(Identity identity);
}
