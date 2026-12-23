package com.example.spike.sla.api;

import java.util.List;

import tools.jackson.databind.JsonNode;

/**
 * SLA definition door for app-package composition, the page
 * datasource and the work sample seed (step 6c, DL-6-9). Snapshot
 * content and version come from one read of the latest definition.
 * Consumer modules are allowlisted in ArchitectureRatchetTest
 * (design, page, work).
 */
public interface SlaDefinitions {

    record Snapshot(JsonNode content, int version) {
    }

    /** Page-datasource row facts, effective values already resolved. */
    record DefinitionSummary(String key, String name,
                             String description, String tenantId,
                             Integer version, String slaType,
                             String businessCalendarType,
                             String businessCalendarValue,
                             String timezone,
                             String completionDueDateValue,
                             String completionDueDateTimeUnit,
                             String inProgressStartDueDateValue,
                             String inProgressStartDueDateTimeUnit) {
    }

    /** Latest-definition row for reference scans (design only). */
    record DefinitionRow(String key, String definitionJson) {
    }

    Snapshot snapshot(String tenant, String key);

    /** Deploys the definition content; returns the new version. */
    int deployDefinition(String tenant, JsonNode content, String actor);

    /** Fails with SlaException when no such definition exists. */
    void requireDefinition(String tenant, String key);

    List<DefinitionSummary> listDefinitions(String tenant);

    /** Latest row per key, in repository order. */
    List<DefinitionRow> rows(String tenant);
}
