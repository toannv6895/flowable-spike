package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.web.api.HttpTransport;
import com.example.spike.serviceregistry.api.ParameterMapping;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceExecutionService;
import com.example.spike.serviceregistry.api.ErrorMapping;
import com.example.spike.serviceregistry.api.ServiceFunction;
import com.example.spike.serviceregistry.api.ServiceDefinitionService;
import com.example.spike.serviceregistry.api.ServiceRegistryController;
import com.example.spike.serviceregistry.api.TestOperationRequest;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

// P0 egress: stub transport only, no real socket. Loopback stub hosts are
// exact-allowlisted in this test context; an unresolvable stub host would
// be blocked even when allowlisted, so stubs use 127.0.0.1/localhost.
@SpringBootTest(properties = {
        "spike.customer-service.base-url=http://127.0.0.1",
        "spike.egress.user-defined.allowed-hosts=127.0.0.1,localhost",
        "sr.secrets.api-token=test-token-123",
        "sr.secrets.oauth-secret=oauth-secret-456"
})
class ServiceRegistryEpicTest {

    static final AtomicReference<Map<String, String>> LAST_HEADERS = new AtomicReference<>(Map.of());
    static final AtomicReference<String> LAST_BODY = new AtomicReference<>();

    @Autowired
    private ServiceDefinitionService registry;
    @Autowired
    private ServiceExecutionService executor;
    @Autowired
    private ServiceRegistryController controller;
    @Autowired
    private CurrentUserContext userContext;
    @Autowired
    private DataSource dataSource;

    @TestConfiguration
    static class StubConfig {
        @Bean
        @Primary
        HttpTransport stubTransport() {
            return (method, url, headers, body) -> {
                LAST_HEADERS.set(headers);
                LAST_BODY.set(body);
                if (url.contains("/oauth/token")) {
                    return new HttpTransport.Response(200, "{\"access_token\":\"oauth-token-789\"}");
                }
                if (url.endsWith("/orders") && "POST".equals(method)) {
                    return new HttpTransport.Response(201, "{\"orderId\":\"ORD-1\",\"status\":\"CREATED\"}");
                }
                if (url.contains("/fail")) {
                    return new HttpTransport.Response(422, "{\"reason\":\"insufficient funds\"}");
                }
                if (url.contains("/customers/search")) {
                    return new HttpTransport.Response(200, "{\"items\":[{\"id\":\"C-1\"},{\"id\":\"C-2\"}]}");
                }
                return new HttpTransport.Response(404, "{\"error\":\"not found\"}");
            };
        }

        @Bean("pricingFunction")
        ServiceFunction pricingFunction() {
            return (operation, inputs) -> Map.of("total",
                    ((Number) inputs.get("amount")).doubleValue() * 1.1);
        }
    }

    private ServiceDefinition restService(String key, ServiceDefinition.AuthProfile auth,
                                          List<String> allowedGroups,
                                          Map<String, ServiceDefinition.OperationDefinition> ops) {
        return new ServiceDefinition(key, key, "REST", "default", 0, "http://127.0.0.1",
                auth, allowedGroups, ops);
    }

    private ServiceDefinition.OperationDefinition op(String key, String method, String path, String bodyTemplate,
                                                     List<ServiceDefinition.ParameterDef> inputs) {
        return new ServiceDefinition.OperationDefinition(key, "execute", method, path, Map.of(), bodyTemplate,
                inputs, List.of(), List.of(), null, null, null);
    }

    @Test
    void deployCreatesNewVersionAndPinnedVersionResolves() {
        var v1 = registry.deploy(restService("versionedService", ServiceDefinition.AuthProfile.none(), List.of(),
                Map.of("ping", op("ping", "GET", "/customers/search", null, List.of()))));
        var v2 = registry.deploy(restService("versionedService", ServiceDefinition.AuthProfile.none(), List.of(),
                Map.of("ping", op("ping", "GET", "/customers/search", null, List.of()))));
        assertThat(v2.version()).isEqualTo(v1.version() + 1);
        assertThat(registry.getRequired("default", "versionedService", v1.version()).version())
                .isEqualTo(v1.version());
        assertThat(registry.getRequired("default", "versionedService").version()).isEqualTo(v2.version());
    }

