package com.example.spike.search.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import com.example.spike.content.api.ContentQuery;
import com.example.spike.engineshared.api.EngineDefinitionReader;
import com.example.spike.search.api.SearchConstants;
import com.example.spike.search.api.SearchException;
import com.example.spike.search.domain.SearchIndexItem;
import com.example.spike.search.infrastructure.persistence.SearchIndexDirtyEntity;
import com.example.spike.search.infrastructure.persistence.SearchIndexDirtyRepository;
import com.example.spike.search.infrastructure.persistence.SearchRebuildJobEntity;
import com.example.spike.search.infrastructure.persistence.SearchRebuildJobRepository;
import com.example.spike.search.infrastructure.persistence.SearchVariableExtractorEntity;
import com.example.spike.search.infrastructure.persistence.SearchVariableExtractorRepository;
import com.example.spike.security.api.AbacAccess;
import com.example.spike.security.api.AbacModels.ResourceContext;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.cmmn.api.history.HistoricCaseInstance;
import org.flowable.cmmn.api.history.HistoricCaseInstanceQuery;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.cmmn.api.runtime.CaseInstanceQuery;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.history.HistoricProcessInstanceQuery;
import org.flowable.engine.runtime.ProcessInstanceQuery;
import org.flowable.task.api.TaskQuery;
import org.flowable.task.api.history.HistoricTaskInstanceQuery;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/**
 * Rebuild safety (Hub/Inspect-2 cluster B, adversarial S1/S2):
 * upsert-first/delete-stale-after, DB claim conflict, kill between
 * phases leaves the serving index untouched, dirty replay, and
 * extractor narrowing scrub scope (own + inheriting tasks).
 */
class SearchRebuildSafetyTest {

    private static SearchIndexItem item(String type, String id,
                                        String definitionKey,
                                        String parentId,
                                        String scopeType) {
        return new SearchIndexItem("t1", type, id, definitionKey,
                definitionKey, "name-" + id, null, null, "ACTIVE",
                SearchConstants.STATUS_RUNNING, null, null, null,
                parentId, scopeType, List.of(), List.of(), List.of(),
                List.of(), Set.of(), Map.of("secretNote", "s3cr3t"),
                "name-" + id + " secretnote s3cr3t", Instant.now(),
                null, null, false, false, Instant.now());
    }

    /** Recording fake index port. */
    private static final class FakeIndex implements SearchIndexPort {
        final List<SearchIndexItem> upserts = new ArrayList<>();
        final List<String> deletes = new ArrayList<>();
        boolean deleteTenantCalled;
        List<SearchIndexItem> queryResult = List.of();
        List<String> stale = List.of();
        Collection<ItemRef> scrubRefs;
        Set<String> scrubRemoved;

        @Override public boolean upsert(SearchIndexItem item) {
            upserts.add(item);
            return true;
        }
        @Override public void delete(String t, String type, String id) {
            deletes.add(type + ":" + id);
        }
        @Override public void deleteTenant(String t) {
            deleteTenantCalled = true;
        }
        @Override public Optional<SearchIndexItem> find(
                String t, String type, String id) {
            return Optional.empty();
        }
        @Override public List<SearchIndexItem> query(Criteria c) {
            return queryResult;
        }
        @Override public long count(String t) {
            return queryResult.size();
        }
        @Override public List<String> staleCandidates(
                String t, String type, Set<String> seen, Instant before) {
            return SearchConstants.TYPE_CASE.equals(type)
                    ? stale : List.of();
        }
        @Override public ScrubResult scrubVariables(
                String t, Collection<ItemRef> refs, Set<String> removed,
                Function<SearchIndexItem, String> textOf) {
            scrubRefs = refs;
            scrubRemoved = removed;
            return new ScrubResult(refs.size(), removed.size());
        }
        @Override public PurgeResult purgeOrphans(String t) {
            return new PurgeResult(0, 0);
        }
    }

