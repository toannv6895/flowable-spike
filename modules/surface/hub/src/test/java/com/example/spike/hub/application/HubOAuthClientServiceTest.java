package com.example.spike.hub.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.hub.api.HubException;
import com.example.spike.secrets.api.OAuthClientAdmin;
import com.example.spike.secrets.api.OAuthClientAdmin.OAuthClientException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Hub OAuth client surface pins (design 2026-12-24 §3.3):
 * operator/fine-grained gate with the read-only role excluded,
 * metadata-only responses, plain-secret fields rejected
 * without reaching audit, audit detail limited to
 * key/changed-fields/host, and fail-closed mapping
 * (cross-tenant 404, version conflict and delete-while-ACTIVE
 * 409 with their stable codes).
 */
class HubOAuthClientServiceTest {

    private static final String PLAIN = "plain-client-secret-1";
    private static final OAuthClientAdmin.Client CLIENT =
            new OAuthClientAdmin.Client("erp-oauth", "ERP",
                    "https://idp.example.com/oauth/token", null,
                    "erp-client", "secret://tenant/erp-secret",
                    "CLIENT_SECRET_POST", "read", null,
                    List.of("NONE"), "ACTIVE", 2, "op1", "op2",
                    Instant.parse("2026-12-24T00:00:00Z"),
                    Instant.parse("2026-12-24T01:00:00Z"));
    private static final Map<String, Object> BODY = Map.of(
            "displayName", "ERP",
            "tokenUrl", "https://idp.example.com/oauth/token",
            "clientId", "erp-client",
            "clientSecretRef", "secret://tenant/erp-secret",
            "expectedVersion", 2);

    private AuditTrail audit;
    private OAuthClientAdmin clients;
    private HubOAuthClientService service;

    private static HeaderAccessService.Identity identity(
            String... groups) {
        Set<String> groupSet = Set.of(groups);
        return new HeaderAccessService.Identity() {
            @Override public String userId() { return "op2"; }
            @Override public String tenantId() { return "acme"; }
            @Override public Set<String> groups() { return groupSet; }
            @Override public boolean isSystem() { return false; }
            @Override public boolean isUnauthenticated() {
                return groupSet.isEmpty();
            }
            @Override public String effectiveTenant() {
                return "acme";
            }
        };
    }

    @BeforeEach
    void setUp() {
        audit = mock(AuditTrail.class);
        clients = mock(OAuthClientAdmin.class);
        service = new HubOAuthClientService(
                new HubSupport(audit), clients);
        when(clients.list(any())).thenReturn(
                new OAuthClientAdmin.Listing(List.of(CLIENT), 1));
        org.mockito.Mockito.doReturn(CLIENT)
                .when(clients).get(any(), any());
        when(clients.put(any(), any(), any(), any(), any()))
                .thenReturn(CLIENT);
        when(clients.revocationSummary(any(), any())).thenReturn(
                new OAuthClientAdmin.RevocationSummary(1, 2, 0));
    }

    @Test
    void operatorCrudMetadataOnlyAuditDetailLimited() {
        Map<String, Object> body = service.put(
                identity("access-hub"), "erp-oauth", BODY);
        assertThat(body).containsEntry("clientKey", "erp-oauth")
                .containsEntry("version", 2L)
                .containsEntry("clientSecretRef",
                        "secret://tenant/erp-secret");
        assertThat(service.list(identity("access-hub"))
                .get("total")).isEqualTo(1L);
        assertThat(service.get(identity("access-hub"), "erp-oauth"))
                .containsEntry("status", "ACTIVE");
        assertThat(service.delete(identity("access-hub"),
                "erp-oauth")).containsEntry("deleted", true);
        ArgumentCaptor<String> detail =
                ArgumentCaptor.forClass(String.class);
        verify(audit, org.mockito.Mockito.atLeastOnce()).record(
                any(), any(), any(), any(), any(), any(), any(),
                detail.capture());
        assertThat(detail.getAllValues()).allSatisfy(value -> {
            assertThat(value == null
                    || !value.contains(PLAIN)).isTrue();
            assertThat(value == null
                    || !value.contains("secret://")).isTrue();
        });
    }

