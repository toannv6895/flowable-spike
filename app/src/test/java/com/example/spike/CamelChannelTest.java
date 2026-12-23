package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.eventregistry.application.ChannelDefinitionService;
import com.example.spike.eventregistry.application.EventRuntimeService;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * EVT-07 Camel subset with the real Apache Camel runtime locally: File
 * inbound poll / outbound write on a temp dir, SQL inbound poll / outbound
 * insert on a real H2 database. FTP stays config-only (BLOCKED, no fake
 * pass). Azure/FTP runtime proof needs real endpoints, not this sandbox.
 */
@SpringBootTest(properties = {"spike.eventregistry.camel.enabled=true"})
class CamelChannelTest {

    private static final String TENANT = "default";

    @TempDir
    Path tempDir;

    @Autowired private ChannelDefinitionService channelService;
    @Autowired private EventRuntimeService runtimeService;

    private ChannelDefinition channel(String key, String direction, String destination,
                                      Map<String, String> options) {
        return new ChannelDefinition(key, key, "", TENANT, null, direction, "camel",
                "loanApproved", destination, "json", "fixed", "loanApproved",
                "fixed", TENANT, List.of(), "none", null, null, options, null, null);
    }

    @Test
    void camelFileOutboundWritesAndInboundPollsRealFiles() throws Exception {
        Path outbox = tempDir.resolve("outbox");
        Path inbox = tempDir.resolve("inbox");
        Files.createDirectories(inbox);
        var outbound = channelService.deploy(TENANT, channel("loanFileOutbound",
                "outbound", outbox.toString(),
                Map.of("component", "file", "fileName", "{eventKey}-{timestamp}.json")));
        assertThat(outbound.engineStatus()).isEqualTo("EXTERNAL_RUNTIME");
        assertThat(runtimeService.testConnection(TENANT, "loanFileOutbound"))
                .containsEntry("status", "OK");

        String loanId = "L-FILE-OUT-" + UUID.randomUUID();
        var send = runtimeService.sendOutbound(TENANT, "loanFileOutbound", null,
                Map.of("loanId", loanId, "approvedBy", "olivia", "amount", 4000.0),
                null, "test");
        assertThat(send.status()).as("send error: %s", send.error()).isEqualTo("SENT");
        try (var files = Files.list(outbox)) {
            List<Path> written = files.toList();
            assertThat(written).hasSize(1);
            assertThat(Files.readString(written.get(0))).contains(loanId);
        }

        var inbound = channelService.deploy(TENANT, channel("loanFileInbound",
                "inbound", inbox.toString(),
                Map.of("component", "file", "pollIntervalMs", "200")));
        assertThat(inbound.engineStatus()).isEqualTo("EXTERNAL_RUNTIME");
        String inboundLoanId = "L-FILE-IN-" + UUID.randomUUID();
        Files.writeString(inbox.resolve("loan-in.json"),
                "{\"loanId\":\"" + inboundLoanId
                        + "\",\"approvedBy\":\"olivia\",\"amount\":4500.0}");
        awaitAudit("loanFileInbound", "camel-file", inboundLoanId);
        channelService.delete(TENANT, "loanFileInbound");
    }

