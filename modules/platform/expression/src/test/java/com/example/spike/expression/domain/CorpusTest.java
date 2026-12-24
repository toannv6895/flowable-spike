package com.example.spike.expression.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.example.spike.expression.api.EvalContext;
import com.example.spike.expression.api.ExprType;
import com.example.spike.expression.api.ExpressionAst;
import com.example.spike.expression.api.ExpressionException;
import com.example.spike.expression.api.SchemaView;
import com.example.spike.expression.support.Json;

/**
 * Corpus hợp đồng {@code contracts/expression/corpus.json} là một
 * nguồn sự thật Java+TS: runner này chạy mọi ca qua parser +
 * type-checker (khi ca có schema) + evaluator BigDecimal và so cả mã
 * lỗi. Ca lệch in id + biểu thức + kỳ vọng/thực tế để tối thiểu hoá
 * vào corpus vĩnh viễn (cổng E2).
 */
class CorpusTest {

    private final DefaultExpressionParser parser = new DefaultExpressionParser();
    private final DefaultTypeChecker typeChecker = new DefaultTypeChecker();
    private final DefaultEvaluator evaluator = new DefaultEvaluator();

    @Test
    void corpusChayDungToanBo() throws Exception {
        Path corpus = corpusPath();
        Map<String, Object> root = Json.object(
                Json.parse(Files.readString(corpus)));
        List<Object> cases = Json.array(root.get("cases"));
        assertThat(cases.size()).isGreaterThanOrEqualTo(500);

        List<String> failures = new ArrayList<>();
        for (Object raw : cases) {
            Map<String, Object> testCase = Json.object(raw);
            String id = (String) testCase.get("id");
            try {
                runCase(testCase);
            } catch (AssertionError | RuntimeException e) {
                failures.add(id + " [" + testCase.get("custom") + "]: "
                        + e.getMessage());
            }
        }
        if (!failures.isEmpty()) {
            fail("Corpus lệch " + failures.size() + "/" + cases.size()
                    + " ca:\n" + String.join("\n", failures));
        }
    }

