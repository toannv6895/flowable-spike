package com.example.spike.workspaceapp.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * Workspace App mounting configuration for one Design app, unique per
 * tenant + app. Access lists and the mounted pages are stored as JSON
 * documents (the same blob approach as page definitions); the URL
 * segment is a column so runtime lookup and tenant-wide uniqueness
 * checks stay indexed queries.
 */
@Entity
@Table(name = "workspace_app_config",
        uniqueConstraints = {
                @UniqueConstraint(columnNames = {"tenant_id", "app_key"}),
                @UniqueConstraint(columnNames = {"tenant_id", "url_segment"})})
public class WorkspaceAppConfigEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(name = "workspace_key", nullable = false)
    private String workspaceKey;
    @Column(name = "app_key", nullable = false)
    private String appKey;
    @Column(nullable = false)
    private boolean enabled;
    @Column(name = "url_segment", nullable = false)
    private String urlSegment;
    private String icon;
    private String theme;
    @Column(name = "sort_order", nullable = false)
    private int sortOrder;
    @Column(name = "users_access_json", length = 10000)
    private String usersAccessJson;
    @Column(name = "groups_access_json", length = 10000)
    private String groupsAccessJson;
    @Column(name = "pages_json", length = 100000)
    private String pagesJson;
    @Column(name = "layout_json", length = 200000)
    private String layoutJson;
    /** appAccess additive (V67); null ở bản ghi cũ = suy từ legacy. */
    @Column(name = "access_json", length = 100000)
    private String accessJson;
    /** R109 logo backend (V84); null = chua upload, shell dung inline. */
    @Column(name = "logo_data_uri", length = 700000)
    private String logoDataUri;
    @Column(name = "logo_content_type", length = 64)
    private String logoContentType;
    @Column(nullable = false)
    private int version;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public WorkspaceAppConfigEntity() {
    }

    public WorkspaceAppConfigEntity(String tenantId, String workspaceKey, String appKey,
                               boolean enabled, String urlSegment, String icon, String theme,
                               int sortOrder, String usersAccessJson, String groupsAccessJson,
                               String pagesJson, String layoutJson,
                               int version, Instant updatedAt) {
        this(tenantId, workspaceKey, appKey, enabled, urlSegment, icon,
                theme, sortOrder, usersAccessJson, groupsAccessJson,
                pagesJson, layoutJson, null, version, updatedAt);
    }

    public WorkspaceAppConfigEntity(String tenantId, String workspaceKey, String appKey,
                               boolean enabled, String urlSegment, String icon, String theme,
                               int sortOrder, String usersAccessJson, String groupsAccessJson,
                               String pagesJson, String layoutJson,
                               String accessJson,
                               int version, Instant updatedAt) {
        this.tenantId = tenantId;
        this.workspaceKey = workspaceKey;
        this.appKey = appKey;
        this.enabled = enabled;
        this.urlSegment = urlSegment;
        this.icon = icon;
        this.theme = theme;
        this.sortOrder = sortOrder;
        this.usersAccessJson = usersAccessJson;
        this.groupsAccessJson = groupsAccessJson;
        this.pagesJson = pagesJson;
        this.layoutJson = layoutJson;
        this.accessJson = accessJson;
        this.version = version;
        this.updatedAt = updatedAt;
    }

    /** Applies a validated configuration update in place. */
    public void update(String workspaceKey, boolean enabled, String urlSegment, String icon,
                       String theme, int sortOrder, String usersAccessJson,
                       String groupsAccessJson, String pagesJson,
                       String layoutJson, Instant now) {
        update(workspaceKey, enabled, urlSegment, icon, theme, sortOrder,
                usersAccessJson, groupsAccessJson, pagesJson, layoutJson,
                accessJson, now);
    }

    /** Cập nhật kèm appAccess additive. */
    public void update(String workspaceKey, boolean enabled, String urlSegment, String icon,
                       String theme, int sortOrder, String usersAccessJson,
                       String groupsAccessJson, String pagesJson,
                       String layoutJson, String accessJson, Instant now) {
        this.workspaceKey = workspaceKey;
        this.enabled = enabled;
        this.urlSegment = urlSegment;
        this.icon = icon;
        this.theme = theme;
        this.sortOrder = sortOrder;
        this.usersAccessJson = usersAccessJson;
        this.groupsAccessJson = groupsAccessJson;
        this.pagesJson = pagesJson;
        this.layoutJson = layoutJson;
        this.accessJson = accessJson;
        this.version += 1;
        this.updatedAt = now;
    }

    public String getTenantId() { return tenantId; }
    public String getWorkspaceKey() { return workspaceKey; }
    public String getAppKey() { return appKey; }
    public boolean isEnabled() { return enabled; }
    public String getUrlSegment() { return urlSegment; }
    public String getIcon() { return icon; }
    public String getTheme() { return theme; }
    public int getSortOrder() { return sortOrder; }
    public String getUsersAccessJson() { return usersAccessJson; }
    public String getGroupsAccessJson() { return groupsAccessJson; }
    public String getPagesJson() { return pagesJson; }
    public String getLayoutJson() { return layoutJson; }
    public String getAccessJson() { return accessJson; }
    public String getLogoDataUri() { return logoDataUri; }
    public String getLogoContentType() { return logoContentType; }

    /** R109: ghi logo da validate, tang version nhu update config. */
    public void updateLogo(String logoDataUri, String logoContentType,
                           Instant now) {
        this.logoDataUri = logoDataUri;
        this.logoContentType = logoContentType;
        this.version += 1;
        this.updatedAt = now;
    }

    public int getVersion() { return version; }
    public Instant getUpdatedAt() { return updatedAt; }
}
