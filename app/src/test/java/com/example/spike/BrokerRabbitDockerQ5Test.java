package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.eventregistry.application.ChannelDefinitionService;
import com.example.spike.eventregistry.application.EventDefinitionService;
import com.example.spike.eventregistry.application.EventRuntimeService;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.EventDefinition;
import com.example.spike.eventregistry.domain.PayloadField;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Q5-5: RabbitMQ that qua Docker local (loopback 5672), duong san
 * pham: deploy event+channel tenant QA rieng -> sendOutbound ->
 * exchange/queue -> inbound listener engine -> audit RECEIVED
 * source=broker dung tenant. Mat khau qua secret:// tu env
 * Q5_RABBIT_PASSWORD (khong ghi trong repo).
 * Chay: mvn test -Dtest=BrokerRabbitDockerQ5Test
 *   -Dspike.broker.rabbit.docker=true
 */
@SpringBootTest
@EnabledIfSystemProperty(named = "spike.broker.rabbit.docker",
        matches = "true")
class BrokerRabbitDockerQ5Test {

    private static final String TENANT = "QA-Q5-20270102";
    private static final String EVENT = "q5RabbitEvent";

    @DynamicPropertySource
    static void rabbitProperties(DynamicPropertyRegistry registry) {
        registry.add("spike.eventregistry.rabbit.enabled", () -> "true");
        registry.add("spike.eventregistry.rabbit.host",
                () -> System.getProperty("spike.broker.rabbit.host",
                        "127.0.0.1"));
        registry.add("spike.eventregistry.rabbit.port",
                () -> System.getProperty("spike.broker.rabbit.port",
                        "5672"));
        registry.add("spike.eventregistry.rabbit.username",
                () -> System.getenv().getOrDefault("Q5_RABBIT_USER",
                        "q5"));
        registry.add("spike.eventregistry.rabbit.password-secret",
                () -> "secret://q5-rabbit-password");
        registry.add("spike.eventregistry.secrets.q5-rabbit-password",
                () -> System.getenv("Q5_RABBIT_PASSWORD"));
    }

    @Autowired private EventDefinitionService eventService;
    @Autowired private ChannelDefinitionService channelService;
    @Autowired private EventRuntimeService runtimeService;

    private ChannelDefinition channel(String key, String direction,
                                      String destination,
                                      Map<String, String> options) {
        return new ChannelDefinition(key, key, "", TENANT, null, direction,
                "rabbitmq", EVENT, destination, "json", null, null, null,
                null, List.of(), "none", null, null, options, null, null);
    }

    @Test
    void rabbitDockerPublishConsumeTenantAuditAndDedup() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String queue = "q5-rabbit-" + suffix;
        eventService.deploy(TENANT, new EventDefinition(EVENT, "Q5 Rabbit",
                "Q5 docker rabbit proof", TENANT, null,
                List.of(
                        new PayloadField("loanId", "string", false, true,
                                false, null, false),
                        new PayloadField("approvedBy", "string", false,
                                false, false, null, false),
                        new PayloadField("amount", "double", false, false,
                                false, null, false)),
                null, null));
        ChannelDefinition inbound = channelService.deploy(TENANT,
                channel("q5RabbitIn" + suffix, "inbound", queue,
                        Map.of("concurrency", "1")));
        assertThat(inbound.engineStatus()).isEqualTo("DEPLOYED");
        ChannelDefinition outbound = channelService.deploy(TENANT,
                channel("q5RabbitOut" + suffix, "outbound", "q5.approved",
                        Map.of("exchange", "q5-exchange-" + suffix,
                                "exchangeType", "direct",
                                "declareQueue", queue,
                                "routingKey", "q5.approved")));
        assertThat(outbound.engineStatus()).isEqualTo("DEPLOYED");

        Map<String, Object> test = runtimeService.testConnection(TENANT,
                "q5RabbitIn" + suffix);
        assertThat(test.get("status")).isEqualTo("OK");

        String loanId = "L-Q5R-" + UUID.randomUUID();
        String dedupKey = "q5-rabbit-" + UUID.randomUUID();
        var send = runtimeService.sendOutbound(TENANT,
                "q5RabbitOut" + suffix, null,
                Map.of("loanId", loanId, "approvedBy", "q5",
                        "amount", 2000.0),
                dedupKey, "q5-test");
        assertThat(send.status()).isEqualTo("SENT");
        assertThat(send.duplicate()).isFalse();

        var duplicate = runtimeService.sendOutbound(TENANT,
                "q5RabbitOut" + suffix, null,
                Map.of("loanId", loanId, "approvedBy", "q5",
                        "amount", 2000.0),
                dedupKey, "q5-test");
        assertThat(duplicate.duplicate()).isTrue();

        long deadline = System.currentTimeMillis() + 90_000;
        boolean received = false;
        while (System.currentTimeMillis() < deadline && !received) {
            received = runtimeService.auditList(TENANT, EVENT).stream()
                    .filter(a -> "RECEIVED".equals(a.status()))
                    .filter(a -> "broker".equals(a.source()))
                    .filter(a -> TENANT.equals(a.tenantId()))
                    .anyMatch(a -> a.payloadJson() != null
                            && a.payloadJson().contains(loanId));
            if (!received) {
                Thread.sleep(500);
            }
        }
        assertThat(received)
                .as("broker RECEIVED audit tenant %s loanId %s",
                        TENANT, loanId)
                .isTrue();
        long sentRows = runtimeService.auditList(TENANT, EVENT).stream()
                .filter(a -> "SENT".equals(a.status()))
                .filter(a -> dedupKey.equals(a.dedupKey()))
                .count();
        assertThat(sentRows).isEqualTo(1);
        System.out.println("Q5-RABBIT-EVIDENCE tenant=" + TENANT
                + " queue=" + queue + " loanId=" + loanId
                + " dedupKey=" + dedupKey + " sentRows=" + sentRows);
    }
}
