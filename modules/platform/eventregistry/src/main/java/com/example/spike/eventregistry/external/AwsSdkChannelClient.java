package com.example.spike.eventregistry.external;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.example.spike.eventregistry.application.EventSecretResolver;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.ChannelTypes;
import com.example.spike.eventregistry.engine.BrokerProperties;
import com.example.spike.secrets.api.SecretContext;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sns.model.MessageAttributeValue;
import software.amazon.awssdk.services.sns.model.PublishRequest;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.GetQueueAttributesRequest;
import software.amazon.awssdk.services.sqs.model.GetQueueUrlRequest;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

/**
 * AWS SDK v2 implementation of {@link AwsChannelClient} (EVT-06).
 *
 * <p>Region/endpoint resolve channel option first, then server properties
 * ({@code spike.eventregistry.aws.region/endpoint}); the endpoint override
 * is what makes LocalStack work. Credentials: channel option
 * {@code credentialsSecretRef=secret://name} whose value is
 * {@code accessKeyId:secretAccessKey[:sessionToken]}; without it the SDK
 * default chain applies (IAM role, environment, profile). Clients are
 * cached per region/endpoint/credential reference.
 */
@Component
public class AwsSdkChannelClient implements AwsChannelClient {

    private final BrokerProperties properties;
    private final EventSecretResolver secretResolver;
    private final Map<String, SqsClient> sqsClients = new ConcurrentHashMap<>();
    private final Map<String, SnsClient> snsClients = new ConcurrentHashMap<>();
    private final Map<String, String> queueUrls = new ConcurrentHashMap<>();

    public AwsSdkChannelClient(BrokerProperties properties,
                               EventSecretResolver secretResolver) {
        this.properties = properties;
        this.secretResolver = secretResolver;
    }

    @Override
    public String sendSqs(ChannelDefinition channel, String eventKey, String body,
                          Map<String, String> attributes, String dedupKey) {
        String queueUrl = queueUrl(channel);
        SendMessageRequest.Builder request = SendMessageRequest.builder()
                .queueUrl(queueUrl)
                .messageBody(body)
                .messageAttributes(sqsAttributes(eventKey, channel, attributes));
        if (isFifo(channel)) {
            request.messageGroupId(firstNonBlank(channel.option("messageGroupId"), eventKey));
            request.messageDeduplicationId(firstNonBlank(
                    channel.option("deduplicationId"), dedupKey, UUID.randomUUID().toString()));
        }
        return sqs(channel).sendMessage(request.build()).messageId();
    }

    @Override
    public List<AwsMessage> receiveSqs(ChannelDefinition channel) {
        ReceiveMessageRequest.Builder request = ReceiveMessageRequest.builder()
                .queueUrl(queueUrl(channel))
                .maxNumberOfMessages(intOption(channel, "maxMessages", 10))
                .waitTimeSeconds(intOption(channel, "waitTimeSeconds", 5))
                .messageAttributeNames("All");
        Integer visibility = intOptionOrNull(channel, "visibilityTimeoutSeconds");
        if (visibility != null) {
            request.visibilityTimeout(visibility);
        }
        return sqs(channel).receiveMessage(request.build()).messages().stream()
                .map(message -> {
                    Map<String, String> attributes = new LinkedHashMap<>();
                    message.messageAttributes().forEach((name, value) ->
                            attributes.put(name, value.stringValue()));
                    return new AwsMessage(message.body(), message.messageId(),
                            message.receiptHandle(), attributes);
                })
                .toList();
    }

    @Override
    public void deleteSqs(ChannelDefinition channel, String receiptHandle) {
        sqs(channel).deleteMessage(DeleteMessageRequest.builder()
                .queueUrl(queueUrl(channel))
                .receiptHandle(receiptHandle)
                .build());
    }

