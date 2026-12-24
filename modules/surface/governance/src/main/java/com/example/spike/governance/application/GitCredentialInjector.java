package com.example.spike.governance.application;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;

import com.example.spike.secrets.api.BoundSecretPort;
import com.example.spike.secrets.api.SecretContext;
import org.springframework.stereotype.Component;

/**
 * Resolves a git/PR credential through {@link BoundSecretPort}
 * with purpose {@code GOVERNANCE_GIT} and the exact https
 * destination the token will be sent to (design 2026-12-24
 * §4.2). Callers check transport, egress and the operator
 * host:port allowlist <em>before</em> calling here, so a blocked
 * target never touches the secret store. A missing reference is
 * the anonymous case (push keeps its legacy behaviour); a
 * present-but-unresolvable reference is BLOCKED, never an
 * anonymous fallback. Reasons never carry the value.
 */
@Component
public class GitCredentialInjector {

    private final BoundSecretPort secrets;

    public GitCredentialInjector(BoundSecretPort secrets) {
        this.secrets = secrets;
    }

    /** Fixture constructor: no secret store wired. */
    GitCredentialInjector() {
        this.secrets = null;
    }

    /** Token, or the BLOCKED reason when {@code token} is null. */
    record Resolved(String token, String blockedReason) {
        boolean ok() {
            return token != null;
        }
    }

    /**
     * Resolve for one exact https destination. {@code secretRef}
     * null returns the anonymous marker (token null, reason
     * null); callers that require a credential treat that as
     * BLOCKED themselves.
     */
    Resolved resolve(String tenant, String secretRef,
                     String host, int port) {
        if (secretRef == null || secretRef.isBlank()) {
            return new Resolved(null, null);
        }
        if (secrets == null) {
            return blocked("bound secret port is not wired");
        }
        SecretContext.Destination destination =
                SecretContext.Destination.of("https", host, port);
        if (destination == null) {
            return blocked("git credential destination is "
                    + "invalid");
        }
        String token;
        try {
            token = secrets.resolveBound(
                    SecretContext.tenant(tenant,
                            SecretContext.Purpose.GOVERNANCE_GIT,
                            destination),
                    secretRef).value();
        } catch (RuntimeException e) {
            return blocked("git credential could not be "
                    + "resolved for this host");
        }
        if (!GitAskpass.isUsableCredential(token)
                || token.length() > GitAskpass.MAX_TOKEN_LENGTH) {
            return blocked("git credential is missing or "
                    + "malformed");
        }
        return new Resolved(token, null);
    }

    /**
     * Resolve + build the one-shot askpass channel bound to the
     * validated remote's host and repo path.
     */
    /** Resolved credential plus its askpass channel. */
    record Prepared(Resolved resolved, GitAskpass askpass)
            implements AutoCloseable {
        @Override
        public void close() {
            if (askpass != null) {
                askpass.close();
            }
        }
    }

    Prepared prepare(String tenant, String secretRef,
                     GovernanceService.ValidatedRemote remote,
                     Path baseDir) {
        Resolved resolved = resolve(tenant, secretRef,
                remote.host(), remote.port());
        if (!resolved.ok()) {
            return new Prepared(resolved, null);
        }
        String path = URI.create(remote.remote()).getPath();
        try {
            return new Prepared(resolved, GitAskpass.create(
                    baseDir, resolved.token(), remote.host(),
                    path == null ? "/" : path));
        } catch (IOException e) {
            return new Prepared(blocked(
                    "git credential channel could not be "
                            + "prepared"), null);
        }
    }

    private static Resolved blocked(String reason) {
        return new Resolved(null, reason);
    }
}
