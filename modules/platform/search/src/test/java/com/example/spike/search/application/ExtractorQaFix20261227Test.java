package com.example.spike.search.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import com.example.spike.content.api.ContentQuery;
import com.example.spike.engineshared.api.EngineDefinitionReader;
import com.example.spike.expression.application
        .DefaultExpressionEngine;
import com.example.spike.search.api.SearchConstants;
import com.example.spike.search.domain.SearchIndexItem;
import com.example.spike.search.infrastructure.persistence.SearchIndexDirtyRepository;
import com.example.spike.search.infrastructure.persistence.SearchRebuildJobEntity;
import com.example.spike.search.infrastructure.persistence.SearchRebuildJobRepository;
import com.example.spike.security.api.AbacAccess;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * QA assurance fix round 2026-12-27 (D1-D9): reproduction tests
 * written against the defects first, kept as regression tests.
 */
class ExtractorQaFix20261227Test {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final ExtractorTransform TRANSFORM = transform();

    private static ExtractorTransform transform() {
        var engine = new DefaultExpressionEngine();
        return new ExtractorTransform(engine, engine, engine);
    }

    private static ExtractorDefinition parse(String json) {
        return ExtractorDefinitionParser.parse(
                MAPPER.readTree(json), null);
    }

    private static ExtractorEngine.Applicable applicable(String json) {
        return new ExtractorEngine.Applicable(parse(json), 1);
    }

    private static void invalid422(String json) {
        assertThatThrownBy(() -> parse(json))
                .isInstanceOf(ExtractorDefinitionException.class)
                .extracting(e -> ((ExtractorDefinitionException) e)
                        .getStatus())
                .isEqualTo(422);
    }

    // --- D5: credential guard over unknown fields ---

    @Test
    void d5CredentialInUnknownFieldRejected() {
        invalid422("""
                {"key":"k1","extends":"work",
                 "vendorConfig":{"nested":{"apiKey":"plain-value"}},
                 "variableExtractors":[]}
                """);
        invalid422("""
                {"key":"k1","extends":"work",
                 "variableExtractors":[{"filter":{"name":"v"},
                   "path":"/a","to":"t","type":"string",
                   "password":"plain-value"}]}
                """);
        // secret:// reference and non-credential unknown fields pass.
        parse("""
                {"key":"k1","extends":"work",
                 "vendorConfig":{"apiKey":"secret://vault/k"},
                 "futureField":{"x":1},"variableExtractors":[]}
                """);
    }

    @Test
    void d5StandaloneCredentialKeysRejected() {
        // Final round: token/bearer/auth/pwd standing alone slip
        // past the shared guard's compound word list; the parser
        // scan must catch them at any depth, any case.
        for (String key : List.of("token", "bearer", "auth", "pwd",
                "Token", "PWD", "Auth")) {
            invalid422("""
                    {"key":"k1","extends":"work",
                     "vendorConfig":{"nested":{"%s":"plain-value"}},
                     "variableExtractors":[]}
                    """.formatted(key));
        }
        // Inside an array and inside an extractor's unknown field.
        invalid422("""
                {"key":"k1","extends":"work",
                 "vendorConfig":[{"token":"plain-value"}],
                 "variableExtractors":[]}
                """);
        invalid422("""
                {"key":"k1","extends":"work",
                 "variableExtractors":[{"filter":{"name":"v"},
                   "path":"/a","to":"t","type":"string",
                   "auth":"plain-value"}]}
                """);
        // secret:// references pass for every standalone key;
        // non-string values are not credential material.
        parse("""
                {"key":"k1","extends":"work",
                 "vendorConfig":{"token":"secret://vault/t",
                   "bearer":"secret://vault/b",
                   "auth":{"token":"secret://vault/a"},
                   "pwd":123,"futureField":{"x":1}},
                 "variableExtractors":[]}
                """);
    }

    // --- D6: virtual target colliding with reserved names ---

    @Test
    void d6ReservedVirtualTargetRejected() {
        invalid422("""
                {"key":"k1","extends":"work",
                 "variableExtractors":[{"filter":{"name":"v"},
                   "path":"/a","to":"status","type":"string"}]}
                """);
        invalid422("""
                {"key":"k1","extends":"work",
                 "variableExtractors":[{"filter":{"name":"v"},
                   "path":"/a","to":"variables","type":"string"}]}
                """);
    }

