package com.example.spike.search.infrastructure.persistence;

import java.time.Instant;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

/** Live refresh landed during a claimed rebuild (Flyway V30). */
@Entity
@Table(name = "search_index_dirty")
@IdClass(SearchIndexDirtyEntity.Key.class)
public class SearchIndexDirtyEntity {

    public static class Key implements java.io.Serializable {
        public String tenantId;
        public String itemType;
        public String itemId;

        public Key() {
        }

        public Key(String tenantId, String itemType, String itemId) {
            this.tenantId = tenantId;
            this.itemType = itemType;
            this.itemId = itemId;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key
                    && java.util.Objects.equals(tenantId, key.tenantId)
                    && java.util.Objects.equals(itemType, key.itemType)
                    && java.util.Objects.equals(itemId, key.itemId);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(tenantId, itemType, itemId);
        }
    }

    @Id
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Id
    @Column(name = "item_type", nullable = false)
    private String itemType;
    @Id
    @Column(name = "item_id", nullable = false)
    private String itemId;
    @Column(name = "hint_status")
    private String hintStatus;
    @Column(name = "changed_at", nullable = false)
    private Instant changedAt;

    public SearchIndexDirtyEntity() {
    }

    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getItemType() { return itemType; }
    public void setItemType(String itemType) { this.itemType = itemType; }
    public String getItemId() { return itemId; }
    public void setItemId(String itemId) { this.itemId = itemId; }
    public String getHintStatus() { return hintStatus; }
    public void setHintStatus(String hintStatus) { this.hintStatus = hintStatus; }
    public Instant getChangedAt() { return changedAt; }
    public void setChangedAt(Instant changedAt) { this.changedAt = changedAt; }
}
