package com.example.spike.serviceregistry.execution;

import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.example.spike.serviceregistry.domain.PropertyKeys;
import com.example.spike.web.api.EgressBlockedException;
import com.example.spike.web.api.EgressGuard;
import com.example.spike.web.api.EgressTarget;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * SSRF guard for designer-defined Service Registry URLs (REST
 * baseUrl after path rendering, OAuth2 token/token-exchange URL):
 * USER_DEFINED trust class of the shared {@link EgressGuard}.
 *
 * <p>An empty allowlist no longer disables the guard (P0-05):
 * private/loopback/link-local/metadata targets are refused by
 * default, public hosts work without an allowlist (prod is not
 * forced into a hard allowlist, DL-P0-06), and configuring
 * {@code sr.allowed-hosts} (legacy) and/or
 * {@code spike.egress.user-defined.allowed-hosts} makes the union
 * exclusive while also permitting listed internal hosts.
 * Metadata/link-local stay refused even when allowlisted.
 */
@Component
public class SsrfGuard {

    private final EgressGuard egressGuard;
    private final String legacyAllowedHosts;

    @Autowired
    public SsrfGuard(EgressGuard egressGuard,
                     @Value("${" + PropertyKeys.ALLOWED_HOSTS + ":}")
                     String legacyAllowedHosts) {
        this.egressGuard = egressGuard;
        this.legacyAllowedHosts = legacyAllowedHosts;
    }

    /** Direct construction (tests): strict guard, given allowlist. */
    public SsrfGuard(String allowedHosts) {
        this(new EgressGuard(EgressGuard.defaultResolver()),
                allowedHosts);
    }

    /**
     * Refuse a designer-defined URL before any secret is resolved
     * or socket opened; returns the pinned target the caller must
     * hold across secret resolution and pass to the transport
     * (DNS rebinding pinning). Error contract unchanged:
     * {@code SERVICE_HOST_NOT_ALLOWED} 403.
     */
    public EgressTarget check(String url) {
        try {
            return egressGuard.checkUserDefined(url,
                    legacyAllowedHosts);
        } catch (EgressBlockedException e) {
            throw new ServiceRegistryException(
                    ErrorCodes.SERVICE_HOST_NOT_ALLOWED, 403,
                    e.getMessage());
        }
    }

    /**
     * Operator-authored URL (registered OAuth client token
     * endpoint, design 2026-12-24 §3.4): OPERATOR trust class,
     * https required unless the host is operator-allowlisted,
     * metadata/link-local always refused, checked addresses
     * pinned into the returned target. Same error contract as
     * {@link #check}.
     */
    public EgressTarget checkOperator(String url) {
        try {
            return egressGuard.checkOperator(url);
        } catch (EgressBlockedException e) {
            throw new ServiceRegistryException(
                    ErrorCodes.SERVICE_HOST_NOT_ALLOWED, 403,
                    e.getMessage());
        }
    }
}
