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
 * Q5-9 cell 2: secret RabbitMQ sai (gia tri secret:// khong khop
 * broker) phai fail-closed: khong SENT, khong message toi receiver.
 * Gia tri sai sinh ngau nhien trong test, khong literal credential.
 * Broker Docker loopback 5672 nhu Q5-5, user q5 that.
 */
@SpringBootTest
@EnabledIfSystemProperty(named = "spike.q5.wrongsecret",
        matches = "true")
class Q5WrongSecretTest {

    private static final String TENANT = "QA-Q5-20270102";
    private static final String EVENT = "q5WrongSecretEvent";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spike.eventregistry.rabbit.enabled", () -> "true");
        registry.add("spike.eventregistry.rabbit.host", () -> "127.0.0.1");
        registry.add("spike.eventregistry.rabbit.port", () -> "5672");
        registry.add("spike.eventregistry.rabbit.username", () -> "q5");
        registry.add("spike.eventregistry.rabbit.password-secret",
                () -> "secret://q5-rabbit-password");
        // Secret sai co chu dich: broker se tu choi auth.
        registry.add("spike.eventregistry.secrets.q5-rabbit-password",
                () -> "wrong-" + UUID.randomUUID());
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
    void wrongRabbitSecretFailsClosedNoSent() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String queue = "q5-wrongsecret-" + suffix;
        eventService.deploy(TENANT, new EventDefinition(EVENT,
                "Q5 Wrong Secret", "Q5 wrong secret proof", TENANT, null,
                List.of(
                        new PayloadField("loanId", "string", false, true,
                                false, null, false),
                        new PayloadField("approvedBy", "string", false,
                                false, false, null, false),
                        new PayloadField("amount", "double", false, false,
                                false, null, false)),
                null, null));
        String outKey = "q5WrongOut" + suffix;
        String deployOutcome;
        try {
            ChannelDefinition outbound = channelService.deploy(TENANT,
                    channel(outKey, "outbound", "q5.wrong",
                            Map.of("exchange",
                                    "q5-wrong-exchange-" + suffix,
                                    "exchangeType", "direct",
                                    "declareQueue", queue,
                                    "routingKey", "q5.wrong")));
            deployOutcome = outbound.engineStatus();
        } catch (RuntimeException e) {
            deployOutcome = "EXCEPTION:" + e.getClass().getSimpleName();
        }
        System.out.println("Q5-EDGE-WRONGSECRET deployOutcome="
                + deployOutcome);

        String loanId = "L-Q5WRONG-" + UUID.randomUUID();
        String dedupKey = "q5-wrong-" + UUID.randomUUID();
        String sendOutcome;
        try {
            var send = runtimeService.sendOutbound(TENANT, outKey, null,
                    Map.of("loanId", loanId, "approvedBy", "q5",
                            "amount", 1000.0),
                    dedupKey, "q5-test");
            sendOutcome = send.status();
        } catch (RuntimeException e) {
            sendOutcome = "EXCEPTION:" + e.getClass().getSimpleName();
        }
        System.out.println("Q5-EDGE-WRONGSECRET sendOutcome="
                + sendOutcome);
        // Fail-closed: khong duoc SENT khi secret sai.
        assertThat(sendOutcome).isNotEqualTo("SENT");
        Thread.sleep(3000);
        long sentRows = runtimeService.auditList(TENANT, EVENT).stream()
                .filter(a -> "SENT".equals(a.status()))
                .filter(a -> dedupKey.equals(a.dedupKey()))
                .count();
        long receivedRows = runtimeService.auditList(TENANT, EVENT)
                .stream()
                .filter(a -> "RECEIVED".equals(a.status()))
                .filter(a -> a.payloadJson() != null
                        && a.payloadJson().contains(loanId))
                .count();
        assertThat(sentRows).isEqualTo(0);
        assertThat(receivedRows).isEqualTo(0);
        System.out.println("Q5-EDGE-WRONGSECRET-EVIDENCE loanId="
                + loanId + " sentRows=" + sentRows);
    }
}
