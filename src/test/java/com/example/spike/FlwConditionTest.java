package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import com.example.spike.form.application.ConditionEvaluator;
import com.example.spike.form.application.FlwExpressionEvaluator;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** Unit tests for the flw.* raw-string condition grammar and its fail-open fallback. */
class FlwConditionTest {

    private final FlwExpressionEvaluator flw = new FlwExpressionEvaluator();
    private final ConditionEvaluator conditions = new ConditionEvaluator(flw);
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void isEmptyAndIsNotEmptyMatchTreeSemantics() {
        assertThat(flw.evaluate("flw.isEmpty(applicant)", Map.of(), "olivia")).isTrue();
        assertThat(flw.evaluate("flw.isEmpty(applicant)", Map.of("applicant", ""), "olivia")).isTrue();
        assertThat(flw.evaluate("flw.isEmpty(applicant)", Map.of("applicant", "Olivia"), "olivia"))
                .isFalse();
        assertThat(flw.evaluate("flw.isNotEmpty(applicant)", Map.of("applicant", "Olivia"), "olivia"))
                .isTrue();
        assertThat(flw.evaluate("flw.isNotEmpty( address.city )",
                Map.of("address", Map.of("city", "Hanoi")), "olivia")).isTrue();
        assertThat(flw.evaluate("flw.isEmpty(address.city)", Map.of("address", Map.of()), "olivia"))
                .isTrue();
    }

    @Test
    void currentUserComparesAgainstActor() {
        assertThat(flw.evaluate("flw.currentUser == 'olivia'", Map.of(), "olivia")).isTrue();
        assertThat(flw.evaluate("flw.currentUser == 'olivia'", Map.of(), "reviewer")).isFalse();
        assertThat(flw.evaluate("flw.currentUser != 'olivia'", Map.of(), "reviewer")).isTrue();
        assertThat(flw.evaluate("flw.currentUser == \"olivia\"", Map.of(), "olivia")).isTrue();
        assertThat(flw.evaluate("'olivia' == flw.currentUser", Map.of(), "olivia")).isTrue();
        // Anonymous/system actor: == is false, != is true.
        assertThat(flw.evaluate("flw.currentUser == 'olivia'", Map.of(), null)).isFalse();
        assertThat(flw.evaluate("flw.currentUser != 'olivia'", Map.of(), null)).isTrue();
    }

    @Test
    void booleanCombinationsAndNegation() {
        Map<String, Object> vars = Map.of("applicant", "Olivia");
        assertThat(flw.evaluate("flw.isNotEmpty(applicant) && flw.currentUser == 'olivia'",
                vars, "olivia")).isTrue();
        assertThat(flw.evaluate("flw.isEmpty(applicant) || flw.currentUser == 'olivia'",
                vars, "olivia")).isTrue();
        assertThat(flw.evaluate("!flw.isEmpty(applicant)", vars, "olivia")).isTrue();
        assertThat(flw.evaluate("!(flw.isEmpty(applicant) || flw.currentUser != 'olivia')",
                vars, "olivia")).isTrue();
        assertThat(flw.evaluate("flw.isEmpty(applicant) && flw.currentUser == 'olivia'",
                vars, "olivia")).isFalse();
    }

    @Test
    void unsupportedExpressionsReturnNullAndFailOpen() throws Exception {
        assertThat(flw.isSupported("flw.isEmpty(applicant)")).isTrue();
        assertThat(flw.isSupported("flw.bogus(applicant)")).isFalse();
        assertThat(flw.isSupported("amount > 1000")).isFalse();
        assertThat(flw.evaluate("flw.bogus(applicant)", Map.of(), "olivia")).isNull();
        assertThat(flw.evaluate("flw.isEmpty(applicant) && amount > 1", Map.of(), "olivia")).isNull();

        // ConditionEvaluator: supported flw.* evaluates, other raw strings fail open.
        assertThat(conditions.evaluate(objectMapper.readTree("\"flw.isEmpty(applicant)\""),
                Map.of("applicant", "Olivia"), "olivia")).isFalse();
        assertThat(conditions.evaluate(objectMapper.readTree("\"amount > 1000\""),
                Map.of(), "olivia")).isTrue();
    }
}