    @Override
    public String publishSns(ChannelDefinition channel, String eventKey, String body,
                             Map<String, String> attributes, String dedupKey) {
        PublishRequest.Builder request = PublishRequest.builder()
                .topicArn(channel.destination())
                .subject(firstNonBlank(channel.option("subject"), eventKey))
                .message(body)
                .messageAttributes(snsAttributes(eventKey, channel, attributes));
        if (isFifo(channel)) {
            request.messageGroupId(firstNonBlank(channel.option("messageGroupId"), eventKey));
            request.messageDeduplicationId(firstNonBlank(
                    channel.option("deduplicationId"), dedupKey, UUID.randomUUID().toString()));
        }
        return sns(channel).publish(request.build()).messageId();
    }

    @Override
    public String testConnection(ChannelDefinition channel) {
        if (ChannelTypes.SQS.equals(channel.type())) {
            var attributes = sqs(channel).getQueueAttributes(GetQueueAttributesRequest.builder()
                    .queueUrl(queueUrl(channel))
                    .attributeNames(QueueAttributeName.QUEUE_ARN)
                    .build()).attributes();
            return "SQS queue reachable: "
                    + attributes.getOrDefault(QueueAttributeName.QUEUE_ARN, channel.destination());
        }
        var attributes = sns(channel).getTopicAttributes(
                software.amazon.awssdk.services.sns.model.GetTopicAttributesRequest.builder()
                        .topicArn(channel.destination())
                        .build()).attributes();
        return "SNS topic reachable: "
                + attributes.getOrDefault("TopicArn", channel.destination());
    }

    private String queueUrl(ChannelDefinition channel) {
        String destination = channel.destination();
        if (destination != null && destination.startsWith("http")) {
            return destination;
        }
        return queueUrls.computeIfAbsent(clientKey(channel) + "|" + destination,
                key -> sqs(channel).getQueueUrl(GetQueueUrlRequest.builder()
                        .queueName(destination)
                        .build()).queueUrl());
    }

    /** L76: explicit SDK deadline/retry, not SDK defaults. */
    private static software.amazon.awssdk.core.client.config
            .ClientOverrideConfiguration sdkOverride() {
        return software.amazon.awssdk.core.client.config
                .ClientOverrideConfiguration.builder()
                .apiCallTimeout(java.time.Duration.ofSeconds(30))
                .apiCallAttemptTimeout(java.time.Duration.ofSeconds(10))
                .retryPolicy(software.amazon.awssdk.core.retry
                        .RetryPolicy.builder().numRetries(2).build())
                .build();
    }

    private SqsClient sqs(ChannelDefinition channel) {
        return sqsClients.computeIfAbsent(clientKey(channel), key -> {
            var builder = SqsClient.builder().region(region(channel))
                    .overrideConfiguration(sdkOverride());
            endpoint(channel).ifPresent(builder::endpointOverride);
            credentials(channel).ifPresent(builder::credentialsProvider);
            return builder.build();
        });
    }

    private SnsClient sns(ChannelDefinition channel) {
        return snsClients.computeIfAbsent(clientKey(channel), key -> {
            var builder = SnsClient.builder().region(region(channel))
                    .overrideConfiguration(sdkOverride());
            endpoint(channel).ifPresent(builder::endpointOverride);
            credentials(channel).ifPresent(builder::credentialsProvider);
            return builder.build();
        });
    }

    /**
     * Exact AWS destination the credentials will be sent to:
     * configured endpoint, else the regional service endpoint.
     * Null (fail closed) when the channel type is not SQS/SNS.
     */
    private SecretContext.Destination awsDestination(
            ChannelDefinition channel) {
        var endpoint = endpoint(channel);
        if (endpoint.isPresent()) {
            return SecretContext.Destination.fromUrl(
                    endpoint.get().toString());
        }
        String service = ChannelTypes.SQS.equals(channel.type()) ? "sqs"
                : ChannelTypes.SNS.equals(channel.type()) ? "sns" : null;
        return service == null ? null
                : SecretContext.Destination.of("https",
                        service + "." + region(channel).id()
                                + ".amazonaws.com", 443);
    }