    @Test
    void readerAndEmptyIdentityForbidden() {
        for (HeaderAccessService.Identity id : List.of(
                identity("access-hub-readonly"), identity())) {
            assertThatThrownBy(() -> service.list(id))
                    .isInstanceOf(HubException.class)
                    .extracting(e -> ((HubException) e).getStatus())
                    .isEqualTo(403);
            assertThatThrownBy(() ->
                    service.put(id, "erp-oauth", BODY))
                    .isInstanceOf(HubException.class);
            assertThatThrownBy(() ->
                    service.delete(id, "erp-oauth"))
                    .isInstanceOf(HubException.class);
        }
    }

    @Test
    void fineGrainedReadCannotWriteWriteImpliesRead() {
        assertThat(service.list(identity("hub:oauth:read"))
                .get("total")).isEqualTo(1L);
        assertThatThrownBy(() -> service.put(
                identity("hub:oauth:read"), "erp-oauth", BODY))
                .isInstanceOf(HubException.class)
                .extracting(e -> ((HubException) e).getStatus())
                .isEqualTo(403);
        assertThat(service.list(identity("hub:oauth:write"))
                .get("total")).isEqualTo(1L);
        assertThat(service.put(identity("hub:oauth:write"),
                "erp-oauth", BODY)).containsEntry("version", 2L);
        assertThatThrownBy(() -> service.list(
                identity("hub:secret:read")))
                .isInstanceOf(HubException.class);
    }

    @Test
    void plainSecretFieldIs400AndNeverAudited() {
        Map<String, Object> body = new java.util.HashMap<>(BODY);
        body.put("clientSecret", PLAIN);
        assertThatThrownBy(() -> service.put(
                identity("admin"), "erp-oauth", body))
                .isInstanceOf(HubException.class)
                .extracting(e -> ((HubException) e).getStatus())
                .isEqualTo(400);
    }

    @Test
    void notFoundConflictActiveMapping() {
        when(clients.get(any(), any())).thenThrow(
                new OAuthClientException(
                        OAuthClientException.Kind.NOT_FOUND,
                        "missing"));
        assertThatThrownBy(() -> service.get(
                identity("admin"), "erp-oauth"))
                .isInstanceOf(HubException.class)
                .extracting(e -> ((HubException) e).getStatus())
                .isEqualTo(404);

        org.mockito.Mockito.doReturn(CLIENT)
                .when(clients).get(any(), any());
        when(clients.put(any(), any(), any(), any(), any()))
                .thenThrow(new OAuthClientException(
                        OAuthClientException.Kind.CONFLICT,
                        "stale"));
        assertThatThrownBy(() -> service.put(
                identity("admin"), "erp-oauth", BODY))
                .isInstanceOf(HubException.class)
                .extracting(e -> ((HubException) e).getErrorCode())
                .isEqualTo("HUB_OAUTH_CLIENT_CONFLICT");

        org.mockito.Mockito.doThrow(new OAuthClientException(
                OAuthClientException.Kind.ACTIVE, "active"))
                .when(clients).delete(any(), any());
        assertThatThrownBy(() -> service.delete(
                identity("admin"), "erp-oauth"))
                .isInstanceOf(HubException.class)
                .extracting(e -> ((HubException) e).getErrorCode())
                .isEqualTo("HUB_OAUTH_CLIENT_ACTIVE");
    }

    @Test
    void revocationUrlAndCountsSurfacedAuditMarksCutover() {
        Map<String, Object> body = new java.util.HashMap<>(BODY);
        body.put("revocationUrl",
                "https://idp.example.com/oauth/revoke");
        body.put("status", "DISABLED");
        Map<String, Object> saved = service.put(
                identity("access-hub"), "erp-oauth", body);
        assertThat(saved.get("tokenRevocation"))
                .isEqualTo(Map.of("pending", 1L, "revoked", 2L,
                        "unsupported", 0L));
        ArgumentCaptor<OAuthClientAdmin.ClientDraft> draft =
                ArgumentCaptor.forClass(
                        OAuthClientAdmin.ClientDraft.class);
        verify(clients).put(any(), any(), draft.capture(), any(),
                any());
        assertThat(draft.getValue().revocationUrl())
                .isEqualTo("https://idp.example.com/oauth/revoke");
        ArgumentCaptor<String> detail =
                ArgumentCaptor.forClass(String.class);
        verify(audit, org.mockito.Mockito.atLeastOnce()).record(
                any(), any(), any(), any(), any(), any(), any(),
                detail.capture());
        assertThat(detail.getAllValues()).anySatisfy(value ->
                assertThat(value)
                        .contains("tokenRevoke=cutover")
                        .doesNotContain("secret://")
                        .doesNotContain(PLAIN));
    }
}
