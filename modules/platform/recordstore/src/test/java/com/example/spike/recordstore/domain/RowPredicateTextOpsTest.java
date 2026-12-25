package com.example.spike.recordstore.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.RecordStoreException;

/**
 * cmp chuỗi startsWith/contains/endsWith/like/matches: parser,
 * validator (text-only, allowlist, sensitive, guard regex), SQL
 * compiler (LIKE ESCAPE / ~ bind param) và evaluator khớp nhau,
 * null fail-closed kể cả dưới NOT.
 */
class RowPredicateTextOpsTest {

    private final RowPredicateParser parser = new RowPredicateParser();

    private static RecordTypeDefinition definition() {
        return new RecordTypeDefinition("tenant-a", "salesOrder", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                List.of(DataAccessTestFixtures.field("unit", "string"),
                        DataAccessTestFixtures.field("code", "string"),
                        DataAccessTestFixtures.field("amount", "decimal"),
                        DataAccessTestFixtures.field("secret", "string",
                                true)),
                List.of("sales"), "active", null, Map.of());
    }

    private RowPredicate parse(String json) {
        return parser.parse(json);
    }

    private boolean eval(RowPredicate predicate, Map<String, Object> data) {
        return RowPredicateEvaluator.evaluate(predicate, definition(),
                data, Map.of());
    }

    private boolean eval(RowPredicate predicate, Map<String, Object> data,
                         Map<String, Object> attrs) {
        return RowPredicateEvaluator.evaluate(predicate, definition(),
                data, attrs);
    }

    @Test
    void startsWithSystemIdAndLikePrefix() {
        RowPredicate starts = parse("""
                {"op":"cmp","field":"id","cmp":"startsWith",
                 "value":"OUC-"}""");
        assertThat(RowPredicateValidator.validate(starts, definition(),
                false)).isEmpty();
        assertThat(eval(starts, Map.of("id", "OUC-1024"))).isTrue();
        assertThat(eval(starts, Map.of("id", "XYZ-1024"))).isFalse();
        assertThat(eval(starts, Map.of("id", "ouc-1024"))).isFalse();
        var compiled = RowPredicateSqlCompiler.compile(starts,
                definition(), "r", Map.of());
        assertThat(compiled.sql()).contains("r.id::text LIKE ? ESCAPE '\\'");
        assertThat(compiled.params()).containsExactly("OUC-%");

        RowPredicate like = parse("""
                {"op":"cmp","field":"id","cmp":"like","value":"OUC-%"}""");
        assertThat(eval(like, Map.of("id", "OUC-1024"))).isTrue();
        assertThat(eval(like, Map.of("id", "OUC"))).isFalse();
        var likeCompiled = RowPredicateSqlCompiler.compile(like,
                definition(), "r", Map.of());
        assertThat(likeCompiled.sql())
                .contains("r.id::text LIKE ? ESCAPE '\\'");
        assertThat(likeCompiled.params()).containsExactly("OUC-%");
    }

    @Test
    void unitEqCombinedAndOr() {
        RowPredicate and = parse("""
                {"op":"and","args":[
                  {"op":"cmp","field":"unit","cmp":"eq","value":"A1"},
                  {"op":"cmp","field":"code","cmp":"startsWith",
                   "value":"OUC-"}]}""");
        assertThat(eval(and, Map.of("unit", "A1", "code", "OUC-9")))
                .isTrue();
        assertThat(eval(and, Map.of("unit", "A1", "code", "XYZ-9")))
                .isFalse();
        assertThat(eval(and, Map.of("unit", "B2", "code", "OUC-9")))
                .isFalse();

        RowPredicate or = parse("""
                {"op":"or","args":[
                  {"op":"cmp","field":"unit","cmp":"eq","value":"A1"},
                  {"op":"cmp","field":"code","cmp":"endsWith",
                   "value":"-END"}]}""");
        assertThat(eval(or, Map.of("unit", "B2", "code", "x-END")))
                .isTrue();
        assertThat(eval(or, Map.of("unit", "A1", "code", "x")))
                .isTrue();
        assertThat(eval(or, Map.of("unit", "B2", "code", "x")))
                .isFalse();
        var compiled = RowPredicateSqlCompiler.compile(or, definition(),
                "r", Map.of());
        assertThat(compiled.sql()).contains("r.data->>'unit' = ?")
                .contains("r.data->>'code' LIKE ? ESCAPE '\\'");
        assertThat(compiled.params()).containsExactly("A1", "%-END");
    }