    private static final class Fixture {
        final FakeIndex index = new FakeIndex();
        final SearchRebuildJobRepository jobs =
                mock(SearchRebuildJobRepository.class);
        final SearchIndexDirtyRepository dirty =
                mock(SearchIndexDirtyRepository.class);
        final CmmnRuntimeService cmmnRuntime =
                mock(CmmnRuntimeService.class);
        final CmmnHistoryService cmmnHistory =
                mock(CmmnHistoryService.class);
        final RuntimeService runtime = mock(RuntimeService.class);
        final HistoryService history = mock(HistoryService.class);
        final TaskService tasks = mock(TaskService.class);
        final CmmnTaskService cmmnTasks = mock(CmmnTaskService.class);
        final VariableExtractorService extractor =
                mock(VariableExtractorService.class);
        final AbacAccess abac = mock(AbacAccess.class);
        final CmmnRepositoryService cmmnRepo =
                mock(CmmnRepositoryService.class);
        SearchRebuildJobEntity claimed;

        Fixture() {
            when(jobs.reclaimStale(anyString(), anyString(), anyString(),
                    any(), any(), anyString())).thenReturn(0);
            when(jobs.saveAndFlush(any())).thenAnswer(inv -> {
                claimed = inv.getArgument(0);
                return claimed;
            });
            when(jobs.save(any())).thenAnswer(inv -> inv.getArgument(0));
            when(jobs.completeQueued(anyString(), anyString(),
                    anyString(), anyString(), anyString(), any()))
                    .thenReturn(0);
            when(dirty.findByTenantIdOrderByChangedAtAsc(anyString()))
                    .thenReturn(List.of());
            when(extractor.extract(anyString(), anyString(), any(),
                    any())).thenReturn(Map.of());
            when(extractor.extractForTask(anyString(), any(), any(),
                    any(), any())).thenReturn(Map.of());
            var definitionQuery = mock(
                    org.flowable.cmmn.api.repository
                            .CaseDefinitionQuery.class,
                    Answers.RETURNS_SELF);
            when(definitionQuery.singleResult()).thenReturn(null);
            when(cmmnRepo.createCaseDefinitionQuery())
                    .thenReturn(definitionQuery);
            emptyScans();
        }

        @SuppressWarnings("unchecked")
        private <T> T selfQuery(Class<T> type) {
            return mock(type, Answers.RETURNS_SELF);
        }

        private void emptyScans() {
            CaseInstanceQuery caseQuery = selfQuery(
                    CaseInstanceQuery.class);
            when(caseQuery.listPage(anyInt(), anyInt()))
                    .thenReturn(List.of());
            when(caseQuery.singleResult()).thenReturn(null);
            when(cmmnRuntime.createCaseInstanceQuery())
                    .thenReturn(caseQuery);
            HistoricCaseInstanceQuery historicCase = selfQuery(
                    HistoricCaseInstanceQuery.class);
            when(historicCase.listPage(anyInt(), anyInt()))
                    .thenReturn(List.of());
            when(historicCase.singleResult()).thenReturn(null);
            when(cmmnHistory.createHistoricCaseInstanceQuery())
                    .thenReturn(historicCase);
            ProcessInstanceQuery processQuery = selfQuery(
                    ProcessInstanceQuery.class);
            when(processQuery.listPage(anyInt(), anyInt()))
                    .thenReturn(List.of());
            when(processQuery.singleResult()).thenReturn(null);
            when(runtime.createProcessInstanceQuery())
                    .thenReturn(processQuery);
            HistoricProcessInstanceQuery historicProcess = selfQuery(
                    HistoricProcessInstanceQuery.class);
            when(historicProcess.listPage(anyInt(), anyInt()))
                    .thenReturn(List.of());
            when(historicProcess.singleResult()).thenReturn(null);
            when(history.createHistoricProcessInstanceQuery())
                    .thenReturn(historicProcess);
            TaskQuery taskQuery = selfQuery(TaskQuery.class);
            when(taskQuery.listPage(anyInt(), anyInt()))
                    .thenReturn(List.of());
            when(taskQuery.singleResult()).thenReturn(null);
            when(tasks.createTaskQuery()).thenReturn(taskQuery);
            when(cmmnTasks.createTaskQuery()).thenReturn(taskQuery);
            HistoricTaskInstanceQuery historicTask = selfQuery(
                    HistoricTaskInstanceQuery.class);
            when(historicTask.listPage(anyInt(), anyInt()))
                    .thenReturn(List.of());
            when(historicTask.singleResult()).thenReturn(null);
            when(history.createHistoricTaskInstanceQuery())
                    .thenReturn(historicTask);
            when(cmmnHistory.createHistoricTaskInstanceQuery())
                    .thenReturn(historicTask);
        }

        SearchIndexingService service() {
            return service(null);
        }

