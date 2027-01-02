package com.example.spike.form.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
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
}