    // --- D8: length caps ---

    @Test
    void d8LengthCapsRejected() {
        String longKey = "k" + "a".repeat(255);
        invalid422("{\"key\":\"" + longKey
                + "\",\"extends\":\"work\",\"variableExtractors\":[]}");
        String longName = "n".repeat(256);
        invalid422("{\"key\":\"k1\",\"name\":\"" + longName
                + "\",\"extends\":\"work\",\"variableExtractors\":[]}");
        String longTo = "t" + "a".repeat(255);
        invalid422("""
                {"key":"k1","extends":"work",
                 "variableExtractors":[{"filter":{"name":"v"},
                   "path":"/a","to":"%s","type":"string"}]}
                """.formatted(longTo));
        String longFilter = "f".repeat(256);
        invalid422("""
                {"key":"k1","extends":"work",
                 "variableExtractors":[{"filter":{"name":"%s"},
                   "path":"/a","to":"t","type":"string"}]}
                """.formatted(longFilter));
        String longScope = "s".repeat(256);
        invalid422("""
                {"key":"k1","extends":"work",
                 "variableExtractors":[{"filter":{"name":"v",
                   "scopeDefinitionKey":"%s"},
                   "path":"/a","to":"t","type":"string"}]}
                """.formatted(longScope));
        String longExpression = "value" + " ".repeat(1996);
        invalid422("""
                {"key":"k1","extends":"work",
                 "variableExtractors":[{"filter":{"name":"v"},
                   "path":"/a","to":"t","type":"string",
                   "transform":true,
                   "transformExpression":"%s"}]}
                """.formatted(longExpression));
        // Exactly at the caps passes.
        parse("{\"key\":\"" + "k" + "a".repeat(254)
                + "\",\"name\":\"" + "n".repeat(255)
                + "\",\"extends\":\"work\",\"variableExtractors\":[]}");
    }

    // --- D4: winner by extractor key, not name/list order ---

    @Test
    void d4LaterKeyWinsRegardlessOfNameAndListOrder() {
        // Name order (Alpha < Zulu) disagrees with key order
        // (aaaKey < zzzKey): later-by-key (zzzKey, name Alpha) wins.
        String zzz = """
                {"key":"zzzKey","name":"Alpha","extends":"work",
                 "variableExtractors":[{"filter":{"name":"v"},
                   "path":"/a","to":"shared","type":"string"}]}
                """;
        String aaa = """
                {"key":"aaaKey","name":"Zulu","extends":"work",
                 "variableExtractors":[{"filter":{"name":"v"},
                   "path":"/b","to":"shared","type":"string"}]}
                """;
        Map<String, Object> variables =
                Map.of("v", Map.of("a", "fromZzz", "b", "fromAaa"));
        for (List<ExtractorEngine.Applicable> order : List.of(
                List.of(applicable(aaa), applicable(zzz)),
                List.of(applicable(zzz), applicable(aaa)))) {
            var result = ExtractorEngine.extract(order, "case",
                    "loan", null, null, variables, TRANSFORM);
            assertThat(result.variables())
                    .containsEntry("shared", "fromZzz");
        }
    }

    @Test
    void d4CapFollowsKeyOrder() {
        // Two definitions, 60 targets each: cap 100 keeps all of
        // aaaKey (60) plus the first 40 of zzzKey, whatever the
        // caller list order is.
        StringBuilder aaa = new StringBuilder(
                "{\"key\":\"aaaKey\",\"extends\":\"work\","
                        + "\"variableExtractors\":[");
        StringBuilder zzz = new StringBuilder(
                "{\"key\":\"zzzKey\",\"extends\":\"work\","
                        + "\"variableExtractors\":[");
        Map<String, Object> variables = new java.util.LinkedHashMap<>();
        for (int i = 0; i < 60; i++) {
            if (i > 0) {
                aaa.append(',');
                zzz.append(',');
            }
            aaa.append("{\"filter\":{\"name\":\"v\"},\"path\":\"/a")
                    .append(i).append("\",\"to\":\"a").append(i)
                    .append("\",\"type\":\"string\"}");
            zzz.append("{\"filter\":{\"name\":\"v\"},\"path\":\"/b")
                    .append(i).append("\",\"to\":\"b").append(i)
                    .append("\",\"type\":\"string\"}");
            variables.put("v", Map.of());
        }
        aaa.append("]}");
        zzz.append("]}");
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        for (int i = 0; i < 60; i++) {
            payload.put("a" + i, "A" + i);
            payload.put("b" + i, "B" + i);
        }
        variables.put("v", payload);
        var result = ExtractorEngine.extract(
                List.of(applicable(zzz.toString()),
                        applicable(aaa.toString())),
                "case", "loan", null, null, variables, TRANSFORM);
        assertThat(result.variables()).hasSize(100);
        assertThat(result.variables()).containsKeys("a0", "a59",
                "b0", "b39");
        assertThat(result.variables()).doesNotContainKeys("b40",
                "b59");
    }