        SearchIndexingService service(String killAtPhase) {
            return new SearchIndexingService(index,
                    mock(ContentQuery.class), extractor, abac,
                    mock(EngineDefinitionReader.class), jobs, dirty,
                    runtime, mock(RepositoryService.class), history,
                    tasks, cmmnRuntime, cmmnRepo, cmmnHistory,
                    cmmnTasks,
                    mock(PlatformTransactionManager.class)) {
                @Override
                protected void onRebuildCheckpoint(String phase,
                                                   String tenant) {
                    if (phase.equals(killAtPhase)) {
                        throw new IllegalStateException(
                                "simulated kill at " + phase);
                    }
                }
            };
        }

        /** One running case c1 in tenant t1, nothing else. */
        void oneCase() {
            CaseInstance instance = mock(CaseInstance.class);
            when(instance.getId()).thenReturn("c1");
            when(instance.getTenantId()).thenReturn("t1");
            when(instance.getCaseDefinitionKey()).thenReturn("caseKey");
            when(instance.getCaseDefinitionId()).thenReturn("def1");
            when(instance.getName()).thenReturn("Case One");
            when(instance.getState()).thenReturn("active");
            when(instance.getStartTime()).thenReturn(new Date());
            when(cmmnRuntime.getVariables("c1"))
                    .thenReturn(Map.of("customerName", "Alice"));
            when(abac.forCase(eq("t1"), any())).thenReturn(
                    new ResourceContext("case", "c1", "caseKey", null,
                            null, List.of(), List.of(), List.of(),
                            List.of(), "olivia", Map.of(), Set.of()));
            CaseInstanceQuery scan = selfQuery(CaseInstanceQuery.class);
            when(scan.listPage(0, SearchConstants.REBUILD_PAGE_SIZE))
                    .thenReturn(List.of(instance));
            CaseInstanceQuery byId = selfQuery(CaseInstanceQuery.class);
            when(byId.singleResult()).thenReturn(instance);
            CaseInstanceQuery gone = selfQuery(CaseInstanceQuery.class);
            when(gone.singleResult()).thenReturn(null);
            when(cmmnRuntime.createCaseInstanceQuery())
                    .thenReturn(scan, byId, gone);
        }
    }

    @Test
    void rebuildUpsertsFirstThenPurgesOnlyVerifiedStale() {
        Fixture f = new Fixture();
        f.oneCase();
        f.index.stale = List.of("stale1");
        Map<String, Object> job = f.service().rebuild("t1");
        assertThat(job.get("status"))
                .isEqualTo(SearchConstants.JOB_COMPLETED);
        assertThat(f.index.deleteTenantCalled).isFalse();
        assertThat(f.index.upserts).extracting(SearchIndexItem::id)
                .containsExactly("c1");
        // stale1 is gone from runtime+history: purged after upsert.
        assertThat(f.index.deletes).containsExactly("case:stale1");
        assertThat(job.get("purgedStale")).isEqualTo(1L);
        assertThat(f.claimed.getClaimKey()).isNull();
        assertThat(f.claimed.getKind())
                .isEqualTo(SearchConstants.JOB_KIND_FULL);
    }

    @Test
    void killBeforeStalePurgeLeavesServingIndexUntouched() {
        Fixture f = new Fixture();
        f.oneCase();
        f.index.stale = List.of("stale1");
        Map<String, Object> job = f.service(
                SearchConstants.PHASE_PURGE_STALE).rebuild("t1");
        assertThat(job.get("status"))
                .isEqualTo(SearchConstants.JOB_FAILED);
        // Upserts already landed (old+new mixed), nothing deleted,
        // tenant never emptied, claim freed for the next rebuild.
        assertThat(f.index.upserts).isNotEmpty();
        assertThat(f.index.deletes).isEmpty();
        assertThat(f.index.deleteTenantCalled).isFalse();
        assertThat(f.claimed.getClaimKey()).isNull();
    }

    @Test
    void secondRebuildWhileClaimHeldIs409() {
        Fixture f = new Fixture();
        when(f.jobs.saveAndFlush(any())).thenThrow(
                new DataIntegrityViolationException("claim"));
        SearchRebuildJobEntity holder = new SearchRebuildJobEntity();
        holder.setId("holder-job");
        when(f.jobs.findByClaimKey("t1")).thenReturn(Optional.of(holder));
        Map<String, Object> job = f.service().rebuild("t1");
        assertThat(job.get("status"))
                .isEqualTo(SearchConstants.JOB_CONFLICT);
        assertThat(String.valueOf(job.get("error")))
                .contains("holder-job");
    }

