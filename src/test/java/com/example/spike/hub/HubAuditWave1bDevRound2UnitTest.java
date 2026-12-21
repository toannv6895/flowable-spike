package com.example.spike.hub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import com.example.spike.hub.application.HubSupport;
import com.example.spike.platform.api.TenantHeaderFilter;
import com.example.spike.platform.audit.AuditDefaults;
import com.example.spike.platform.audit.quickwit.AuditIndexRebuildService;
import com.example.spike.platform.audit.quickwit.QuickwitProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Wave1b hub-audit dev round 2: tenant-header contract (adv-2),
 * paging/date validation (runtime-2/adv-6), variable version
 * tokens (adv-3) and rebuild availability (runtime-3/adv-5).
 * Endpoint behaviour is covered by coordinator retest probe.
 */
class HubAuditWave1bDevRound2UnitTest {

    @Test
    void tenantHeaderAliasAndConflict() {
        assertThat(TenantHeaderFilter.resolve("acme", null))
                .isEqualTo("acme");
        assertThat(TenantHeaderFilter.resolve(null, "acme"))
                .isEqualTo("acme");
        assertThat(TenantHeaderFilter.resolve("acme", "acme"))
                .isEqualTo("acme");
        assertThat(TenantHeaderFilter.resolve(null, null)).isNull();
        assertThat(TenantHeaderFilter.resolve(" ", "")).isNull();
        assertThatThrownBy(
                () -> TenantHeaderFilter.resolve("acme", "other"))
                .isInstanceOf(TenantHeaderFilter
                        .TenantHeaderConflictException.class);
    }

    @Test
    void tenantFilterExposesAliasAsCanonicalAndRejectsConflict()
            throws Exception {
        TenantHeaderFilter filter = new TenantHeaderFilter();
        MockHttpServletRequest aliasOnly =
                new MockHttpServletRequest();
        aliasOnly.addHeader("X-Tenant-Id", "acme");
        AtomicReference<HttpServletRequest> seen =
                new AtomicReference<>();
        filter.doFilter(aliasOnly, new MockHttpServletResponse(),
                (request, response) ->
                        seen.set((HttpServletRequest) request));
        assertThat(seen.get().getHeader("X-Tenant"))
                .isEqualTo("acme");
        assertThat(seen.get().getHeader("X-Tenant-Id"))
                .isEqualTo("acme");

        MockHttpServletRequest conflict =
                new MockHttpServletRequest();
        conflict.addHeader("X-Tenant", "acme");
        conflict.addHeader("X-Tenant-Id", "other");
        MockHttpServletResponse response =
                new MockHttpServletResponse();
        AtomicReference<Boolean> chained =
                new AtomicReference<>(false);
        filter.doFilter(conflict, response,
                (request, res) -> chained.set(true));
        assertThat(chained.get()).isFalse();
        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentAsString())
                .contains("TENANT_HEADER_CONFLICT");
    }

    @Test
    void pagingAndDateRangeValidation() {
        AuditDefaults.requirePage(1, 0);
        AuditDefaults.requirePage(10000, 5);
        assertThatThrownBy(() -> AuditDefaults.requirePage(0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AuditDefaults.requirePage(-5, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AuditDefaults.requirePage(10, -1))
                .isInstanceOf(IllegalArgumentException.class);
        Instant day = Instant.parse("2026-12-21T00:00:00Z");
        AuditDefaults.requireRange(day, day.plusSeconds(1));
        AuditDefaults.requireRange(null, day);
        assertThatThrownBy(() -> AuditDefaults.requireRange(
                day.plusSeconds(1), day))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void variableVersionTokens() {
        HubSupport support = new HubSupport(null);
        String token = support.variableVersion("newer");
        assertThat(token).startsWith("v1:");
        assertThat(support.variableVersion("newer"))
                .isEqualTo(token);
        assertThat(support.variableVersion("stale"))
                .isNotEqualTo(token);
        // Number type from JSON vs engine must not false-conflict.
        assertThat(support.variableVersion(5L))
                .isEqualTo(support.variableVersion(5.0d));
        assertThat(support.variableVersion(true))
                .isNotEqualTo(support.variableVersion("true"));
        assertThat(support.variableVersion(null))
                .isNotEqualTo(support.variableVersion(""));
        Map<String, String> versions = support.variableVersions(
                Map.of("b", 1, "a", "x"));
        assertThat(versions.keySet()).containsExactly("a", "b");
    }

    @Test
    void rebuildUnavailableWhenIndexOff() {
        QuickwitProperties properties = new QuickwitProperties();
        AuditIndexRebuildService service =
                new AuditIndexRebuildService(null, null, null, null,
                        properties);
        assertThat(service.isAvailable()).isFalse();
        properties.setEnabled(true);
        assertThat(service.isAvailable()).isTrue();
        properties.setRelayEnabled(false);
        assertThat(service.isAvailable()).isFalse();
    }
}
