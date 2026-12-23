package com.example.spike.hub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import javax.sql.DataSource;

import com.example.spike.secrets.api.TenantSecrets;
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
 * Hub tenant-secret HTTP regression (QA hub-inspect-2 §6): on the
 * default/dev profile (Flyway off) with a test-only encryption
 * key, PUT/GET/rotate/delete work with no manual DDL — the
 * {@code tenant_secret} table must already exist — and every
 * error path returns its real HTTP status instead of escaping
 * the exception handler as 500: reader/empty identity and
 * read-only fine-grained writes are 403, cross-tenant delete is
 * 404, invalid value is 400. The disabled-store 503 is pinned by
 * {@link HubSecretDisabledHttpTest}.
 */
@SpringBootTest(properties =
        "TENANT_SECRET_ENCRYPTION_KEY="
                + "hub-secret-http-test-only-key-material-01")
class HubSecretHttpTest {

    private static final String OPERATOR = "access-forms,access-hub";
    private static final String READER =
            "access-forms,access-hub-readonly";
    private static final String FINE_READ = "hub:secret:read";

    @Autowired WebApplicationContext context;
    @Autowired TenantSecrets tenantSecrets;
    @Autowired DataSource dataSource;

    private MockMvc mvc;
    private JdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String suffix = String.valueOf(
            Math.abs(System.nanoTime() % 100000000));
    private final String tenant = "hub-sec-http-" + suffix;
    private final String otherTenant = "hub-sec-http-other-" + suffix;
    private final String name = "erp-token-" + suffix;
    private final String url = "/api/hub/secrets/" + name;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        jdbc = new JdbcTemplate(dataSource);
    }

    @Test
    void devProfilePutGetRotateAndErrorStatuses() throws Exception {
        // §6.2: no manual DDL in this test; the dev profile must
        // provide the table itself.
        Long tables = jdbc.queryForObject(
                "select count(*) from information_schema.tables"
                        + " where lower(table_name) = 'tenant_secret'",
                Long.class);
        assertThat(tables).isEqualTo(1L);

        String value1 = "hub-secret-http-value-one-" + suffix;
        String value2 = "hub-secret-http-value-two-" + suffix;

        JsonNode put1 = ok(put(url), tenant, OPERATOR,
                "{\"value\":\"" + value1 + "\"}");
        assertThat(put1.path("name").asText()).isEqualTo(name);
        assertThat(put1.path("version").asLong()).isEqualTo(1L);
        assertThat(put1.toString()).doesNotContain(value1);

        JsonNode list = ok(get("/api/hub/secrets"), tenant, OPERATOR,
                null);
        assertThat(list.path("total").asLong()).isEqualTo(1L);
        assertThat(list.toString()).doesNotContain(value1);
        assertThat(tenantSecrets.resolveForTenant(tenant,
                "secret://tenant/" + name)).isEqualTo(value1);

        // Cross-tenant: invisible in list, delete is a real 404.
        JsonNode otherList = ok(get("/api/hub/secrets"), otherTenant,
                OPERATOR, null);
        assertThat(otherList.path("total").asLong()).isZero();
        mvc.perform(as(delete(url), otherTenant, OPERATOR))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode")
                        .value("HUB_NOT_FOUND"));
        assertThat(tenantSecrets.resolveForTenant(otherTenant,
                "secret://tenant/" + name)).isNull();

        // §6.1 gates: reader blocked even for read, empty identity
        // blocked, fine-grained read cannot write — all real 403.
        mvc.perform(as(get("/api/hub/secrets"), tenant, READER))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode")
                        .value("HUB_FORBIDDEN"));
        mvc.perform(as(put(url), tenant, READER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":\"x\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/hub/secrets")
                        .header("X-Tenant", tenant))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/hub/secrets"))
                .andExpect(status().isForbidden());
        ok(get("/api/hub/secrets"), tenant, FINE_READ, null);
        mvc.perform(as(put(url), tenant, FINE_READ)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":\"x\"}"))
                .andExpect(status().isForbidden());
        // Blocked writes did not rotate the value.
        assertThat(tenantSecrets.resolveForTenant(tenant,
                "secret://tenant/" + name)).isEqualTo(value1);

        // Invalid value is a real 400, not 500.
        mvc.perform(as(put(url), tenant, OPERATOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("HUB_INVALID"));

        // Rotate: version+1, resolve sees the new value at once,
        // ciphertext at rest holds no plaintext.
        JsonNode rotated = ok(put(url), tenant, OPERATOR,
                "{\"value\":\"" + value2 + "\"}");
        assertThat(rotated.path("version").asLong()).isEqualTo(2L);
        assertThat(tenantSecrets.resolveForTenant(tenant,
                "secret://tenant/" + name)).isEqualTo(value2);
        String ciphertext = jdbc.queryForObject(
                "select ciphertext from tenant_secret"
                        + " where tenant_id = ? and name = ?",
                String.class, tenant, name);
        assertThat(ciphertext).startsWith("enc:v2:")
                .doesNotContain(value1).doesNotContain(value2);

        // Delete own secret, then deleting again is 404.
        JsonNode deleted = ok(delete(url), tenant, OPERATOR, null);
        assertThat(deleted.path("deleted").asBoolean()).isTrue();
        assertThat(tenantSecrets.resolveForTenant(tenant,
                "secret://tenant/" + name)).isNull();
        mvc.perform(as(delete(url), tenant, OPERATOR))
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
        return builder.header("X-User", "hub-secret-operator")
                .header("X-Tenant", tenantId)
                .header("X-Groups", groups);
    }
}
