package com.example.spike.hub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import javax.sql.DataSource;

import com.example.spike.secrets.api.OAuthClientAdmin;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Hub OAuth client HTTP regression (design 2026-12-24 §3.3):
 * on the default/dev profile (Flyway off) the
 * {@code oauth_client} table exists with no manual DDL, CRUD
 * round-trips with the secret reference only, optimistic
 * version conflicts and delete-while-ACTIVE are 409 with
 * stable codes, reader/empty identity and read-only
 * fine-grained writes are 403, cross-tenant get/delete is
 * 404, and a plain client secret or an http token URL is 400
 * storing nothing. Revocation slice: {@code revocationUrl}
 * round-trips, the minted-token ledger table exists on the
 * dev profile, responses carry {@code tokenRevocation}
 * counts, and a cross-tenant rotate attempt is 404.
 */
@SpringBootTest
class HubOAuthClientHttpTest {

    private static final String OPERATOR = "access-forms,access-hub";
    private static final String READER =
            "access-forms,access-hub-readonly";
    private static final String FINE_READ = "hub:oauth:read";

    @Autowired WebApplicationContext context;
    @Autowired OAuthClientAdmin oauthClients;
    @Autowired DataSource dataSource;

    private MockMvc mvc;
    private JdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String suffix = String.valueOf(
            Math.abs(System.nanoTime() % 100000000));
    private final String tenant = "hub-oauth-http-" + suffix;
    private final String otherTenant =
            "hub-oauth-http-other-" + suffix;
    private final String key = "erp-oauth-" + suffix;
    private final String url = "/api/hub/oauth-clients/" + key;
    private final String secretRef =
            "secret://tenant/erp-secret-" + suffix;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        jdbc = new JdbcTemplate(dataSource);
    }

    private String body(String clientId, String status,
                        Long expectedVersion) {
        return "{\"displayName\":\"ERP\",\"tokenUrl\":"
                + "\"https://idp.example.com/oauth/token\","
                + "\"clientId\":\"" + clientId + "\","
                + "\"clientSecretRef\":\"" + secretRef + "\","
                + "\"revocationUrl\":"
                + "\"https://idp.example.com/oauth/revoke\","
                + "\"scope\":\"read\",\"status\":\"" + status + "\""
                + (expectedVersion == null ? ""
                        : ",\"expectedVersion\":"
                                + expectedVersion)
                + "}";
    }

    @Test
    void devProfileCrudVersionAndErrorStatuses() throws Exception {
        Long tables = jdbc.queryForObject(
                "select count(*) from information_schema.tables"
                        + " where lower(table_name) = 'oauth_client'",
                Long.class);
        assertThat(tables).isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select count(*) from information_schema.tables"
                        + " where lower(table_name)"
                        + " = 'oauth_minted_token'",
                Long.class)).isEqualTo(1L);

        JsonNode created = ok(put(url), tenant, OPERATOR,
                body("erp-client", "ACTIVE", null));
        assertThat(created.path("clientKey").asText()).isEqualTo(key);
        assertThat(created.path("version").asLong()).isEqualTo(1L);
        assertThat(created.path("clientSecretRef").asText())
                .isEqualTo(secretRef);
        assertThat(created.path("revocationUrl").asText())
                .isEqualTo("https://idp.example.com/oauth/revoke");
        assertThat(created.path("tokenRevocation")
                .path("pending").asLong()).isZero();

        // Create-only over an existing key: 409 stable code.
        mvc.perform(as(put(url), tenant, OPERATOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("erp-client", "ACTIVE", null)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode")
                        .value("HUB_OAUTH_CLIENT_CONFLICT"));
        // Stale expected version: 409, nothing overwritten.
        mvc.perform(as(put(url), tenant, OPERATOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("erp-client-2", "ACTIVE", 99L)))
                .andExpect(status().isConflict());
        assertThat(oauthClients.get(tenant, key).clientId())
                .isEqualTo("erp-client");

        JsonNode list = ok(get("/api/hub/oauth-clients"), tenant,
                OPERATOR, null);
        assertThat(list.path("total").asLong()).isEqualTo(1L);

        // Cross-tenant: invisible, get/delete are real 404s.
        assertThat(ok(get("/api/hub/oauth-clients"), otherTenant,
                OPERATOR, null).path("total").asLong()).isZero();
        mvc.perform(as(get(url), otherTenant, OPERATOR))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode")
                        .value("HUB_NOT_FOUND"));
        mvc.perform(as(delete(url), otherTenant, OPERATOR))
                .andExpect(status().isNotFound());
        // Cross-tenant rotate/disable attempt: 404, and the
        // real client's version does not move.
        mvc.perform(as(put(url), otherTenant, OPERATOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("erp-client-x", "DISABLED",
                                1L)))
                .andExpect(status().isNotFound());
        assertThat(oauthClients.get(tenant, key).version())
                .isEqualTo(1L);

        // Gates: reader blocked even for read, empty identity
        // blocked, fine-grained read cannot write.
        mvc.perform(as(get("/api/hub/oauth-clients"), tenant,
                READER)).andExpect(status().isForbidden());
        mvc.perform(get("/api/hub/oauth-clients"))
                .andExpect(status().isForbidden());
        ok(get("/api/hub/oauth-clients"), tenant, FINE_READ, null);
        mvc.perform(as(put(url), tenant, FINE_READ)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("erp-client-2", "ACTIVE", 1L)))
                .andExpect(status().isForbidden());

        // Plain client secret field and http token URL: 400.
        String plain = "plain-http-secret-" + suffix;
        mvc.perform(as(put(url), tenant, OPERATOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":\"erp-client\","
                                + "\"clientSecret\":\"" + plain
                                + "\",\"tokenUrl\":"
                                + "\"https://idp.example.com/token\","
                                + "\"expectedVersion\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode")
                        .value("HUB_INVALID"));
        mvc.perform(as(put(url), tenant, OPERATOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":\"erp-client\","
                                + "\"clientSecretRef\":\"" + secretRef
                                + "\",\"tokenUrl\":"
                                + "\"http://idp.example.com/token\","
                                + "\"expectedVersion\":1}"))
                .andExpect(status().isBadRequest());
        assertThat(oauthClients.get(tenant, key).version())
                .isEqualTo(1L);
        String storedRef = jdbc.queryForObject(
                "select client_secret_ref from oauth_client "
                        + "where tenant_id = ? and client_key = ?",
                String.class, tenant, key);
        assertThat(storedRef).isEqualTo(secretRef)
                .doesNotContain(plain);

        // Delete while ACTIVE: 409 stable code. Disable first
        // (version+1), then delete succeeds.
        mvc.perform(as(delete(url), tenant, OPERATOR))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode")
                        .value("HUB_OAUTH_CLIENT_ACTIVE"));
        JsonNode disabled = ok(put(url), tenant, OPERATOR,
                body("erp-client-2", "DISABLED", 1L));
        assertThat(disabled.path("version").asLong()).isEqualTo(2L);
        assertThat(disabled.path("status").asText())
                .isEqualTo("DISABLED");
        assertThat(disabled.has("tokenRevocation")).isTrue();
        JsonNode deleted = ok(delete(url), tenant, OPERATOR, null);
        assertThat(deleted.path("deleted").asBoolean()).isTrue();
        mvc.perform(as(get(url), tenant, OPERATOR))
                .andExpect(status().isNotFound());
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder,
                        String tenantId, String groups, String body)
            throws Exception {
        var request = as(builder, tenantId, groups);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON)
                    .content(body);
        }
        String response = mvc.perform(request)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(response);
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder,
            String tenantId, String groups) {
        return builder.header("X-User", "hub-oauth-operator")
                .header("X-Tenant", tenantId)
                .header("X-Groups", groups);
    }
}
