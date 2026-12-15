package com.example.spike.masterdata.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "md_collection",
        uniqueConstraints = @UniqueConstraint(columnNames = {"tenant_id", "collection_key", "version"}))
public class MasterDataEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "collection_key", nullable = false)
    private String collectionKey;

    @Column(nullable = false)
    private int version;

    @Column(name = "collection_json", nullable = false, length = 100000)
    private String collectionJson;

    @Column(nullable = false)
    private Instant updatedAt = Instant.now();

    public MasterDataEntity() {
    }

    public MasterDataEntity(String tenantId, String collectionKey, int version, String collectionJson) {
        this.tenantId = tenantId;
        this.collectionKey = collectionKey;
        this.version = version;
        this.collectionJson = collectionJson;
    }

    public String getCollectionKey() { return collectionKey; }
    public int getVersion() { return version; }
    public String getCollectionJson() { return collectionJson; }
}
