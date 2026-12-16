package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import com.example.spike.eventregistry.application.ChannelDefinitionService;
import com.example.spike.eventregistry.application.EventDefinitionService;
import com.example.spike.eventregistry.application.EventRuntimeService;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.EventDefinition;
import com.example.spike.eventregistry.domain.PayloadField;
import com.example.spike.eventregistry.external.AwsChannelClient;
import com.example.spike.eventregistry.external.ChannelPollService;
import com.example.spike.eventregistry.external.EmailTransport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * EVT-06 SQS/SNS/Email runtime through fake client/transport seams: the
 * channel definitions, validator, dispatch, poll, audit and dedup are the
 * real code; only the AWS/mail wire is faked (real wire is proven by the
 * LocalStack gate test / on a machine with a mail server). No fake broker
 * pass is claimed here.
 */
@SpringBootTest(properties = {
        "spike.eventregistry.aws.enabled=true",
        "spike.eventregistry.email.enabled=true"
})
class AwsEmailChannelTest {

    private static final String TENANT = "default";

    /** In-memory SQS/SNS fake: send enqueues, receive peeks, delete removes. */
    static class FakeAws implements AwsChannelClient {
        final List<AwsMessage> queue = new CopyOnWriteArrayList<>();
        final List<String> snsPublished = new CopyOnWriteArrayList<>();
        final List<String> deleted = new CopyOnWriteArrayList<>();

        @Override
        public String sendSqs(ChannelDefinition channel, String eventKey, String body,
                              Map<String, String> attributes, String dedupKey) {
            String id = "sqs-" + UUID.randomUUID();
            queue.add(new AwsMessage(body, id, "receipt-" + id, attributes));
            return id;
        }

        @Override
        public List<AwsMessage> receiveSqs(ChannelDefinition channel) {
            return new ArrayList<>(queue);
        }

        @Override
        public void deleteSqs(ChannelDefinition channel, String receiptHandle) {
            deleted.add(receiptHandle);
            queue.removeIf(m -> m.receiptHandle().equals(receiptHandle));
        }

        @Override
        public String publishSns(ChannelDefinition channel, String eventKey, String body,
                                 Map<String, String> attributes, String dedupKey) {
            snsPublished.add(body);
            return "sns-" + UUID.randomUUID();
        }

        @Override
        public String testConnection(ChannelDefinition channel) {
            return "fake " + channel.type() + " reachable";
        }
    }

    static class FakeEmail implements EmailTransport {
        final List<EmailMessage> inbox = new CopyOnWriteArrayList<>();
        final List<String> sent = new CopyOnWriteArrayList<>();

        @Override
        public String send(ChannelDefinition channel, String subject, String body) {
            sent.add(subject + "|" + body);
            return "fake SMTP sent to " + channel.destination();
        }

        @Override
        public List<EmailMessage> fetch(ChannelDefinition channel) {
            List<EmailMessage> result = new ArrayList<>(inbox);
            inbox.clear();
            return result;
        }

        @Override
        public String testConnection(ChannelDefinition channel) {
            return "fake mail reachable";
        }
    }

    @TestConfiguration
    static class Fakes {
        @Bean
        @Primary
        FakeAws fakeAws() {
            return new FakeAws();
        }

        @Bean
        @Primary
        FakeEmail fakeEmail() {
            return new FakeEmail();
        }
    }

    @Autowired private ChannelDefinitionService channelService;
    @Autowired private EventDefinitionService eventService;
    @Autowired private EventRuntimeService runtimeService;
    @Autowired private ChannelPollService pollService;
    @Autowired private FakeAws fakeAws;
    @Autowired private FakeEmail fakeEmail;

    private ChannelDefinition channel(String key, String type, String direction,
                                      String eventKey, String destination,
                                      Map<String, String> options) {
        return new ChannelDefinition(key, key, "", TENANT, null, direction, type,
                eventKey, destination, "json", "fixed", eventKey,
                "fixed", TENANT, List.of(), "none", null, null, options, null, null);
    }

    @Test
    void sqsOutboundThenInboundPollReceivesAuditsAndDeletes() {
        var outbound = channelService.deploy(TENANT, channel("loanSqsOutbound", "sqs",
                "outbound", "loanApproved", "loan-queue",
                Map.of("credentialsSecretRef", "secret://aws-test")));
        assertThat(outbound.engineStatus()).isEqualTo("EXTERNAL_RUNTIME");
        var inbound = channelService.deploy(TENANT, channel("loanSqsInbound", "sqs",
                "inbound", "loanApproved", "loan-queue",
                Map.of("pollIntervalMs", "600000", "deletionPolicy", "onSuccess")));
        assertThat(inbound.engineStatus()).isEqualTo("EXTERNAL_RUNTIME");
        assertThat(runtimeService.testConnection(TENANT, "loanSqsInbound"))
                .containsEntry("status", "OK");

        String loanId = "L-SQS-" + UUID.randomUUID();
        var send = runtimeService.sendOutbound(TENANT, "loanSqsOutbound", null,
                Map.of("loanId", loanId, "approvedBy", "olivia", "amount", 7000.0),
                null, "test");
        assertThat(send.status()).isEqualTo("SENT");
        assertThat(fakeAws.queue).hasSize(1);
        assertThat(fakeAws.queue.get(0).body()).contains(loanId);

        Map<String, Object> poll = pollService.pollOnce(TENANT, "loanSqsInbound");
        assertThat(poll).containsEntry("status", "OK").containsEntry("received", 1);
        assertThat(fakeAws.queue).isEmpty(); // deleted after success
        assertThat(runtimeService.auditList(TENANT, "loanApproved").stream()
                .filter(a -> "loanSqsInbound".equals(a.channelKey()))
                .anyMatch(a -> "RECEIVED".equals(a.status())
                        && "sqs".equals(a.source())
                        && a.payloadJson().contains(loanId))).isTrue();

        // Same SQS message id redelivered -> DUPLICATE, not delivered again.
        fakeAws.queue.add(new AwsChannelClient.AwsMessage(
                "{\"loanId\":\"" + loanId + "\",\"approvedBy\":\"olivia\",\"amount\":7000.0}",
                sendDedupIdOf(loanId), "receipt-dup", Map.of()));
        Map<String, Object> second = pollService.pollOnce(TENANT, "loanSqsInbound");
        @SuppressWarnings("unchecked")
        List<EventRuntimeService.PublishResult> results =
                (List<EventRuntimeService.PublishResult>) second.get("results");
        assertThat(results).hasSize(1);
        assertThat(results.get(0).status()).isEqualTo("DUPLICATE");
    }

