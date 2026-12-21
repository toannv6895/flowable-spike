package com.example.spike.hub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import com.example.spike.hub.application.HubSupport;
import com.example.spike.hub.domain.HubConstants;
import com.example.spike.platform.audit.AuditDefaults;
import com.example.spike.platform.audit.UnifiedAuditService;
import org.junit.jupiter.api.Test;

/**
 * Wave1 dev round (r2 findings): secret masking breadth, truncated
 * variable write-back guard, audit filter validation. No Spring
 * context needed; endpoint behaviour is covered by API probe.
 */
class HubAuditWave1DevR2UnitTest {

    @Test
    void secretNamesMaskedBeyondPasswordToken() {
        HubSupport support = new HubSupport(null);
        Map<String, Object> view = support.variablesView(Map.of(
                "authHeader", "v1", "privateKey", "v2", "pwd", "v3",
                "sessionId", "v4", "cookie", "v5", "password", "v6",
                "apiToken", "v7", "amount", 3));
        for (String name : new String[] {"authHeader", "privateKey",
                "pwd", "sessionId", "cookie", "password", "apiToken"}) {
            assertThat(view.get(name)).as(name)
                    .isEqualTo(HubConstants.MASKED_VALUE);
        }
        assertThat(view.get("amount")).isEqualTo(3);
        assertThat(HubSupport.isSecretKey("customerName")).isFalse();
    }

    @Test
    void truncatedVariableIsNamedAndWriteBackDetected() {
        HubSupport support = new HubSupport(null);
        String longText = "x".repeat(3010) + "TAIL";
        Map<String, Object> variables = Map.of(
                "armyLong", longText, "short", "ok");
        assertThat(support.truncatedVariableNames(variables))
                .containsExactly("armyLong");
        Object shown = support.variablesView(variables).get("armyLong");
        assertThat(String.valueOf(shown)).hasSize(
                HubConstants.MAX_VARIABLE_TEXT + 1);
        assertThat(HubSupport.isTruncatedWriteBack(longText, shown))
                .isTrue();
        assertThat(HubSupport.isTruncatedWriteBack(longText,
                longText)).isFalse();
        assertThat(HubSupport.isTruncatedWriteBack("short", "short"))
                .isFalse();
    }

    @Test
    void auditFilterVocabularyIsClosed() {
        assertThat(AuditDefaults.requireCategory("hub"))
                .isEqualTo(AuditDefaults.HUB);
        assertThat(AuditDefaults.requireCategory(" ")).isNull();
        assertThat(AuditDefaults.requireOutcome("failure"))
                .isEqualTo(AuditDefaults.FAILURE);
        assertThatThrownBy(() -> AuditDefaults.requireCategory("BOGUS"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AuditDefaults.requireOutcome("bogus"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(HubConstants.INSTANCE_STATUSES)
                .contains("running", "completed")
                .doesNotContain("bogus");
    }

    @Test
    void auditRedactCoversSessionCookiePrivateKey() {
        String detail = UnifiedAuditService.redact(
                "sessionId=abc123 cookie=xyz privateKey=pem-data"
                        + " authHeader=Bearer-token pwd=hunter2");
        assertThat(detail).doesNotContain("abc123", "xyz",
                "pem-data", "hunter2");
    }
}
