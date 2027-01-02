package com.example.spike.form.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.dataobject.api.GridDataQuery;
import com.example.spike.form.api.FormException;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/** Q2 S1/S7/S8 unit tests: schema validation, presence DB, export jobs. */
class GridFormTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private JdbcTemplate h2() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:form" + System.nanoTime()
                + ";DB_CLOSE_DELAY=-1");
        return new JdbcTemplate(dataSource);
    }

    private GridDataQuery.Schema schema() {
        return new GridDataQuery.Schema("order", 1, List.of(
                new GridDataQuery.Field("code", "Mã", "string", true, null,
                        null, null, "^C-\\d+$", false, true, false, true,
                        true, true),
                new GridDataQuery.Field("amount", "Số tiền", "decimal", false,
                        null, "0", "1000", null, false, true, false, false,
                        true, true),
                new GridDataQuery.Field("status", "Trạng thái", "string",
                        false, List.of("open", "done"), null, null, null,
                        false, true, false, false, true, false),
                new GridDataQuery.Field("total", "Tổng", "decimal", false,
                        null, null, null, null, false, false, true, false,
                        true, false)));
    }

    @Test
    void validationErrorsAndWarnings() throws Exception {
        var validator = new GridSchemaValidator();
        validator.validateRow(schema(), 0, 7L,
                mapper.readTree("{\"amount\": 2000, \"status\": \"weird\", "
                        + "\"legacyField\": 1}"),
                Set.of("amount", "status", "unknownChanged"), null);
        assertThat(validator.hasErrors()).isTrue();
        var codes = validator.errorMaps().stream()
                .map(m -> m.get("code")).toList();
        assertThat(codes).contains("required", "range", "enum",
                "unknown-field");
        assertThat(validator.errorMaps())
                .allMatch(m -> "error".equals(m.get("severity"))
                        && m.get("message").toString().length() > 3);
        assertThat(validator.warningMaps())
                .anyMatch(m -> "legacyField".equals(m.get("field"))
                        && "warning".equals(m.get("severity")));
    }

    @Test
    void computedFieldEditIsError() throws Exception {
        var validator = new GridSchemaValidator();
        validator.validateRow(schema(), 0, 1L,
                mapper.readTree("{\"code\": \"C-1\", \"total\": 5}"),
                Set.of("total"), "detail");
        assertThat(validator.errorMaps())
                .anyMatch(m -> "total".equals(m.get("field"))
                        && "detail".equals(m.get("scope")));
    }

    @Test
    void validRowPasses() throws Exception {
        var validator = new GridSchemaValidator();
        validator.validateRow(schema(), 0, 1L,
                mapper.readTree("{\"code\": \"C-1\", \"amount\": 10, "
                        + "\"status\": \"open\"}"),
                Set.of("amount"), null);
        assertThat(validator.hasErrors()).isFalse();
    }

    @Test
    void presenceSharedStoreHeartbeatAndExpiry() throws Exception {
        var presence = new GridPresenceService(h2());
        var body = mapper.readTree(
                "{\"definitionKey\":\"order\",\"rowId\":\"5\"}");
        var first = presence.heartbeat("alice", "t1", body);
        assertThat(first.get("ttlSeconds")).isEqualTo(45);
        assertThat(first.get("heartbeatSeconds")).isEqualTo(15);
        var seenByBob = presence.list("bob", "t1", body);
        assertThat(seenByBob.get("holders").toString()).contains("alice");
        // cross-tenant sees nobody
        var otherTenant = presence.list("bob", "t2", body);
        assertThat(otherTenant.get("holders").toString()).isEqualTo("[]");
        presence.release("alice", "t1", body);
        assertThat(presence.list("bob", "t1", body).get("holders")
                .toString()).isEqualTo("[]");
    }

    @Test
    void exportJobLifecycleAndCrossUser404() throws Exception {
        var exportService = mock(GridExportService.class);
        when(exportService.export(any(), any(), any(), any(), anyInt()))
                .thenReturn(new GridExportService.ExportResult(
                        "a,b\n1,2\n".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        "text/csv", "order-export.csv", 1));
        var jobs = new GridExportJobService(exportService, h2(),
                mock(AuditTrail.class));
        var body = mapper.readTree("{\"definitionKey\":\"order\"}");
        var created = jobs.create("alice", "t1", Set.of(), body);
        String jobId = String.valueOf(created.get("jobId"));
        MapStatus status = null;
        for (int i = 0; i < 50; i++) {
            var current = jobs.status("alice", "t1", jobId);
            if ("done".equals(current.get("status"))) {
                status = new MapStatus(current);
                break;
            }
            Thread.sleep(100);
        }
        assertThat(status).isNotNull();
        assertThat(status.map.get("downloadUrl").toString())
                .contains("token=");
        assertThat(status.map.get("expiresAt")).isNotNull();
        String token = status.map.get("downloadUrl").toString()
                .split("token=")[1];
        var download = jobs.download("alice", "t1", jobId, token);
        assertThat(new String(download.bytes(),
                java.nio.charset.StandardCharsets.UTF_8)).contains("1,2");
        assertThatThrownBy(() -> jobs.status("bob", "t1", jobId))
                .isInstanceOf(FormException.class);
        assertThatThrownBy(() -> jobs.download("alice", "t1", jobId, "bad"))
                .isInstanceOf(FormException.class);
    }

    private record MapStatus(java.util.Map<String, Object> map) {
    }

    /** QA Q2 seeded: lookup exact total, masked column/label rejected. */
    @Test
    void lookupPushdownExactTotalAndMaskedRejected() throws Exception {
        var grid = mock(GridDataQuery.class);
        when(grid.schema("order")).thenReturn(new GridDataQuery.Schema(
                "order", 1, List.of(
                        new GridDataQuery.Field("code", "Mã", "string", true,
                                null, null, null, null, false, true, false,
                                true, true, true),
                        new GridDataQuery.Field("salary", "Lương", "decimal",
                                false, null, null, null, null, true, false,
                                false, false, true, false))));
        when(grid.query(any())).thenReturn(new GridDataQuery.Result(
                List.of(new GridDataQuery.Row(1, 1, "V-1", "V-1",
                        mapper.readTree(
                                "{\"code\":\"V-1\",\"salary\":7001}"))),
                12000, false, null, true, List.of(), java.util.Map.of(),
                List.of(), true));
        var queryTable = mock(FormQueryTableService.class);
        when(queryTable.effectiveMasked(any(), any(), any(), any(), any()))
                .thenReturn(Set.of("salary"));
        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<GridDataQuery>
                gridProvider = mock(
                        org.springframework.beans.factory.ObjectProvider.class);
        when(gridProvider.getIfAvailable()).thenReturn(grid);
        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<
                com.example.spike.datadictionary.api.DataDictionaryService>
                dictProvider = mock(
                        org.springframework.beans.factory.ObjectProvider.class);
        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<
                com.example.spike.recordstore.api.RecordStore> recordProvider =
                mock(org.springframework.beans.factory.ObjectProvider.class);
        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<
                com.example.spike.datasource.api.DataSourceRegistry>
                registryProvider = mock(
                        org.springframework.beans.factory.ObjectProvider.class);
        var service = new FormDatasourceService(
                mock(com.example.spike.masterdata.api.MasterDataService.class),
                mock(com.example.spike.dataobject.api
                        .DataObjectInstanceService.class),
                mock(com.example.spike.serviceregistry.api
                        .ServiceExecutionService.class),
                new com.example.spike.kernel.context.CurrentUserContext(),
                queryTable, dictProvider, recordProvider, registryProvider,
                gridProvider);
        var body = mapper.readTree("{\"datasource\":{\"type\":\"dataObject\","
                + "\"definitionKey\":\"order\",\"labelField\":\"code\","
                + "\"valueField\":\"code\"},\"query\":\"V-\",\"limit\":5,"
                + "\"columns\":[{\"field\":\"code\"}]}");
        var result = service.autocomplete("alice", "t1", Set.of(), body);
        assertThat(result.get("total")).isEqualTo(12000L);
        assertThat(result.get("items").toString()).doesNotContain("7001");
        assertThat(result.get("nextCursor")).isNotNull();

        var maskedColumn = mapper.readTree(
                "{\"datasource\":{\"type\":\"dataObject\","
                + "\"definitionKey\":\"order\",\"labelField\":\"code\","
                + "\"valueField\":\"code\"},\"query\":\"V-\","
                + "\"columns\":[{\"field\":\"salary\"}]}");
        assertThatThrownBy(() -> service.autocomplete("alice", "t1",
                Set.of(), maskedColumn)).isInstanceOf(FormException.class);
        var maskedLabel = mapper.readTree(
                "{\"datasource\":{\"type\":\"dataObject\","
                + "\"definitionKey\":\"order\",\"labelField\":\"salary\","
                + "\"valueField\":\"code\"},\"query\":\"V-\"}");
        assertThatThrownBy(() -> service.autocomplete("alice", "t1",
                Set.of(), maskedLabel)).isInstanceOf(FormException.class);
    }

    /** QA Q2 seeded: batch race loser 409 propagates (tx rollback). */
    @Test
    void batchRaceLoserThrows409AndWritesNothingFurther() throws Exception {
        var instances = mock(com.example.spike.dataobject.api
                .DataObjectInstanceService.class);
        java.time.Instant now = java.time.Instant.now();
        var row1 = new com.example.spike.dataobject.api.DataObjectInstance(
                1L, "order", "t1", "C-1", "C-1",
                mapper.readTree("{\"code\":\"C-1\",\"amount\":100}"), 1,
                now, now, "u", "u", List.of());
        var row2 = new com.example.spike.dataobject.api.DataObjectInstance(
                2L, "order", "t1", "C-2", "C-2",
                mapper.readTree("{\"code\":\"C-2\",\"amount\":200}"), 1,
                now, now, "u", "u", List.of());
        when(instances.listAll("order")).thenReturn(List.of(row1, row2));
        when(instances.guardedWrite(any(), any())).thenAnswer(inv ->
                ((java.util.function.Supplier<?>) inv.getArgument(1))
                        .get());
        when(instances.updateExpected(eq("order"), eq(1L), any(),
                eq(1))).thenReturn(row1);
        when(instances.updateExpected(eq("order"), eq(2L), any(), eq(1)))
                .thenThrow(new com.example.spike.dataobject.api
                        .DataObjectException("INSTANCE_INVALID", 409,
                                "modified concurrently"));
        var grid = mock(GridDataQuery.class);
        when(grid.schema("order")).thenReturn(schema());
        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<GridDataQuery>
                gridProvider = mock(
                        org.springframework.beans.factory.ObjectProvider.class);
        when(gridProvider.getIfAvailable()).thenReturn(grid);
        var batch = new GridBatchEditService(instances,
                new com.example.spike.kernel.context.CurrentUserContext(),
                mock(AuditTrail.class), gridProvider,
                mock(org.springframework.transaction
                        .PlatformTransactionManager.class));
        var body = mapper.readTree("{\"definitionKey\":\"order\",\"edits\":["
                + "{\"id\":1,\"version\":1,\"changes\":{\"amount\":101}},"
                + "{\"id\":2,\"version\":1,\"changes\":{\"amount\":201}}],"
                + "\"creates\":[{\"code\":\"C-3\",\"amount\":300}]}");
        assertThatThrownBy(() -> batch.batchEdit("alice", "t1", Set.of(), body))
                .isInstanceOf(FormException.class)
                .hasMessageContaining("thay đổi");
        org.mockito.Mockito.verify(instances, org.mockito.Mockito.never())
                .create(any(), any());
    }
}