    private String sendDedupIdOf(String loanId) {
        return runtimeService.auditList(TENANT, "loanApproved").stream()
                .filter(a -> "loanSqsInbound".equals(a.channelKey()))
                .filter(a -> a.payloadJson() != null && a.payloadJson().contains(loanId))
                .findFirst().orElseThrow().dedupKey();
    }

    @Test
    void snsOutboundPublishesAndAuditsSent() {
        channelService.deploy(TENANT, channel("loanSnsOutbound", "sns", "outbound",
                "loanApproved", "arn:aws:sns:eu-west-1:123456789012:loans",
                Map.of("subject", "Loan approved")));
        String loanId = "L-SNS-" + UUID.randomUUID();
        var send = runtimeService.sendOutbound(TENANT, "loanSnsOutbound", null,
                Map.of("loanId", loanId, "approvedBy", "olivia", "amount", 3000.0),
                null, "test");
        assertThat(send.status()).isEqualTo("SENT");
        assertThat(fakeAws.snsPublished).anyMatch(body -> body.contains(loanId));
        assertThat(runtimeService.testConnection(TENANT, "loanSnsOutbound"))
                .containsEntry("status", "OK");
    }

    @Test
    void emailOutboundSendsAndInboundJsonAndPlainPollReceive() {
        eventService.deploy(TENANT, new EventDefinition("mailReceived", "Mail received",
                "", TENANT, null, List.of(
                        new PayloadField("subject", "string", null, true, null, null, null),
                        new PayloadField("body", "string", null, null, null, null, null),
                        new PayloadField("from", "string", null, null, null, null, null)),
                null, null));
        channelService.deploy(TENANT, channel("loanEmailOutbound", "email", "outbound",
                "loanApproved", "ops@example.com", Map.of(
                        "host", "smtp.example.com", "username", "sender@example.com",
                        "passwordSecretRef", "secret://mail-test")));
        String loanId = "L-MAIL-" + UUID.randomUUID();
        var send = runtimeService.sendOutbound(TENANT, "loanEmailOutbound", null,
                Map.of("loanId", loanId, "approvedBy", "olivia", "amount", 1000.0),
                null, "test");
        assertThat(send.status()).isEqualTo("SENT");
        assertThat(fakeEmail.sent).anyMatch(body -> body.contains(loanId));

        channelService.deploy(TENANT, channel("loanEmailInbound", "email", "inbound",
                "loanApproved", "INBOX", Map.of(
                        "host", "imap.example.com", "pollIntervalMs", "600000")));
        String inboundLoanId = "L-MAIL-IN-" + UUID.randomUUID();
        fakeEmail.inbox.add(new EmailTransport.EmailMessage(
                "<msg-" + inboundLoanId + "@example.com>", "loanApproved",
                "bank@example.com",
                "{\"loanId\":\"" + inboundLoanId
                        + "\",\"approvedBy\":\"olivia\",\"amount\":2000.0}"));
        Map<String, Object> poll = pollService.pollOnce(TENANT, "loanEmailInbound");
        assertThat(poll).containsEntry("received", 1);
        assertThat(runtimeService.auditList(TENANT, "loanApproved").stream()
                .filter(a -> "loanEmailInbound".equals(a.channelKey()))
                .anyMatch(a -> "RECEIVED".equals(a.status())
                        && a.payloadJson().contains(inboundLoanId))).isTrue();

        channelService.deploy(TENANT, channel("mailInboxInbound", "email", "inbound",
                "mailReceived", "INBOX", Map.of(
                        "host", "imap.example.com", "pollIntervalMs", "600000")));
        String subject = "Hello " + UUID.randomUUID();
        fakeEmail.inbox.add(new EmailTransport.EmailMessage(
                "<plain-" + subject + "@example.com>", subject,
                "someone@example.com", "plain body text"));
        Map<String, Object> plainPoll = pollService.pollOnce(TENANT, "mailInboxInbound");
        assertThat(plainPoll).containsEntry("received", 1);
        assertThat(runtimeService.auditList(TENANT, "mailReceived").stream()
                .anyMatch(a -> "RECEIVED".equals(a.status())
                        && a.payloadJson().contains(subject)))
                .as("audit: %s", runtimeService.auditList(TENANT, "mailReceived"))
                .isTrue();
    }
}
