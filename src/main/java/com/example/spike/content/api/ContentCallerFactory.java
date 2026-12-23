package com.example.spike.content.api;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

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
 * header-derived caller is never system. The parsers reunite in the
 * shared web module at step 6.
 */
@Component
public class ContentCallerFactory {

    public ContentCaller caller(String user, String tenant, String groups) {
        Set<String> parsedGroups = groups == null || groups.isBlank()
                ? Set.of()
                : Arrays.stream(groups.split(","))
                        .map(String::trim).filter(g -> !g.isEmpty())
                        .collect(Collectors.toCollection(LinkedHashSet::new));
        String tenantId = blankToNull(tenant);
        String effectiveTenant = tenantId == null || tenantId.isBlank()
                ? ContentConstants.DEFAULT_TENANT : tenantId;
        return new ContentCaller(effectiveTenant, blankToNull(user),
                parsedGroups, false);
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
