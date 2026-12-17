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
 * Per-user WorkspaceApp preferences: favorite pages (JSON list of
 * appUrl/pageUrl pairs) and the user's homepage page, unique per
 * tenant + user.
 */
@Entity
@Table(name = "workspace_app_user_pref",
        uniqueConstraints = @UniqueConstraint(columnNames = {"tenant_id", "user_id"}))
public class WorkspaceAppUserPrefEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(name = "user_id", nullable = false)
    private String userId;
    @Column(name = "favorites_json", length = 10000)
    private String favoritesJson;
    @Column(name = "homepage_app_url")
    private String homepageAppUrl;
    @Column(name = "homepage_page_url")
    private String homepagePageUrl;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public WorkspaceAppUserPrefEntity() {
    }

    public WorkspaceAppUserPrefEntity(String tenantId, String userId, Instant now) {
        this.tenantId = tenantId;
        this.userId = userId;
        this.updatedAt = now;
    }

    public void updateFavorites(String favoritesJson, Instant now) {
        this.favoritesJson = favoritesJson;
        this.updatedAt = now;
    }

    public void updateHomepage(String appUrl, String pageUrl, Instant now) {
        this.homepageAppUrl = appUrl;
        this.homepagePageUrl = pageUrl;
        this.updatedAt = now;
    }

    public String getTenantId() { return tenantId; }
    public String getUserId() { return userId; }
    public String getFavoritesJson() { return favoritesJson; }
    public String getHomepageAppUrl() { return homepageAppUrl; }
    public String getHomepagePageUrl() { return homepagePageUrl; }
    public Instant getUpdatedAt() { return updatedAt; }
}
