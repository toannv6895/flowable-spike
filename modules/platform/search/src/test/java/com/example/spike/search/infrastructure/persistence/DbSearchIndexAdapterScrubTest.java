package com.example.spike.search.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.example.spike.search.application.SearchIndexPort;
import com.example.spike.search.domain.SearchIndexItem;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

/**
 * QA D1 (2026-12-27): scrubbing one definition deletes only rows
 * stamped with its extractor key, split by mode, inside its
 * scope. Another definition's same-named target, a legacy
 * variable (extractor_key null) and the other mode's row survive.
 */
class DbSearchIndexAdapterScrubTest {

    private final List<WorkIndexItemEntity> items = new ArrayList<>();
    private final List<WorkIndexVariableEntity> rows =
            new ArrayList<>();
    private DbSearchIndexAdapter adapter;

    @BeforeEach
    void setUp() {
        WorkIndexItemRepository itemRepo =
                mock(WorkIndexItemRepository.class);
        when(itemRepo.findByTenantIdAndItemTypeAndItemId(
                anyString(), anyString(), anyString()))
                .thenAnswer(invocation -> items.stream()
                        .filter(e -> e.getItemType()
                                        .equals(invocation
                                                .getArgument(1))
                                && e.getItemId().equals(
                                        invocation.getArgument(2)))
                        .findFirst());
        when(itemRepo.findByTenantIdAndItemId(anyString(),
                anyString()))
                .thenAnswer(invocation -> items.stream()
                        .filter(e -> e.getItemId()
                                .equals(invocation.getArgument(1)))
                        .toList());
        when(itemRepo.save(any())).thenAnswer(invocation -> {
            WorkIndexItemEntity entity = invocation.getArgument(0);
            if (!items.contains(entity)) {
                items.add(entity);
            }
            return entity;
        });
        WorkIndexVariableRepository variableRepo =
                mock(WorkIndexVariableRepository.class);
        when(variableRepo.findByTenantIdAndExtractorKey(anyString(),
                anyString()))
                .thenAnswer(invocation -> rows.stream()
                        .filter(r -> invocation.getArgument(1)
                                .equals(r.getExtractorKey()))
                        .toList());
        when(variableRepo.findByTenantIdAndItemTypeAndItemId(
                anyString(), anyString(), anyString()))
                .thenAnswer(invocation -> rows.stream()
                        .filter(r -> r.getItemType()
                                        .equals(invocation
                                                .getArgument(1))
                                && r.getItemId().equals(
                                        invocation.getArgument(2)))
                        .toList());
        when(variableRepo.save(any())).thenAnswer(invocation -> {
            WorkIndexVariableEntity row = invocation.getArgument(0);
            rows.add(row);
            return row;
        });
        org.mockito.Mockito.doAnswer(invocation -> {
            Iterable<WorkIndexVariableEntity> deleted =
                    invocation.getArgument(0);
            deleted.forEach(rows::remove);
            return null;
        }).when(variableRepo).deleteAll(any(Iterable.class));
        org.mockito.Mockito.doAnswer(invocation -> {
            rows.removeIf(r -> r.getItemType()
                            .equals(invocation.getArgument(1))
                    && r.getItemId()
                            .equals(invocation.getArgument(2)));
            return null;
        }).when(variableRepo).deleteByItem(anyString(), anyString(),
                anyString());
        PlatformTransactionManager txManager =
                mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any()))
                .thenReturn(mock(TransactionStatus.class));
        adapter = new DbSearchIndexAdapter(itemRepo, variableRepo,
                mock(WorkIndexParticipantRepository.class),
                mock(EntityManager.class), txManager);
    }

    private WorkIndexItemEntity item(String type, String id,
                                     String definitionKey,
                                     String parentId,
                                     String scopeType,
                                     String variablesJson) {
        WorkIndexItemEntity entity = new WorkIndexItemEntity();
        entity.setId("row-" + id);
        entity.setTenantId("t1");
        entity.setItemType(type);
        entity.setItemId(id);
        entity.setDefinitionKey(definitionKey);
        entity.setParentId(parentId);
        entity.setScopeType(scopeType);
        entity.setVariablesJson(variablesJson);
        entity.setSearchText("x");
        entity.setIndexedAt(Instant.now());
        items.add(entity);
        return entity;
    }

    private void row(String type, String itemId, String variableName,
                     String fieldName, String extractorKey,
                     String textValue) {
        WorkIndexVariableEntity row = new WorkIndexVariableEntity();
        row.setId("v-" + type + itemId + variableName + fieldName
                + extractorKey);
        row.setTenantId("t1");
        row.setItemType(type);
        row.setItemId(itemId);
        row.setVariableName(variableName);
        row.setFieldName(fieldName);
        row.setExtractorKey(extractorKey);
        row.setExtractorVersion(extractorKey == null ? null : 1);
        row.setValueType("string");
        row.setTextValue(textValue);
        rows.add(row);
    }

    private SearchIndexPort.ScrubScope scope(String extendsType,
                                             Set<String> scopeKeys,
                                             String key,
                                             Set<String> virtual,
                                             Set<String> custom) {
        return new SearchIndexPort.ScrubScope(extendsType, scopeKeys,
                key, virtual, custom);
    }

    @Test
    void twoDefinitionsSameTargetDeleteOneLeavesOtherIntact() {
        // extA extends case-instances, extB process-instances;
        // both produce virtual "amount".
        WorkIndexItemEntity caseItem = item("case", "c1", "loan",
                null, "cmmn", "{\"amount\":100}");
        WorkIndexItemEntity processItem = item("process", "p1",
                "order", null, "bpmn", "{\"amount\":200}");
        row("case", "c1", "amount", "", "extA", "100");
        row("process", "p1", "amount", "", "extB", "200");

        var result = adapter.scrubExtractor("t1",
                scope("case-instances", Set.of(), "extA",
                        Set.of("amount"), Set.of()),
                item -> "text");

        assertThat(result.itemsChanged()).isEqualTo(1);
        assertThat(caseItem.getVariablesJson())
                .doesNotContain("amount");
        assertThat(processItem.getVariablesJson())
                .contains("\"amount\":200");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getExtractorKey()).isEqualTo("extB");
    }

    @Test
    void legacyAndCrossModeRowsSurviveModelScrub() {
        WorkIndexItemEntity caseItem = item("case", "c1", "loan",
                null, "cmmn", "{\"amount\":100,\"region\":\"HN\"}");
        // Legacy virtual amount (no stamp), custom region stamped
        // extA, custom amount stamped extB.
        row("case", "c1", "amount", "", null, "100");
        row("case", "c1", "region", "region", "extA", "HN");
        row("case", "c1", "amount", "amount", "extB", "100");

        // Virtual scrub of extA must not delete the legacy
        // variable, the custom rows, or variables_json entries.
        var result = adapter.scrubExtractor("t1",
                scope("case-instances", Set.of(), "extA",
                        Set.of("amount"), Set.of()),
                item -> "text");
        assertThat(result.itemsChanged()).isZero();
        assertThat(rows).hasSize(3);
        assertThat(caseItem.getVariablesJson()).contains("amount");

        // Custom scrub of extA removes only its custom region.
        result = adapter.scrubExtractor("t1",
                scope("case-instances", Set.of(), "extA",
                        Set.of(), Set.of("region", "amount")),
                item -> "text");
        assertThat(result.itemsChanged()).isEqualTo(1);
        assertThat(rows).hasSize(2);
        assertThat(rows.stream().map(
                WorkIndexVariableEntity::getExtractorKey))
                .containsExactlyInAnyOrder(null, "extB");
        // variables_json untouched by a custom-mode scrub.
        assertThat(caseItem.getVariablesJson()).contains("amount");
    }

    @Test
    void scrubLimitedToScopeKeysAndInheritingTasks() {
        WorkIndexItemEntity inScope = item("case", "c1", "loan",
                null, "cmmn", "{\"amount\":1}");
        WorkIndexItemEntity outScope = item("case", "c2", "other",
                null, "cmmn", "{\"amount\":2}");
        WorkIndexItemEntity task = item("task", "t9", "approve",
                "c1", "cmmn", "{\"amount\":3}");
        row("case", "c1", "amount", "", "extA", "1");
        row("case", "c2", "amount", "", "extA", "2");
        row("task", "t9", "amount", "", "extA", "3");

        var result = adapter.scrubExtractor("t1",
                scope("case-instances", Set.of("loan"), "extA",
                        Set.of("amount"), Set.of()),
                item -> "text");

        // c1 + inheriting task t9 scrubbed, c2 (other scope) kept.
        assertThat(result.itemsChanged()).isEqualTo(2);
        assertThat(inScope.getVariablesJson())
                .doesNotContain("amount");
        assertThat(task.getVariablesJson()).doesNotContain("amount");
        assertThat(outScope.getVariablesJson())
                .contains("\"amount\":2");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getItemId()).isEqualTo("c2");
    }

    @Test
    void legacyScrubLeavesModelRowsIntact() {
        WorkIndexItemEntity caseItem = item("case", "c1", "loan",
                null, "cmmn",
                "{\"amount\":100,\"legacyNote\":\"x\"}");
        row("case", "c1", "amount", "", "extA", "100");
        row("case", "c1", "legacyNote", "", null, "x");
        row("case", "c1", "amount", "amount", "extA", "100");

        var result = adapter.scrubVariables("t1",
                List.of(new SearchIndexPort.ItemRef("case", "c1")),
                Set.of("amount", "legacyNote"), item -> "text");

        assertThat(result.itemsChanged()).isEqualTo(1);
        // Model virtual amount stays; legacy note removed.
        assertThat(caseItem.getVariablesJson()).contains("amount")
                .doesNotContain("legacyNote");
        assertThat(rows).hasSize(2);
        assertThat(rows.stream().allMatch(
                r -> "extA".equals(r.getExtractorKey()))).isTrue();
    }

    @Test
    void upsertStampsVirtualProvenanceOnlyForModelVariables() {
        SearchIndexItem item = new SearchIndexItem("t1", "case",
                "c1", "loan", "Loan", "Case", null, null, "ACTIVE",
                "running", null, null, null, null, "cmmn",
                List.of(), List.of(), List.of(), List.of(), Set.of(),
                Map.of("amount", 100L, "legacyNote", "x"),
                Map.of(), Map.of("amount",
                        new SearchIndexItem.Provenance("extA", 2)),
                Map.of(), "text", Instant.now(), null, null, false,
                false, Instant.now());
        assertThat(adapter.upsert(item)).isTrue();
        WorkIndexVariableEntity amount = rows.stream()
                .filter(r -> r.getVariableName().equals("amount"))
                .findFirst().orElseThrow();
        assertThat(amount.getFieldName()).isEmpty();
        assertThat(amount.getExtractorKey()).isEqualTo("extA");
        assertThat(amount.getExtractorVersion()).isEqualTo(2);
        WorkIndexVariableEntity legacy = rows.stream()
                .filter(r -> r.getVariableName().equals("legacyNote"))
                .findFirst().orElseThrow();
        assertThat(legacy.getExtractorKey()).isNull();
        assertThat(Optional.of(items)).isPresent();
    }
}
