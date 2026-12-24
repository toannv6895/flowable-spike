package com.example.spike.sla.shadow;

import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Fail-closed gate for shadow differential mode.
 *
 * <p>Shadow is OFF unless BOTH hold: {@code sla.shadow.enabled} is
 * the literal string {@code true} (any other value, including a
 * typo, means off) AND the tenant is named in
 * {@code sla.shadow.tenants}. An empty allowlist enables nobody, so
 * flipping the master switch alone changes nothing. Production
 * behaviour is therefore unchanged by default, and a misconfigured
 * gate degrades to "no shadow", never to "shadow everywhere".
 */
@Component
public class SlaShadowGate {

    private final boolean masterEnabled;
    private final Set<String> tenants;

    public SlaShadowGate(
            @Value("${" + ShadowConstants.PROP_ENABLED + ":}") String enabled,
            @Value("${" + ShadowConstants.PROP_TENANTS + ":}") String tenantsCsv) {
        this.masterEnabled = enabled != null
                && "true".equalsIgnoreCase(enabled.trim());
        this.tenants = tenantsCsv == null ? Set.of()
                : Stream.of(tenantsCsv.split(","))
                        .map(String::trim)
                        .filter(value -> !value.isEmpty())
                        .collect(Collectors.toUnmodifiableSet());
    }

    /** True only when the master switch is on and tenant is allowed. */
    public boolean isEnabledFor(String tenantId) {
        return masterEnabled && tenantId != null && tenants.contains(tenantId);
    }

    /** Master switch state, for the metrics snapshot. */
    public boolean masterEnabled() {
        return masterEnabled;
    }

    /** Allowlisted tenant count (names are not exposed). */
    public int allowedTenantCount() {
        return tenants.size();
    }
}
