package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.example.spike.form.application.FormDefinitionService;
import com.example.spike.form.application.AttachmentSubmissionValidator;
import com.example.spike.form.application.FormSubmissionService;
import com.example.spike.form.application.ConditionEvaluator;
import com.example.spike.form.application.FlwExpressionEvaluator;
import com.example.spike.form.application.FormSubmissionValidator;
import com.example.spike.form.application.RichTextSanitizer;
import com.example.spike.form.infrastructure.persistence.FormSubmissionEntity;
import com.example.spike.form.infrastructure.persistence.FormSubmissionRepository;
import com.example.spike.identity.application.IdentityClaimMapper;
import com.example.spike.identity.application.OidcClientService;
import com.example.spike.serviceregistry.infrastructure.SecretResolverImpl;
import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.page.application.PageDataService;
import com.example.spike.page.application.PageDefinitionService;
import com.example.spike.page.application.PageRowQuery;
import com.example.spike.page.domain.PageDataQuery;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Robert assurance seeded regressions 31/12: L10/L11/L51. */
class AssuranceRobert31Test {

    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode json(String text) throws Exception {
        return mapper.readTree(text);
    }

    @Test
    void pageDataAndCsvStripHiddenAndPermissionColumns()
            throws Exception {
        PageDefinitionService definitions =
                mock(PageDefinitionService.class);
        JsonNode definition = json("{\"key\":\"rbass31\",\"components\":["
                + "{\"id\":\"t\",\"type\":\"datatable\","
                + "\"datasource\":{\"kind\":\"static\",\"options\":["
                + "{\"name\":\"An\",\"salary\":900,\"secretCol\":\"hidden-1\"}]},"
                + "\"columns\":[{\"field\":\"name\",\"label\":\"Name\"},"
                + "{\"field\":\"salary\",\"label\":\"Salary\","
                + "\"permissionGroups\":[\"managers\"]},"
                + "{\"field\":\"secretCol\",\"label\":\"Hidden\","
                + "\"hidden\":true}]}]}");
        when(definitions.getRequired("tenant-a", "rbass31", null))
                .thenReturn(definition);
        PageDataService service = new PageDataService(definitions,
                null, null, null, new PageRowQuery(), null, null,
                null, null);
        Map<String, Object> data = service.data("u1", "tenant-a",
                Set.of("access-forms"), "rbass31", "t",
                PageDataQuery.defaults());
        String items = String.valueOf(data.get("items"));
        assertThat(items).contains("An")
                .doesNotContain("salary", "900", "secretCol",
                        "hidden-1");
        String csv = service.exportCsv("u1", "tenant-a",
                Set.of("access-forms"), "rbass31", "t",
                PageDataQuery.defaults());
        assertThat(csv).contains("Name", "An")
                .doesNotContain("Salary", "900", "Hidden",
                        "hidden-1");
        // Manager sees salary, hidden stays hidden for everyone.
        String managerCsv = service.exportCsv("u2", "tenant-a",
                Set.of("managers"), "rbass31", "t",
                PageDataQuery.defaults());
        assertThat(managerCsv).contains("Salary", "900")
                .doesNotContain("Hidden", "hidden-1");
    }

    @Test
    void submissionsStripPermissionGroupVariablesForOutsider()
            throws Exception {
        FormDefinitionService definitions =
                mock(FormDefinitionService.class);
        JsonNode definition = json("{\"key\":\"rbass31f\",\"version\":1,"
                + "\"components\":["
                + "{\"id\":\"a\",\"type\":\"textfield\","
                + "\"variable\":\"name\"},"
                + "{\"id\":\"b\",\"type\":\"number\","
                + "\"variable\":\"salary\","
                + "\"permissionGroups\":[\"managers\"]}],\"outcomes\":[{\"value\":\"submit\",\"label\":\"Gui\"}]}");
        when(definitions.getRequired("tenant-a", "rbass31f", null))
                .thenReturn(definition);
        when(definitions.getRequired("tenant-a", "rbass31f", 1))
                .thenReturn(definition);
        FormSubmissionRepository repo =
                mock(FormSubmissionRepository.class);
        FormSubmissionEntity entity = new FormSubmissionEntity(
                "tenant-a", "rbass31f", 1, "ok",
                "{\"name\":\"An\",\"salary\":900}", "u0", null, null,
                null, Instant.now());
        when(repo.findByTenantIdAndFormKeyOrderByIdDesc(
                org.mockito.ArgumentMatchers.eq("tenant-a"),
                org.mockito.ArgumentMatchers.eq("rbass31f"),
                org.mockito.ArgumentMatchers.any()))
                .thenReturn(List.of(entity));
        FormSubmissionService service = new FormSubmissionService(
                definitions, null, repo, null);
        // No-groups overload is fail-closed.
        String outsider = String.valueOf(
                service.submissions("tenant-a", "rbass31f"));
        assertThat(outsider).contains("An")
                .doesNotContain("salary", "900");
        String manager = String.valueOf(service.submissions(
                "tenant-a", "rbass31f", Set.of("managers")));
        assertThat(manager).contains("salary", "900");
    }

