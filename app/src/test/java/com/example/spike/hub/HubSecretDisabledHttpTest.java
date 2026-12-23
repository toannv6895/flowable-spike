package com.example.spike.hub;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Disabled tenant-secret store over HTTP (QA hub-inspect-2 §6.1):
 * with no encryption key configured (the default), operator
 * list/put/delete fail closed with a real 503
 * {@code HUB_SECRET_UNAVAILABLE} — never plaintext storage, never
 * a 500 escaping the exception handler. Assumes
 * {@code TENANT_SECRET_ENCRYPTION_KEY} is not set in the test
 * environment; the enabled path is pinned by
 * {@link HubSecretHttpTest}, which sets its own test-only key.
 */
@SpringBootTest
class HubSecretDisabledHttpTest {

    private static final String OPERATOR = "access-forms,access-hub";
    private static final String READER =
            "access-forms,access-hub-readonly";

    @Autowired WebApplicationContext context;

    private MockMvc mvc;
    private final String tenant = "hub-sec-off-"
            + Math.abs(System.nanoTime() % 100000000);
    private final String url = "/api/hub/secrets/disabled-token";

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void operatorGets503AndReaderStill403() throws Exception {
        mvc.perform(as(get("/api/hub/secrets")))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode")
                        .value("HUB_SECRET_UNAVAILABLE"));
        mvc.perform(as(put(url))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":\"x\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode")
                        .value("HUB_SECRET_UNAVAILABLE"));
        mvc.perform(as(delete(url)))
                .andExpect(status().isServiceUnavailable());
        // The permission gate runs before the store: reader is
        // 403 even while the store is disabled.
        mvc.perform(get("/api/hub/secrets")
                        .header("X-User", "hub-secret-reader")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", READER))
                .andExpect(status().isForbidden());
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder) {
        return builder.header("X-User", "hub-secret-operator")
                .header("X-Tenant", tenant)
                .header("X-Groups", OPERATOR);
    }
}