    @Test
    void containsEscapesLikeWildcardsLiterally() {
        // Hằng chứa % _ \ phải khớp literal, không thành wildcard.
        RowPredicate contains = parse("""
                {"op":"cmp","field":"code","cmp":"contains",
                 "value":"50%_\\\\"}""");
        assertThat(eval(contains, Map.of("code", "x50%_\\y"))).isTrue();
        assertThat(eval(contains, Map.of("code", "x500ay"))).isFalse();
        var compiled = RowPredicateSqlCompiler.compile(contains,
                definition(), "r", Map.of());
        assertThat(compiled.sql())
                .contains("r.data->>'code' LIKE ? ESCAPE '\\'");
        assertThat(compiled.params())
                .containsExactly("%50\\%\\_\\\\%");

        RowPredicate starts = parse("""
                {"op":"cmp","field":"code","cmp":"startsWith",
                 "value":"A_B"}""");
        assertThat(eval(starts, Map.of("code", "A_B-1"))).isTrue();
        assertThat(eval(starts, Map.of("code", "AXB-1"))).isFalse();
        assertThat(RowPredicateSqlCompiler.compile(starts, definition(),
                "r", Map.of()).params()).containsExactly("A\\_B%");
    }

    @Test
    void likeUnderscoreAndEscapedPercent() {
        RowPredicate like = parse("""
                {"op":"cmp","field":"code","cmp":"like",
                 "value":"OUC-_"}""");
        assertThat(eval(like, Map.of("code", "OUC-1"))).isTrue();
        assertThat(eval(like, Map.of("code", "OUC-12"))).isFalse();
        assertThat(eval(like, Map.of("code", "OUC-"))).isFalse();

        RowPredicate escaped = parse("""
                {"op":"cmp","field":"code","cmp":"like",
                 "value":"100\\\\%"}""");
        assertThat(eval(escaped, Map.of("code", "100%"))).isTrue();
        assertThat(eval(escaped, Map.of("code", "1000"))).isFalse();
        assertThat(RowPredicateSqlCompiler.compile(escaped, definition(),
                "r", Map.of()).params()).containsExactly("100\\%");

        // Pattern like hỏng: escape cuối / escape ký tự thường.
        assertThat(RowPredicateValidator.validate(parse("""
                {"op":"cmp","field":"code","cmp":"like",
                 "value":"abc\\\\"}"""), definition(), false))
                .anyMatch(issue -> issue.contains("like"));
        assertThat(RowPredicateValidator.validate(parse("""
                {"op":"cmp","field":"code","cmp":"like",
                 "value":"a\\\\bc"}"""), definition(), false))
                .anyMatch(issue -> issue.contains("like"));
    }

    @Test
    void matchesPartialAndAnchored() {
        RowPredicate partial = parse("""
                {"op":"cmp","field":"code","cmp":"matches",
                 "value":"OUC-[0-9]+"}""");
        assertThat(RowPredicateValidator.validate(partial, definition(),
                false)).isEmpty();
        assertThat(eval(partial, Map.of("code", "xOUC-12y"))).isTrue();
        assertThat(eval(partial, Map.of("code", "OUC-"))).isFalse();
        var compiled = RowPredicateSqlCompiler.compile(partial,
                definition(), "r", Map.of());
        assertThat(compiled.sql()).contains("r.data->>'code' ~ ?");
        assertThat(compiled.params()).containsExactly("OUC-[0-9]+");

        RowPredicate anchored = parse("""
                {"op":"cmp","field":"code","cmp":"matches",
                 "value":"^OUC-[0-9]{1,6}$"}""");
        assertThat(eval(anchored, Map.of("code", "OUC-123"))).isTrue();
        assertThat(eval(anchored, Map.of("code", "xOUC-123"))).isFalse();

        RowPredicate insensitive = parse("""
                {"op":"cmp","field":"code","cmp":"matches",
                 "value":"(?i)^ouc-"}""");
        assertThat(RowPredicateValidator.validate(insensitive,
                definition(), false)).isEmpty();
        assertThat(eval(insensitive, Map.of("code", "OUC-1"))).isTrue();

        RowPredicate alternation = parse("""
                {"op":"cmp","field":"code","cmp":"matches",
                 "value":"^(HN|SG)-[0-9]+$"}""");
        assertThat(RowPredicateValidator.validate(alternation,
                definition(), false)).isEmpty();
        assertThat(eval(alternation, Map.of("code", "SG-42"))).isTrue();
    }

