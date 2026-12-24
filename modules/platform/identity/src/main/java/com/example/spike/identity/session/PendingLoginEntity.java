package com.example.spike.identity.session;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/** Cluster session-store row (see ClusterSessionStore). */
@Entity
@Table(name = "oidc_pending_login", indexes = {
        @Index(name = "idx_pending_login_expiry",
                columnList = "expires_at")})
public class PendingLoginEntity {
    @Id
    @Column(name = "state_hash", length = 64)
    private String stateHash;
    @Column(nullable = false, columnDefinition = "text")
    private String nonce;
    @Column(name = "code_verifier", nullable = false, columnDefinition = "text")
    private String codeVerifier;
    @Column(name = "return_to", length = 2000)
    private String returnTo;
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
    /** Tenant whose provider started the login (per-tenant routing). */
    @Column(name = "tenant_id")
    private String tenantId;
    /** Environment whose login client started the login, if any. */
    @Column(name = "environment_key", length = 64)
    private String environmentKey;

    public String getStateHash() { return stateHash; }
    public void setStateHash(String v) { stateHash = v; }
    public String getNonce() { return nonce; }
    public void setNonce(String v) { nonce = v; }
    public String getCodeVerifier() { return codeVerifier; }
    public void setCodeVerifier(String v) { codeVerifier = v; }
    public String getReturnTo() { return returnTo; }
    public void setReturnTo(String v) { returnTo = v; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant v) { expiresAt = v; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public String getEnvironmentKey() { return environmentKey; }
    public void setEnvironmentKey(String v) { environmentKey = v; }
}
