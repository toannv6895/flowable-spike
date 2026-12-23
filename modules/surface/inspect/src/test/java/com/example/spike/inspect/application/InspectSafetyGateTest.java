package com.example.spike.inspect.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.inspect.domain.InspectConstants;
import com.example.spike.inspect.domain.InspectException;
import com.example.spike.web.api.HeaderAccessService;
import org.junit.jupiter.api.Test;

/**
 * INS-06 safety regressions (scout/architect 2026-12-23): write
 * gate fail-closed by environment + permission, sensitive variable
 * masking in detail (incl. nested and evaluate), scan-cap
 * truncated boundary, timeline most-recent cap.
 */
class InspectSafetyGateTest {

    /** Header stand-in: groups are the comma-separated header. */
    private static HeaderAccessService headers() {
        return new HeaderAccessService() {
            @Override
            public Identity identity(String user, String tenant,
                    String groupsHeader) {
                Set<String> groups = groupsHeader == null
                        || groupsHeader.isBlank() ? Set.of()
                        : Set.of(groupsHeader.split(","));
                return new Identity() {
                    @Override public String userId() {
                        return user;
                    }

                    @Override public String tenantId() {
                        return tenant;
                    }

                    @Override public Set<String> groups() {
                        return groups;
                    }

                    @Override public boolean isSystem() {
                        return false;
                    }

                    @Override public boolean isUnauthenticated() {
                        return user == null || user.isBlank();
                    }

                    @Override public String effectiveTenant() {
                        return tenant == null || tenant.isBlank()
                                ? "default" : tenant;
                    }
                };
            }

            @Override
            public boolean hasAccessForms(Identity identity) {
                return false;
            }

            @Override
            public void requireAccessForms(Identity identity) {
                throw new UnsupportedOperationException();
            }
        };
    }

    private static InspectAccessControl gate(boolean writeEnabled) {
        return new InspectAccessControl(headers(), writeEnabled);
    }

    @Test
    void writeGateOffBlocksEveryWriterButReadsStillWork() {
        var access = gate(false);
        for (String groups : List.of("access-inspect", "admin",
                "access-design")) {
            // Read gate unchanged.
            assertThat(access.require("u", "default", groups)
                    .groups()).contains(groups);
            assertThatThrownBy(() -> access.requireWrite(
                    "u", "default", groups))
                    .isInstanceOf(InspectException.class)
                    .hasMessageContaining("write is disabled")
                    .extracting(e -> ((InspectException) e)
                            .getStatus())
                    .isEqualTo(403);
        }
        // No access / empty identity: same read 403, no bypass.
        assertThatThrownBy(() -> access.requireWrite(
                "u", "default", "access-forms"))
                .isInstanceOf(InspectException.class);
        assertThatThrownBy(() -> access.requireWrite(
                null, null, null))
                .isInstanceOf(InspectException.class);
    }

    @Test
    void writeGateOnStillRequiresInspectOrAdmin() {
        var access = gate(true);
        assertThat(access.requireWrite("u", "default",
                "access-inspect").groups())
                .contains("access-inspect");
        assertThat(access.requireWrite("u", "default", "admin")
                .groups()).contains("admin");
        // access-design alone is read-only now.
        assertThat(access.require("u", "default", "access-design")
                .groups()).contains("access-design");
        assertThatThrownBy(() -> access.requireWrite(
                "u", "default", "access-design"))
                .isInstanceOf(InspectException.class)
                .hasMessageContaining("required to write");
    }

    @Test
    void sensitiveVariablesMaskedInDetailIncludingNested() {
        Map<String, Object> live = new LinkedHashMap<>();
        live.put("amount", 9000);
        live.put("apiToken", "army-secret-value-123");
        live.put("dbPassword", "hunter2");
        live.put("payload", Map.of("client_secret", "shh",
                "note", "visible"));
        var views = InspectInstanceService.variables(live, Map.of());
        assertThat(views.toString())
                .doesNotContain("army-secret-value-123")
                .doesNotContain("hunter2")
                .doesNotContain("shh")
                .contains("9000")
                .contains("visible")
                .contains(InspectConstants.MASKED_VALUE);
        var token = views.stream()
                .filter(v -> "apiToken".equals(v.get("name")))
                .findFirst().orElseThrow();
        assertThat(token.get("masked")).isEqualTo(true);
        assertThat(token.get("value"))
                .isEqualTo(InspectConstants.MASKED_VALUE);
        assertThat(token.get("originalLength")).isNull();
        var amount = views.stream()
                .filter(v -> "amount".equals(v.get("name")))
                .findFirst().orElseThrow();
        assertThat(amount.get("masked")).isEqualTo(false);
        assertThat(amount.get("value")).isEqualTo(9000);
    }

    @Test
    void sensitiveNamesNotAddressableFromEvaluate() {
        Set<String> vars = Set.of("amount", "payload", "apiToken");
        assertThat(InspectInstanceService.isSafeExpression(
                "amount + 1", vars)).isTrue();
        assertThat(InspectInstanceService.isSafeExpression(
                "apiToken", vars)).isFalse();
        assertThat(InspectInstanceService.isSafeExpression(
                "payload.apiToken", vars)).isFalse();
        assertThat(InspectInstanceService.isSafeExpression(
                "payload['client_secret']", vars)).isFalse();
        assertThat(InspectInstanceService.isSafeExpression(
                "payload.note", vars)).isTrue();
    }

    @Test
    void sensitiveNameListAndAuditValue() {
        for (String name : List.of("password", "dbPassword",
                "apiToken", "client_secret", "Authorization",
                "sessionId", "privateKey")) {
            assertThat(InspectInstanceService.isSensitive(name))
                    .as(name).isTrue();
            assertThat(InspectInstanceService.auditValue(name, "x"))
                    .isEqualTo(InspectConstants.MASKED_VALUE);
        }
        for (String name : List.of("amount", "customerName",
                "salary")) {
            assertThat(InspectInstanceService.isSensitive(name))
                    .as(name).isFalse();
        }
    }

    @Test
    void scanCapBoundaryIsExact() {
        int cap = InspectConstants.MAX_SCAN_ROWS;
        // cap+1 fetch: exactly at cap is complete, one over is not,
        // regardless of how far a later filter cuts the rows down.
        assertThat(InspectInstanceService.isCapped(cap, cap))
                .isFalse();
        assertThat(InspectInstanceService.isCapped(cap + 1, cap))
                .isTrue();
        assertThat(InspectInstanceService.isCapped(0, cap)).isFalse();
    }

    @Test
    void timelineCapKeepsMostRecentRows() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < InspectConstants.MAX_TIMELINE + 100; i++) {
            rows.add(Map.of("label", "row-" + i));
        }
        var capped = InspectInstanceService.capMostRecent(rows,
                InspectConstants.MAX_TIMELINE);
        assertThat(capped).hasSize(InspectConstants.MAX_TIMELINE);
        assertThat(capped.get(0).get("label")).isEqualTo("row-100");
        assertThat(capped.get(capped.size() - 1).get("label"))
                .isEqualTo("row-"
                        + (InspectConstants.MAX_TIMELINE + 99));
        // Under the cap: untouched.
        assertThat(InspectInstanceService.capMostRecent(
                rows.subList(0, 3), InspectConstants.MAX_TIMELINE))
                .hasSize(3);
    }
}