    @Test
    void bearerAuthUsesSecretReferenceAndPostBodyTemplate() {
        registry.deploy(restService("orderService",
                new ServiceDefinition.AuthProfile("BEARER", null, "secret://api-token", null, null, null, null, null),
                List.of(),
                Map.of("createOrder", op("createOrder", "POST", "/orders",
                        "{\"customerId\":\"{{customerId}}\",\"amount\":{{amount}}}",
                        List.of(new ServiceDefinition.ParameterDef("customerId", "string", true, null),
                                new ServiceDefinition.ParameterDef("amount", "double", true, null))))));

        Map<String, Object> vars = new HashMap<>(Map.of("customerId", "C-100", "amount", 250.0));
        executor.execute("orderService", "createOrder",
                List.of(new ParameterMapping("customerId", "customerId", null, null, null, null, null),
                        new ParameterMapping("amount", "amount", null, null, null, null, null)),
                List.of(new ParameterMapping(null, "orderId", null, "orderId", "ignore", "setToNull", "onSuccess")),
                List.of(), vars::get, vars::put);

        assertThat(vars).containsEntry("orderId", "ORD-1");
        assertThat(LAST_HEADERS.get()).containsEntry("Authorization", "Bearer test-token-123");
        assertThat(LAST_BODY.get()).contains("\"customerId\":\"C-100\"");
    }

    @Test
    void oauth2ClientCredentialsFetchesToken() {
        registry.deploy(restService("oauthService",
                new ServiceDefinition.AuthProfile("OAUTH2", null, null, null,
                        "http://127.0.0.1/oauth/token", "client-1", "secret://oauth-secret", null),
                List.of(),
                Map.of("search", op("search", "GET", "/customers/search", null, List.of()))));
        var result = executor.executeRaw("oauthService", "search", Map.of());
        assertThat(result.path("items").size()).isEqualTo(2);
        assertThat(LAST_HEADERS.get()).containsEntry("Authorization", "Bearer oauth-token-789");
    }

    @Test
    void applyOnErrorMappingRunsBeforeErrorIsThrown() {
        registry.deploy(restService("paymentService", ServiceDefinition.AuthProfile.none(), List.of(),
                Map.of("pay", op("pay", "POST", "/fail", "{}", List.of()))));
        Map<String, Object> vars = new HashMap<>();
        assertThatThrownBy(() -> executor.execute("paymentService", "pay",
                List.of(),
                List.of(new ParameterMapping(null, "failureReason", null, "reason", "ignore", "setToNull", "onError")),
                List.of(new ErrorMapping(422, "PAYMENT_REJECTED")),
                vars::get, vars::put))
                .isInstanceOf(ServiceRegistryException.class)
                .hasMessageContaining("422");
        assertThat(vars).containsEntry("failureReason", "insufficient funds");
    }