    @Test
    void matchesInvalidTooLongAndRedosRejected() {
        assertThat(RowPredicateValidator.validate(parse("""
                {"op":"cmp","field":"code","cmp":"matches",
                 "value":"OUC-["}"""), definition(), false))
                .anyMatch(issue -> issue.contains("regex"));
        String tooLong = "a".repeat(129);
        assertThatThrownBy(() -> parse(
                "{\"op\":\"cmp\",\"field\":\"code\",\"cmp\":\"matches\","
                        + "\"value\":\"" + tooLong + "\"}"))
                .isInstanceOf(RecordStoreException.class);
        // AST dựng thẳng (bỏ qua parser) vẫn bị validator chặn.
        assertThat(RowPredicateValidator.validate(
                new RowPredicate.Cmp("code", RowPredicate.CmpOp.MATCHES,
                        tooLong, null), definition(), false))
                .anyMatch(issue -> issue.contains("128"));

        for (String dangerous : List.of("(a+)+$", "(a*)*", "([a-z]+)+$",
                "(a|aa)+$", "(a+)\\1", "a(?=b)", "(?<=a)b", "a++",
                "(a+){2}", "(?:a+)+", "\\bOUC", "[[:alpha:]]+")) {
            RowPredicate predicate = new RowPredicate.Cmp("code",
                    RowPredicate.CmpOp.MATCHES, dangerous, null);
            assertThat(RowPredicateValidator.validate(predicate,
                    definition(), false))
                    .as("pattern %s phải bị chặn", dangerous)
                    .isNotEmpty();
        }
    }

    @Test
    void nullAndNotFailClosed() {
        RowPredicate notContains = parse("""
                {"op":"not","args":[
                  {"op":"cmp","field":"code","cmp":"contains",
                   "value":"OUC"}]}""");
        // Thiếu trường: NOT không mở hàng.
        assertThat(eval(notContains, Map.of())).isFalse();
        Map<String, Object> nullCode = new HashMap<>();
        nullCode.put("code", null);
        assertThat(eval(notContains, nullCode)).isFalse();
        assertThat(eval(notContains, Map.of("code", "XYZ"))).isTrue();
        assertThat(eval(notContains, Map.of("code", "xOUCy"))).isFalse();
        var compiled = RowPredicateSqlCompiler.compile(notContains,
                definition(), "r", Map.of());
        assertThat(compiled.sql()).isEqualTo(
                "COALESCE((NOT (r.data->>'code' LIKE ? ESCAPE '\\')),"
                        + " FALSE)");

        RowPredicate notMatches = parse("""
                {"op":"not","args":[
                  {"op":"cmp","field":"id","cmp":"matches",
                   "value":"^OUC-"}]}""");
        assertThat(eval(notMatches, Map.of())).isFalse();
        assertThat(eval(notMatches, Map.of("id", "XYZ-1"))).isTrue();
    }

