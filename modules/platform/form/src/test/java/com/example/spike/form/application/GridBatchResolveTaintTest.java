package com.example.spike.form.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.dataobject.api.DataObjectInstance;
import com.example.spike.dataobject.api.DataObjectInstanceService;
import com.example.spike.dataobject.api.GridDataQuery;
import com.example.spike.form.api.FormException;
import com.example.spike.kernel.context.CurrentUserContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * QA Q2 vong 5 seeded regression: batch/master-detail resolve +
 * previous theo taint khong thanh oracle guess-confirm sensitive
 * cho non-steward (edit/delete id=externalId/businessKey taint
 * dung/sai deu 409 current=null, previous salary dung/sai/***
 * deu luu duoc), steward + khoa sach giu nguyen.
 */
class GridBatchResolveTaintTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private DataObjectInstanceService instances;
    private GridBatchEditService batch;
    private DataObjectInstance row;

    private static DataObjectInstanceService.BatchResolvePolicy policy(
            boolean steward, String externalField, String lookupField) {
        return new DataObjectInstanceService.BatchResolvePolicy(steward,
                false, Set.of("salary", "pay2"), externalField,
                lookupField);
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        instances = mock(DataObjectInstanceService.class);
        row = new DataObjectInstance(7L, "order", "t1", "16202", "V-1",
                mapper.readTree("{\"code\":\"V-1\",\"amount\":100,"
                        + "\"salary\":8101,\"pay2\":16202}"),
                3, Instant.now(), Instant.now(), "u", "u", List.of());
        when(instances.listAll(anyString())).thenReturn(List.of(row));
        when(instances.guardedWrite(any(), any())).thenAnswer(inv ->
                ((Supplier<?>) inv.getArgument(1)).get());
        when(instances.updateExpected(anyString(), anyLong(), any(),
                anyInt())).thenAnswer(inv -> new DataObjectInstance(
                        inv.getArgument(1), inv.getArgument(0), "t1",
                        "16202", "V-1", inv.getArgument(2), 4,
                        Instant.now(), Instant.now(), "u", "u",
                        List.of()));
        when(instances.create(anyString(), any())).thenAnswer(inv ->
                new DataObjectInstance(9L, inv.getArgument(0), "t1",
                        null, null, inv.getArgument(1), 1, Instant.now(),
                        Instant.now(), "u", "u", List.of()));
        var gridProvider = mock(
                org.springframework.beans.factory.ObjectProvider.class);
        when(gridProvider.getIfAvailable()).thenReturn(null);
        batch = new GridBatchEditService(instances,
                new CurrentUserContext(), mock(AuditTrail.class),
                gridProvider,
                mock(org.springframework.transaction
                        .PlatformTransactionManager.class));
    }

    private JsonNode json(String text) throws Exception {
        return mapper.readTree(text);
    }

    private void assertConflict409(ThrowingCall call) {
        assertThatThrownBy(call::run).isInstanceOf(FormException.class)
                .satisfies(e -> {
                    FormException fe = (FormException) e;
                    assertThat(fe.getStatus()).isEqualTo(409);
                    assertThat(fe.getDetails().toString())
                            .contains("current=null")
                            .doesNotContain("8101");
                });
    }

    @FunctionalInterface
    private interface ThrowingCall {
        void run() throws Exception;
    }

    @Test
    void nonStewardResolveExternalIdTaintNoOracleEditDelete()
            throws Exception {
        when(instances.batchResolvePolicy("order"))
                .thenReturn(policy(false, "pay2", "code"));
        // Doan dung externalId=pay2 va doan sai: cung 409, khong ghi.
        assertConflict409(() -> batch.batchEdit("alice", "t1", Set.of(),
                json("{\"definitionKey\":\"order\",\"edits\":[{\"id\":"
                        + "\"16202\",\"version\":3,\"changes\":"
                        + "{\"amount\":999}}]}")));
        assertConflict409(() -> batch.batchEdit("alice", "t1", Set.of(),
                json("{\"definitionKey\":\"order\",\"edits\":[{\"id\":"
                        + "\"16203\",\"version\":3,\"changes\":"
                        + "{\"amount\":999}}]}")));
        assertConflict409(() -> batch.batchEdit("alice", "t1", Set.of(),
                json("{\"definitionKey\":\"order\",\"deletes\":[{\"id\":"
                        + "\"16202\",\"version\":3}]}")));
        verify(instances, never()).updateExpected(anyString(), anyLong(),
                any(), anyInt());
        verify(instances, never()).deleteExpected(anyString(), anyLong(),
                anyInt());
        // Numeric id + khoa sach (businessKey=code) van resolve duoc.
        var byId = batch.batchEdit("alice", "t1", Set.of(),
                json("{\"definitionKey\":\"order\",\"edits\":[{\"id\":7,"
                        + "\"version\":3,\"changes\":{\"amount\":101}}]}"));
        assertThat(byId.get("updated").toString())
                .contains("\"amount\":101").doesNotContain("8101");
        var byKey = batch.batchEdit("alice", "t1", Set.of(),
                json("{\"definitionKey\":\"order\",\"edits\":[{\"id\":"
                        + "\"V-1\",\"version\":3,\"changes\":"
                        + "{\"amount\":102}}]}"));
        assertThat(byKey.get("updated").toString())
                .contains("\"amount\":102");
    }

    @Test
    void nonStewardResolveBusinessKeyTaintNoOracle() throws Exception {
        // businessKey suy tu pay2 (lookupKeyField=pay2), external sach.
        row = new DataObjectInstance(7L, "order", "t1", "V-1", "16202",
                row.data(), 3, Instant.now(), Instant.now(), "u", "u",
                List.of());
        when(instances.listAll("order")).thenReturn(List.of(row));
        when(instances.batchResolvePolicy("order"))
                .thenReturn(policy(false, "code", "pay2"));
        assertConflict409(() -> batch.batchEdit("alice", "t1", Set.of(),
                json("{\"definitionKey\":\"order\",\"edits\":[{\"id\":"
                        + "\"16202\",\"version\":3,\"changes\":"
                        + "{\"amount\":999}}]}")));
        assertConflict409(() -> batch.batchEdit("alice", "t1", Set.of(),
                json("{\"definitionKey\":\"order\",\"deletes\":[{\"id\":"
                        + "\"16202\",\"version\":3}]}")));
        verify(instances, never()).updateExpected(anyString(), anyLong(),
                any(), anyInt());
        verify(instances, never()).deleteExpected(anyString(), anyLong(),
                anyInt());
    }

    @Test
    void nonStewardPreviousTaintIgnoredCleanStillChecked()
            throws Exception {
        when(instances.batchResolvePolicy("order"))
                .thenReturn(policy(false, "code", "code"));
        // previous salary dung/sai/*** + pay2 dung: deu luu (khong oracle).
        for (String prev : List.of("{\"salary\":8101}",
                "{\"salary\":8102}", "{\"salary\":\"***\"}",
                "{\"pay2\":16202}", "{\"pay2\":1}")) {
            var out = batch.batchEdit("alice", "t1", Set.of(),
                    json("{\"definitionKey\":\"order\",\"edits\":[{\"id\":7,"
                            + "\"version\":3,\"changes\":{\"amount\":201},"
                            + "\"previous\":" + prev + "}]}"));
            assertThat(out.get("updated").toString())
                    .contains("\"amount\":201").doesNotContain("8101");
        }
        // previous field sach sai van 409 stale that.
        assertThatThrownBy(() -> batch.batchEdit("alice", "t1", Set.of(),
                json("{\"definitionKey\":\"order\",\"edits\":[{\"id\":7,"
                        + "\"version\":3,\"changes\":{\"amount\":202},"
                        + "\"previous\":{\"amount\":999}}]}")))
                .isInstanceOf(FormException.class)
                .satisfies(e -> assertThat(
                        ((FormException) e).getStatus()).isEqualTo(409));
    }

    @Test
    void stewardResolveAndPreviousUnchanged() throws Exception {
        when(instances.batchResolvePolicy("order"))
                .thenReturn(policy(true, "pay2", "code"));
        var out = batch.batchEdit("alice", "t1",
                Set.of("data-steward"),
                json("{\"definitionKey\":\"order\",\"edits\":[{\"id\":"
                        + "\"16202\",\"version\":3,\"changes\":"
                        + "{\"amount\":301},\"previous\":"
                        + "{\"salary\":8101}}]}"));
        assertThat(out.get("updated").toString())
                .contains("\"amount\":301").contains("8101");
        assertThatThrownBy(() -> batch.batchEdit("alice", "t1",
                Set.of("data-steward"),
                json("{\"definitionKey\":\"order\",\"edits\":[{\"id\":"
                        + "\"16202\",\"version\":3,\"changes\":"
                        + "{\"amount\":302},\"previous\":"
                        + "{\"salary\":8102}}]}")))
                .isInstanceOf(FormException.class)
                .satisfies(e -> assertThat(
                        ((FormException) e).getStatus()).isEqualTo(409));
    }

    @Test
    void masterDetailResolvePreviousAndCreateParent() throws Exception {
        when(instances.batchResolvePolicy(anyString()))
                .thenReturn(policy(false, "pay2", "code"));
        // Master id = externalId taint doan dung: 409 nhu id sai.
        assertConflict409(() -> batch.masterDetail("alice", "t1",
                Set.of(), json("{\"master\":{\"definitionKey\":\"order\","
                        + "\"id\":\"16202\",\"version\":3,\"changes\":"
                        + "{\"amount\":997}},\"detail\":"
                        + "{\"definitionKey\":\"line\",\"parentField\":"
                        + "\"parentId\"}}")));
        // Master numeric + previous salary *** + detail create:
        // luu duoc, parent forced = numeric id (khong lo khoa taint).
        var out = batch.masterDetail("alice", "t1", Set.of(),
                json("{\"master\":{\"definitionKey\":\"order\",\"id\":7,"
                        + "\"version\":3,\"changes\":{\"amount\":401},"
                        + "\"previous\":{\"salary\":\"***\"}},\"detail\":"
                        + "{\"definitionKey\":\"line\",\"parentField\":"
                        + "\"parentId\",\"creates\":[{\"code\":\"L-1\"}]}}"));
        assertThat(out.get("master").toString())
                .contains("\"amount\":401").doesNotContain("8101");
        var captor = ArgumentCaptor.forClass(JsonNode.class);
        verify(instances).create(anyString(), captor.capture());
        assertThat(captor.getValue().get("parentId").asString())
                .isEqualTo("7");
    }
}