    @Test
    void scriptBeanAndDatabaseServices() {
        registry.deploy(new ServiceDefinition("calcService", "calc", "SCRIPT", "default", 0, null,
                ServiceDefinition.AuthProfile.none(), List.of(),
                Map.of("vat", new ServiceDefinition.OperationDefinition("vat", "execute", null, null, Map.of(), null,
                        List.of(new ServiceDefinition.ParameterDef("amount", "double", true, null)),
                        List.of(), List.of(), "{'total': #amount * 1.21}", null, null))));
        assertThat(executor.executeRaw("calcService", "vat", Map.of("amount", 100.0)).path("total").asDouble())
                .isEqualTo(121.0);

        registry.deploy(new ServiceDefinition("pricingService", "pricing", "BEAN", "default", 0, null,
                ServiceDefinition.AuthProfile.none(), List.of(),
                Map.of("price", new ServiceDefinition.OperationDefinition("price", "execute", null, null, Map.of(), null,
                        List.of(new ServiceDefinition.ParameterDef("amount", "double", true, null)),
                        List.of(), List.of(), null, "pricingFunction", null))));
        assertThat(executor.executeRaw("pricingService", "price", Map.of("amount", 100.0)).path("total").asDouble())
                .isCloseTo(110.0, org.assertj.core.data.Offset.offset(0.001));

        new JdbcTemplate(dataSource).execute(
                "CREATE TABLE IF NOT EXISTS sr_demo_customer (id VARCHAR(20), name VARCHAR(100))");
        new JdbcTemplate(dataSource).update("MERGE INTO sr_demo_customer KEY(id) VALUES ('C-9','Delta BV')");
        registry.deploy(new ServiceDefinition("customerDbService", "db", "DATABASE", "default", 0, null,
                ServiceDefinition.AuthProfile.none(), List.of(),
                Map.of("find", new ServiceDefinition.OperationDefinition("find", "lookup", null, null, Map.of(), null,
                        List.of(new ServiceDefinition.ParameterDef("id", "string", true, null)),
                        List.of(), List.of(), null, null,
                        "SELECT id, name FROM sr_demo_customer WHERE id = :id"))));
        assertThat(executor.executeRaw("customerDbService", "find", Map.of("id", "C-9")).path("name").asText())
                .isEqualTo("Delta BV");
    }

    @Test
    void groupAuthorizationAndInputValidation() {
        registry.deploy(restService("restrictedService", ServiceDefinition.AuthProfile.none(), List.of("finance"),
                Map.of("search", op("search", "GET", "/customers/search", null,
                        List.of(new ServiceDefinition.ParameterDef("q", "string", true, null))))));
        userContext.set(new CurrentUserContext.Principal("olivia", "default", Set.of("sales")));
        try {
            assertThatThrownBy(() -> executor.executeRaw("restrictedService", "search", Map.of("q", "acme")))
                    .isInstanceOf(ServiceRegistryException.class)
                    .hasMessageContaining("not in an allowed group");
        } finally {
            userContext.clear();
        }
        assertThatThrownBy(() -> executor.executeRaw("restrictedService", "search", Map.of()))
                .isInstanceOf(ServiceRegistryException.class)
                .hasMessageContaining("Required input parameter q");
    }

    @Test
    void openApiImportAndControllerTestEndpointAndLogs() {
        String openApi = """
                {"openapi":"3.0.0","info":{"title":"Pet API","version":"1"},
                 "servers":[{"url":"http://127.0.0.1"}],
                 "paths":{"/customers/search":{"get":{"operationId":"searchCustomers",
                   "parameters":[{"name":"q","required":false,"schema":{"type":"string"}}]}}}}
                """;
        ServiceDefinition imported = controller.importOpenApi("petService", "olivia", "default", "access-design", openApi);
        assertThat(imported.operations()).containsKey("searchCustomers");

        var result = controller.test("petService", "searchCustomers",
                new TestOperationRequest(Map.of("q", "acme")), "olivia", "default", "access-design");
        assertThat(result.path("items").size()).isEqualTo(2);
        assertThat(controller.metrics("olivia", "default", "access-design").get("success")).isGreaterThan(0);
        assertThat(controller.logs("olivia", "default", "access-design")).isNotEmpty();
    }

