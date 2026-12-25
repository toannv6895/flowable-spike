package com.example.spike.recordstore.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.RecordStoreException;

/** Predicate GĐ5: parse/validate/biên dịch SQL/đánh giá khớp nhau. */
class RowPredicateTest {

    private final RowPredicateParser parser = new RowPredicateParser();

    static RecordTypeDefinition definition() {
        return DataAccessTestFixtures.definition();
    }

    @Test
    void parseAndCompileBindsParamsWithSafeCast() {
        RowPredicate predicate = parser.parse("""
                {"op":"and","args":[
                  {"op":"cmp","field":"region","cmp":"eq",
                   "subjectAttr":"region"},
                  {"op":"cmp","field":"amount","cmp":"ge",
                   "value":"100.00"}]}""");
        var compiled = RowPredicateSqlCompiler.compile(predicate,
                definition(), "r", Map.of("region", "HN"));
        assertThat(compiled.sql()).startsWith("COALESCE((")
                .contains("r.data->>'region' = ?")
                .contains("safe_numeric(r.data->>'amount') >= ?");
        assertThat(compiled.params())
                .containsExactly("HN", new BigDecimal("100.00"));
    }

    @Test
    void missingSubjectAttrCompilesToFalseWithoutParam() {
        RowPredicate predicate = parser.parse("""
                {"op":"cmp","field":"region","cmp":"eq",
                 "subjectAttr":"region"}""");
        var compiled = RowPredicateSqlCompiler.compile(predicate,
                definition(), "r", Map.of());
        assertThat(compiled.sql()).isEqualTo("FALSE");
        assertThat(compiled.params()).isEmpty();
        assertThat(RowPredicateEvaluator.evaluate(predicate,
                definition(), Map.of("region", "HN"), Map.of()))
                .isFalse();
    }

    @Test
    void notOverMissingFieldIsFailClosed() {
        // T-ACC-05: NOT(region='HN') không mở hàng thiếu region.
        RowPredicate predicate = parser.parse("""
                {"op":"not","args":[
                  {"op":"cmp","field":"region","cmp":"eq",
                   "value":"HN"}]}""");
        assertThat(RowPredicateEvaluator.evaluate(predicate,
                definition(), Map.of(), Map.of())).isFalse();
        assertThat(RowPredicateEvaluator.evaluate(predicate,
                definition(), Map.of("region", "SG"), Map.of()))
                .isTrue();
        assertThat(RowPredicateEvaluator.evaluate(predicate,
                definition(), Map.of("region", "HN"), Map.of()))
                .isFalse();
        var compiled = RowPredicateSqlCompiler.compile(predicate,
                definition(), "r", Map.of());
        assertThat(compiled.sql())
                .isEqualTo("COALESCE((NOT (r.data->>'region' = ?)), FALSE)");
    }

    @Test
    void neWithNullAndInGroups() {
        RowPredicate ne = parser.parse("""
                {"op":"cmp","field":"region","cmp":"ne","value":"HN"}""");
        assertThat(RowPredicateEvaluator.evaluate(ne, definition(),
                Map.of(), Map.of())).isFalse();
        RowPredicate in = parser.parse("""
                {"op":"cmp","field":"team","cmp":"in",
                 "subjectAttr":"groups"}""");
        assertThat(RowPredicateEvaluator.evaluate(in, definition(),
                Map.of("team", "sales"),
                Map.of("groups", Set.of("sales")))).isTrue();
        var compiled = RowPredicateSqlCompiler.compile(in, definition(),
                "r", Map.of("groups", Set.of()));
        assertThat(compiled.sql()).isEqualTo("FALSE");
    }

    @Test
    void systemFieldsInRowMapAndSql() {
        RowPredicate predicate = parser.parse(
                "{\"op\":\"cmp\",\"field\":\"status\","
                        + "\"cmp\":\"eq\",\"value\":\"active\"}");
        assertThat(RowPredicateValidator.validate(predicate,
                definition(), false)).isEmpty();
        assertThat(RowPredicateEvaluator.evaluate(predicate,
                definition(), Map.of("status", "active"), Map.of()))
                .isTrue();
        var compiled = RowPredicateSqlCompiler.compile(predicate,
                definition(), "r", Map.of());
        assertThat(compiled.sql()).contains("r.status = ?");
        assertThat(compiled.params()).containsExactly("active");
    }

    @Test
    void parserRejectsUnknownKeysAndGovernor() {
        assertThatThrownBy(() -> parser.parse(
                "{\"op\":\"cmp\",\"field\":\"region\",\"cmp\":\"eq\","
                        + "\"value\":\"HN\",\"sql\":\"1=1\"}"))
                .isInstanceOf(RecordStoreException.class);
        assertThatThrownBy(() -> parser.parse(
                "{\"op\":\"cmp\",\"field\":\"region\","
                        + "\"cmp\":\"soundsLike\",\"value\":\"H%\"}"))
                .isInstanceOf(RecordStoreException.class);
        String deep = "{\"op\":\"true\"}";
        for (int i = 0; i < 10; i++) {
            deep = "{\"op\":\"not\",\"args\":[" + deep + "]}";
        }
        String tooDeep = deep;
        assertThatThrownBy(() -> parser.parse(tooDeep))
                .isInstanceOf(RecordStoreException.class);
    }

    @Test
    void validatorCatchesFieldAttrAndSensitive() {
        assertThat(RowPredicateValidator.validate(parser.parse(
                "{\"op\":\"cmp\",\"field\":\"nope\",\"cmp\":\"eq\","
                        + "\"value\":\"x\"}"), definition(), false))
                .anyMatch(issue -> issue.contains("nope"));
        assertThat(RowPredicateValidator.validate(parser.parse(
                "{\"op\":\"cmp\",\"field\":\"region\",\"cmp\":\"eq\","
                        + "\"subjectAttr\":\"shoeSize\"}"),
                definition(), false))
                .anyMatch(issue -> issue.contains("allowlist"));
        assertThat(RowPredicateValidator.validate(parser.parse(
                "{\"op\":\"cmp\",\"field\":\"salary\",\"cmp\":\"gt\","
                        + "\"value\":\"1\"}"), definition(), true))
                .anyMatch(issue -> issue.contains("nhạy cảm"));
        assertThat(RowPredicateValidator.validate(parser.parse(
                "{\"op\":\"cmp\",\"field\":\"salary\",\"cmp\":\"gt\","
                        + "\"value\":\"1\"}"), definition(), false))
                .isEmpty();
        assertThat(RowPredicateValidator.validate(parser.parse(
                "{\"op\":\"cmp\",\"field\":\"amount\",\"cmp\":\"eq\","
                        + "\"value\":\"abc\"}"), definition(), false))
                .anyMatch(issue -> issue.contains("kiểu"));
    }
}