    @Test
    void textOnlySensitiveAndSubjectAttr() {
        // Trường số không nhận cmp chuỗi.
        assertThat(RowPredicateValidator.validate(parse("""
                {"op":"cmp","field":"amount","cmp":"contains",
                 "value":"1"}"""), definition(), false))
                .anyMatch(issue -> issue.contains("chuỗi"));
        assertThat(RowPredicateValidator.validate(parse("""
                {"op":"cmp","field":"amount","cmp":"matches",
                 "value":"^1"}"""), definition(), false))
                .anyMatch(issue -> issue.contains("chuỗi"));
        // Hằng không phải chuỗi.
        assertThat(RowPredicateValidator.validate(parse("""
                {"op":"cmp","field":"code","cmp":"startsWith",
                 "value":123}"""), definition(), false)).isNotEmpty();
        // Hằng rỗng bị chặn (startsWith "" mở mọi hàng).
        assertThat(RowPredicateValidator.validate(parse("""
                {"op":"cmp","field":"code","cmp":"startsWith",
                 "value":""}"""), definition(), false)).isNotEmpty();

        // Sensitive/taint: cấm khi search/export như cmp cũ.
        RowPredicate secret = parse("""
                {"op":"cmp","field":"secret","cmp":"startsWith",
                 "value":"S-"}""");
        assertThat(RowPredicateValidator.validate(secret, definition(),
                true)).anyMatch(issue -> issue.contains("nhạy cảm"));
        assertThat(RowPredicateValidator.validate(secret, definition(),
                false)).isEmpty();

        // subjectAttr allowlist + tập groups chỉ dùng với in.
        assertThat(RowPredicateValidator.validate(parse("""
                {"op":"cmp","field":"code","cmp":"startsWith",
                 "subjectAttr":"shoeSize"}"""), definition(), false))
                .anyMatch(issue -> issue.contains("allowlist"));
        assertThat(RowPredicateValidator.validate(parse("""
                {"op":"cmp","field":"code","cmp":"startsWith",
                 "subjectAttr":"groups"}"""), definition(), false))
                .anyMatch(issue -> issue.contains("chỉ dùng với in"));
        assertThat(RowPredicateValidator.validate(parse("""
                {"op":"cmp","field":"id","cmp":"startsWith",
                 "subjectAttr":"groups"}"""), definition(), false))
                .anyMatch(issue -> issue.contains("chỉ dùng với in"));

        // subjectAttr vô hướng làm tiền tố: SQL/evaluator cùng param.
        RowPredicate byOrg = parse("""
                {"op":"cmp","field":"code","cmp":"startsWith",
                 "subjectAttr":"orgUnit"}""");
        assertThat(RowPredicateValidator.validate(byOrg, definition(),
                false)).isEmpty();
        assertThat(eval(byOrg, Map.of("code", "OUC-9"),
                Map.of("orgUnit", "OUC-"))).isTrue();
        var compiled = RowPredicateSqlCompiler.compile(byOrg,
                definition(), "r", Map.of("orgUnit", "OUC-"));
        assertThat(compiled.params()).containsExactly("OUC-%");
        // Thuộc tính vắng: lá đóng FALSE (khớp SQL), nên NOT trên
        // lá đóng cho true kể cả khi hàng thiếu trường — khác null
        // của trường (unknown, NOT vẫn đóng).
        RowPredicate notByOrg = parse("""
                {"op":"not","args":[
                  {"op":"cmp","field":"code","cmp":"startsWith",
                   "subjectAttr":"orgUnit"}]}""");
        assertThat(eval(notByOrg, Map.of(), Map.of())).isTrue();
        assertThat(RowPredicateSqlCompiler.compile(notByOrg,
                definition(), "r", Map.of()).sql())
                .isEqualTo("COALESCE((NOT (FALSE)), FALSE)");
    }

    @Test
    void subjectAttrPatternGuardedAtRuntime() {
        // Pattern regex từ thuộc tính chủ thể không qua validator
        // publish: guard chạy lúc biên dịch/đánh giá, đóng hàng.
        RowPredicate matches = parse("""
                {"op":"cmp","field":"code","cmp":"matches",
                 "subjectAttr":"orgUnit"}""");
        assertThat(eval(matches, Map.of("code", "OUC-9"),
                Map.of("orgUnit", "^OUC-[0-9]+$"))).isTrue();
        assertThat(eval(matches, Map.of("code", "aaaaaaaa"),
                Map.of("orgUnit", "(a+)+$"))).isFalse();
        var compiled = RowPredicateSqlCompiler.compile(matches,
                definition(), "r", Map.of("orgUnit", "(a+)+$"));
        assertThat(compiled.sql()).isEqualTo("FALSE");
        assertThat(compiled.params()).isEmpty();
        // Hằng/pattern từ thuộc tính vượt trần 256 cũng đóng hàng.
        RowPredicate starts = parse("""
                {"op":"cmp","field":"code","cmp":"startsWith",
                 "subjectAttr":"orgUnit"}""");
        assertThat(eval(starts, Map.of("code", "OUC-9"),
                Map.of("orgUnit", "O".repeat(257)))).isFalse();
        assertThat(RowPredicateSqlCompiler.compile(starts, definition(),
                "r", Map.of("orgUnit", "O".repeat(257))).sql())
                .isEqualTo("FALSE");
        var okCompiled = RowPredicateSqlCompiler.compile(matches,
                definition(), "r", Map.of("orgUnit", "^OUC-"));
        assertThat(okCompiled.sql()).contains("r.data->>'code' ~ ?");
        assertThat(okCompiled.params()).containsExactly("^OUC-");
    }

    @Test
    void canonicalRoundTripKeepsCmpNames() {
        Object canonical = CanonicalDataPolicy.canonicalPredicate("""
                {"op":"and","args":[
                  {"op":"cmp","field":"id","cmp":"startsWith",
                   "value":"OUC-"},
                  {"op":"cmp","field":"unit","cmp":"eq","value":"A1"},
                  {"op":"cmp","field":"code","cmp":"matches",
                   "value":"^OUC-"}]}""");
        assertThat(canonical.toString()).contains("startsWith")
                .contains("matches").contains("OUC-");
    }
}
