package com.example.spike.identity.session;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/** Cluster session-store row (see ClusterSessionStore). */
@Entity
@Table(name = "bff_session", indexes = {
        @Index(name = "idx_bff_session_user",
                columnList = "tenant_id,user_id"),
        @Index(name = "idx_bff_session_sid", columnList = "sid"),
        @Index(name = "idx_bff_session_subject", columnList = "subject"),
        @Index(name = "idx_bff_session_expiry", columnList = "expires_at")})
public class BffSessionEntity {
    @Id
    @Column(name = "id_hash", length = 64)
    private String idHash;
    @Column(name = "user_id", nullable = false)
    private String userId;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(name = "groups_csv", length = 4000)
    private String groupsCsv;
    @Column
    private String name;
    @Column
    private String email;
    @Column
    private String sid;
    @Column
    private String subject;
    @Column(name = "auth_method")
    private String authMethod;
    @Column(name = "csrf_token", nullable = false, columnDefinition = "text")
    private String csrfToken;
    @Column(name = "access_token", columnDefinition = "text")
    private String accessToken;
    @Column(name = "refresh_token", columnDefinition = "text")
    private String refreshToken;
    @Column(name = "id_token", columnDefinition = "text")
    private String idToken;
    @Column(name = "access_token_expires_at")
    private Instant accessTokenExpiresAt;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
    /** MFA step-up context from the ID token (acr/amr/auth_time). */
    @Column private String acr;
    @Column(name = "amr_csv") private String amrCsv;
    @Column(name = "auth_time") private Instant authTime;

    public String getIdHash() { return idHash; }
    public void setIdHash(String v) { idHash = v; }
    public String getUserId() { return userId; }
    public void setUserId(String v) { userId = v; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public String getGroupsCsv() { return groupsCsv; }
    public void setGroupsCsv(String v) { groupsCsv = v; }
    public String getName() { return name; }
    public void setName(String v) { name = v; }
    public String getEmail() { return email; }
    public void setEmail(String v) { email = v; }
    public String getSid() { return sid; }
    public void setSid(String v) { sid = v; }
    public String getSubject() { return subject; }
    public void setSubject(String v) { subject = v; }
    public String getAuthMethod() { return authMethod; }
    public void setAuthMethod(String v) { authMethod = v; }
    public String getCsrfToken() { return csrfToken; }
    public void setCsrfToken(String v) { csrfToken = v; }
    public String getAccessToken() { return accessToken; }
    public void setAccessToken(String v) { accessToken = v; }
    public String getRefreshToken() { return refreshToken; }
    public void setRefreshToken(String v) { refreshToken = v; }
    public String getIdToken() { return idToken; }
    public void setIdToken(String v) { idToken = v; }
    public Instant getAccessTokenExpiresAt() {
        return accessTokenExpiresAt;
    }
    public void setAccessTokenExpiresAt(Instant v) {
        accessTokenExpiresAt = v;
    }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant v) { createdAt = v; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant v) { expiresAt = v; }
    public String getAcr() { return acr; }
    public void setAcr(String v) { acr = v; }
    public String getAmrCsv() { return amrCsv; }
    public void setAmrCsv(String v) { amrCsv = v; }
    public Instant getAuthTime() { return authTime; }
    public void setAuthTime(Instant v) { authTime = v; }
}
