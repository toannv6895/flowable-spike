package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import com.example.spike.eventregistry.application.DefinitionValidators;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import org.junit.jupiter.api.Test;

/**
 * EVT-06/07 validator rules: SQS/SNS/Email/Camel config shape and the plain
 * secret ban (credentials only via secret:// references).
 */
class ExternalChannelValidatorTest {

    private final DefinitionValidators validators = new DefinitionValidators();

    private ChannelDefinition channel(String type, String direction, String destination,
                                      Map<String, String> options) {
        return new ChannelDefinition("ch", "Ch", "", "default", null, direction, type,
                "loanApproved", destination, "json", "fixed", "loanApproved",
                "fixed", "default", List.of(), "none", null, null, options, null, null);
    }

    private List<String> problemIds(ChannelDefinition definition) {
        return validators.validateChannel(definition).stream()
                .map(p -> p.problemId()).toList();
    }

    @Test
    void sqsValidWithSecretRefAndLocalStackEndpoint() {
        assertThat(problemIds(channel("sqs", "inbound", "orders-queue", Map.of(
                "region", "eu-west-1",
                "endpoint", "http://localhost:4566",
                "credentialsSecretRef", "secret://aws-orders",
                "maxMessages", "5",
                "waitTimeSeconds", "10",
                "deletionPolicy", "onSuccess")))).isEmpty();
    }

    @Test
    void sqsRejectsPlainAwsKeysAndBadRanges() {
        assertThat(problemIds(channel("sqs", "outbound", "orders-queue", Map.of(
                "accessKey", "AKIAIOSFODNN7EXAMPLE",
                "maxMessages", "50",
                "deletionPolicy", "sometimes"))))
                .contains("plainSecretNotAllowed", "channelOptionInvalid");
        assertThat(problemIds(channel("sqs", "inbound", null, Map.of())))
                .contains("destinationRequired");
        assertThat(problemIds(channel("sqs", "inbound", "q", Map.of(
                "credentialsSecretRef", "plain-value"))))
                .contains("secretReferenceInvalid");
    }

    @Test
    void snsIsOutboundOnly() {
        assertThat(problemIds(channel("sns", "inbound",
                "arn:aws:sns:eu-west-1:123456789012:loans", Map.of())))
                .contains("directionNotSupported");
        assertThat(problemIds(channel("sns", "outbound",
                "arn:aws:sns:eu-west-1:123456789012:loans",
                Map.of("subject", "Loan approved")))).isEmpty();
    }

    @Test
    void emailRequiresHostAndPasswordSecretRef() {
        assertThat(problemIds(channel("email", "inbound", "INBOX",
                Map.of("username", "inbox@example.com"))))
                .contains("channelOptionRequired");
        assertThat(problemIds(channel("email", "inbound", "INBOX", Map.of(
                "host", "imap.example.com",
                "username", "inbox@example.com",
                "password", "plain"))))
                .contains("plainSecretNotAllowed");
        assertThat(problemIds(channel("email", "outbound", "ops@example.com", Map.of(
                "host", "smtp.example.com",
                "username", "sender@example.com",
                "passwordSecretRef", "secret://mail-sender")))).isEmpty();
    }

    @Test
    void camelFileAndSqlValidFtpAzureConfigOnlyShape() {
        assertThat(problemIds(channel("camel", "inbound", "/tmp/inbox",
                Map.of("component", "file")))).isEmpty();
        assertThat(problemIds(channel("camel", "outbound", "loan_events", Map.of(
                "component", "sql",
                "jdbcUrl", "jdbc:h2:mem:loans",
                "sqlStatement", "insert into loan_events(payload) values (:#payloadJson)"))))
                .isEmpty();
        assertThat(problemIds(channel("camel", "inbound", "loan_events",
                Map.of("component", "sql", "jdbcUrl", "jdbc:h2:mem:loans"))))
                .contains("channelOptionRequired");
        assertThat(problemIds(channel("camel", "inbound", "/remote",
                Map.of("component", "ftp", "host", "ftp.example.com")))).isEmpty();
        assertThat(problemIds(channel("camel", "outbound", "loans",
                Map.of("component", "azureServiceBus",
                        "connectionString", "Endpoint=sb://x;SharedAccessKey=plain"))))
                .contains("plainSecretNotAllowed", "channelOptionRequired");
        assertThat(problemIds(channel("camel", "inbound", "/tmp",
                Map.of("component", "kafka"))))
                .contains("channelOptionInvalid");
    }
}
