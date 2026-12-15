package com.example.spike.datadictionary.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "dd_dictionary_definition",
        uniqueConstraints = @UniqueConstraint(columnNames = {"tenant_id", "dictionary_key", "version"}))
public class DataDictionaryEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "dictionary_key", nullable = false)
    private String dictionaryKey;

    @Column(nullable = false)
    private int version;

    @Column(name = "definition_json", nullable = false, length = 100000)
    private String definitionJson;

    @Column(nullable = false)
    private Instant deployedAt = Instant.now();

    public DataDictionaryEntity() {
    }

    public DataDictionaryEntity(String tenantId, String dictionaryKey, int version, String definitionJson) {
        this.tenantId = tenantId;
        this.dictionaryKey = dictionaryKey;
        this.version = version;
        this.definitionJson = definitionJson;
    }

    public String getDictionaryKey() { return dictionaryKey; }
    public int getVersion() { return version; }
    public String getDefinitionJson() { return definitionJson; }
}
