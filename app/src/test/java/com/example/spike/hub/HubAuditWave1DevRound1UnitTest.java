package com.example.spike.hub;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import com.example.spike.hub.application.HubSupport;
import com.example.spike.hub.api.HubException;
import com.example.spike.hub.api.UnifiedAuditController;
import com.example.spike.audit.application.UnifiedAuditService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import com.example.spike.audit.api.AuditTrailReader;

/** Wave1 dev round1 unit regression (no Spring context needed). */
class HubAuditWave1DevRound1UnitTest {

    @Test
    void redactJsonBearerAndQuoted() {
        String json = UnifiedAuditService.redact(
                "reason={\"password\":\"fake value here\"}");
        assertThat(json).doesNotContain("fake value");
        String bearer = UnifiedAuditService.redact(
                "authorization: Bearer abc.def.ghi");
        assertThat(bearer).doesNotContain("abc.def");
        String quoted = UnifiedAuditService.redact(
                "token=\"quoted secret value\" rest");
        assertThat(quoted).doesNotContain("quoted secret");
        assertThat(quoted).contains("rest");
    }

    @Test
    void exportJsonEscapesControlCharacters() throws Exception {
        var item = new AuditTrailReader.AuditView(1L, "t", "HUB",
                "a", "USER", "u", "r", "1", "SUCCESS",
                "tab\tctrl\u0001end", null, null, null, null, null,
                null, null, "2026-12-20T00:00:00Z");
        String json = UnifiedAuditController.toJson(List.of(item));
        var parsed = new ObjectMapper().readTree(json);
        assertThat(parsed.path("items").get(0).path("detail").asText())
                .contains("ctrl");
    }

    @Test
    void pageOverflowAndSecretMaskAndFailureLabel() {
        HubSupport support = new HubSupport(null);
        var page = support.page(List.of(Map.of("id", 1)),
                30_000_000, 100);
        assertThat((List<?>) page.get("items")).isEmpty();
        var view = support.variablesView(Map.of(
                "apiToken", "fake-value", "amount", 3));
        assertThat(view.get("apiToken")).isNotEqualTo("fake-value");
        assertThat(view.get("amount")).isEqualTo(3);
        assertThat(HubSupport.failureLabel(
                new RuntimeException("JDBC secret detail")))
                .doesNotContain("JDBC");
        assertThat(HubSupport.failureLabel(
                HubException.invalid("human message")))
                .isEqualTo("human message");
    }
}
