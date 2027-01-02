package com.example.spike.recordstore.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.example.spike.datasource.api.DataSourceActor;
import com.example.spike.datasource.api.DataSourceException;
import com.example.spike.datasource.api.PageRequest;
import com.example.spike.datasource.api.QueryRequest;
import com.example.spike.expression.api.ExpressionSource;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordDefinitionService;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;

/**
 * QA Q2 vong 4 root 2 seeded regression: record datasource search
 * non-empty khong 500 (truoc day withSearch dua synthetic id vao
 * CONTAINS, QueryCompiler.requireField fail), chi search cot he
 * thong text + truong chuoi searchable khong taint, row mask cho
 * non-steward, loi store dich thanh 400 thay vi INTERNAL_ERROR.
 */
class RecordDataSourceProviderTest {

    private static FieldDef field(String name, String type,
            boolean searchable, boolean sensitive, String computed) {
        return new FieldDef(name, type, FieldKind.SCALAR, false, false,
                searchable, searchable, false, null,
                computed == null ? null
                        : new ExpressionSource(computed, "spel", 1, false),
                null, null, null, null, null, null, Map.of(), null,
                false, sensitive, null, null);
    }

    private RecordTypeDefinition definition() {
        return new RecordTypeDefinition("t1", "order", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                List.of(field("code", "string", true, false, null),
                        field("note", "string", false, false, null),
                        field("salary", "decimal", false, true, null),
                        field("pay2", "decimal", false, false,
                                "salary * 2")),
                List.of(), null, "hash", Map.of());
    }

    private RecordView view() {
        return new RecordView(UUID.randomUUID(), "t1", "order", 1,
                null, null, "V-1", "V-1", "open",
                Map.of("code", "V-1", "note", "hello", "salary", 8101,
                        "pay2", 16202),
                1L, Instant.now(), "alice", Instant.now(), "alice",
                null);
    }

    private List<String> comparisonFields(RecordQuery.FilterNode node) {
        if (node instanceof RecordQuery.FilterNode.Comparison cmp) {
            return List.of(cmp.field());
        }
        if (node instanceof RecordQuery.FilterNode.Or or) {
            return or.children().stream()
                    .flatMap(c -> comparisonFields(c).stream()).toList();
        }
        if (node instanceof RecordQuery.FilterNode.And and) {
            return and.children().stream()
                    .flatMap(c -> comparisonFields(c).stream()).toList();
        }
        return List.of();
    }

    @Test
    void searchBuildsOnlyCompilerAcceptedContainsAndMasksRow() {
        RecordStore store = mock(RecordStore.class);
        RecordDefinitionService definitions =
                mock(RecordDefinitionService.class);
        when(definitions.published("t1", "order"))
                .thenReturn(Optional.of(definition()));
        AtomicReference<RecordQuery> captured = new AtomicReference<>();
        when(store.query(any(), eq("order"), any())).thenAnswer(inv -> {
            captured.set(inv.getArgument(2));
            return new RecordPage(List.of(view()), null, 1);
        });
        var provider = new RecordDataSourceProvider(store, definitions);
        var actor = new DataSourceActor("t1", "alice",
                Set.of("access-design"));
        var descriptor = provider.describe(actor, "record:order")
                .orElseThrow();

        var result = provider.query(actor, descriptor,
                new QueryRequest(List.of("code", "salary"), null,
                        List.of(), PageRequest.of(0, 10), "V-1",
                        Map.of())).orElseThrow();

        List<String> fields = comparisonFields(captured.get().filter());
        assertThat(fields).contains("code", "status", "businessKey",
                "externalId", "createdBy", "updatedBy");
        assertThat(fields).doesNotContain("id", "note", "salary",
                "pay2", "rowVersion", "createdAt", "updatedAt");
        assertThat(result.rows()).hasSize(1);
        assertThat(result.rows().get(0).get("code")).isEqualTo("V-1");
        assertThat(result.rows().get(0).get("salary"))
                .isEqualTo("***");
        assertThat(result.rows().get(0).get("pay2")).isEqualTo("***");
        assertThat(result.rows().toString()).doesNotContain("8101",
                "16202");
    }

    @Test
    void storeQueryErrorTranslatedTo400Not500() {
        RecordStore store = mock(RecordStore.class);
        RecordDefinitionService definitions =
                mock(RecordDefinitionService.class);
        when(definitions.published("t1", "order"))
                .thenReturn(Optional.of(definition()));
        when(store.query(any(), eq("order"), any())).thenThrow(
                new RecordStoreException(
                        ErrorCodes.QUERY_FIELD_NOT_ALLOWED,
                        "Truong id khong co trong dinh nghia"));
        var provider = new RecordDataSourceProvider(store, definitions);
        var actor = new DataSourceActor("t1", "alice",
                Set.of("access-design"));
        var descriptor = provider.describe(actor, "record:order")
                .orElseThrow();
        assertThatThrownBy(() -> provider.query(actor, descriptor,
                new QueryRequest(List.of("code"), null, List.of(),
                        PageRequest.of(0, 10), "V-1", Map.of())))
                .isInstanceOf(DataSourceException.class)
                .satisfies(e -> assertThat(
                        ((DataSourceException) e).getStatus())
                        .isEqualTo(400));
    }
}
