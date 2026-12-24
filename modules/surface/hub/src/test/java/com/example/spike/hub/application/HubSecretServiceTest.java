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
import com.example.spike.secrets.api.TenantSecrets;
import com.example.spike.secrets.api.TenantSecrets.TenantSecretException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Hub secret surface pins (design §5.2): operator/fine-grained
 * gate with the read-only role excluded, metadata-only responses,
 * audit rows without value or length, and fail-closed mapping
 * (cross-tenant 404, disabled store 503).
 */
class HubSecretServiceTest {

    private static final String VALUE = "s3cr3t-value-1";
    private static final TenantSecrets.Metadata META =
            new TenantSecrets.Metadata("erp-token", 2, "op1", "op2",
                    Instant.parse("2026-12-23T00:00:00Z"),
                    Instant.parse("2026-12-23T01:00:00Z"));

    private AuditTrail audit;
    private TenantSecrets secrets;
    private HubSecretService service;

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
        secrets = mock(TenantSecrets.class);
        service = new HubSecretService(new HubSupport(audit), secrets);
        when(secrets.put(any(), any(), any(), any())).thenReturn(META);
        when(secrets.list(any())).thenReturn(
                new TenantSecrets.Listing(List.of(META), 1));
    }

    @Test
    void operatorPutReturnsMetadataOnlyAndAuditsWithoutValue() {
        Map<String, Object> body = service.put(
                identity("access-hub"), "erp-token", VALUE);
        assertThat(body).containsEntry("name", "erp-token")
                .containsEntry("version", 2L)
                .containsEntry("reference",
                        "secret://tenant/erp-token");
        assertThat(body.toString()).doesNotContain(VALUE);
        ArgumentCaptor<AuditTrail.AuditEvent> event =
                ArgumentCaptor.forClass(AuditTrail.AuditEvent.class);
        verify(audit).record(event.capture());
        assertThat(event.getValue().category()).isEqualTo("SECRET");
        assertThat(event.getValue().detail() == null
                || !event.getValue().detail().contains(VALUE))
                .isTrue();
    }

    @Test
    void readerAndEmptyIdentityAreForbidden() {
        for (HeaderAccessService.Identity id : List.of(
                identity("access-hub-readonly"), identity())) {
            assertThatThrownBy(() -> service.list(id))
                    .isInstanceOf(HubException.class)
                    .extracting(e -> ((HubException) e).getStatus())
                    .isEqualTo(403);
            assertThatThrownBy(() -> service.put(id, "erp-token", VALUE))
                    .isInstanceOf(HubException.class);
            assertThatThrownBy(() -> service.delete(id, "erp-token"))
                    .isInstanceOf(HubException.class);
        }
    }

    @Test
    void fineGrainedReadCannotWriteWriteImpliesRead() {
        assertThat(service.list(identity("hub:secret:read"))
                .get("total")).isEqualTo(1L);
        assertThatThrownBy(() -> service.put(
                identity("hub:secret:read"), "erp-token", VALUE))
                .isInstanceOf(HubException.class)
                .extracting(e -> ((HubException) e).getStatus())
                .isEqualTo(403);
        assertThat(service.list(identity("hub:secret:write"))
                .get("total")).isEqualTo(1L);
        assertThat(service.put(identity("hub:secret:write"),
                "erp-token", VALUE)).containsEntry("version", 2L);
    }

    @Test
    void crossTenantNotFoundAndDisabledUnavailable() {
        when(secrets.list(any())).thenThrow(new TenantSecretException(
                TenantSecretException.Kind.UNAVAILABLE, "disabled"));
        assertThatThrownBy(() -> service.list(identity("admin")))
                .isInstanceOf(HubException.class)
                .extracting(e -> ((HubException) e).getStatus())
                .isEqualTo(503);

        org.mockito.Mockito.doThrow(new TenantSecretException(
                TenantSecretException.Kind.NOT_FOUND, "missing"))
                .when(secrets).delete(any(), any());
        assertThatThrownBy(() -> service.delete(
                identity("admin"), "erp-token"))
                .isInstanceOf(HubException.class)
                .extracting(e -> ((HubException) e).getStatus())
                .isEqualTo(404);
    }

    @Test
    void nonStringValueIs400AndAuditedAsFailure() {
        assertThatThrownBy(() -> service.put(
                identity("admin"), "erp-token", Map.of("x", VALUE)))
                .isInstanceOf(HubException.class)
                .extracting(e -> ((HubException) e).getStatus())
                .isEqualTo(400);
        ArgumentCaptor<AuditTrail.AuditEvent> event =
                ArgumentCaptor.forClass(AuditTrail.AuditEvent.class);
        verify(audit).record(event.capture());
        assertThat(event.getValue().category()).isEqualTo("SECRET");
        assertThat(event.getValue().detail()).doesNotContain(VALUE);
    }
}