    @Test
    void dirtyRowsAreReplayedAndClearedBeforeCompletion() {
        Fixture f = new Fixture();
        SearchIndexDirtyEntity row = new SearchIndexDirtyEntity();
        row.setTenantId("t1");
        row.setItemType(SearchConstants.TYPE_TASK);
        row.setItemId("gone-task");
        row.setHintStatus(null);
        row.setChangedAt(Instant.now());
        when(f.dirty.findByTenantIdOrderByChangedAtAsc("t1"))
                .thenReturn(List.of(row), List.of());
        Map<String, Object> job = f.service().rebuild("t1");
        assertThat(job.get("status"))
                .isEqualTo(SearchConstants.JOB_COMPLETED);
        // Gone from runtime+history with no hint: row purged by the
        // drain instead of resurrected from the scan snapshot.
        assertThat(f.index.deletes).contains("task:gone-task");
    }

    @Test
    void extractorScopeCoversInheritingTasksOnly() {
        SearchIndexItem parent = item("case", "c1", "caseKey", null,
                "cmmn");
        SearchIndexItem inheriting = item("task", "t-inh", "approve",
                "c1", "cmmn");
        SearchIndexItem ownExtractor = item("task", "t-own", "review",
                "c1", "cmmn");
        SearchIndexItem otherParent = item("task", "t-other",
                "approve", "c2", "cmmn");
        SearchIndexItem unknownParent = item("task", "t-unknown",
                "approve", "missing", "cmmn");
        SearchIndexItem bpmnTask = item("task", "t-bpmn", "approve",
                "missing", "bpmn");
        SearchIndexItem otherCase = item("case", "c2", "otherKey",
                null, "cmmn");
        List<SearchIndexItem> candidates = ExtractorScope.candidates(
                List.of(parent, inheriting, ownExtractor, otherParent,
                        unknownParent, bpmnTask, otherCase),
                "case", "caseKey", "review"::equals);
        assertThat(candidates).extracting(SearchIndexItem::id)
                .containsExactlyInAnyOrder("c1", "t-inh", "t-unknown");
    }

    @Test
    void narrowingExtractorScrubsRemovedNamesImmediately()
            throws Exception {
        SearchVariableExtractorRepository repo =
                mock(SearchVariableExtractorRepository.class);
        SearchVariableExtractorEntity entity =
                new SearchVariableExtractorEntity();
        entity.setId("e1");
        entity.setTenantId("t1");
        entity.setItemType("case");
        entity.setDefinitionKey("caseKey");
        entity.setVariableNamesJson(
                "[\"customerName\",\"secretNote\"]");
        entity.setCreatedAt(Instant.now());
        entity.setUpdatedAt(Instant.now());
        when(repo.findByTenantIdAndItemTypeAndDefinitionKey(
                "t1", "case", "caseKey")).thenReturn(Optional.of(entity));
        when(repo.findByTenantIdAndItemTypeAndDefinitionKey(
                eq("t1"), eq("task"), anyString()))
                .thenReturn(Optional.empty());
        when(repo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        FakeIndex index = new FakeIndex();
        index.queryResult = List.of(
                item("case", "c1", "caseKey", null, "cmmn"),
                item("task", "t-inh", "approve", "c1", "cmmn"));
        VariableExtractorService service =
                new VariableExtractorService(repo, index);
        Map<String, Object> view = service.upsert("t1", "case",
                "caseKey", new ObjectMapper().readTree(
                        "{\"variables\":[\"customerName\"]}"));
        assertThat(view.get("removedVariables"))
                .isEqualTo(List.of("secretNote"));
        assertThat(index.scrubRemoved).containsExactly("secretNote");
        assertThat(index.scrubRefs).extracting(
                SearchIndexPort.ItemRef::itemId)
                .containsExactlyInAnyOrder("c1", "t-inh");
    }

    @Test
    void searchTextRebuiltWithoutRemovedVariable() {
        SearchIndexItem scrubbed = item("case", "c1", "caseKey", null,
                "cmmn").withVariables(Map.of("customerName", "Alice"),
                        null);
        String text = SearchText.of(scrubbed);
        assertThat(text).contains("alice");
        assertThat(text).doesNotContain("s3cr3t");
        assertThat(text).doesNotContain("secretnote");
    }
}
