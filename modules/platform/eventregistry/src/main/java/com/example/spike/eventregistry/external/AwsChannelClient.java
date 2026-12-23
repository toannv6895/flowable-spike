package com.example.spike.eventregistry.external;

import java.util.List;
import java.util.Map;

import com.example.spike.eventregistry.domain.ChannelDefinition;

/**
 * Seam for AWS SQS/SNS (EVT-06). The production implementation uses AWS SDK
 * for Java v2 with an optional endpoint override (LocalStack); tests inject
 * a fake through this interface. Credentials only ever come from a
 * secret:// reference in the channel options or the default AWS chain
 * (IAM role / environment), never from plain model values.
 */
public interface AwsChannelClient {

    /** One received SQS message. dedupId is the SQS message id. */
    record AwsMessage(String body, String dedupId, String receiptHandle,
                      Map<String, String> attributes) {
    }

    /** Sends to the channel queue; returns the SQS message id. */
    String sendSqs(ChannelDefinition channel, String eventKey, String body,
                   Map<String, String> attributes, String dedupKey);

    /** Long-polls the channel queue once (maxMessages/waitTime options). */
    List<AwsMessage> receiveSqs(ChannelDefinition channel);

    /** Deletes a received message (deletionPolicy decides when). */
    void deleteSqs(ChannelDefinition channel, String receiptHandle);

    /** Publishes to the channel topic; returns the SNS message id. */
    String publishSns(ChannelDefinition channel, String eventKey, String body,
                      Map<String, String> attributes, String dedupKey);

    /** Real connection test detail (queue/topic attributes); throws on failure. */
    String testConnection(ChannelDefinition channel);
}
