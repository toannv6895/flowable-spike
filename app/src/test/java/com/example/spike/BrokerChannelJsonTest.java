package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import com.example.spike.eventregistry.application.DefinitionValidators;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.ProblemIds;
import com.example.spike.eventregistry.engine.EngineJsonGenerator;
import org.junit.jupiter.api.Test;

/**
 * EVT-03 advanced broker options -> OSS .channel JSON mapping and
 * validation (no broker needed): Kafka topicPattern/default groupId/
 * custom properties/retry/partition-offset output/record key/partition,
 * Rabbit admin/ackMode/exclusive, JMS selector/subscription, plain-secret
 * rejection in custom properties.
 */
class BrokerChannelJsonTest {

    private final EngineJsonGenerator generator = new EngineJsonGenerator();
    private final DefinitionValidators validators = new DefinitionValidators();

    private ChannelDefinition channel(String key, String direction, String type,
                                      String destination, Map<String, String> options) {
        return new ChannelDefinition(key, key, "", "default", null, direction, type,
                "loanApproved", destination, "json", null, null, null, null,
                List.of(), "none", null, null, options, null, null);
    }

    @Test
    void kafkaInboundAdvancedJsonWithDefaultGroupId() {
        String json = generator.channelJson(channel("kafkaIn", "inbound", "kafka",
                "orders, payments", Map.ofEntries(
                        Map.entry("topicPattern", "loan-.*"),
                        Map.entry("clientIdPrefix", "spike-"),
                        Map.entry("concurrency", "3"),
                        Map.entry("partitionOutputName", "kafkaPartition"),
                        Map.entry("offsetOutputName", "kafkaOffset"),
                        Map.entry("custom.max.poll.records", "100"),
                        Map.entry("retryAttempts", "3"),
                        Map.entry("retryTopicSuffix", "-retry"),
                        Map.entry("deadLetterTopicSuffix", "-dlt"),
                        Map.entry("retryBackoffDelay", "1000"),
                        Map.entry("retryBackoffMaxDelay", "10000"),
                        Map.entry("retryBackoffMultiplier", "2.0"),
                        Map.entry("autoCreateTopics", "true"))));
        assertThat(json)
                .contains("\"topics\":[\"orders\",\"payments\"]")
                .contains("\"topicPattern\":\"loan-.*\"")
                .contains("\"groupId\":\"kafkaIn-default\"")
                .contains("\"clientIdPrefix\":\"spike-\"")
                .contains("\"partitionOutputName\":\"kafkaPartition\"")
                .contains("\"offsetOutputName\":\"kafkaOffset\"")
                .contains("\"customProperties\":[{\"name\":\"max.poll.records\",\"value\":\"100\"}]")
                .contains("\"retry\":{")
                .contains("\"attempts\":\"3\"")
                .contains("\"dltTopicSuffix\":\"-dlt\"")
                .contains("\"retryTopicSuffix\":\"-retry\"")
                .contains("\"autoCreateTopics\":\"true\"")
                .contains("\"nonBlockingBackOff\":{")
                .contains("\"delay\":\"1000\"");
    }

    @Test
    void kafkaOutboundRecordKeyAndPartitionJson() {
        String json = generator.channelJson(channel("kafkaOut", "outbound", "kafka",
                "loan-events", Map.of(
                        "recordKeyField", "loanId",
                        "partitionRoundRobin", "true")));
        assertThat(json)
                .contains("\"topic\":\"loan-events\"")
                .contains("\"recordKey\":{\"eventField\":\"loanId\"}")
                .contains("\"partition\":{\"roundRobin\":\"true\"}");
    }

    @Test
    void rabbitAndJmsAdvancedJson() {
        String rabbitIn = generator.channelJson(channel("rabbitIn", "inbound", "rabbitmq",
                "q1,q2", Map.of("concurrency", "2", "exclusive", "true",
                        "priority", "5", "ackMode", "AUTO")));
        assertThat(rabbitIn)
                .contains("\"type\":\"rabbit\"")
                .contains("\"queues\":[\"q1\",\"q2\"]")
                .contains("\"exclusive\":true")
                .contains("\"ackMode\":\"AUTO\"")
                .contains("\"admin\":\"rabbitAdmin\"");
        String jmsIn = generator.channelJson(channel("jmsIn", "inbound", "jms",
                "loan-topic", Map.of("selector", "region = 'APAC'",
                        "subscription", "loan-sub", "concurrency", "2")));
        assertThat(jmsIn)
                .contains("\"destination\":\"loan-topic\"")
                .contains("\"selector\":\"region = 'APAC'\"")
                .contains("\"subscription\":\"loan-sub\"");
    }

    @Test
    void validationGroupIdOptionalTopicPatternAndPlainSecretCustom() {
        // No groupId, no destination but topicPattern: valid.
        assertThat(validators.validateChannel(channel("k1", "inbound", "kafka", null,
                Map.of("topicPattern", "loan-.*")))).isEmpty();
        // Plain password embedded in a custom property: rejected.
        var problems = validators.validateChannel(channel("k2", "inbound", "kafka",
                "orders", Map.of("custom.sasl.jaas.config",
                        "org.example.LoginModule required password=plain;")));
        assertThat(problems).anyMatch(p ->
                ProblemIds.PLAIN_SECRET_NOT_ALLOWED.equals(p.problemId()));
        // Non-integer retry attempts: rejected.
        var retryProblems = validators.validateChannel(channel("k3", "inbound", "kafka",
                "orders", Map.of("retryAttempts", "many")));
        assertThat(retryProblems).isNotEmpty();
    }
}
