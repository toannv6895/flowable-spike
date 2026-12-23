package com.example.spike.search.infrastructure.persistence;

import java.time.Instant;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Variable extractor configuration per definition (Flyway V9). */
@Entity
@Table(name = "search_variable_extractor")
public class SearchVariableExtractorEntity {
    @Id
    @Column(name = "id", nullable = false)
    private String id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(name = "item_type", nullable = false)
    private String itemType;
    @Column(name = "definition_key", nullable = false)
    private String definitionKey;
    @Column(name = "variable_names_json", nullable = false, columnDefinition = "text")
    private String variableNamesJson;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public SearchVariableExtractorEntity() {
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getItemType() { return itemType; }
    public void setItemType(String itemType) { this.itemType = itemType; }
    public String getDefinitionKey() { return definitionKey; }
    public void setDefinitionKey(String definitionKey) { this.definitionKey = definitionKey; }
    public String getVariableNamesJson() { return variableNamesJson; }
    public void setVariableNamesJson(String variableNamesJson) { this.variableNamesJson = variableNamesJson; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
