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
 * Q5-4: Kafka that qua Docker local (apache/kafka KRaft, loopback),
 * duong san pham day du: deploy event+channel tenant QA rieng ->
 * sendOutbound -> broker -> inbound listener engine -> audit RECEIVED
 * source=broker dung tenant. Khong phai test client roi.
 * Chay: mvn test -Dtest=BrokerKafkaDockerQ5Test
 *   -Dspike.broker.kafka.docker=true
 *   -Dspike.broker.kafka.bootstrap=127.0.0.1:19092
 */
@SpringBootTest
@EnabledIfSystemProperty(named = "spike.broker.kafka.docker",
        matches = "true")
class BrokerKafkaDockerQ5Test {

    private static final String TENANT = "QA-Q5-20270102";
    private static final String EVENT = "q5KafkaEvent";

    @DynamicPropertySource
    static void kafkaProperties(DynamicPropertyRegistry registry) {
        registry.add("spike.eventregistry.kafka.enabled", () -> "true");
        registry.add("spike.eventregistry.kafka.bootstrap-servers",
                () -> System.getProperty("spike.broker.kafka.bootstrap",
                        "127.0.0.1:19092"));
    }

    @Autowired private EventDefinitionService eventService;
    @Autowired private ChannelDefinitionService channelService;
    @Autowired private EventRuntimeService runtimeService;

    private ChannelDefinition channel(String key, String direction,
                                      String topic,
                                      Map<String, String> options) {
        return new ChannelDefinition(key, key, "", TENANT, null, direction,
                "kafka", EVENT, topic, "json", null, null, null, null,
                List.of(), "none", null, null, options, null, null);
    }

    @Test
    void kafkaDockerProduceConsumeTenantAuditAndDedup() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String topic = "q5-kafka-" + suffix;
        eventService.deploy(TENANT, new EventDefinition(EVENT, "Q5 Kafka",
                "Q5 docker kafka proof", TENANT, null,
                List.of(
                        new PayloadField("loanId", "string", false, true,
                                false, null, false),
                        new PayloadField("approvedBy", "string", false,
                                false, false, null, false),
                        new PayloadField("amount", "double", false, false,
                                false, null, false)),
                null, null));
        ChannelDefinition inbound = channelService.deploy(TENANT,
                channel("q5KafkaIn" + suffix, "inbound", topic,
                        Map.of("concurrency", "1",
                                "groupId", "q5-" + suffix)));
        assertThat(inbound.engineStatus()).isEqualTo("DEPLOYED");
        ChannelDefinition outbound = channelService.deploy(TENANT,
                channel("q5KafkaOut" + suffix, "outbound", topic,
                        Map.of("recordKeyField", "loanId")));
        assertThat(outbound.engineStatus()).isEqualTo("DEPLOYED");

        Map<String, Object> test = runtimeService.testConnection(TENANT,
                "q5KafkaIn" + suffix);
        assertThat(test.get("status")).isEqualTo("OK");

        String loanId = "L-Q5K-" + UUID.randomUUID();
        String dedupKey = "q5-kafka-" + UUID.randomUUID();
        var send = runtimeService.sendOutbound(TENANT,
                "q5KafkaOut" + suffix, null,
                Map.of("loanId", loanId, "approvedBy", "q5",
                        "amount", 1000.0),
                dedupKey, "q5-test");
        assertThat(send.status()).isEqualTo("SENT");
        assertThat(send.duplicate()).isFalse();

        // Gui trung cung dedupKey: khong gui lai qua broker.
        var duplicate = runtimeService.sendOutbound(TENANT,
                "q5KafkaOut" + suffix, null,
                Map.of("loanId", loanId, "approvedBy", "q5",
                        "amount", 1000.0),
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
        System.out.println("Q5-KAFKA-EVIDENCE tenant=" + TENANT
                + " topic=" + topic + " loanId=" + loanId
                + " dedupKey=" + dedupKey + " sentRows=" + sentRows);
    }
}
