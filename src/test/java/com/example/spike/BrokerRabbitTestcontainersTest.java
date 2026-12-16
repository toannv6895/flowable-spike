package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.eventregistry.application.ChannelDefinitionService;
import com.example.spike.eventregistry.application.EventRuntimeService;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import org.flowable.engine.ManagementService;
import org.flowable.engine.RuntimeService;
import org.flowable.job.api.Job;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.rabbitmq.RabbitMQContainer;

/**
 * EVT-03 RabbitMQ runtime proof via Testcontainers (real RabbitMQ in
 * Docker). RabbitMQ has no embedded Java equivalent (Erlang), so this
 * test skips itself cleanly when Docker is unavailable (e.g. the Muse
 * sandbox) and runs for real on a dev machine / CI with Docker:
 * {@code mvn test -Dtest=BrokerRabbitTestcontainersTest}.
 */
@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
class BrokerRabbitTestcontainersTest {

    private static final String TENANT = "default";

    @Container
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3.13-alpine");

    @DynamicPropertySource
    static void rabbitProperties(DynamicPropertyRegistry registry) {
        registry.add("spike.eventregistry.rabbit.enabled", () -> "true");
        registry.add("spike.eventregistry.rabbit.host", RABBIT::getHost);
        registry.add("spike.eventregistry.rabbit.port", RABBIT::getAmqpPort);
        registry.add("spike.eventregistry.rabbit.username", RABBIT::getAdminUsername);
        registry.add("spike.eventregistry.rabbit.password-secret",
                () -> "secret://rabbit-test-password");
        registry.add("spike.eventregistry.secrets.rabbit-test-password",
                RABBIT::getAdminPassword);
    }

    @Autowired private ChannelDefinitionService channelService;
    @Autowired private EventRuntimeService runtimeService;
    @Autowired private RuntimeService processRuntime;
    @Autowired private ManagementService managementService;

    private ChannelDefinition channel(String key, String direction, String destination,
                                      Map<String, String> options) {
        return new ChannelDefinition(key, key, "", TENANT, null, direction, "rabbitmq",
                "loanApproved", destination, "json", null, null, null, null,
                List.of(), "none", null, null, options, null, null);
    }

    @Test
    void rabbitOutboundExchangeInboundQueueCorrelatesAndAudits() throws Exception {
        String queue = "loan-rabbit-" + UUID.randomUUID();
        ChannelDefinition inbound = channelService.deploy(TENANT,
                channel("rabbitLoanInbound", "inbound", queue, Map.of("concurrency", "1")));
        assertThat(inbound.engineStatus()).isEqualTo("DEPLOYED");
        ChannelDefinition outbound = channelService.deploy(TENANT,
                channel("rabbitLoanOutbound", "outbound", "loan.approved",
                        Map.of("exchange", "loan-exchange",
                                "exchangeType", "direct",
                                "declareQueue", queue,
                                "routingKey", "loan.approved")));
        assertThat(outbound.engineStatus()).isEqualTo("DEPLOYED");

        Map<String, Object> test = runtimeService.testConnection(TENANT, "rabbitLoanInbound");
        assertThat(test.get("status")).isEqualTo("OK");

        String loanId = "L-RABBIT-" + UUID.randomUUID();
        var send = runtimeService.sendOutbound(TENANT, "rabbitLoanOutbound", null,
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
