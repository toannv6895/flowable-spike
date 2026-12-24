package com.example.spike.governance.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * Row shape of {@code gov_git_claim} for Hibernate dev DDL;
 * claim acquire/release itself is atomic JDBC in
 * {@code GitOperationClaim}, never JPA entity state.
 */
@Entity
@Table(name = "gov_git_claim")
public class GovGitClaimEntity {
    @Id @Column(name="claim_key", length=512)
    private String claimKey;
    @Column(name="owner", length=128)
    private String owner;
    @Column(name="expires_at")
    private Instant expiresAt;

    public String getClaimKey() { return claimKey; }
    public void setClaimKey(String v) { this.claimKey=v; }
    public String getOwner() { return owner; }
    public void setOwner(String v) { this.owner=v; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant v) { this.expiresAt=v; }
}
