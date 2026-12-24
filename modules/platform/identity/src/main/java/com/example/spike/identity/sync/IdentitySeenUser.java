package com.example.spike.identity.sync;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * Danh tính IdP thật đã xác thực thành công ít nhất một lần
 * (JWT hoặc BFF session), kèm authority claims lần gần nhất.
 * Chỉ là read-model phục vụ preview/gán quyền: enforce vẫn
 * quyết theo claims của phiên hiện tại, bảng này không mở
 * quyền. Authority ghi đè mỗi lần xác thực nên group bị IdP
 * thu hồi sẽ biến mất ở lần đăng nhập kế tiếp.
 */
@Entity
@Table(name = "identity_seen_user",
        uniqueConstraints = @UniqueConstraint(columnNames = {
                "tenant_id", "user_id"}),
        indexes = @Index(name = "idx_identity_seen_user",
                columnList = "tenant_id,user_id"))
public class IdentitySeenUser {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(name = "user_id", nullable = false)
    private String userId;
    /** Authority claims, nối bằng dấu phẩy (đã chuẩn hoá). */
    @Column(name = "authorities_csv", length = 4000)
    private String authoritiesCsv;
    @Column(name = "last_seen_at", nullable = false)
    private Instant lastSeenAt = Instant.now();
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public String getUserId() { return userId; }
    public void setUserId(String v) { userId = v; }
    public String getAuthoritiesCsv() { return authoritiesCsv; }
    public void setAuthoritiesCsv(String v) { authoritiesCsv = v; }
    public Instant getLastSeenAt() { return lastSeenAt; }
    public void setLastSeenAt(Instant v) { lastSeenAt = v; }
    public Instant getCreatedAt() { return createdAt; }
}