    @Test
    void d4CapBlocksOnlyNewTargetsOverwriteStillWins() {
        // Final round: aaaKey fills the 100-target cap; zzzKey
        // first asks for a NEW target (blocked by the cap) and
        // then overwrites t0. The cap must not break the scan:
        // the later-by-key overwrite still wins.
        StringBuilder aaa = new StringBuilder(
                "{\"key\":\"aaaKey\",\"extends\":\"work\","
                        + "\"variableExtractors\":[");
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        for (int i = 0; i < 100; i++) {
            if (i > 0) {
                aaa.append(',');
            }
            aaa.append("{\"filter\":{\"name\":\"v\"},\"path\":\"/a")
                    .append(i).append("\",\"to\":\"t").append(i)
                    .append("\",\"type\":\"string\"}");
            payload.put("a" + i, "A" + i);
        }
        aaa.append("]}");
        String zzz = """
                {"key":"zzzKey","extends":"work",
                 "variableExtractors":[
                   {"filter":{"name":"v"},"path":"/fresh",
                    "to":"brandNew","type":"string"},
                   {"filter":{"name":"v"},"path":"/win",
                    "to":"t0","type":"string"}]}
                """;
        payload.put("fresh", "FRESH");
        payload.put("win", "FROM-ZZZ");
        Map<String, Object> variables = Map.of("v", payload);
        for (List<ExtractorEngine.Applicable> order : List.of(
                List.of(applicable(aaa.toString()), applicable(zzz)),
                List.of(applicable(zzz),
                        applicable(aaa.toString())))) {
            var result = ExtractorEngine.extract(order, "case",
                    "loan", null, null, variables, TRANSFORM);
            assertThat(result.variables()).hasSize(100);
            assertThat(result.variables())
                    .containsEntry("t0", "FROM-ZZZ")
                    .containsEntry("t99", "A99")
                    .doesNotContainKey("brandNew");
            assertThat(result.warnings())
                    .anyMatch(w -> w.contains("target cap"));
            assertThat(result.variableProvenance().get("t0")
                    .extractorKey()).isEqualTo("zzzKey");
        }
    }

    // --- D2: rule change on same target scrubs synchronously ---

    private static final String RULE_V1 = """
            {"key":"k1","extends":"case-instances",
             "variableProperties":[
               {"name":"region","type":"string",
                "analyzer":"standard"}],
             "variableExtractors":[
               {"filter":{"name":"loan",
                          "scopeDefinitionKey":"loan"},
                "path":"/total","to":"loanTotal","type":"double"},
               {"filter":{"name":"regionName",
                          "scopeDefinitionKey":"loan"},
                "to":"region","type":"string"}]}
            """;