    @Test
    void camelSqlOutboundInsertsAndInboundPollsRealH2() throws Exception {
        String jdbcUrl = "jdbc:h2:" + tempDir.resolve("camel-loans") + ";DB_CLOSE_DELAY=-1";
        try (Connection connection = DriverManager.getConnection(jdbcUrl);
             Statement statement = connection.createStatement()) {
            statement.execute("create table loan_events_out (payload varchar(4000))");
            statement.execute("create table loan_events_in (id varchar(64) primary key,"
                    + " \"loanId\" varchar(128), \"approvedBy\" varchar(128),"
                    + " \"amount\" double, processed boolean default false)");
        }
        var outbound = channelService.deploy(TENANT, channel("loanSqlOutbound",
                "outbound", "loan_events_out", Map.of(
                        "component", "sql",
                        "jdbcUrl", jdbcUrl,
                        "sqlStatement",
                        "insert into loan_events_out(payload) values (:#payloadJson)")));
        assertThat(outbound.engineStatus()).isEqualTo("EXTERNAL_RUNTIME");
        assertThat(runtimeService.testConnection(TENANT, "loanSqlOutbound"))
                .containsEntry("status", "OK");

        String loanId = "L-SQL-OUT-" + UUID.randomUUID();
        var send = runtimeService.sendOutbound(TENANT, "loanSqlOutbound", null,
                Map.of("loanId", loanId, "approvedBy", "olivia", "amount", 8000.0),
                null, "test");
        assertThat(send.status()).as("send error: %s", send.error()).isEqualTo("SENT");
        try (Connection connection = DriverManager.getConnection(jdbcUrl);
             Statement statement = connection.createStatement();
             var rows = statement.executeQuery("select payload from loan_events_out")) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getString(1)).contains(loanId);
        }

        var inbound = channelService.deploy(TENANT, channel("loanSqlInbound",
                "inbound", "loan_events_in", Map.of(
                        "component", "sql",
                        "jdbcUrl", jdbcUrl,
                        "pollIntervalMs", "200",
                        "dedupColumn", "id",
                        "sqlQuery", "select id, \"loanId\", \"approvedBy\", \"amount\""
                                + " from loan_events_in where processed = false",
                        "onConsume",
                        "update loan_events_in set processed = true where id = :#id")));
        assertThat(inbound.engineStatus()).isEqualTo("EXTERNAL_RUNTIME");
        String inboundLoanId = "L-SQL-IN-" + UUID.randomUUID();
        try (Connection connection = DriverManager.getConnection(jdbcUrl);
             Statement statement = connection.createStatement()) {
            statement.execute("insert into loan_events_in(id, \"loanId\", \"approvedBy\","
                    + " \"amount\") values ('" + UUID.randomUUID() + "', '"
                    + inboundLoanId + "', 'olivia', 8500.0)");
        }
        awaitAudit("loanSqlInbound", "camel-sql", inboundLoanId);
        channelService.delete(TENANT, "loanSqlInbound");
    }

    @Test
    void camelFtpIsConfigOnlyAndBlockedHonestly() {
        var ftp = channelService.deploy(TENANT, channel("loanFtpOutbound",
                "outbound", "/remote/loans",
                Map.of("component", "ftp", "host", "ftp.example.com",
                        "username", "ftp-user",
                        "passwordSecretRef", "secret://ftp-test")));
        assertThat(ftp.engineStatus()).isEqualTo("CONFIG_ONLY");
        assertThat(runtimeService.testConnection(TENANT, "loanFtpOutbound"))
                .containsEntry("status", "BLOCKED");
        var send = runtimeService.sendOutbound(TENANT, "loanFtpOutbound", null,
                Map.of("loanId", "L-FTP-" + UUID.randomUUID(),
                        "approvedBy", "olivia", "amount", 100.0),
                null, "test");
        assertThat(send.status()).isEqualTo("FAILED");
        assertThat(send.error()).contains("config-only");
    }

    private void awaitAudit(String channelKey, String source, String loanId)
            throws Exception {
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            boolean found = runtimeService.auditList(TENANT, "loanApproved").stream()
                    .filter(a -> channelKey.equals(a.channelKey()))
                    .filter(a -> "RECEIVED".equals(a.status()))
                    .filter(a -> source.equals(a.source()))
                    .anyMatch(a -> a.payloadJson() != null
                            && a.payloadJson().contains(loanId));
            if (found) {
                return;
            }
            Thread.sleep(250);
        }
        throw new AssertionError("No RECEIVED audit from " + channelKey
                + " for " + loanId + "; audit="
                + runtimeService.auditList(TENANT, "loanApproved"));
    }
}
