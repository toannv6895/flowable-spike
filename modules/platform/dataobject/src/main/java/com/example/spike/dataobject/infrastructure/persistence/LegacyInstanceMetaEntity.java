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
 * Siêu dữ liệu phía cũ phải giữ nguyên qua cắt chuyển để API cũ
 * không đổi mặt: {@code version} cũ (record rowVersion bắt đầu lại
 * từ 1 nên cần offset), {@code createdAt/createdBy} gốc (phía record
 * ghi thời điểm/actor chuyển đổi). Adapter cộng offset khi trả về;
 * rollback ghi lại đúng các giá trị này. Bảng đề xuất V33.
 */
@Entity
@Table(name = "do_legacy_instance_meta")
public class LegacyInstanceMetaEntity {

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

    @Column(name = "version_offset", nullable = false)
    private long versionOffset;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(name = "created_by")
    private String createdBy;

    public LegacyInstanceMetaEntity() {
    }

    public LegacyInstanceMetaEntity(String tenantId, String definitionKey,
                                    long oldId, long versionOffset,
                                    Instant createdAt, String createdBy) {
        this.id = new Id(tenantId, definitionKey, Long.toString(oldId));
        this.versionOffset = versionOffset;
        this.createdAt = createdAt;
        this.createdBy = createdBy;
    }

    /** Tính lại offset khi cắt chuyển lại sau rollback: version phía
     *  cũ có thể đã tăng trong lúc LEGACY, rowVersion phía record
     *  giữ nguyên từ lần trước. */
    public void recalculate(long versionOffset, Instant createdAt, String createdBy) {
        this.versionOffset = versionOffset;
        if (createdAt != null) {
            this.createdAt = createdAt;
        }
        if (createdBy != null) {
            this.createdBy = createdBy;
        }
    }

    public Id getId() { return id; }
    public long getVersionOffset() { return versionOffset; }
    public Instant getCreatedAt() { return createdAt; }
    public String getCreatedBy() { return createdBy; }
}
