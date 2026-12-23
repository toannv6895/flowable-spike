package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.eventregistry.application.ChannelDefinitionService;
import com.example.spike.eventregistry.application.EventRuntimeService;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.external.ChannelPollService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sns.model.CreateTopicRequest;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.CreateQueueRequest;

/**
 * EVT-06 real AWS wire proof against LocalStack (endpoint override). Gated:
 * the sandbox has no Docker, so the default {@code mvn test} skips this.
 * Run on a machine/CI with LocalStack up (docs/docker-compose.brokers.yml
 * service {@code localstack}):
 * {@code mvn test -Dtest=AwsLocalStackGateTest -Dspike.aws.localstack.test=true}
 * Override the endpoint with {@code -Dspike.aws.endpoint=http://localhost:4566}.
 * This is BLOCKED in the sandbox, never faked.
 */
@SpringBootTest(properties = {
        "spike.eventregistry.aws.enabled=true",
        "spike.eventregistry.secrets.aws-localstack=test:test"
})
@EnabledIfSystemProperty(named = "spike.aws.localstack.test", matches = "true")
class AwsLocalStackGateTest {

    private static final String TENANT = "default";
    private static final String ENDPOINT =
            System.getProperty("spike.aws.endpoint", "http://localhost:4566");

    @Autowired private ChannelDefinitionService channelService;
    @Autowired private EventRuntimeService runtimeService;
    @Autowired private ChannelPollService pollService;

    private ChannelDefinition channel(String key, String type, String direction,
                                      String destination, Map<String, String> options) {
        return new ChannelDefinition(key, key, "", TENANT, null, direction, type,
                "loanApproved", destination, "json", "fixed", "loanApproved",
                "fixed", TENANT, List.of(), "none", null, null, options, null, null);
    }

    @Test
    void sqsAndSnsRoundTripAgainstLocalStack() {
        String queueName = "loan-queue-" + UUID.randomUUID().toString().substring(0, 8);
        String topicArn;
        var credentials = StaticCredentialsProvider.create(
                AwsBasicCredentials.create("test", "test"));
        try (SqsClient sqs = SqsClient.builder().region(Region.US_EAST_1)
                .endpointOverride(URI.create(ENDPOINT))
                .credentialsProvider(credentials).build();
             SnsClient sns = SnsClient.builder().region(Region.US_EAST_1)
                     .endpointOverride(URI.create(ENDPOINT))
                     .credentialsProvider(credentials).build()) {
            sqs.createQueue(CreateQueueRequest.builder().queueName(queueName).build());
            topicArn = sns.createTopic(CreateTopicRequest.builder()
                    .name("loan-topic-" + UUID.randomUUID().toString().substring(0, 8))
                    .build()).topicArn();
        }
        Map<String, String> awsOptions = Map.of(
                "region", "us-east-1",
                "endpoint", ENDPOINT,
                "credentialsSecretRef", "secret://aws-localstack",
                "pollIntervalMs", "600000");
        channelService.deploy(TENANT,
                channel("lsSqsOutbound", "sqs", "outbound", queueName, awsOptions));
        channelService.deploy(TENANT,
                channel("lsSqsInbound", "sqs", "inbound", queueName, awsOptions));
        channelService.deploy(TENANT,
                channel("lsSnsOutbound", "sns", "outbound", topicArn, awsOptions));

        assertThat(runtimeService.testConnection(TENANT, "lsSqsInbound"))
                .containsEntry("status", "OK");
        assertThat(runtimeService.testConnection(TENANT, "lsSnsOutbound"))
                .containsEntry("status", "OK");

        String loanId = "L-LS-" + UUID.randomUUID();
        var send = runtimeService.sendOutbound(TENANT, "lsSqsOutbound", null,
                Map.of("loanId", loanId, "approvedBy", "olivia", "amount", 9000.0),
                null, "test");
        assertThat(send.status()).isEqualTo("SENT");

        Map<String, Object> poll = pollService.pollOnce(TENANT, "lsSqsInbound");
        assertThat(poll).containsEntry("status", "OK");
        assertThat(runtimeService.auditList(TENANT, "loanApproved").stream()
                .filter(a -> "lsSqsInbound".equals(a.channelKey()))
                .anyMatch(a -> "RECEIVED".equals(a.status())
                        && a.payloadJson().contains(loanId))).isTrue();

        var snsSend = runtimeService.sendOutbound(TENANT, "lsSnsOutbound", null,
                Map.of("loanId", "L-LS-SNS-" + UUID.randomUUID(),
                        "approvedBy", "olivia", "amount", 100.0),
                null, "test");
        assertThat(snsSend.status()).isEqualTo("SENT");
    }
}
