package com.example.spike.content.api;

import java.util.Set;

import org.springframework.stereotype.Component;
import com.example.spike.web.api.HeaderIdentity;

/**
 * Builds the content caller from the shared identity headers.
 *
 * <p>Step 4 (DL-4-3): header parsing is duplicated here instead of
 * calling form's access control, so content does not depend on form.
 * Semantics are identical to the form identity parser and pinned by
 * Step4PortSemanticsTest: user/tenant are NOT trimmed (blank becomes
 * null, surrounding spaces survive), groups split on commas with each
 * entry trimmed, empties dropped and duplicates removed in first-seen
 * order, the effective tenant defaults to {@code default}, and a
 * header-derived caller is never system. Step 6a: parsing delegates
 * to {@code web.api.HeaderIdentity} policy DEDUPE_TRIM, pinned
 * literal-identical.
 */
@Component
public class ContentCallerFactory {

    public ContentCaller caller(String user, String tenant, String groups) {
        HeaderIdentity parsed = HeaderIdentity.parse(user, tenant,
                groups, HeaderIdentity.Policy.DEDUPE_TRIM);
        String tenantId = parsed.tenantId();
        String effectiveTenant = tenantId == null || tenantId.isBlank()
                ? ContentConstants.DEFAULT_TENANT : tenantId;
        return new ContentCaller(effectiveTenant, parsed.userId(),
                parsed.groups(), false);
    }

}
