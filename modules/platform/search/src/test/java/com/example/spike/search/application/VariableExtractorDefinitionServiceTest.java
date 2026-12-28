package com.example.spike.search.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import com.example.spike.expression.application
        .DefaultExpressionEngine;
import com.example.spike.search.api.SearchException;
import com.example.spike.search.application.SearchIndexingService
        .ExtractorReindexScope;
import com.example.spike.search.infrastructure.persistence.VariableExtractorDefinitionEntity;
import com.example.spike.search.infrastructure.persistence.VariableExtractorDefinitionRepository;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** B2 versioned CRUD against an in-memory repository stub. */
class VariableExtractorDefinitionServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final SearchIndexingService indexing =
            mock(SearchIndexingService.class);
    private final List<VariableExtractorDefinitionEntity> rows =
            new ArrayList<>();

    private VariableExtractorDefinitionService service() {
        VariableExtractorDefinitionRepository repository =
                mock(VariableExtractorDefinitionRepository.class);
        when(repository.save(any())).thenAnswer(invocation -> {
            VariableExtractorDefinitionEntity entity =
                    invocation.getArgument(0);
            if (!rows.contains(entity)) {
                rows.add(entity);
            }
            return entity;
        });
        when(repository.findByTenantIdOrderByNameAsc(any()))
                .thenAnswer(invocation -> rows.stream()
                        .filter(r -> r.getTenantId()
                                .equals(invocation.getArgument(0)))
                        .toList());
        when(repository
                .findByTenantIdAndExtractorKeyOrderByVersionDesc(
                        any(), any()))
                .thenAnswer(invocation -> rows.stream()
                        .filter(r -> r.getTenantId()
                                        .equals(invocation
                                                .getArgument(0))
                                && r.getExtractorKey().equals(
                                        invocation.getArgument(1)))
                        .sorted((a, b) -> Integer.compare(
                                b.getVersion(), a.getVersion()))
                        .toList());
        var engine = new DefaultExpressionEngine();
        return new VariableExtractorDefinitionService(repository,
                indexing,
                new ExtractorTransform(engine, engine, engine));
    }

    private static final String BODY = """
            {"key":"loanFields","extends":"work",
             "variableExtractors":[{"filter":{"name":"amount"},
               "path":"/value","to":"amountValue","type":"double"}]}
            """;

    @Test
    void deployIncrementsVersionAndSoftDeleteHides() {
        var service = service();
        assertThat(service.deployModel("t1", "loanFields",
                mapper.readTree(BODY)).version()).isEqualTo(1);
        var second = service.deployModel("t1", "loanFields",
                mapper.readTree(BODY));
        assertThat(second.version()).isEqualTo(2);
        assertThat(second.content().path("version").asInt())
                .isEqualTo(2);
        assertThat(service.listModels("t1")).hasSize(1);
        service.deleteModel("t1", "loanFields");
        assertThat(service.listModels("t1")).isEmpty();
        assertThatThrownBy(() -> service.getModel("t1", "loanFields"))
                .isInstanceOf(SearchException.class)
                .extracting(e -> ((SearchException) e).getStatus())
                .isEqualTo(404);
        // Redeploy after delete continues the version sequence.
        assertThat(service.deployModel("t1", "loanFields",
                mapper.readTree(BODY)).version()).isEqualTo(3);
    }

    @Test
    void otherTenantSees404() {
        var service = service();
        service.deployModel("t1", "loanFields", mapper.readTree(BODY));
        assertThatThrownBy(() -> service.getModel("t2", "loanFields"))
                .isInstanceOf(SearchException.class)
                .extracting(e -> ((SearchException) e).getStatus())
                .isEqualTo(404);
        assertThat(service.listModels("t2")).isEmpty();
    }

    @Test
    void deployValidatesDefinitionAndTransform() {
        var service = service();
        assertThatThrownBy(() -> service.deployModel("t1", "k",
                mapper.readTree("{\"key\":\"k\",\"extends\":\"nope\"}")))
                .isInstanceOf(ExtractorDefinitionException.class);
        assertThatThrownBy(() -> service.deployModel("t1", "k",
                mapper.readTree("""
                        {"key":"k","extends":"work",
                         "variableExtractors":[
                           {"filter":{"name":"v"},"path":"/a",
                            "to":"t","type":"string","transform":true,
                            "transformExpression":
                              "${value.toUpperCase()}"}]}
                        """)))
                .isInstanceOf(ExtractorDefinitionException.class)
                .hasMessageContaining("upper(value)");
        assertThat(rows).isEmpty();
    }

    @Test
    void previewRunsEngineWithoutIndexWrite() {
        var service = service();
        service.deployModel("t1", "loanFields", mapper.readTree(BODY));
        var result = service.preview("t1", "loanFields",
                mapper.readTree("{\"variables\":{\"amount\":"
                        + "{\"value\":42.5}}}"));
        assertThat(((java.util.Map<?, ?>) result.get("variables"))
                .get("amountValue")).isEqualTo(42.5);
        assertThat(result.get("warnings")).isEqualTo(List.of());
        // Invalid draft fails validation.
        assertThatThrownBy(() -> service.preview("t1", "loanFields",
                mapper.readTree("{\"definition\":{\"key\":"
                        + "\"loanFields\",\"extends\":\"nope\"}}")))
                .isInstanceOf(ExtractorDefinitionException.class)
                .extracting(e -> ((ExtractorDefinitionException) e)
                        .getStatus())
                .isEqualTo(422);
        // Unknown key without draft: 404.
        assertThatThrownBy(() -> service.preview("t1", "missing",
                mapper.readTree("{}")))
                .isInstanceOf(SearchException.class)
                .extracting(e -> ((SearchException) e).getStatus())
                .isEqualTo(404);
    }

    private static final String V1 = """
            {"key":"loanFields","extends":"case-instances",
             "variableProperties":[
               {"name":"amount","type":"double"},
               {"name":"region","type":"string","analyzer":"standard"}],
             "variableExtractors":[
               {"filter":{"name":"loan","scopeDefinitionKey":"loan"},
                "path":"/total","to":"loanTotal","type":"double"},
               {"filter":{"name":"loanAmount",
                          "scopeDefinitionKey":"loan"},
                "to":"amount","type":"double"},
               {"filter":{"name":"regionName"},"to":"region",
                "type":"string"}]}
            """;

    /** V2 drops loanTotal + region, keeps amount, widens scope. */
    private static final String V2 = """
            {"key":"loanFields","extends":"case-instances",
             "variableProperties":[{"name":"amount","type":"double"}],
             "variableExtractors":[
               {"filter":{"name":"loanAmount"},"to":"amount",
                "type":"double"}]}
            """;

    @Test
    void deployScrubsRemovedTargetsAndSchedulesScopedReindex() {
        var service = service();
        service.deployModel("t1", "loanFields", mapper.readTree(V1));
        var first = org.mockito.ArgumentCaptor.forClass(
                ExtractorReindexScope.class);
        verify(indexing).scrubExtractorTargets(eq("t1"),
                first.capture());
        assertThat(first.getValue().removedVariableTargets())
                .isEmpty();
        assertThat(first.getValue().removedCustomTargets()).isEmpty();
        // One unscoped extractor (region) => unscoped scope.
        assertThat(first.getValue().scopeDefinitionKeys()).isEmpty();

        service.deployModel("t1", "loanFields", mapper.readTree(V2));
        var scopes = org.mockito.ArgumentCaptor.forClass(
                ExtractorReindexScope.class);
        verify(indexing, times(2)).scrubExtractorTargets(eq("t1"),
                scopes.capture());
        ExtractorReindexScope diff = scopes.getAllValues().get(1);
        assertThat(diff.extendsType()).isEqualTo("case-instances");
        assertThat(diff.extractorKey()).isEqualTo("loanFields");
        assertThat(diff.removedVariableTargets())
                .containsExactly("loanTotal");
        // QA D2 fingerprint diff: amount's scope widened
        // (loan -> unscoped), so its old value scrubs too;
        // region was removed outright.
        assertThat(diff.removedCustomTargets())
                .containsExactlyInAnyOrder("region", "amount");
        // Old side had an unscoped extractor: scope stays unscoped
        // even though V2 is unscoped too; narrowed keys never hide
        // rows the old definition touched.
        assertThat(diff.scopeDefinitionKeys()).isEmpty();
        verify(indexing, times(2)).scheduleExtractorReindex(eq("t1"),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void deleteScrubsEveryTargetAndSchedulesReindex() {
        var service = service();
        service.deployModel("t1", "loanFields", mapper.readTree(V1));
        service.deleteModel("t1", "loanFields");
        var scopes = org.mockito.ArgumentCaptor.forClass(
                ExtractorReindexScope.class);
        verify(indexing, times(2)).scrubExtractorTargets(eq("t1"),
                scopes.capture());
        ExtractorReindexScope diff = scopes.getAllValues().get(1);
        assertThat(diff.removedVariableTargets())
                .containsExactly("loanTotal");
        assertThat(diff.removedCustomTargets())
                .containsExactlyInAnyOrder("amount", "region");
        verify(indexing, times(2)).scheduleExtractorReindex(eq("t1"),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void suppressedDeployScrubsNowAndReindexesOnlyOnFlush() {
        var service = service();
        service.deployModelSuppressed("t1", "loanFields",
                mapper.readTree(V1));
        service.deployModelSuppressed("t1", "loanFields",
                mapper.readTree(V2));
        // Scrub is synchronous per model even when suppressed.
        verify(indexing, times(2)).scrubExtractorTargets(eq("t1"),
                org.mockito.ArgumentMatchers.any());
        verify(indexing, never()).scheduleExtractorReindex(eq("t1"),
                org.mockito.ArgumentMatchers.any());
        service.flushPendingReindex("t1");
        // Deploy + redeploy of one extractor merge into one scope.
        verify(indexing, times(1)).scheduleExtractorReindex(eq("t1"),
                org.mockito.ArgumentMatchers.any());
        // Second flush is a no-op.
        service.flushPendingReindex("t1");
        verify(indexing, times(1)).scheduleExtractorReindex(eq("t1"),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void snapshotVersionAndRowsForPackageAndWhereUsed() {
        var service = service();
        service.deployModel("t1", "loanFields", mapper.readTree(V1));
        assertThat(service.modelVersion("t1", "loanFields"))
                .isEqualTo(1);
        assertThat(service.modelSnapshot("t1", "loanFields")
                .path("key").asText()).isEqualTo("loanFields");
        assertThat(service.rows("t1")).hasSize(1);
        assertThat(service.rows("t1").get(0).contentJson())
                .contains("\"scopeDefinitionKey\":\"loan\"");
        service.deleteModel("t1", "loanFields");
        assertThat(service.rows("t1")).isEmpty();
    }
}
