package com.example.spike.search.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;

import com.example.spike.expression.application.DefaultExpressionEngine;
import org.junit.jupiter.api.Test;

/** B4 transform: value binding, closed catalog, tight limits. */
class ExtractorTransformTest {

    private static final ExtractorTransform TRANSFORM = transform();

    private static ExtractorTransform transform() {
        var engine = new DefaultExpressionEngine();
        return new ExtractorTransform(engine, engine, engine);
    }

    @Test
    void evaluatesWithValueBinding() {
        assertThat(TRANSFORM.apply("upper(value)", "abc"))
                .isEqualTo("ABC");
        assertThat(TRANSFORM.apply("value * 2", 21))
                .isEqualTo(new BigDecimal("42"));
        assertThat(TRANSFORM.apply(
                "coalesce(value, 'n/a')", null)).isEqualTo("n/a");
    }

    @Test
    void stripsJuelWrapper() {
        assertThat(TRANSFORM.validate("${upper(value)}"))
                .isEqualTo("upper(value)");
        assertThat(TRANSFORM.apply("${upper(value)}", "a"))
                .isEqualTo("A");
    }

    @Test
    void methodCallRejectedWithHint() {
        assertThatThrownBy(() -> TRANSFORM.validate(
                "${value.toUpperCase()}"))
                .isInstanceOf(ExtractorDefinitionException.class)
                .hasMessageContaining("upper(value)");
        assertThatThrownBy(() -> TRANSFORM.validate(
                "value.length()"))
                .isInstanceOf(ExtractorDefinitionException.class)
                .hasMessageContaining("len(value)");
    }

    @Test
    void aggregateAndContextRefsRejected() {
        assertThatThrownBy(() -> TRANSFORM.validate(
                "sum(lines.amount)"))
                .isInstanceOf(ExtractorDefinitionException.class);
        assertThatThrownBy(() -> TRANSFORM.validate("$now"))
                .isInstanceOf(ExtractorDefinitionException.class)
                .hasMessageContaining("context");
        assertThatThrownBy(() -> TRANSFORM.validate(
                "$record.amount"))
                .isInstanceOf(ExtractorDefinitionException.class);
    }

    @Test
    void otherFieldsRejected() {
        assertThatThrownBy(() -> TRANSFORM.validate("amount"))
                .isInstanceOf(ExtractorDefinitionException.class);
        assertThatThrownBy(() -> TRANSFORM.validate(
                "value.name"))
                .isInstanceOf(ExtractorDefinitionException.class)
                .hasMessageContaining("only reference 'value'");
    }

    @Test
    void costLimitsEnforced() {
        assertThatThrownBy(() -> TRANSFORM.validate(
                "upper(value)" + " + 'x'".repeat(200)))
                .isInstanceOf(ExtractorDefinitionException.class);
    }

    @Test
    void evalErrorIsWarningShaped() {
        assertThatThrownBy(() -> TRANSFORM.apply(
                "upper(value)", 42))
                .isInstanceOf(ExtractorTransform.EvalException.class);
    }
}
