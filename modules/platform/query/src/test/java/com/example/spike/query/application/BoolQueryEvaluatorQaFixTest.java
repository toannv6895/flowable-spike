package com.example.spike.query.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * QA fix round 2026-12-27: D4 cross-mode name collision (virtual
 * wins, custom analyzer never applies to the virtual value) and
 * D9 exact integral term/range comparison (no double rounding).
 */
class BoolQueryEvaluatorQaFixTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final BoolQueryEvaluator evaluator =
            new BoolQueryEvaluator();

    private boolean matches(String query, Map<String, Object> row) {
        return evaluator.matches(mapper.readTree(query), row);
    }

    @Test
    void d4VirtualWinsAndAnalyzerDoesNotCrossModes() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("variables", Map.of("region", "Hà Nội"));
        row.put("customFields", Map.of("region",
                Map.of("value", "Đà Nẵng", "analyzer", "standard")));
        row.put("analyzers", Map.of("region", "standard"));
        // Virtual value is what the query sees...
        assertThat(matches(
                "{\"term\":{\"variables.region\":\"Hà Nội\"}}", row))
                .isTrue();
        assertThat(matches(
                "{\"term\":{\"variables.region\":\"Đà Nẵng\"}}", row))
                .isFalse();
        // ...and the custom field's standard analyzer must not
        // fold the virtual value: "ha noi" is not an exact match.
        assertThat(matches(
                "{\"match\":{\"variables.region\":\"ha noi\"}}", row))
                .isFalse();
        assertThat(matches(
                "{\"match\":{\"variables.region\":\"Hà Nội\"}}", row))
                .isTrue();
    }

    @Test
    void d9IntegralTermAndRangeCompareExactly() {
        // 2^53+1 and 2^53 collapse to the same double; exact
        // integral comparison must tell them apart.
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("variables", Map.of("amount", 9007199254740993L));
        assertThat(matches(
                "{\"term\":{\"variables.amount\":9007199254740993}}",
                row)).isTrue();
        assertThat(matches(
                "{\"term\":{\"variables.amount\":9007199254740992}}",
                row)).isFalse();
        assertThat(matches("{\"range\":{\"variables.amount\":"
                + "{\"gt\":9007199254740992}}}", row)).isTrue();
        assertThat(matches("{\"range\":{\"variables.amount\":"
                + "{\"lt\":9007199254740993}}}", row)).isFalse();
        // Integral actual vs decimal bound still compares.
        assertThat(matches("{\"range\":{\"variables.amount\":"
                + "{\"gt\":1.5}}}", row)).isTrue();
    }

    private String nestedTerm(String field, String valueJson) {
        return "{\"nested\":{\"path\":\"variables\",\"query\":"
                + "{\"bool\":{\"must\":["
                + "{\"term\":{\"variables.name\":\"amount\"}},"
                + "{\"term\":{\"" + field + "\":" + valueJson
                + "}}]}}}}";
    }

    @Test
    void d9NestedLongAndIntegerValuesNeverWrap() {
        // Final round: Long.MAX_VALUE + 1 as BigDecimal wrapped
        // via longValue() to Long.MIN_VALUE in the synthetic
        // nested row and matched the wrong bound.
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("variables", Map.of("amount",
                new java.math.BigDecimal("9223372036854775808")));
        for (String field : java.util.List.of(
                "variables.longValue", "variables.integerValue")) {
            assertThat(matches(
                    nestedTerm(field, "9223372036854775808"), row))
                    .as(field).isTrue();
            assertThat(matches(
                    nestedTerm(field, "-9223372036854775808"), row))
                    .as(field + " wrapped").isFalse();
        }
        assertThat(matches(
                "{\"nested\":{\"path\":\"variables\",\"query\":"
                        + "{\"range\":{\"variables.longValue\":"
                        + "{\"gt\":9223372036854775807}}}}}",
                row)).isTrue();
        // BigInteger beyond long behaves the same.
        row.put("variables", Map.of("amount",
                new java.math.BigInteger("9223372036854775808")));
        assertThat(matches(nestedTerm("variables.longValue",
                "9223372036854775808"), row)).isTrue();
        assertThat(matches(nestedTerm("variables.longValue",
                "-9223372036854775808"), row)).isFalse();
        // In-range integral still matches exactly.
        row.put("variables", Map.of("amount", 42L));
        assertThat(matches(
                nestedTerm("variables.longValue", "42"), row))
                .isTrue();
        assertThat(matches(
                nestedTerm("variables.integerValue", "42"), row))
                .isTrue();
    }

    @Test
    void d9NestedFractionalAndTextHaveNoLongValue() {
        // A fractional number has no long/integer value (it used
        // to truncate via longValue()); a numeric string is
        // text-typed and must not populate longValue either.
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("variables", Map.of("amount", 1.9d));
        assertThat(matches(
                nestedTerm("variables.longValue", "1"), row))
                .isFalse();
        row.put("variables", Map.of("amount",
                new java.math.BigDecimal("1.9")));
        assertThat(matches(
                nestedTerm("variables.longValue", "1"), row))
                .isFalse();
        row.put("variables", Map.of("amount", "123"));
        assertThat(matches(
                nestedTerm("variables.longValue", "123"), row))
                .isFalse();
    }
}
