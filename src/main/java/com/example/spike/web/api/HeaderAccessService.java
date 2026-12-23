package com.example.spike.web.api;

import java.util.Set;

/**
 * Identity + access-forms gate for page/work surfaces (step 8a-1:
 * the shared access contract moved here from the form module, which
 * keeps the implementation and its forbidden exception unchanged).
 * Consumer modules are allowlisted in ArchitectureRatchetTest
 * (PORT_CONSUMERS). Identity semantics are the header stand-in
 * semantics: user/tenant are not trimmed (blank becomes null),
 * groups are split, trimmed, deduped, a header-derived identity is
 * never system, and the effective tenant defaults to
 * {@code default}.
 */
public interface HeaderAccessService {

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
