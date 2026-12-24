package com.example.spike.dataobject.infrastructure.persistence;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * Ánh xạ id cũ (Long của API cũ) ↔ id mới (UUID record) trên bảng
 * {@code record_migration_map} đã có trong Flyway V32. Hàng ánh xạ
 * được ghi TRƯỚC khi tạo bản ghi phía record để lần chạy lại sau sự
 * cố dùng đúng clientId (replay idempotent của RecordStore), không
 * sinh bản ghi trùng mồ côi.
 */
@Entity
@Table(name = "record_migration_map")
public class MigrationMapEntity {

    @Embeddable
    public static class Id implements Serializable {
        @Column(name = "tenant_id", nullable = false)
        private String tenantId;
        @Column(name = "definition_key", nullable = false)
        private String definitionKey;
        @Column(name = "old_id", nullable = false)
        private String oldId;

        public Id() {
        }

        public Id(String tenantId, String definitionKey, String oldId) {
            this.tenantId = tenantId;
            this.definitionKey = definitionKey;
            this.oldId = oldId;
        }

        public String getTenantId() { return tenantId; }
        public String getDefinitionKey() { return definitionKey; }
        public String getOldId() { return oldId; }

        @Override
        public boolean equals(Object o) {
            return o instanceof Id other
                    && Objects.equals(tenantId, other.tenantId)
                    && Objects.equals(definitionKey, other.definitionKey)
                    && Objects.equals(oldId, other.oldId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(tenantId, definitionKey, oldId);
        }
    }

    @EmbeddedId
    private Id id;

    @Column(name = "new_id", nullable = false)
    private UUID newId;

    @Column(name = "migrated_at", nullable = false)
    private Instant migratedAt = Instant.now();

    public MigrationMapEntity() {
    }

    public MigrationMapEntity(String tenantId, String definitionKey,
                              long oldId, UUID newId) {
        this.id = new Id(tenantId, definitionKey, Long.toString(oldId));
        this.newId = newId;
    }

    public Id getId() { return id; }
    public long legacyId() { return Long.parseLong(id.getOldId()); }
    public UUID getNewId() { return newId; }
    public Instant getMigratedAt() { return migratedAt; }
}
