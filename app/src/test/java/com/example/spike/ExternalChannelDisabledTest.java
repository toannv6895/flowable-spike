package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.eventregistry.application.ChannelDefinitionService;
import com.example.spike.eventregistry.application.EventRuntimeService;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.external.ChannelPollService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * EVT-06/07 honest disabled state (default flags off): channels deploy as
 * CONFIG_ONLY, test-connection and poll report BLOCKED with the enable
 * property, outbound audits FAILED — never a fake SENT/OK.
 */
@SpringBootTest
class ExternalChannelDisabledTest {

    private static final String TENANT = "default";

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
    void disabledExternalChannelsAreConfigOnlyAndBlocked() {
        var sqs = channelService.deploy(TENANT,
                channel("disabledSqsOutbound", "sqs", "outbound", "loan-queue", Map.of()));
        assertThat(sqs.engineStatus()).isEqualTo("CONFIG_ONLY");
        var test = runtimeService.testConnection(TENANT, "disabledSqsOutbound");
        assertThat(test).containsEntry("status", "BLOCKED");
        assertThat(String.valueOf(test.get("detail")))
                .contains("spike.eventregistry.aws.enabled");

        var send = runtimeService.sendOutbound(TENANT, "disabledSqsOutbound", null,
                Map.of("loanId", "L-DIS-" + UUID.randomUUID(),
                        "approvedBy", "olivia", "amount", 100.0),
                null, "test");
        assertThat(send.status()).isEqualTo("FAILED");
        assertThat(send.error()).contains("spike.eventregistry.aws.enabled");

        channelService.deploy(TENANT,
                channel("disabledEmailInbound", "email", "inbound", "INBOX",
                        Map.of("host", "imap.example.com")));
        Map<String, Object> poll = pollService.pollOnce(TENANT, "disabledEmailInbound");
        assertThat(poll).containsEntry("status", "BLOCKED");
        assertThat(String.valueOf(poll.get("detail")))
                .contains("spike.eventregistry.email.enabled");
    }
}
