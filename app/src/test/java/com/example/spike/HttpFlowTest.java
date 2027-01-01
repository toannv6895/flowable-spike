package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.web.api.HttpTransport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * HTTP-layer regression tests: exercise the real Spring MVC message
 * conversion (request-body binding and response serialization), which the
 * service-layer epic tests bypass. Added after Data Dictionary validate and
 * Data Object create returned HTTP 500 live while service tests passed.
 */
// P0 egress: stub transport only, no real socket. Loopback stub hosts are
// exact-allowlisted in this test context; an unresolvable stub host would
// be blocked even when allowlisted, so stubs use 127.0.0.1/localhost.
@SpringBootTest(properties = {
        "spike.customer-service.base-url=http://127.0.0.1",
        "spike.egress.user-defined.allowed-hosts=127.0.0.1,localhost"})
class HttpFlowTest {

    private static final String TENANT = "X-Tenant";
    private static final String USER = "X-User";
    private static final String GROUPS = "X-Groups";
    private static final Pattern ID_PATTERN = Pattern.compile("\"id\"\\s*:\\s*(\\d+)");

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @TestConfiguration
    static class StubTransportConfig {
        @Bean
        @Primary
        HttpTransport stubTransport() {
            return (method, url, headers, body) -> {
                if (url.endsWith("/customers/C-100")) {
                    return new HttpTransport.Response(200,
                            "{\"name\":\"Acme Ltd\",\"risk\":{\"tier\":\"HIGH\",\"score\":87}}");
                }
                return new HttpTransport.Response(404, "{\"error\":\"not found\"}");
            };
        }
    }

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void dataDictionaryValidateAcceptsValidAndReportsInvalid() throws Exception {
        mockMvc.perform(post("/api/data-dictionary/definitions/customerDictionary/validate/Customer")
                        .header(TENANT, "default").header(USER, "olivia")
                        .header(GROUPS, "access-design")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"C-100\",\"name\":\"Acme Ltd\","
                                + "\"risk\":{\"tier\":\"HIGH\",\"score\":87}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.errors").isEmpty());

        mockMvc.perform(post("/api/data-dictionary/definitions/customerDictionary/validate/Customer")
                        .header(TENANT, "default").header(USER, "olivia")
                        .header(GROUPS, "access-design")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"X-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.errors").isNotEmpty());
    }

    @Test
    void dataObjectInstanceCrudOverHttp() throws Exception {
        MvcResult created = mockMvc.perform(post("/api/data-objects/definitions/customer/instances")
                        .header(TENANT, "default").header(USER, "olivia")
                        .header(GROUPS, "access-modeling-write")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"C-901\",\"name\":\"Http Flow BV\","
                                + "\"risk\":{\"tier\":\"LOW\",\"score\":10}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.externalId").value("C-901"))
                .andExpect(jsonPath("$.data.name").value("Http Flow BV"))
                .andReturn();
        Matcher matcher = ID_PATTERN.matcher(created.getResponse().getContentAsString());
        assertThat(matcher.find()).isTrue();
        long id = Long.parseLong(matcher.group(1));

        try {
            mockMvc.perform(get("/api/data-objects/definitions/customer/instances/" + id)
                            .header(TENANT, "default").header(USER, "olivia")
                            .header(GROUPS, "access-design"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.risk.tier").value("LOW"));

            mockMvc.perform(put("/api/data-objects/definitions/customer/instances/" + id)
                            .header(TENANT, "default").header(USER, "olivia")
                            .header(GROUPS, "access-modeling-write")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"id\":\"C-901\",\"name\":\"Http Flow Group BV\","
                                    + "\"risk\":{\"tier\":\"MEDIUM\",\"score\":40}}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.name").value("Http Flow Group BV"))
                    .andExpect(jsonPath("$.data.risk.tier").value("MEDIUM"));
        } finally {
            mockMvc.perform(delete("/api/data-objects/definitions/customer/instances/" + id)
                            .header(TENANT, "default").header(USER, "olivia")
                            .header(GROUPS, "access-modeling-write"))
                    .andExpect(status().isNoContent());
        }
    }

    @Test
    void serviceRegistryTestAndSearchSerializeJsonNodeResponse() throws Exception {
        mockMvc.perform(post("/api/service-registry/definitions/customerService/operations/lookupCustomer/test")
                        .header(TENANT, "default").header(USER, "olivia")
                        .header(GROUPS, "access-design")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"inputs\":{\"customerId\":\"C-100\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Acme Ltd"))
                .andExpect(jsonPath("$.risk.tier").value("HIGH"));

        mockMvc.perform(get("/api/service-registry/definitions/customerService/operations/lookupCustomer/search")
                        .param("customerId", "C-100")
                        .header(TENANT, "default").header(USER, "olivia")
                        .header(GROUPS, "access-design"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Acme Ltd"))
                .andExpect(jsonPath("$.risk.tier").value("HIGH"));
    }
}