    @Test
    void plainNumberPermissionGroupSubmitRejectedForOutsider()
            throws Exception {
        JsonNode definition = json("{\"key\":\"rbass31f\",\"components\":[{\"id\":\"b\",\"type\":\"number\",\"variable\":\"salary\",\"permissionGroups\":[\"managers\"]}],\"outcomes\":[{\"value\":\"submit\",\"label\":\"Gui\"}]}");
        var validator = new FormSubmissionValidator(new ConditionEvaluator(new FlwExpressionEvaluator()), new RichTextSanitizer());
        var denied = validator.validate(definition, "submit",
                json("{\"salary\":999}"),
                new AttachmentSubmissionValidator.Context(
                        "tenant-a", "outsider", false, null, null,
                        Set.of("access-forms")));
        assertThat(denied.problems()).anyMatch(problem ->
                "componentPermissionDenied"
                        .equals(problem.problemId()));
        var allowed = validator.validate(definition, "submit",
                json("{\"salary\":999}"),
                new AttachmentSubmissionValidator.Context(
                        "tenant-a", "manager", false, null, null,
                        Set.of("managers")));
        assertThat(allowed.problems()).isEmpty();
    }
    @Test
    void oidcDiscoveryCacheExpiresAndRefetches() throws Exception {
        IdentityProperties props = new IdentityProperties();
        props.getOidc().setIssuerUri("https://idp.test");
        props.getOidc().setClientId("client-1");
        AtomicInteger calls = new AtomicInteger();
        OidcClientService.Transport idp = (method, uri, headers,
                body) -> {
            calls.incrementAndGet();
            return new OidcClientService.Transport.Response(200,
                    "{\"issuer\":\"https://idp.test\","
                            + "\"authorization_endpoint\":"
                            + "\"https://idp.test/auth\","
                            + "\"token_endpoint\":"
                            + "\"https://idp.test/token\","
                            + "\"userinfo_endpoint\":"
                            + "\"https://idp.test/userinfo\","
                            + "\"jwks_uri\":\"https://idp.test/jwks\"}");
        };
        OidcClientService client = new OidcClientService(props,
                new IdentityClaimMapper(props),
                new SecretResolverImpl(
                        new org.springframework.mock.env
                                .MockEnvironment()),
                idp, new com.example.spike.identity.session
                        .ClusterSessionStore(), null,
                IdentityStubEgress.guard("idp.test"));
        client.endpoints();
        client.endpoints();
        assertThat(calls.get()).isEqualTo(1);
        // Backdate every cached entry past any sane TTL: the next
        // call must refetch instead of trusting stale discovery
        // (and, by the same mechanism, stale JWKS) forever.
        for (String field : List.of("discoveredByFingerprint",
                "jwkSetByFingerprint")) {
            var f = OidcClientService.class
                    .getDeclaredField(field);
            f.setAccessible(true);
            Map<?, ?> cache = (Map<?, ?>) f.get(client);
            for (Object entry : cache.values()) {
                backdate(entry);
            }
        }
        client.endpoints();
        assertThat(calls.get()).isEqualTo(2);
    }

    private void backdate(Object entry) throws Exception {
        boolean found = false;
        for (var field : entry.getClass().getDeclaredFields()) {
            if (field.getType() == Instant.class) {
                field.setAccessible(true);
                field.set(entry, Instant.now().minusSeconds(3600));
                found = true;
            }
        }
        assertThat(found).as("cache entry carries a fetch timestamp")
                .isTrue();
    }

}
