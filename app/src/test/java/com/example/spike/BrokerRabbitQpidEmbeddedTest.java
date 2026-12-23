package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.eventregistry.application.ChannelDefinitionService;
import com.example.spike.eventregistry.application.EventRuntimeService;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import org.apache.qpid.server.SystemLauncher;
import org.flowable.engine.ManagementService;
import org.flowable.engine.RuntimeService;
import org.flowable.job.api.Job;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * EVT-03 RabbitMQ-channel runtime proof against an embedded AMQP 0-9-1
 * broker (Apache Qpid Broker-J in the test JVM). This is NOT RabbitMQ: it
 * proves our Spring AMQP listener/producer + OSS adapter speak AMQP 0-9-1
 * end-to-end (exchange/queue/binding, correlation, audit), while real
 * RabbitMQ proof remains {@link BrokerRabbitTestcontainersTest} on a
 * machine/CI with Docker. Gated because it opens a localhost socket:
 * {@code mvn test -Dtest=BrokerRabbitQpidEmbeddedTest
 * -Dspike.broker.rabbit.qpid.test=true}
 */
@SpringBootTest(properties = {
        "spike.eventregistry.rabbit.enabled=true",
        "spike.eventregistry.rabbit.host=localhost",
        "spike.eventregistry.rabbit.port=25672",
        "spike.eventregistry.rabbit.username=guest",
        "spike.eventregistry.rabbit.password-secret=secret://qpid-guest",
        "spike.eventregistry.secrets.qpid-guest=guest",
        "spike.eventregistry.rabbit.virtual-host=/"
})
@EnabledIfSystemProperty(named = "spike.broker.rabbit.qpid.test", matches = "true")
class BrokerRabbitQpidEmbeddedTest {

    private static final String TENANT = "default";
    private static SystemLauncher launcher;

    @Autowired private ChannelDefinitionService channelService;
    @Autowired private EventRuntimeService runtimeService;
    @Autowired private RuntimeService processRuntime;
    @Autowired private ManagementService managementService;

    @BeforeAll
    static void startQpid() throws Exception {
        String config = """
                {
                  "name": "qpid-test",
                  "modelVersion": "9.0",
                  "defaultVirtualHostNode": "default",
                  "authenticationproviders": [{
                    "name": "plain",
                    "type": "Plain",
                    "secureOnlyMechanisms": [],
                    "users": [{"name": "guest", "password": "guest", "type": "managed"}]
                  }],
                  "ports": [{
                    "name": "AMQP",
                    "port": 25672,
                    "authenticationProvider": "plain",
                    "virtualhostaliases": [
                      {"name": "defaultAlias", "type": "defaultAlias"},
                      {"name": "nameAlias", "type": "nameAlias"}
                    ],
                    "protocols": ["AMQP_0_9_1"]
                  }],
                  "virtualhostnodes": [{
                    "name": "default",
                    "type": "Memory",
                    "defaultVirtualHostNode": true,
                    "virtualHostInitialConfiguration": "{\\"type\\": \\"Memory\\"}"
                  }]
                }
                """;
        Path configFile = Files.createTempFile("qpid-config", ".json");
        Files.writeString(configFile, config);
        launcher = new SystemLauncher();
        launcher.startup(Map.of(
                "type", "Memory",
                "initialConfigurationLocation", configFile.toUri().toString(),
                "startupLoggedToSystemOut", false));
    }

    @AfterAll
    static void stopQpid() {
        if (launcher != null) {
            launcher.shutdown();
        }
    }

    private ChannelDefinition channel(String key, String direction, String destination,
                                      Map<String, String> options) {
        return new ChannelDefinition(key, key, "", TENANT, null, direction, "rabbitmq",
                "loanApproved", destination, "json", null, null, null, null,
                List.of(), "none", null, null, options, null, null);
    }

    @Test
    void rabbitChannelOverEmbeddedAmqpCorrelatesAndAudits() throws Exception {
        String queue = "loan-qpid-" + UUID.randomUUID();
        ChannelDefinition inbound = channelService.deploy(TENANT,
                channel("qpidLoanInbound", "inbound", queue, Map.of("concurrency", "1")));
        assertThat(inbound.engineStatus()).isEqualTo("DEPLOYED");
        ChannelDefinition outbound = channelService.deploy(TENANT,
                channel("qpidLoanOutbound", "outbound", "loan.approved",
                        Map.of("exchange", "loan-exchange",
                                "exchangeType", "direct",
                                "declareQueue", queue,
                                "routingKey", "loan.approved")));
        assertThat(outbound.engineStatus()).isEqualTo("DEPLOYED");

        Map<String, Object> test = runtimeService.testConnection(TENANT, "qpidLoanInbound");
        assertThat(test.get("status")).isEqualTo("OK");

        String loanId = "L-QPID-" + UUID.randomUUID();
        var send = runtimeService.sendOutbound(TENANT, "qpidLoanOutbound", null,
                Map.of("loanId", loanId, "approvedBy", "olivia", "amount", 6000.0),
                null, "test");
        assertThat(send.status()).isEqualTo("SENT");

        long deadline = System.currentTimeMillis() + 60_000;
        boolean found = false;
        while (System.currentTimeMillis() < deadline && !found) {
            found = runtimeService.auditList(TENANT, "loanApproved").stream()
                    .filter(a -> "RECEIVED".equals(a.status()))
                    .filter(a -> "broker".equals(a.source()))
                    .anyMatch(a -> a.payloadJson() != null
                            && a.payloadJson().contains(loanId));
            if (!found) {
                Thread.sleep(500);
            }
        }
        assertThat(found).as("broker RECEIVED audit for %s", loanId).isTrue();
        runAsyncJobs();
        var instances = processRuntime.createProcessInstanceQuery()
                .processDefinitionKey("loanEventProcess")
                .variableValueEquals("loanId", loanId).list();
        assertThat(instances).hasSize(1);
    }

    private void runAsyncJobs() {
        for (int round = 0; round < 10; round++) {
            List<Job> jobs = managementService.createJobQuery().list();
            if (jobs.isEmpty()) {
                return;
            }
            jobs.forEach(job -> managementService.executeJob(job.getId()));
        }
    }
}