    private Path corpusPath() {
        // Surefire chạy với working dir = module; IDE có thể ở gốc cây.
        List<Path> candidates = List.of(
                Path.of("../../../contracts/expression/corpus.json"),
                Path.of("contracts/expression/corpus.json"),
                Path.of("modules/platform/expression/../../../contracts"
                        + "/expression/corpus.json"));
        return candidates.stream().filter(Files::exists).findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "Không tìm thấy contracts/expression/corpus.json từ "
                                + Path.of("").toAbsolutePath()));
    }

    private void runCase(Map<String, Object> testCase) {
        String source = (String) testCase.get("custom");
        Map<String, Object> expected = Json.object(testCase.get("expected"));
        String expectedType = (String) expected.get("t");
        SchemaView schema = testCase.containsKey("schema")
                ? schemaView(Json.object(testCase.get("schema"))) : null;
        try {
            ExpressionAst ast = parser.parse(source);
            if (schema != null) {
                ExprType checked = typeChecker.check(ast, schema);
                if (expectedType.equals("type")) {
                    assertThat(checked.name()).isEqualTo(expected.get("v"));
                    return;
                }
                if (expectedType.equals("error")) {
                    fail("kỳ vọng lỗi " + expected.get("code")
                            + " nhưng type-check qua: " + checked);
                }
            } else if (expectedType.equals("type")) {
                fail("ca type phải có schema");
            }
            Object result = evaluator.evaluate(ast,
                    evalContext(Json.object(testCase.get("scope"))));
            if (expectedType.equals("error")) {
                fail("kỳ vọng lỗi " + expected.get("code")
                        + " nhưng ra " + result);
            }
            assertResult(expected, result);
        } catch (ExpressionException e) {
            if (!expectedType.equals("error")) {
                throw new AssertionError("kỳ vọng " + expected
                        + " nhưng ném " + e.errorCode() + ": " + e.getMessage());
            }
            if (expected.containsKey("code")) {
                assertThat(e.errorCode()).isEqualTo(expected.get("code"));
            }
        }
    }

    private void assertResult(Map<String, Object> expected, Object result) {
        switch ((String) expected.get("t")) {
            case "dec" -> {
                assertThat(result).isInstanceOf(BigDecimal.class);
                assertThat(((BigDecimal) result).compareTo(
                        new BigDecimal((String) expected.get("v")))).isZero();
                // Chuẩn hoá scale: 1.00 phải ra "1", không "1.00".
                assertThat(((BigDecimal) result).toPlainString())
                        .isEqualTo(expected.get("v"));
            }
            case "str" -> assertThat(result).isEqualTo(expected.get("v"));
            case "bool" -> assertThat(result).isEqualTo(expected.get("v"));
            case "null" -> assertThat(result).isNull();
            case "date" -> assertThat(result)
                    .isEqualTo(LocalDate.parse((String) expected.get("v")));
            case "datetime" -> assertThat(result)
                    .isEqualTo(Instant.parse((String) expected.get("v")));
            default -> fail("expected.t không rõ: " + expected.get("t"));
        }
    }

    /** Scope corpus -> EvalContext: $dec/$date/$ts, list = tập con. */
    private EvalContext evalContext(Map<String, Object> scope) {
        Map<String, Object> record = new LinkedHashMap<>();
        Map<String, Object> input = new LinkedHashMap<>();
        Map<String, List<Map<String, Object>>> children = new LinkedHashMap<>();
        String currentUser = null;
        Instant now = null;
        for (Map.Entry<String, Object> entry : scope.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            switch (key) {
                case "$record" -> record.putAll(decodeMap(Json.object(value)));
                case "$input" -> input.putAll(decodeMap(Json.object(value)));
                case "$currentUser" -> currentUser = (String) value;
                case "$now" -> now = (Instant) decode(value);
                default -> {
                    if (value instanceof List) {
                        children.put(key, decodeRows(Json.array(value)));
                        record.put(key, decode(value));
                    } else {
                        record.put(key, decode(value));
                    }
                }
            }
        }
        return new EvalContext(record, input, currentUser, now,
                ZoneId.of("Asia/Ho_Chi_Minh"), children);
    }

    private Map<String, Object> decodeMap(Map<String, Object> map) {
        Map<String, Object> decoded = new LinkedHashMap<>();
        map.forEach((key, value) -> decoded.put(key, decode(value)));
        return decoded;
    }

    private List<Map<String, Object>> decodeRows(List<Object> rows) {
        List<Map<String, Object>> decoded = new ArrayList<>();
        for (Object row : rows) {
            decoded.add(decodeMap(Json.object(row)));
        }
        return decoded;
    }

    private Object decode(Object value) {
        if (value instanceof Map) {
            Map<String, Object> map = Json.object(value);
            if (map.containsKey("$dec")) {
                return new BigDecimal((String) map.get("$dec"));
            }
            if (map.containsKey("$date")) {
                return LocalDate.parse((String) map.get("$date"));
            }
            if (map.containsKey("$ts")) {
                return Instant.parse((String) map.get("$ts"));
            }
            return decodeMap(map);
        }
        if (value instanceof List) {
            List<Object> decoded = new ArrayList<>();
            for (Object item : Json.array(value)) {
                decoded.add(decode(item));
            }
            return decoded;
        }
        return value;
    }

    private SchemaView schemaView(Map<String, Object> schema) {
        Map<String, ExprType> fields = typeMap(schema.get("fields"));
        Map<String, Map<String, ExprType>> child = nestedTypeMap(schema.get("child"));
        Map<String, Map<String, ExprType>> reference =
                nestedTypeMap(schema.get("reference"));
        return new SchemaView() {
            @Override
            public Optional<ExprType> fieldType(String field) {
                return Optional.ofNullable(fields.get(field));
            }

            @Override
            public Optional<ExprType> childFieldType(String collection,
                                                     String field) {
                return Optional.ofNullable(
                        child.getOrDefault(collection, Map.of()).get(field));
            }

            @Override
            public Optional<ExprType> referenceFieldType(String field,
                                                         String targetField) {
                return Optional.ofNullable(
                        reference.getOrDefault(field, Map.of()).get(targetField));
            }
        };
    }

    private Map<String, ExprType> typeMap(Object raw) {
        Map<String, ExprType> types = new LinkedHashMap<>();
        if (raw != null) {
            Json.object(raw).forEach((key, value) ->
                    types.put(key, ExprType.valueOf((String) value)));
        }
        return types;
    }

    private Map<String, Map<String, ExprType>> nestedTypeMap(Object raw) {
        Map<String, Map<String, ExprType>> nested = new LinkedHashMap<>();
        if (raw != null) {
            Json.object(raw).forEach((key, value) ->
                    nested.put(key, typeMap(value)));
        }
        return nested;
    }
}