    @Test
    void d2ChangedRuleSameTargetIsScrubbed() {
        // Path changed, same target: old value must be scrubbed.
        String pathChanged = RULE_V1.replace("/total", "/netTotal");
        var scopes = VariableExtractorDefinitionService
                .lifecycleScopes(parse(RULE_V1), parse(pathChanged));
        assertThat(scopes).hasSize(1);
        assertThat(scopes.get(0).removedVariableTargets())
                .containsExactly("loanTotal");
        assertThat(scopes.get(0).removedCustomTargets()).isEmpty();

        // Scope narrowed (loan -> other): scrubbed too.
        String scopeChanged = RULE_V1.replaceFirst(
                "\"scopeDefinitionKey\":\"loan\"",
                "\"scopeDefinitionKey\":\"other\"");
        scopes = VariableExtractorDefinitionService
                .lifecycleScopes(parse(RULE_V1), parse(scopeChanged));
        assertThat(scopes.get(0).removedVariableTargets())
                .containsExactly("loanTotal");

        // Analyzer changed on the declared custom field.
        String analyzerChanged = RULE_V1.replace(
                "\"analyzer\":\"standard\"",
                "\"analyzer\":\"keyword\"");
        scopes = VariableExtractorDefinitionService
                .lifecycleScopes(parse(RULE_V1),
                        parse(analyzerChanged));
        assertThat(scopes.get(0).removedCustomTargets())
                .containsExactly("region");
        assertThat(scopes.get(0).removedVariableTargets()).isEmpty();

        // Identical redeploy scrubs nothing.
        scopes = VariableExtractorDefinitionService
                .lifecycleScopes(parse(RULE_V1), parse(RULE_V1));
        assertThat(scopes.get(0).removedVariableTargets()).isEmpty();
        assertThat(scopes.get(0).removedCustomTargets()).isEmpty();
    }

    // --- D9: extreme numbers never wrap ---

    @Test
    void d9JsonIntegerBeyondLongWarnsAndSkips() {
        String json = """
                {"key":"k1","extends":"work",
                 "variableExtractors":[{"filter":{"name":"payload"},
                   "path":"/amount","to":"amount","type":"long"}]}
                """;
        var result = ExtractorEngine.extract(
                List.of(applicable(json)), "case", "loan", null, null,
                Map.of("payload",
                        "{\"amount\":9223372036854775808}"),
                TRANSFORM);
        assertThat(result.variables()).doesNotContainKey("amount");
        assertThat(result.warnings()).isNotEmpty();
    }

    @Test
    void d9BigDecimalBeyondLongWarnsAndSkips() {
        String json = """
                {"key":"k1","extends":"work",
                 "variableExtractors":[{"filter":{"name":"amount"},
                   "path":"/value","to":"amount","type":"long"}]}
                """;
        var result = ExtractorEngine.extract(
                List.of(applicable(json)), "case", "loan", null, null,
                Map.of("amount", Map.of("value",
                        new BigDecimal("9223372036854775808"))),
                TRANSFORM);
        assertThat(result.variables()).doesNotContainKey("amount");
        assertThat(result.warnings()).isNotEmpty();
        // In-range decimal still extracts exactly.
        var ok = ExtractorEngine.extract(
                List.of(applicable(json)), "case", "loan", null, null,
                Map.of("amount", Map.of("value",
                        new BigDecimal("9223372036854775807"))),
                TRANSFORM);
        assertThat(ok.variables()).as("warnings=%s", ok.warnings())
                .containsEntry("amount", Long.MAX_VALUE);
    }

    @Test
    void d9DateEpochBeyondLongWarnsAndSkips() {
        // Final round: epoch-millis date coercion converts
        // exactly. 2^64 + a plausible epoch wraps via longValue()
        // to that plausible date; it must warn and skip instead.
        String json = """
                {"key":"k1","extends":"work",
                 "variableExtractors":[{"filter":{"name":"payload"},
                   "path":"/at","to":"at","type":"date"}]}
                """;
        java.math.BigInteger wrapped = java.math.BigInteger.ONE
                .shiftLeft(64)
                .add(java.math.BigInteger.valueOf(1700000000000L));
        var result = ExtractorEngine.extract(
                List.of(applicable(json)), "case", "loan", null, null,
                Map.of("payload", Map.of("at", wrapped)), TRANSFORM);
        assertThat(result.variables()).doesNotContainKey("at");
        assertThat(result.warnings()).isNotEmpty();
        // Fractional / saturating double epochs skip too.
        for (Object epoch : List.of(1700000000000.5d, 1.0e30d)) {
            var skipped = ExtractorEngine.extract(
                    List.of(applicable(json)), "case", "loan", null,
                    null, Map.of("payload", Map.of("at", epoch)),
                    TRANSFORM);
            assertThat(skipped.variables())
                    .as("epoch=%s", epoch).doesNotContainKey("at");
            assertThat(skipped.warnings()).isNotEmpty();
        }
        // In-range epoch still extracts exactly.
        var ok = ExtractorEngine.extract(
                List.of(applicable(json)), "case", "loan", null, null,
                Map.of("payload", Map.of("at", 1700000000000L)),
                TRANSFORM);
        assertThat(ok.variables()).as("warnings=%s", ok.warnings())
                .containsEntry("at",
                        java.time.Instant.ofEpochMilli(1700000000000L));
    }

