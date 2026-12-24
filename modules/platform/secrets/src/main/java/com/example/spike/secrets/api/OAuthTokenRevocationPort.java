package com.example.spike.secrets.api;

import java.time.Instant;

/**
 * Minted-token ledger and revocation gate for registered
 * OAuth2 clients (Hub/OAuth revoke slice, 2026-12-24,
 * own-decision: Hub demo 404, no observed parity).
 * Consumer: {@code serviceregistry} only; the admin trigger
 * (disable / credential rotate / delete) lives behind
 * {@link OAuthClientAdmin} in the same module, so no new
 * module edge is created (architect-rules §1/§2).
 *
 * <p>Every token minted through a registered client is
 * recorded by SHA-256 hash before it may be served, together
 * with the client version and secret fingerprint it was
 * minted under. Disable/rotate marks every still-valid
 * recorded token revoked (denylist) and, when the client
 * registration carries a {@code revocationUrl}, attempts
 * RFC 7009 revocation at the provider; a provider failure
 * stays pending for retry and is never reported as revoked.
 * The token value itself is never returned by this contract,
 * never logged and never audited; at rest it exists only as
 * an encrypted envelope so the provider call remains
 * possible across instances.
 *
 * <p>Fail-closed rules: a token whose registration was
 * disabled, rotated or deleted while the mint was in flight
 * is recorded as revoked and {@link #recordMinted} answers
 * {@code false} — the caller must discard it and must not
 * cache or serve it. A revoked hash stays revoked across
 * re-enable and across delete/recreate of the same key.
 */
public interface OAuthTokenRevocationPort {

    /**
     * One minted token pair. {@code refreshToken} may be null
     * (client-credentials usually mints none); when present it
     * is recorded and revoked with the access token, because
     * it is the longer-lived credential. The revocation
     * snapshot ({@code revocationUrl}, {@code clientId},
     * {@code clientSecretRef}, {@code authMethod}) is the
     * registration the token was minted under, so a later
     * rotate cannot strand the provider call with the new
     * client's identity. {@code expiresAt} is
     * the provider-stated access-token expiry; the ledger row
     * (and therefore the denylist entry) lives until then.
     * {@code secretFingerprint} is the bound-secret rotation
     * fingerprint the token was minted under.
     */
    record Minted(String tenantId, String clientKey,
                  String registrationId, long clientVersion,
                  String secretFingerprint, String accessToken,
                  String refreshToken, Instant expiresAt,
                  String revocationUrl, String clientId,
                  String clientSecretRef, String authMethod) {
    }

    /**
     * Record a freshly minted token and answer whether it may
     * be served: {@code true} only while the exact
     * registration (id + version) is still ACTIVE and the
     * token hash is not denylisted. Recording is idempotent
     * per token hash, so concurrent single-flight callers may
     * each ask. A {@code false} answer also queues provider
     * revocation for the discarded token. Recording a mint
     * under a new secret fingerprint revokes still-valid
     * tokens minted under the previous fingerprint (secret
     * rotated behind the same reference).
     */
    boolean recordMinted(Minted minted);

    /**
     * Denylist check for a cached token, by value (hashed
     * inside; the value is never stored by this call).
     * Tenant-scoped: another tenant's token is simply not
     * revoked here, and never reveals that it exists there.
     */
    boolean isTokenRevoked(String tenantId, String clientKey,
                           String tokenValue);
}
