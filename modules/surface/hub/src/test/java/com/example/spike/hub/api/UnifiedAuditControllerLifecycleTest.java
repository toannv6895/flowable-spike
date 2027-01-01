package com.example.spike.hub.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.audit.api.AuditChainAdmin;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.audit.api.AuditTrailReader;
import com.example.spike.audit.api.DataLifecycleAdmin;
import com.example.spike.web.api.HeaderAccessService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/**
 * L42 FIX-QA seeded regression: legal-hold/erasure HTTP surface
 * RBAC + tenant fence. Write endpoints need a write group
 * (readonly/audit-read groups that may read the trail get 403),
 * the tenant passed to the service always comes from the
 * identity, and a non-string body field is 400.
 */
class UnifiedAuditControllerLifecycleTest {

    private final DataLifecycleAdmin lifecycle =
            mock(DataLifecycleAdmin.class);
    private final HeaderAccessService access =
            mock(HeaderAccessService.class);

    @SuppressWarnings("unchecked")
    private UnifiedAuditController controller() {
        ObjectProvider<DataLifecycleAdmin> provider =
                mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(lifecycle);
        return new UnifiedAuditController(mock(AuditTrail.class),
                mock(AuditTrailReader.class),
                mock(AuditChainAdmin.class), access, provider);
    }

    private void identity(String tenant, Set<String> groups) {
        HeaderAccessService.Identity identity =
                mock(HeaderAccessService.Identity.class);
        when(identity.userId()).thenReturn("admin-1");
        when(identity.groups()).thenReturn(groups);
        when(identity.effectiveTenant()).thenReturn(tenant);
        when(access.identity(any(), any(), any()))
                .thenReturn(identity);
    }

    @Test
    void readonlyAndEmptyGroupsGet403OnWrites() {
        var controller = controller();
        for (Set<String> groups : List.of(
                Set.of("access-hub-readonly"),
                Set.of("access-forms"),
                Set.<String>of())) {
            identity("tenant-a", groups);
            assertThrows(
                    UnifiedAuditController
                            .AuditForbiddenException.class,
                    () -> controller.placeLegalHold(
                            Map.of("reason", "litigation"),
                            "u", "tenant-a", null));
            assertThrows(
                    UnifiedAuditController
                            .AuditForbiddenException.class,
                    () -> controller.executeErasure("r1",
                            "u", "tenant-a", null));
            assertThrows(
                    UnifiedAuditController
                            .AuditForbiddenException.class,
                    () -> controller.legalHolds(
                            "u", "tenant-a", null));
        }
        verify(lifecycle, never()).placeHold(any(), any(), any(),
                any(), any());
        verify(lifecycle, never()).executeErasure(any(), any(),
                any());
    }

    @Test
    void writeGroupUsesIdentityTenantNotBody() {
        var controller = controller();
        identity("tenant-a", Set.of("access-hub"));
        when(lifecycle.placeHold(eq("tenant-a"), any(), any(),
                eq("litigation"), eq("admin-1")))
                .thenReturn(new DataLifecycleAdmin.Hold("h1",
                        "tenant-a", null, null, "litigation",
                        "admin-1", "2027-01-01T00:00:00Z", null,
                        null, true));
        var hold = controller.placeLegalHold(
                Map.of("reason", "litigation",
                        "tenantId", "tenant-b"),
                "admin-1", "tenant-a", "access-hub");
        assertEquals("tenant-a", hold.tenantId());
        verify(lifecycle).placeHold(eq("tenant-a"), any(), any(),
                eq("litigation"), eq("admin-1"));
    }

    @Test
    void nonStringBodyFieldIs400() {
        var controller = controller();
        identity("tenant-a", Set.of("admin"));
        assertThrows(
                UnifiedAuditController
                        .AuditBadRequestException.class,
                () -> controller.requestErasure(
                        Map.of("subjectId", 12345,
                                "reason", "gdpr"),
                        "admin-1", "tenant-a", "admin"));
        verify(lifecycle, never()).requestErasure(any(), any(),
                any(), any());
    }
}
