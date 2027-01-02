package com.example.spike.serviceregistry.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** External JDBC profile binding; secret reference only. */
@Entity
@Table(name = "sr_jdbc_profile",
        uniqueConstraints = @UniqueConstraint(
                columnNames = {"tenant_id", "profile_key"}))
public class JdbcProfileEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "profile_key", nullable = false)
    private String profileKey;

    @Column(name = "jdbc_url", nullable = false, length = 1024)
    private String jdbcUrl;

    @Column(nullable = false)
    private String username;

    @Column(name = "secret_ref", nullable = false)
    private String secretRef;

    @Column(name = "pool_size", nullable = false)
    private int poolSize;

    @Column(name = "timeout_ms", nullable = false)
    private int timeoutMs;

    @Column(name = "row_cap", nullable = false)
    private int rowCap;

    @Column(name = "write_enabled", nullable = false)
    private boolean writeEnabled;

    @Column(nullable = false)
    private long version;

    @Column(name = "updated_by")
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public JdbcProfileEntity() {
    }

    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { this.tenantId = v; }
    public String getProfileKey() { return profileKey; }
    public void setProfileKey(String v) { this.profileKey = v; }
    public String getJdbcUrl() { return jdbcUrl; }
    public void setJdbcUrl(String v) { this.jdbcUrl = v; }
    public String getUsername() { return username; }
    public void setUsername(String v) { this.username = v; }
    public String getSecretRef() { return secretRef; }
    public void setSecretRef(String v) { this.secretRef = v; }
    public int getPoolSize() { return poolSize; }
    public void setPoolSize(int v) { this.poolSize = v; }
    public int getTimeoutMs() { return timeoutMs; }
    public void setTimeoutMs(int v) { this.timeoutMs = v; }
    public int getRowCap() { return rowCap; }
    public void setRowCap(int v) { this.rowCap = v; }
    public boolean isWriteEnabled() { return writeEnabled; }
    public void setWriteEnabled(boolean v) { this.writeEnabled = v; }
    public long getVersion() { return version; }
    public void setVersion(long v) { this.version = v; }
    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String v) { this.updatedBy = v; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant v) { this.updatedAt = v; }
}
