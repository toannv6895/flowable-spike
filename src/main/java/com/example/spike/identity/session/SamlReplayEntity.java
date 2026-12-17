package com.example.spike.identity.session;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/** Cluster session-store row (see ClusterSessionStore). */
@Entity
@Table(name = "saml_replay", indexes = {
        @Index(name = "idx_saml_replay_expiry",
                columnList = "expires_at")})
public class SamlReplayEntity {
    /** kind + ":" + sha256(id) — REQUEST | ASSERTION. */
    @Id
    @Column(name = "replay_key", length = 96)
    private String replayKey;
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    public String getReplayKey() { return replayKey; }
    public void setReplayKey(String v) { replayKey = v; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant v) { expiresAt = v; }
}