    private String clientKey(ChannelDefinition channel) {
        return channel.effectiveTenant() + "|" + region(channel).id()
                + "|" + endpoint(channel).map(URI::toString).orElse("")
                + "|" + channel.option("credentialsSecretRef");
    }

    private Region region(ChannelDefinition channel) {
        return Region.of(firstNonBlank(channel.option("region"),
                properties.getAws().getRegion(), "us-east-1"));
    }

    private java.util.Optional<URI> endpoint(ChannelDefinition channel) {
        String endpoint = firstNonBlank(channel.option("endpoint"),
                properties.getAws().getEndpoint());
        return endpoint == null ? java.util.Optional.empty()
                : java.util.Optional.of(URI.create(endpoint));
    }

    private java.util.Optional<StaticCredentialsProvider> credentials(
            ChannelDefinition channel) {
        String ref = channel.option("credentialsSecretRef");
        if (ref == null) {
            return java.util.Optional.empty(); // default chain: IAM role / env / profile
        }
        String value = secretResolver.resolve(
                SecretContext.tenant(channel.effectiveTenant(),
                        SecretContext.Purpose.CHANNEL_EXTERNAL,
                        awsDestination(channel)), ref);
        if (value == null) {
            throw new IllegalStateException(
                    "AWS credentials secret cannot be resolved "
                            + "for the requested scope");
        }
        String[] parts = value.split(":", 3);
        if (parts.length < 2) {
            throw new IllegalStateException(
                    "AWS credentials secret must have format "
                            + "accessKeyId:secretAccessKey[:sessionToken]");
        }
        return java.util.Optional.of(StaticCredentialsProvider.create(parts.length == 3
                ? AwsSessionCredentials.create(parts[0], parts[1], parts[2])
                : AwsBasicCredentials.create(parts[0], parts[1])));
    }

    private boolean isFifo(ChannelDefinition channel) {
        String destination = channel.destination() == null ? "" : channel.destination();
        return destination.endsWith(".fifo") || channel.option("messageGroupId") != null;
    }

    private Map<String, software.amazon.awssdk.services.sqs.model.MessageAttributeValue>
            sqsAttributes(String eventKey, ChannelDefinition channel,
                          Map<String, String> attributes) {
        Map<String, software.amazon.awssdk.services.sqs.model.MessageAttributeValue> result =
                new LinkedHashMap<>();
        mergedAttributes(eventKey, channel, attributes).forEach((name, value) ->
                result.put(name, software.amazon.awssdk.services.sqs.model
                        .MessageAttributeValue.builder()
                        .dataType("String").stringValue(value).build()));
        return result;
    }

    private Map<String, MessageAttributeValue> snsAttributes(
            String eventKey, ChannelDefinition channel, Map<String, String> attributes) {
        Map<String, MessageAttributeValue> result = new LinkedHashMap<>();
        mergedAttributes(eventKey, channel, attributes).forEach((name, value) ->
                result.put(name, MessageAttributeValue.builder()
                        .dataType("String").stringValue(value).build()));
        return result;
    }

    private Map<String, String> mergedAttributes(String eventKey, ChannelDefinition channel,
                                                 Map<String, String> attributes) {
        Map<String, String> merged = new LinkedHashMap<>();
        merged.put("eventKey", eventKey);
        merged.put("channelKey", channel.key());
        merged.put("tenantId", channel.effectiveTenant());
        if (attributes != null) {
            attributes.forEach((name, value) -> {
                if (value != null && merged.size() < 10) {
                    merged.putIfAbsent(name, value);
                }
            });
        }
        return merged;
    }

    private int intOption(ChannelDefinition channel, String name, int fallback) {
        Integer value = intOptionOrNull(channel, name);
        return value == null ? fallback : value;
    }

    private Integer intOptionOrNull(ChannelDefinition channel, String name) {
        String value = channel.option(name);
        return value == null ? null : Integer.valueOf(value.trim());
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    @PreDestroy
    void closeClients() {
        sqsClients.values().forEach(SqsClient::close);
        snsClients.values().forEach(SnsClient::close);
    }
}
