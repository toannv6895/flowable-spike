package com.example.spike.secrets.api;

import java.time.Instant;
import java.util.List;

/**
 * Tenant-scoped OAuth2 client registry, admin side (design
 * 2026-12-24 §3, own-decision: Hub/Inspect demo 404/403, no
 * observed parity). Consumer: {@code hub} only. A client is
 * registered once per tenant under a {@code clientKey} and
 * referenced from a Service Registry auth profile by
 * {@code oauthClientKey}; the legacy inline profile keeps
 * working as a deprecated path.
 *
 * <p>The client secret is never stored here and never accepted
 * as a plain value: {@code clientSecretRef} is either
 * {@code secret://tenant/<name>} (the tenant secret store) or
 * {@code secret://<name>} (an operator binding). This contract
 * therefore carries no secret value in any record.
 *
 * <p>Every operation is tenant-scoped: another tenant's client
 * is indistinguishable from a missing one. {@code version}
 * increments on every update and is the optimistic-lock token:
 * {@code expectedVersion} null means create-only (an existing
 * key is CONFLICT), a non-null value must match the stored
 * version or the update is CONFLICT. Deletion is two-step: an
 * ACTIVE client cannot be deleted (ACTIVE), disable it first.
 *
 * <p>Revocation (2026-12-24): disabling an ACTIVE client,
 * rotating a credential-bearing field ({@code clientId},
 * {@code clientSecretRef}, {@code authMethod}, {@code tokenUrl},
 * {@code tokenExchangeUrl}, {@code revocationUrl}) or deleting
 * the client immediately denylists every still-valid token
 * minted under the previous registration and attempts RFC 7009
 * revocation at {@code revocationUrl} when one is registered;
 * see {@link OAuthTokenRevocationPort}. A non-credential edit
 * (display name, scope ceiling, audience, modes) revokes
 * nothing. Local cutover never waits for the provider: a
 * failed provider call stays pending and is visible through
 * {@link #revocationSummary}, never reported as revoked.
 */
public interface OAuthClientAdmin {

    String AUTH_METHOD_POST = "CLIENT_SECRET_POST";
    String AUTH_METHOD_BASIC = "CLIENT_SECRET_BASIC";
    String STATUS_ACTIVE = "ACTIVE";
    String STATUS_DISABLED = "DISABLED";

    /** Registered client metadata; secret reference only. */
    record Client(String clientKey, String displayName,
                  String tokenUrl, String tokenExchangeUrl,
                  String clientId, String clientSecretRef,
                  String authMethod, String scope, String audience,
                  List<String> allowedPropagationModes,
                  String status, long version,
                  String createdBy, String updatedBy,
                  Instant createdAt, Instant updatedAt,
                  String revocationUrl) {

        /** Pre-revocation shape; no revocation endpoint. */
        public Client(String clientKey, String displayName,
                      String tokenUrl, String tokenExchangeUrl,
                      String clientId, String clientSecretRef,
                      String authMethod, String scope,
                      String audience,
                      List<String> allowedPropagationModes,
                      String status, long version,
                      String createdBy, String updatedBy,
                      Instant createdAt, Instant updatedAt) {
            this(clientKey, displayName, tokenUrl,
                    tokenExchangeUrl, clientId, clientSecretRef,
                    authMethod, scope, audience,
                    allowedPropagationModes, status, version,
                    createdBy, updatedBy, createdAt, updatedAt,
                    null);
        }
    }

    /**
     * Provider-revocation outcome counts for still-valid
     * minted tokens of one client: {@code pending} awaits or
     * retries the RFC 7009 call, {@code revoked} was confirmed
     * by the provider (HTTP 200), {@code unsupported} can
     * never be called (no revocation endpoint registered, or
     * no encrypted token copy) but is denylisted locally.
     * Counts only — never a token value or hash.
     */
    record RevocationSummary(long pending, long revoked,
                             long unsupported) {
    }

    /** One page of clients plus the tenant's real total. */
    record Listing(List<Client> items, long total) {
    }

    /**
     * Create/replace payload. {@code scope} is the ceiling of
     * scopes a profile may request; {@code audience}, when set,
     * is the only audience a profile may request;
     * {@code allowedPropagationModes} is a subset of
     * NONE/ON_BEHALF_OF/TOKEN_EXCHANGE.
     */
    record ClientDraft(String displayName, String tokenUrl,
                       String tokenExchangeUrl, String clientId,
                       String clientSecretRef, String authMethod,
                       String scope, String audience,
                       List<String> allowedPropagationModes,
                       String status, String revocationUrl) {

        /** Pre-revocation shape; no revocation endpoint. */
        public ClientDraft(String displayName, String tokenUrl,
                           String tokenExchangeUrl,
                           String clientId,
                           String clientSecretRef,
                           String authMethod, String scope,
                           String audience,
                           List<String> allowedPropagationModes,
                           String status) {
            this(displayName, tokenUrl, tokenExchangeUrl,
                    clientId, clientSecretRef, authMethod, scope,
                    audience, allowedPropagationModes, status,
                    null);
        }
    }

    /** Clients of the tenant, clientKey order, capped. */
    Listing list(String tenantId);

    /** One client; missing or another tenant's is NOT_FOUND. */
    Client get(String tenantId, String clientKey);

    /**
     * Create ({@code expectedVersion} null) or replace
     * (matching {@code expectedVersion}); version increments
     * on replace, which is what invalidates cached tokens
     * minted under the previous registration.
     */
    Client put(String tenantId, String clientKey,
               ClientDraft draft, String actor,
               Long expectedVersion);

    /** Delete a DISABLED client; ACTIVE is refused. */
    void delete(String tenantId, String clientKey);

    /**
     * Revocation outcome counts for one client of exactly
     * this tenant; missing or another tenant's is NOT_FOUND,
     * indistinguishable as everywhere on this contract.
     */
    RevocationSummary revocationSummary(String tenantId,
                                        String clientKey);

    /** Registry failure; messages never carry a secret value. */
    class OAuthClientException extends RuntimeException {

        public enum Kind {
            INVALID, NOT_FOUND, CONFLICT, ACTIVE
        }

        private final Kind kind;

        public OAuthClientException(Kind kind, String message) {
            super(message);
            this.kind = kind;
        }

        public Kind kind() {
            return kind;
        }
    }
}