    // --- D2: queued reindex replay wiring ---

    /** Empty fake index: replay runs with zero candidates. */
    private static final class EmptyIndex implements SearchIndexPort {
        @Override public boolean upsert(SearchIndexItem item) {
            return true;
        }
        @Override public void delete(String t, String type,
                                     String id) {
        }
        @Override public void deleteTenant(String t) {
        }
        @Override public java.util.Optional<SearchIndexItem> find(
                String t, String type, String id) {
            return java.util.Optional.empty();
        }
        @Override public List<SearchIndexItem> query(Criteria c) {
            return List.of();
        }
        @Override public long count(String t) {
            return 0;
        }
        @Override public List<String> staleCandidates(
                String t, String type, java.util.Set<String> seen,
                java.time.Instant before) {
            return List.of();
        }
        @Override public ScrubResult scrubVariables(
                String t, java.util.Collection<ItemRef> refs,
                java.util.Set<String> removed,
                java.util.function.Function<SearchIndexItem, String>
                        textOf) {
            return new ScrubResult(0, 0);
        }
        @Override public PurgeResult purgeOrphans(String t) {
            return new PurgeResult(0, 0);
        }
    }

    private SearchIndexingService indexingService(
            SearchRebuildJobRepository jobs,
            SearchIndexDirtyRepository dirty) {
        when(jobs.save(any())).thenAnswer(
                invocation -> invocation.getArgument(0));
        when(dirty.findByTenantIdOrderByChangedAtAsc(anyString()))
                .thenReturn(List.of());
        return new SearchIndexingService(new EmptyIndex(),
                mock(ContentQuery.class),
                mock(VariableExtractorService.class),
                mock(AbacAccess.class),
                mock(EngineDefinitionReader.class), jobs, dirty,
                mock(org.flowable.engine.RuntimeService.class),
                mock(org.flowable.engine.RepositoryService.class),
                mock(org.flowable.engine.HistoryService.class),
                mock(org.flowable.engine.TaskService.class),
                mock(org.flowable.cmmn.api.CmmnRuntimeService.class),
                mock(org.flowable.cmmn.api.CmmnRepositoryService.class),
                mock(org.flowable.cmmn.api.CmmnHistoryService.class),
                mock(org.flowable.cmmn.api.CmmnTaskService.class));
    }

    private SearchRebuildJobEntity queuedJob(String phase) {
        SearchRebuildJobEntity job = new SearchRebuildJobEntity();
        job.setId("queued-1");
        job.setTenantId("t1");
        job.setKind(SearchConstants.JOB_KIND_EXTRACTOR);
        job.setStatus(SearchConstants.JOB_QUEUED);
        job.setPhase(phase);
        job.setScopeType("case-instances");
        job.setScopeDefinitionKey("extA");
        job.setStartedAt(java.time.Instant.now());
        return job;
    }

    @Test
    void d2QueuedJobReplaysWhenClaimFree() {
        SearchRebuildJobRepository jobs =
                mock(SearchRebuildJobRepository.class);
        SearchRebuildJobEntity queued = queuedJob("deferred:model");
        when(jobs.findByTenantIdAndKindAndStatusOrderByStartedAtAsc(
                anyString(), anyString(), anyString()))
                .thenReturn(List.of(queued), List.of());
        when(jobs.claimQueued(anyString(), anyString(), anyString(),
                anyString(), anyString(), any())).thenReturn(1);
        SearchIndexingService service = indexingService(jobs,
                mock(SearchIndexDirtyRepository.class));

        service.replayQueuedExtractorJobs("t1");

        verify(jobs).claimQueued(anyString(), anyString(),
                anyString(), anyString(), anyString(), any());
        assertThat(queued.getStatus())
                .isEqualTo(SearchConstants.JOB_COMPLETED);
        assertThat(queued.getClaimKey()).isNull();
    }

