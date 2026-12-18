package com.example.spike.dashboard.infrastructure.persistence;

import java.time.Instant;
import jakarta.persistence.*;

/** User-owned customizable dashboard; widget layout/config as JSON. */
@Entity
@Table(name = "dashboard", uniqueConstraints = @UniqueConstraint(
        columnNames = {"tenant_id", "owner_id", "dashboard_key"}))
public class DashboardEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false) private String tenantId;
    @Column(name = "owner_id", nullable = false) private String ownerId;
    @Column(name = "dashboard_key", nullable = false) private String dashboardKey;
    @Column(nullable = false) private String name;
    @Column(name = "shared_groups", length = 2000) private String sharedGroups;
    @Column(nullable = false) private boolean favorite;
    @Column(name = "widgets_json", length = 60000) private String widgetsJson;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;

    public DashboardEntity() {}
    public DashboardEntity(String tenantId, String ownerId, String key, String name,
                           String sharedGroups, boolean favorite, String widgetsJson, Instant now) {
        this.tenantId = tenantId; this.ownerId = ownerId; this.dashboardKey = key;
        this.name = name; this.sharedGroups = sharedGroups; this.favorite = favorite;
        this.widgetsJson = widgetsJson; this.createdAt = now; this.updatedAt = now;
    }
    public void update(String name, String sharedGroups, boolean favorite,
                       String widgetsJson, Instant now) {
        this.name = name; this.sharedGroups = sharedGroups; this.favorite = favorite;
        this.widgetsJson = widgetsJson; this.updatedAt = now;
    }
    public String getTenantId() { return tenantId; }
    public String getOwnerId() { return ownerId; }
    public String getDashboardKey() { return dashboardKey; }
    public String getName() { return name; }
    public String getSharedGroups() { return sharedGroups; }
    public boolean isFavorite() { return favorite; }
    public String getWidgetsJson() { return widgetsJson; }
    public Instant getUpdatedAt() { return updatedAt; }
}
