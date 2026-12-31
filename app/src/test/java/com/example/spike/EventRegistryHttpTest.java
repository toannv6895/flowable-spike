package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import com.example.spike.eventregistry.application.WebhookAuthenticator;
import com.example.spike.eventregistry.application.WebhookTransport;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * HTTP-layer tests for Channel/Event: CRUD/version/validate problemIds,
 * permission, tenant isolation, webhook API-key auth (demo hash), HMAC
 * outbound webhook signing at the transport seam, mapping snippet, audit.
 */
// P0 egress: stub transport only, no real socket. Loopback stub hosts are
// exact-allowlisted in this test context; an unresolvable stub host would
// be blocked even when allowlisted, so stubs use 127.0.0.1/localhost.
@SpringBootTest(properties = {
"spike.egress.user-defined.allowed-hosts=127.0.0.1,localhost",
        // P0 secret scope: tenant channel secret resolves only via
        // operator binding for exact tenant/purpose/destination.
        "spike.secrets.bindings.default.channel-outbound.[test-hmac-secret].ref=secret://test-hmac-secret",
        "spike.secrets.bindings.default.channel-outbound.[test-hmac-secret].destinations=http://127.0.0.1:18099",
        "spike.secrets.values.test-hmac-secret=test-hmac-value",
        "spike.eventregistry.secrets.test-hmac-secret=test-hmac-value",
        "spike.eventregistry.secrets.test-api-secret=test-api-value"
})
class EventRegistryHttpTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";
    private static final String EVENTS = "access-events";
    private static final String CHANNELS = "access-channels";

    @Autowired private WebApplicationContext context;
    private MockMvc mockMvc;

    static final AtomicReference<String> SENT_BODY = new AtomicReference<>();
    static final AtomicReference<Map<String, String>> SENT_HEADERS = new AtomicReference<>();
    static final AtomicReference<String> SENT_URL = new AtomicReference<>();

    /**
     * Sandbox blocks loopback TCP from the Java process (verified 15/12:
     * real HttpClient call to a local HttpServer timed out), so the
     * outbound webhook is verified at the transport seam here. The real
     * JdkWebhookTransport is used outside the sandbox; see
     * docs/channel-event-status.md (BLOCKED evidence) and the manual guide.
     */
    @TestConfiguration
    static class FakeTransportConfig {
        @Bean
        @Primary
        WebhookTransport fakeWebhookTransport() {
            return (method, url, headers, body) -> {
                SENT_URL.set(url);
                SENT_HEADERS.set(headers);
                SENT_BODY.set(body);
                return new WebhookTransport.Response(200, "{\"ok\":true}");
            };
        }
    }

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void eventCrudVersionValidateAndTenantIsolation() throws Exception {
        String key = "httpEvent" + System.nanoTime();
        mockMvc.perform(post("/api/event-registry/events")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, EVENTS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"%s","name":"HTTP event","fields":[
                                  {"name":"id","type":"string","correlation":true},
                                  {"name":"note","type":"string"}]}
                                """.formatted(key)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.engineStatus").value("DEPLOYED"));

        mockMvc.perform(post("/api/event-registry/events")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, EVENTS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"%s","name":"HTTP event v2","fields":[
                                  {"name":"id","type":"string","correlation":true}]}
                                """.formatted(key)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));

        // Latest version wins; explicit version still readable.
        mockMvc.perform(get("/api/event-registry/events/" + key)
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, EVENTS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));
        mockMvc.perform(get("/api/event-registry/events/" + key + "?version=1")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, EVENTS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("HTTP event"));

        // Tenant isolation: another tenant gets 404, not the definition.
        mockMvc.perform(get("/api/event-registry/events/" + key)
                        .header(USER, "olivia").header(TENANT, "other").header(GROUPS, EVENTS))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("EVENT_DEFINITION_NOT_FOUND"));

        // Validate reports problemIds without deploying.
        mockMvc.perform(post("/api/event-registry/events/bad/validate")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, EVENTS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"bad","name":"Bad","fields":[
                                  {"name":"a","type":"json","correlation":true},
                                  {"name":"a","type":"nope"},
                                  {"name":"b","type":"dataDictionary"}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.validations[?(@.problemId=='correlationFieldTypeInvalid')]")
                        .exists())
                .andExpect(jsonPath("$.validations[?(@.problemId=='fieldNameDuplicate')]")
                        .exists())
                .andExpect(jsonPath("$.validations[?(@.problemId=='dataDictionaryKeyRequired')]")
                        .exists());
    }

    @Test
    void permissionsAreEnforcedPerArea() throws Exception {
        mockMvc.perform(get("/api/event-registry/events")
                        .header(USER, "mallory").header(TENANT, "default").header(GROUPS, "users"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("EVENT_FORBIDDEN"));
        // access-events alone does not open channel management.
        mockMvc.perform(get("/api/event-registry/channels")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, EVENTS))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/event-registry/channels")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, CHANNELS))
                .andExpect(status().isOk());
    }

    @Test
    void channelValidateRejectsPlainSecretsAndMissingBrokerConfig() throws Exception {
        mockMvc.perform(post("/api/event-registry/channels/bad/validate")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, CHANNELS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"bad","name":"Bad","direction":"inbound","type":"kafka",
                                 "eventKey":"orderPlaced","format":"json",
                                 "options":{"password":"plain-text-secret","concurrency":"0"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.validations[?(@.problemId=='plainSecretNotAllowed')]")
                        .exists())
                .andExpect(jsonPath("$.validations[?(@.problemId=='destinationRequired')]")
                        .exists())
                // groupId is no longer required: it defaults to channelKey-tenant.
                .andExpect(jsonPath("$.validations[?(@.problemId=='concurrencyInvalid')]")
                        .exists());
    }

    @Test
    void webhookApiKeyAuthWrongAndRight() throws Exception {
        String orderId = "O-" + System.nanoTime();
        String body = """
                {"eventKey":"orderPlaced","orderId":"%s","customerId":"C-1","total":42.0,"currency":"USD"}
                """.formatted(orderId);
        // Wrong key -> 401 and a REJECTED audit row.
        mockMvc.perform(post("/api/event-registry/webhooks/orderWebhookInbound")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Api-Key", "wrong-key")
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("WEBHOOK_UNAUTHORIZED"));
        // Demo key (hash configured in application.properties) -> accepted.
        mockMvc.perform(post("/api/event-registry/webhooks/orderWebhookInbound")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Api-Key", "demo-order-key")
                        .header("X-Dedup-Key", "webhook-" + orderId)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andExpect(jsonPath("$.eventKey").value("orderPlaced"))
                .andExpect(jsonPath("$.correlationValues.orderId").value(orderId));
        // Same dedup key again -> DUPLICATE, not redelivered.
        mockMvc.perform(post("/api/event-registry/webhooks/orderWebhookInbound")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Api-Key", "demo-order-key")
                        .header("X-Dedup-Key", "webhook-" + orderId)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DUPLICATE"));

        mockMvc.perform(get("/api/event-registry/runtime/audit?eventKey=orderPlaced")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, EVENTS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.status=='REJECTED')]").exists())
                .andExpect(jsonPath("$[?(@.status=='RECEIVED')]").exists());
    }

    @Test
    void outboundRestWebhookSignsAndSendsViaTransportSeam() throws Exception {
        String channelKey = "loanWebhookTest" + System.nanoTime();
        mockMvc.perform(post("/api/event-registry/channels")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, CHANNELS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"%s","name":"Loan webhook test","direction":"outbound",
                                 "type":"rest","eventKey":"loanApproved","format":"json",
                                 "authMode":"hmac","authSecretRef":"secret://test-hmac-secret",
                                 "authHeader":"X-Signature",
                                 "options":{"url":"http://127.0.0.1:18099/loan-events","method":"POST"}}
                                """.formatted(channelKey)))
                .andExpect(status().isOk());

        String loanId = "L-" + System.nanoTime();
        mockMvc.perform(post("/api/event-registry/runtime/send")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, EVENTS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"channelKey":"%s","payload":{"loanId":"%s","approvedBy":"olivia","amount":9.0}}
                                """.formatted(channelKey, loanId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SENT"));

        assertThat(SENT_URL.get()).isEqualTo("http://127.0.0.1:18099/loan-events");
        assertThat(SENT_BODY.get()).contains(loanId).contains("loanApproved");
        assertThat(SENT_HEADERS.get().get("X-Signature"))
                .isEqualTo(WebhookAuthenticator.hmacHex("test-hmac-value", SENT_BODY.get()));
    }

    @Test
    void mappingCrudSnippetAndDeployedList() throws Exception {
        mockMvc.perform(get("/api/event-registry/mappings/loanStartMapping/xml-snippet")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, EVENTS))
                .andExpect(status().isOk())
                .andExpect(result -> assertThat(result.getResponse().getContentAsString())
                        .contains("flowable:eventType").contains("loanApproved")
                        .contains("eventOutParameter"));

        mockMvc.perform(get("/api/event-registry/runtime/deployed")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, EVENTS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.events[?(@.key=='loanApproved')]").exists())
                .andExpect(jsonPath("$.channels[?(@.key=='loanInternalInbound')]").exists());

        mockMvc.perform(get("/api/event-registry/events/loanApproved/engine-json")
                        .header(USER, "olivia").header(TENANT, "default").header(GROUPS, EVENTS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value("loanApproved"))
                .andExpect(jsonPath("$.correlationParameters[0].name").value("loanId"));
    }

    @Test
    void formActionButtonEventKindValidates() throws Exception {
        // actionButton kind=event (Channel/Event) needs channelKey only.
        mockMvc.perform(post("/api/forms/eventActionForm/validate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "access-forms,access-modeling-write")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"eventActionForm","name":"Event action",
                                 "components":[{"id":"act","type":"actionButton",
                                   "label":"Publish",
                                   "action":{"kind":"event",
                                     "channelKey":"loanInternalInbound",
                                     "eventKey":"loanApproved"}}],
                                 "outcomes":[{"value":"save","primary":true}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validations[?(@.problemId=='invalidAction')]")
                        .isEmpty());
        mockMvc.perform(post("/api/forms/eventActionForm/validate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "access-forms,access-modeling-write")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"eventActionForm","name":"Event action",
                                 "components":[{"id":"act","type":"actionButton",
                                   "label":"Publish",
                                   "action":{"kind":"event","eventKey":"loanApproved"}}],
                                 "outcomes":[{"value":"save","primary":true}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validations[?(@.problemId=='invalidAction')]")
                        .isNotEmpty());
    }
}