    @Test
    void d2QueuedJobStaysQueuedWhileClaimHeld() {
        SearchRebuildJobRepository jobs =
                mock(SearchRebuildJobRepository.class);
        SearchRebuildJobEntity queued = queuedJob("deferred:model");
        when(jobs.findByTenantIdAndKindAndStatusOrderByStartedAtAsc(
                anyString(), anyString(), anyString()))
                .thenReturn(List.of(queued));
        when(jobs.claimQueued(anyString(), anyString(), anyString(),
                anyString(), anyString(), any())).thenReturn(0);
        SearchIndexingService service = indexingService(jobs,
                mock(SearchIndexDirtyRepository.class));

        service.replayQueuedExtractorJobs("t1");

        assertThat(queued.getStatus())
                .isEqualTo(SearchConstants.JOB_QUEUED);
    }

    @Test
    void d2ConflictQueuesReplayableModelJob() {
        SearchRebuildJobRepository jobs =
                mock(SearchRebuildJobRepository.class);
        when(jobs.reclaimStale(anyString(), anyString(), anyString(),
                any(), any(), anyString())).thenReturn(0);
        when(jobs.saveAndFlush(any())).thenThrow(
                new org.springframework.dao
                        .DataIntegrityViolationException("claim"));
        SearchRebuildJobEntity holder = queuedJob("scan");
        holder.setId("holder-1");
        when(jobs.findByClaimKey(anyString()))
                .thenReturn(java.util.Optional.of(holder));
        SearchIndexingService service = indexingService(jobs,
                mock(SearchIndexDirtyRepository.class));
        java.util.List<SearchRebuildJobEntity> saved =
                new java.util.ArrayList<>();
        when(jobs.save(any())).thenAnswer(invocation -> {
            SearchRebuildJobEntity job = invocation.getArgument(0);
            saved.add(job);
            return job;
        });

        Map<String, Object> view = service.reindexExtractorScope(
                "t1", new SearchIndexingService.ExtractorReindexScope(
                        "case-instances", "extA",
                        java.util.Set.of("loan"),
                        java.util.Set.of(), java.util.Set.of()));

        assertThat(view.get("deferred")).isEqualTo(true);
        assertThat(saved).hasSize(1);
        assertThat(saved.get(0).getStatus())
                .isEqualTo(SearchConstants.JOB_QUEUED);
        assertThat(saved.get(0).getPhase())
                .isEqualTo("deferred:model");
        assertThat(saved.get(0).getScopeType())
                .isEqualTo("case-instances");
        assertThat(saved.get(0).getScopeDefinitionKey())
                .isEqualTo("extA");
    }

    /**
     * Stateful job-repository fake honouring the real queries'
     * semantics: find returns still-queued jobs, claimQueued
     * loses while any job holds the claim, reclaimStale frees
     * running holders whose heartbeat predates the cutoff.
     */
    private SearchRebuildJobRepository statefulJobs(
            java.util.List<SearchRebuildJobEntity> store) {
        SearchRebuildJobRepository jobs =
                mock(SearchRebuildJobRepository.class);
        when(jobs.findByTenantIdAndKindAndStatusOrderByStartedAtAsc(
                anyString(), anyString(), anyString()))
                .thenAnswer(invocation -> store.stream()
                        .filter(job -> SearchConstants.JOB_QUEUED
                                .equals(job.getStatus()))
                        .toList());
        when(jobs.claimQueued(anyString(), anyString(), anyString(),
                anyString(), anyString(), any()))
                .thenAnswer(invocation -> {
                    if (store.stream().anyMatch(
                            job -> job.getClaimKey() != null)) {
                        return 0;
                    }
                    String id = invocation.getArgument(0);
                    return store.stream()
                            .filter(job -> job.getId().equals(id)
                                    && SearchConstants.JOB_QUEUED
                                            .equals(job.getStatus()))
                            .peek(job -> {
                                job.setStatus(
                                        SearchConstants.JOB_RUNNING);
                                job.setClaimKey("t1");
                            }).count() > 0 ? 1 : 0;
                });
        when(jobs.reclaimStale(anyString(), anyString(), anyString(),
                any(), any(), anyString()))
                .thenAnswer(invocation -> {
                    java.time.Instant cutoff =
                            invocation.getArgument(3);
                    int reclaimed = 0;
                    for (SearchRebuildJobEntity job : store) {
                        java.time.Instant heartbeat =
                                job.getHeartbeatAt() != null
                                        ? job.getHeartbeatAt()
                                        : job.getStartedAt();
                        if (SearchConstants.JOB_RUNNING
                                        .equals(job.getStatus())
                                && job.getClaimKey() != null
                                && heartbeat.isBefore(cutoff)) {
                            job.setStatus(
                                    SearchConstants.JOB_FAILED);
                            job.setClaimKey(null);
                            reclaimed++;
                        }
                    }
                    return reclaimed;
                });
        return jobs;
    }

