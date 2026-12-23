package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.eventregistry.application.ChannelDefinitionService;
import com.example.spike.eventregistry.application.EventRuntimeService;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.flowable.engine.ManagementService;
import org.flowable.engine.RuntimeService;
import org.flowable.job.api.Job;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;

/**
 * EVT-03 Kafka runtime proof with a real KRaft broker in the test JVM
 * (@EmbeddedKafka, no Docker, no installation). Gated by system property
 * because the broker opens localhost sockets and needs extra RAM: the
 * default {@code mvn test} skips it, run explicitly with
 * {@code mvn test -Dtest=BrokerKafkaEmbeddedTest -Dspike.broker.kafka.test=true}
 * (works on a normal dev machine / CI; the Muse sandbox may block Java
 * loopback sockets, in which case this stays BLOCKED there, not faked).
 */
@SpringBootTest(properties = {
        "spike.eventregistry.kafka.enabled=true",
        "spike.eventregistry.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}"
})
@EmbeddedKafka(partitions = 1,
        topics = {"loan-kafka-events", "loan-kafka-retry"},
        brokerProperties = {"auto.create.topics.enable=true"})
@EnabledIfSystemProperty(named = "spike.broker.kafka.test", matches = "true")
class BrokerKafkaEmbeddedTest {

    private static final String TENANT = "default";

    @Autowired private ChannelDefinitionService channelService;
    @Autowired private EventRuntimeService runtimeService;
    @Autowired private RuntimeService processRuntime;
    @Autowired private ManagementService managementService;
    @Autowired private KafkaTemplate<Object, Object> kafkaTemplate;
    @Autowired private EmbeddedKafkaBroker embeddedKafka;

    private ChannelDefinition channel(String key, String direction, String destination,
                                      Map<String, String> options) {
        return new ChannelDefinition(key, key, "", TENANT, null, direction, "kafka",
                "loanApproved", destination, "json", null, null, null, null,
                List.of(), "none", null, null, options, null, null);
    }

    @Test
    void kafkaOutboundToTopicInboundCorrelatesAndAudits() throws Exception {
        ChannelDefinition inbound = channelService.deploy(TENANT,
                channel("kafkaLoanInbound", "inbound", "loan-kafka-events",
                        Map.of("concurrency", "1",
                                "partitionOutputName", "kafkaPartition",
                                "offsetOutputName", "kafkaOffset")));
        assertThat(inbound.engineStatus()).isEqualTo("DEPLOYED");
        ChannelDefinition outbound = channelService.deploy(TENANT,
                channel("kafkaLoanOutbound", "outbound", "loan-kafka-events",
                        Map.of("recordKeyField", "loanId")));
        assertThat(outbound.engineStatus()).isEqualTo("DEPLOYED");

        Map<String, Object> test = runtimeService.testConnection(TENANT, "kafkaLoanInbound");
        assertThat(test.get("status")).isEqualTo("OK");

        String loanId = "L-KAFKA-" + UUID.randomUUID();
        var send = runtimeService.sendOutbound(TENANT, "kafkaLoanOutbound", null,
                Map.of("loanId", loanId, "approvedBy", "olivia", "amount", 9000.0),
                null, "test");
        assertThat(send.status()).isEqualTo("SENT");

        awaitAuditReceived(loanId);
        runAsyncJobs();
        var instances = processRuntime.createProcessInstanceQuery()
                .processDefinitionKey("loanEventProcess")
                .variableValueEquals("loanId", loanId).list();
        assertThat(instances).hasSize(1);
    }

    @Test
    void kafkaRetryTopicAndDeadLetterOnPipelineFailure() throws Exception {
        ChannelDefinition inbound = channelService.deploy(TENANT,
                channel("kafkaRetryInbound", "inbound", "loan-kafka-retry",
                        Map.of("concurrency", "1",
                                "retryAttempts", "2",
                                "retryTopicSuffix", "-retry",
                                "deadLetterTopicSuffix", "-dlt",
                                "retryBackoffDelay", "1000",
                                "autoCreateTopics", "true")));
        assertThat(inbound.engineStatus()).isEqualTo("DEPLOYED");

        // Invalid JSON makes the inbound pipeline fail; Spring Kafka
        // non-blocking retry must forward to -retry then -dlt.
        kafkaTemplate.send("loan-kafka-retry", "not-json{{{").get();

        Map<String, Object> consumerProps = KafkaTestUtils.consumerProps(
                "dlt-check-" + UUID.randomUUID(), "true", embeddedKafka);
        consumerProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (Consumer<String, String> consumer = new DefaultKafkaConsumerFactory<>(
                consumerProps, new StringDeserializer(), new StringDeserializer())
                .createConsumer()) {
            embeddedKafka.consumeFromEmbeddedTopics(consumer, "loan-kafka-retry-dlt");
            ConsumerRecord<String, String> record = KafkaTestUtils.getSingleRecord(
                    consumer, "loan-kafka-retry-dlt", Duration.ofSeconds(60));
            assertThat(record.value()).contains("not-json");
        }
    }

    private void awaitAuditReceived(String loanId) throws Exception {
        long deadline = System.currentTimeMillis() + 60_000;
        while (System.currentTimeMillis() < deadline) {
            boolean found = runtimeService.auditList(TENANT, "loanApproved").stream()
                    .filter(a -> "RECEIVED".equals(a.status()))
                    .filter(a -> "broker".equals(a.source()))
                    .anyMatch(a -> a.payloadJson() != null
                            && a.payloadJson().contains(loanId));
            if (found) {
                return;
            }
            Thread.sleep(500);
        }
        throw new AssertionError("No broker RECEIVED audit for loanId " + loanId
                + " within 60s; audit=" + runtimeService.auditList(TENANT, "loanApproved"));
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
