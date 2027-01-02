package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;

import com.example.spike.form.api.FormException;
import com.example.spike.form.application.FormQueryTableService;
import com.example.spike.identity.directory.DirectoryHttp;
import com.example.spike.page.api.PageException;
import com.example.spike.page.application.PageDataService;
import com.example.spike.page.application.PageDefinitionService;
import com.example.spike.page.application.PageRowQuery;
import com.example.spike.page.domain.PageDataQuery;
import com.example.spike.serviceregistry.infrastructure.SecretResolverImpl;
import com.example.spike.web.api.HttpTransport;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Robert T1 assurance residual seeded: L10/L11/L51. */
class AssuranceT1RobertTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode json(String text) throws Exception {
        return mapper.readTree(text);
    }

    /** L11: component-level permissionGroups must gate data + CSV,
     *  not only column-level groups. */
    @Test
    void pageComponentPermissionGroupsGateDataAndCsv()
            throws Exception {
        PageDefinitionService definitions =
                mock(PageDefinitionService.class);
        JsonNode definition = json("{\"key\":\"t1page\",\"components\":["
                + "{\"id\":\"t\",\"type\":\"datatable\","
                + "\"permissionGroups\":[\"managers\"],"
                + "\"datasource\":{\"kind\":\"static\",\"options\":["
                + "{\"name\":\"An\",\"salary\":900}]},"
                + "\"columns\":[{\"field\":\"name\",\"label\":\"Name\"},"
                + "{\"field\":\"salary\",\"label\":\"Salary\"}]}]}");
        when(definitions.getRequired("tenant-a", "t1page", null))
                .thenReturn(definition);
        PageDataService service = new PageDataService(definitions,
                null, null, null, new PageRowQuery(), null, null,
                null, null);
        assertThatThrownBy(() -> service.data("u1", "tenant-a",
                Set.of("access-forms"), "t1page", "t",
                PageDataQuery.defaults()))
                .isInstanceOf(PageException.class);
        assertThatThrownBy(() -> service.exportCsv("u1", "tenant-a",
                Set.of("access-forms"), "t1page", "t",
                PageDataQuery.defaults()))
                .isInstanceOf(PageException.class);
        String managerCsv = service.exportCsv("u2", "tenant-a",
                Set.of("managers"), "t1page", "t",
                PageDataQuery.defaults());
        assertThat(managerCsv).contains("Salary", "900");
        // Admin passes permissionGroups (same rule as columns).
        String adminCsv = service.exportCsv("u3", "tenant-a",
                Set.of("admin"), "t1page", "t",
                PageDataQuery.defaults());
        assertThat(adminCsv).contains("Salary", "900");
    }

    /** L10: processVariables without definitionKey is a tenant-wide
     *  variable dump; require the process scope like dataObject. */
    @Test
    void processVariablesQueryRequiresDefinitionKey()
            throws Exception {
        FormQueryTableService service =
                new FormQueryTableService(null, null, new com.example.spike.kernel.context.CurrentUserContext(), org.mockito.Mockito.mock(org.springframework.beans.factory.ObjectProvider.class));
        assertThatThrownBy(() -> service.query("u1", "tenant-a",
                Set.of("access-forms"),
                json("{\"source\":\"processVariables\"}")))
                .isInstanceOf(FormException.class)
                .hasMessageContaining("definitionKey");
    }

    /** L51: client-credentials token cache is capped even when the
     *  IdP grants a very long expires_in, so secret rotation under
     *  the same ref takes effect within the cap. */
    @Test
    void directoryTokenCacheCappedDespiteLongExpiresIn()
            throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpTransport transport = (method, url, headers, body) -> {
            calls.incrementAndGet();
            return new HttpTransport.Response(200,
                    "{\"access_token\":\"tok\",\"expires_in\":86400}");
        };
        Environment env = mock(Environment.class);
        when(env.getProperty(anyString())).thenReturn("test-secret");
        DirectoryHttp http = new DirectoryHttp(transport,
                new SecretResolverImpl(env),
                IdentityStubEgress.guard("login.microsoftonline.com"));
        String token = http.clientCredentialsToken(
                "https://login.microsoftonline.com/t/oauth2/v2.0/token",
                "client", "secret://entra", "scope");
        assertThat(token).isEqualTo("tok");
        var field = DirectoryHttp.class
                .getDeclaredField("tokenExpiresAt");
        field.setAccessible(true);
        Instant expiresAt = (Instant) field.get(http);
        assertThat(expiresAt)
                .isBefore(Instant.now().plusSeconds(11 * 60));
        // Within the cap the cache still serves (one token call).
        http.clientCredentialsToken(
                "https://login.microsoftonline.com/t/oauth2/v2.0/token",
                "client", "secret://entra", "scope");
        assertThat(calls.get()).isEqualTo(1);
    }
}
