package com.example.spike.search.infrastructure.persistence;

import java.time.Instant;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * Extracted typed variable or custom field of an indexed item
 * (Flyway V9, extended V89): legacy/virtual rows keep
 * {@code fieldName = ""}; custom-field rows carry the declared
 * field name plus analyzer and extractor provenance for scrub.
 */
@Entity
// Unique key mirrors Flyway V9: the dev/test profile runs with
// Flyway off and Hibernate owning DDL, so without the constraint
// here concurrent upserts (live refresh vs rebuild) insert
// duplicate rows and the single-result finder then fails the
// rebuild with "Query did not return a unique result".
@Table(name = "work_index_variable", uniqueConstraints =
        @UniqueConstraint(name = "uq_work_index_variable",
                columnNames = {"tenant_id", "item_type", "item_id",
                        "variable_name", "field_name"}))
public class WorkIndexVariableEntity {
    @Id
    @Column(name = "id", nullable = false)
    private String id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(name = "item_type", nullable = false)
    private String itemType;
    @Column(name = "item_id", nullable = false)
    private String itemId;
    @Column(name = "variable_name", nullable = false)
    private String variableName;
    @Column(name = "value_type", nullable = false)
    private String valueType;
    @Column(name = "text_value", columnDefinition = "text")
    private String textValue;
    @Column(name = "long_value")
    private Long longValue;
    @Column(name = "double_value")
    private Double doubleValue;
    @Column(name = "boolean_value")
    private Boolean booleanValue;
    // V89 custom-field columns. fieldName defaults to "" in Java as
    // well as in DDL: the H2/dev profile creates the table from
    // this entity (Flyway off) and pre-B6 adapter inserts do not
    // set it, so a null would violate the not-null column.
    @Column(name = "field_name", nullable = false)
    private String fieldName = "";
    @Column(name = "date_value")
    private Instant dateValue;
    @Column(name = "analyzer")
    private String analyzer;
    @Column(name = "extractor_key")
    private String extractorKey;
    @Column(name = "extractor_version")
    private Integer extractorVersion;

    public WorkIndexVariableEntity() {
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getItemType() { return itemType; }
    public void setItemType(String itemType) { this.itemType = itemType; }
    public String getItemId() { return itemId; }
    public void setItemId(String itemId) { this.itemId = itemId; }
    public String getVariableName() { return variableName; }
    public void setVariableName(String variableName) { this.variableName = variableName; }
    public String getValueType() { return valueType; }
    public void setValueType(String valueType) { this.valueType = valueType; }
    public String getTextValue() { return textValue; }
    public void setTextValue(String textValue) { this.textValue = textValue; }
    public Long getLongValue() { return longValue; }
    public void setLongValue(Long longValue) { this.longValue = longValue; }
    public Double getDoubleValue() { return doubleValue; }
    public void setDoubleValue(Double doubleValue) { this.doubleValue = doubleValue; }
    public Boolean getBooleanValue() { return booleanValue; }
    public void setBooleanValue(Boolean booleanValue) { this.booleanValue = booleanValue; }
    public String getFieldName() { return fieldName; }
    public void setFieldName(String fieldName) {
        this.fieldName = fieldName == null ? "" : fieldName;
    }
    public Instant getDateValue() { return dateValue; }
    public void setDateValue(Instant dateValue) { this.dateValue = dateValue; }
    public String getAnalyzer() { return analyzer; }
    public void setAnalyzer(String analyzer) { this.analyzer = analyzer; }
    public String getExtractorKey() { return extractorKey; }
    public void setExtractorKey(String extractorKey) { this.extractorKey = extractorKey; }
    public Integer getExtractorVersion() { return extractorVersion; }
    public void setExtractorVersion(Integer extractorVersion) { this.extractorVersion = extractorVersion; }
}
