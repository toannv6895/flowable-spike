package com.example.spike.hub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import com.example.spike.form.application.FormAccessControl;
import com.example.spike.hub.application.HubIdentityService;
import com.example.spike.hub.application.HubSupport;
import com.example.spike.hub.api.HubException;
import com.example.spike.web.infrastructure.TenantHeaderFilter;
import com.example.spike.audit.application.UnifiedAuditService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import com.example.spike.audit.api.AuditTrailReader;

/**
 * Wave1b hub-audit dev round 3: the three retest2 reopens.
 * adv-2 (major) tenant-conflict 400 broke HTTP framing
 * (Content-Length 110 over a 99-byte body, strict clients hit
 * IncompleteRead); adv-6 (minor) /api/hub/audit ignored from/to;
 * ui-7 + html-lang are frontend, covered by vitest.
 */
class HubAuditWave1bDevRound3UnitTest {

    @Test
    void tenantConflictResponseFramingIsExactAndCommitted()
            throws Exception {
        TenantHeaderFilter filter = new TenantHeaderFilter();
        MockHttpServletRequest conflict = new MockHttpServletRequest();
        conflict.addHeader("X-Tenant", "acme");
        conflict.addHeader("X-Tenant-Id", "other");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chained = new AtomicBoolean(false);
        filter.doFilter(conflict, response,
                (request, res) -> chained.set(true));

        assertThat(chained.get()).isFalse();
        assertThat(response.getStatus()).isEqualTo(400);
        // Strict-client framing: declared length is exactly the
        // body byte count, so reading Content-Length bytes yields
        // the whole JSON and its errorCode (no IncompleteRead).
        byte[] body = response.getContentAsByteArray();
        assertThat(response.getContentLength()).isEqualTo(body.length);
        String json = new String(body, StandardCharsets.UTF_8);
        assertThat(json).contains("\"errorCode\":\""
                + TenantHeaderFilter.ERR_TENANT_HEADER_CONFLICT + "\"");
        assertThat(response.getContentType())
                .startsWith("application/json");
        // Committed, so the container error valve cannot stamp its
        // own Content-Length over this body.
        assertThat(response.isCommitted()).isTrue();
    }

    @Test
    void hubAuditReversedOrMalformedRangeIs400() {
        HubIdentityService service = serviceCapturing(new AtomicReference<>());
        FormAccessControl.Identity identity = identity();
        assertThatThrownBy(() -> service.audit(identity, null, null,
                "2026-12-20T00:00:00Z", "2026-12-19T00:00:00Z", 100, 0))
                .isInstanceOf(HubException.class)
                .satisfies(e -> assertThat(
                        ((HubException) e).getStatus()).isEqualTo(400));
        assertThatThrownBy(() -> service.audit(identity, null, null,
                "not-a-date", null, 100, 0))
                .isInstanceOf(HubException.class)
                .satisfies(e -> assertThat(
                        ((HubException) e).getStatus()).isEqualTo(400));
    }

    @Test
    void hubAuditValidRangeActuallyFiltersQuery() {
        AtomicReference<AuditTrailReader.Query> seen =
                new AtomicReference<>();
        HubIdentityService service = serviceCapturing(seen);
        service.audit(identity(), null, null,
                "2026-12-19T00:00:00Z", "2026-12-20T00:00:00Z", 100, 0);
        assertThat(seen.get().from())
                .isEqualTo(Instant.parse("2026-12-19T00:00:00Z"));
        assertThat(seen.get().to())
                .isEqualTo(Instant.parse("2026-12-20T00:00:00Z"));
        // Same instant / no bounds stay valid, like other endpoints.
        service.audit(identity(), null, null,
                "2026-12-20T00:00:00Z", "2026-12-20T00:00:00Z", 100, 0);
        service.audit(identity(), null, null, null, null, 100, 0);
        assertThat(seen.get().from()).isNull();
        assertThat(seen.get().to()).isNull();
    }

    private static FormAccessControl.Identity identity() {
        return new FormAccessControl.Identity(
                "olivia", "default", Set.of("admin"));
    }

    private static HubIdentityService serviceCapturing(
            AtomicReference<AuditTrailReader.Query> seen) {
        UnifiedAuditService audit = new UnifiedAuditService(
                null, null, null, null) {
            @Override
            public List<AuditView> query(String tenantId, Query query) {
                seen.set(query);
                return List.of();
            }
        };
        return new HubIdentityService(
                new HubSupport(null), null, audit);
    }
}
