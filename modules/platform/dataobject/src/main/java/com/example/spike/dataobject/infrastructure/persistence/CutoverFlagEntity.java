package com.example.spike.dataobject.infrastructure.persistence;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * Cờ cắt chuyển theo (tenant, definition) — sổ sách của adapter,
 * không phải dữ liệu nghiệp vụ. Không có hàng = LEGACY. Bảng do
 * Flyway tạo ở profile postgres (đề xuất V33 trong gd1-devE.md,
 * integrator sở hữu migration); H2 dev Hibernate tự tạo.
 */
@Entity
@Table(name = "do_cutover_flag")
public class CutoverFlagEntity {

    @Embeddable
    public static class Id implements Serializable {
        @Column(name = "tenant_id", nullable = false)
        private String tenantId;
        @Column(name = "definition_key", nullable = false)
        private String definitionKey;

        public Id() {
        }

        public Id(String tenantId, String definitionKey) {
            this.tenantId = tenantId;
            this.definitionKey = definitionKey;
        }

        public String getTenantId() { return tenantId; }
        public String getDefinitionKey() { return definitionKey; }

        @Override
        public boolean equals(Object o) {
            return o instanceof Id other
                    && Objects.equals(tenantId, other.tenantId)
                    && Objects.equals(definitionKey, other.definitionKey);
        }

        @Override
        public int hashCode() {
            return Objects.hash(tenantId, definitionKey);
        }
    }

    @EmbeddedId
    private Id id;

    @Column(nullable = false)
    private String state;

    private String checksum;

    @Column(name = "migrated_count", nullable = false)
    private long migratedCount;

    @Column(name = "cutover_at")
    private Instant cutoverAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @Column(name = "updated_by")
    private String updatedBy;

    public CutoverFlagEntity() {
    }

    public CutoverFlagEntity(String tenantId, String definitionKey, String state) {
        this.id = new Id(tenantId, definitionKey);
        this.state = state;
    }

    public void transition(String newState, String actorId) {
        this.state = newState;
        this.updatedAt = Instant.now();
        this.updatedBy = actorId;
    }

    public void markCutover(String checksumValue, long count, String actorId) {
        this.checksum = checksumValue;
        this.migratedCount = count;
        this.cutoverAt = Instant.now();
        this.updatedAt = Instant.now();
        this.updatedBy = actorId;
    }

    public Id getId() { return id; }
    public String getState() { return state; }
    public String getChecksum() { return checksum; }
    public long getMigratedCount() { return migratedCount; }
    public Instant getCutoverAt() { return cutoverAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public String getUpdatedBy() { return updatedBy; }
}