    /** Regression W3-EXPLORE-1: test/search (executeRaw) must log + count. */
    @Test
    void executeRawWritesExecutionLogAndMetrics() {
        registry.deploy(restService("w3ExploreLogService", ServiceDefinition.AuthProfile.none(), List.of(),
                Map.of("searchCustomers", op("searchCustomers", "GET", "/customers/search", null, List.of()),
                        "failOp", op("failOp", "GET", "/fail", null, List.of()))));
        long successBefore = controller.metrics("olivia", "default", "access-design").get("success");
        long errorBefore = controller.metrics("olivia", "default", "access-design").get("error");

        var ok = controller.test("w3ExploreLogService", "searchCustomers",
                new TestOperationRequest(Map.of()), "olivia", "default", "access-design");
        assertThat(ok.path("items").size()).isEqualTo(2);
        var searched = controller.search("w3ExploreLogService", "searchCustomers",
                Map.of(), "olivia", "default", "users");
        assertThat(searched.path("items").size()).isEqualTo(2);
        assertThatThrownBy(() -> controller.test("w3ExploreLogService", "failOp",
                new TestOperationRequest(Map.of()), "olivia", "default", "access-design"))
                .isInstanceOf(ServiceRegistryException.class);

        assertThat(controller.metrics("olivia", "default", "access-design").get("success"))
                .isEqualTo(successBefore + 2);
        assertThat(controller.metrics("olivia", "default", "access-design").get("error"))
                .isEqualTo(errorBefore + 1);
        assertThat(controller.logs("olivia", "default", "access-design"))
                .anyMatch(row -> "w3ExploreLogService".equals(row.serviceKey())
                        && "SUCCESS".equals(row.status())
                        && "default".equals(row.tenantId()))
                .anyMatch(row -> "w3ExploreLogService".equals(row.serviceKey())
                        && "ERROR".equals(row.status()));
    }

    @Test
    void expressionInputMappingUsesNestedVariablesAndConcatenation() {
        registry.deploy(restService("expressionService", ServiceDefinition.AuthProfile.none(), List.of(),
                Map.of("createOrder", op("createOrder", "POST", "/orders",
                        "{\"customerId\":\"{{customerId}}\",\"label\":\"{{label}}\"}",
                        List.of(new ServiceDefinition.ParameterDef("customerId", "string", true, null),
                                new ServiceDefinition.ParameterDef("label", "string", true, null))))));
        Map<String, Object> vars = new HashMap<>();
        vars.put("customer", Map.of("id", "C-100", "firstName", "Acme", "lastName", "Ltd"));
        executor.execute("expressionService", "createOrder",
                List.of(new ParameterMapping("customerId", null, null, null, null, null, null, "${customer.id}"),
                        new ParameterMapping("label", null, null, null, null, null, null,
                                "customer.firstName + ' ' + customer.lastName")),
                List.of(new ParameterMapping(null, "orderId", null, "orderId", "ignore", "setToNull", "onSuccess")),
                List.of(), vars::get, vars::put);
        assertThat(vars).containsEntry("orderId", "ORD-1");
        assertThat(LAST_BODY.get()).contains("\"customerId\":\"C-100\"").contains("\"label\":\"Acme Ltd\"");
    }

    @Test
    void outputSchemaIsEnforced() {
        registry.deploy(new ServiceDefinition("strictService", "strict", "REST", "default", 0, "http://127.0.0.1",
                ServiceDefinition.AuthProfile.none(), List.of(),
                Map.of("search", new ServiceDefinition.OperationDefinition("search", "search", "GET",
                        "/customers/search", Map.of(), null, List.of(),
                        List.of(new ServiceDefinition.ParameterDef("items", "array", true, "items"),
                                new ServiceDefinition.ParameterDef("total", "integer", true, "total")),
                        List.of(), null, null, null))));
        assertThatThrownBy(() -> executor.executeRaw("strictService", "search", Map.of()))
                .isInstanceOf(ServiceRegistryException.class)
                .hasMessageContaining("Required output parameter total");

        registry.deploy(new ServiceDefinition("strictTypeService", "strict", "REST", "default", 0, "http://127.0.0.1",
                ServiceDefinition.AuthProfile.none(), List.of(),
                Map.of("search", new ServiceDefinition.OperationDefinition("search", "search", "GET",
                        "/customers/search", Map.of(), null, List.of(),
                        List.of(new ServiceDefinition.ParameterDef("items", "string", true, "items")),
                        List.of(), null, null, null))));
        assertThatThrownBy(() -> executor.executeRaw("strictTypeService", "search", Map.of()))
                .isInstanceOf(ServiceRegistryException.class)
                .hasMessageContaining("must be of type string");
    }
}
