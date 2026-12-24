package com.example.spike.secrets.api;

import java.util.List;
import java.util.Optional;

/**
 * Tenant-scoped OAuth2 client registry, runtime side (design
 * 2026-12-24 §3.2). Consumer: {@code serviceregistry} only.
 * The registration record is the binding that authorizes
 * resolving its {@code clientSecretRef} — including a
 * {@code secret://tenant/<name>} reference — for the token
 * endpoint it names; that is why a designer definition may
 * reference a client by key but may not carry a free-form
 * tenant-store secret reference itself.
 */
public interface OAuthClientRuntime {

    /**
     * Runtime view of an ACTIVE client. Carries the secret
     * reference only, never a value; {@code version} is part
     * of the token cache key so rotate/edit/disable takes
     * effect on the next call in every instance.
     * {@code registrationId} identifies this incarnation of
     * the key (delete + recreate is a new id), so a mint that
     * raced a delete/recreate cannot pass as current.
     */
    record ClientConfig(String clientKey, String tokenUrl,
                        String tokenExchangeUrl, String clientId,
                        String clientSecretRef, String authMethod,
                        String scope, String audience,
                        List<String> allowedPropagationModes,
                        long version, String revocationUrl,
                        String registrationId) {

        /** Pre-revocation shape. */
        public ClientConfig(String clientKey, String tokenUrl,
                            String tokenExchangeUrl,
                            String clientId,
                            String clientSecretRef,
                            String authMethod, String scope,
                            String audience,
                            List<String> allowedPropagationModes,
                            long version) {
            this(clientKey, tokenUrl, tokenExchangeUrl,
                    clientId, clientSecretRef, authMethod, scope,
                    audience, allowedPropagationModes, version,
                    null, null);
        }
    }

    /**
     * The ACTIVE client of exactly this tenant, or empty for
     * missing, DISABLED and another tenant's key alike
     * (no oracle). No configuration is cached by the caller:
     * this lookup runs on every token call.
     */
    Optional<ClientConfig> resolveClient(String tenantId,
                                         String clientKey);
}