    @Test
    void d2aReplayDrainsMoreThanOneHundredQueuedJobs() {
        // Final round: no 100-pass cap stranding the tail (the
        // finish triggers fired mid-drain are swallowed by the
        // tenant marker, so the drain itself must finish the
        // queue).
        java.util.List<SearchRebuildJobEntity> store =
                new java.util.ArrayList<>();
        for (int i = 0; i < 105; i++) {
            SearchRebuildJobEntity job = queuedJob("deferred:model");
            job.setId("queued-" + i);
            store.add(job);
        }
        SearchIndexingService service = indexingService(
                statefulJobs(store),
                mock(SearchIndexDirtyRepository.class));

        service.replayQueuedExtractorJobs("t1");

        assertThat(store).allMatch(job -> SearchConstants
                .JOB_COMPLETED.equals(job.getStatus())
                && job.getClaimKey() == null);
    }

    @Test
    void d2bStaleClaimHolderDoesNotBlockReplay() {
        // Final round: holder killed mid-job — heartbeat past
        // the reclaim cutoff, finish never runs. Replay must
        // reclaim it (same cutoff as claim()) and drain.
        SearchRebuildJobEntity holder = queuedJob("reindex");
        holder.setId("dead-holder");
        holder.setStatus(SearchConstants.JOB_RUNNING);
        holder.setClaimKey("t1");
        holder.setHeartbeatAt(java.time.Instant.now()
                .minus(java.time.Duration.ofMinutes(
                        SearchConstants
                                .REBUILD_STALE_HEARTBEAT_MINUTES + 1)));
        SearchRebuildJobEntity queued = queuedJob("deferred:model");
        java.util.List<SearchRebuildJobEntity> store =
                new java.util.ArrayList<>(List.of(holder, queued));
        SearchIndexingService service = indexingService(
                statefulJobs(store),
                mock(SearchIndexDirtyRepository.class));

        service.replayQueuedExtractorJobs("t1");

        assertThat(holder.getStatus())
                .isEqualTo(SearchConstants.JOB_FAILED);
        assertThat(holder.getClaimKey()).isNull();
        assertThat(queued.getStatus())
                .isEqualTo(SearchConstants.JOB_COMPLETED);
    }

    @Test
    void d2bLiveClaimHolderStillBlocksReplay() {
        // Fresh heartbeat: reclaim is a no-op, claimQueued loses,
        // the job stays queued for the holder's finish trigger.
        SearchRebuildJobEntity holder = queuedJob("reindex");
        holder.setId("live-holder");
        holder.setStatus(SearchConstants.JOB_RUNNING);
        holder.setClaimKey("t1");
        holder.setHeartbeatAt(java.time.Instant.now());
        SearchRebuildJobEntity queued = queuedJob("deferred:model");
        java.util.List<SearchRebuildJobEntity> store =
                new java.util.ArrayList<>(List.of(holder, queued));
        SearchIndexingService service = indexingService(
                statefulJobs(store),
                mock(SearchIndexDirtyRepository.class));

        service.replayQueuedExtractorJobs("t1");

        assertThat(holder.getStatus())
                .isEqualTo(SearchConstants.JOB_RUNNING);
        assertThat(holder.getClaimKey()).isEqualTo("t1");
        assertThat(queued.getStatus())
                .isEqualTo(SearchConstants.JOB_QUEUED);
    }
}
