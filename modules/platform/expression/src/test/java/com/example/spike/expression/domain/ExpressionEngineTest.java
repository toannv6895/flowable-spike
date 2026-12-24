package com.example.spike.expression.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.example.spike.expression.api.CostLimits;
import com.example.spike.expression.api.ErrorCodes;
import com.example.spike.expression.api.EvalContext;
import com.example.spike.expression.api.ExprType;
import com.example.spike.expression.api.ExpressionException;
import com.example.spike.expression.api.SchemaView;

/**
 * Bất biến ngoài corpus: trần chi phí, đầu vào float bị từ chối,
 * trường vắng mặt khác null tường minh, hash AST canonical, vị trí
 * lỗi parse.
 */
class ExpressionEngineTest {

    private final DefaultExpressionParser parser = new DefaultExpressionParser();
    private final DefaultTypeChecker typeChecker = new DefaultTypeChecker();
    private final DefaultEvaluator evaluator = new DefaultEvaluator();

    private EvalContext context(Map<String, Object> record) {
        return new EvalContext(record, Map.of(), "user-1",
                Instant.parse("2026-12-23T00:00:00Z"),
                ZoneId.of("Asia/Ho_Chi_Minh"), Map.of());
    }

    private Object eval(String source, Map<String, Object> record) {
        return evaluator.evaluate(parser.parse(source), context(record));
    }

    @Test
    void decimalChinhXacVaChuanHoa() {
        assertThat(eval("0.1 + 0.2", Map.of()))
                .isEqualTo(new BigDecimal("0.3"));
        assertThat(eval("1.00 + 2.50", Map.of()))
                .isEqualTo(new BigDecimal("3.5"));
        assertThat(eval("9007199254740993 + 1", Map.of()))
                .isEqualTo(new BigDecimal("9007199254740994"));
    }

    @Test
    void truongVangMatKhacNullTuongMinh() {
        Map<String, Object> record = new java.util.HashMap<>();
        record.put("a", null);
        assertThat(eval("a + 1", record)).isNull();
        assertThatThrownBy(() -> eval("b + 1", record))
                .isInstanceOf(ExpressionException.class)
                .extracting(e -> ((ExpressionException) e).errorCode())
                .isEqualTo(ErrorCodes.UNKNOWN_FIELD);
    }

    @Test
    void floatDauVaoBiTuChoi() {
        assertThatThrownBy(() -> eval("a + 1", Map.of("a", 0.1d)))
                .isInstanceOf(ExpressionException.class)
                .extracting(e -> ((ExpressionException) e).errorCode())
                .isEqualTo(ErrorCodes.EVAL_ERROR);
        assertThat(eval("a + 1", Map.of("a", 2)))
                .isEqualTo(new BigDecimal("3"));
    }

    @Test
    void chuoiSoKhongEpNgam() {
        assertThat(eval("a == 1", Map.of("a", "1"))).isEqualTo(false);
        assertThatThrownBy(() -> eval("a + 1", Map.of("a", "1")))
                .isInstanceOf(ExpressionException.class);
    }

    @Test
    void tranChiPhiParseVaTongHop() {
        assertThatThrownBy(() -> parser.parse("1 + ".repeat(300) + "1"))
                .isInstanceOf(ExpressionException.class)
                .extracting(e -> ((ExpressionException) e).errorCode())
                .isEqualTo(ErrorCodes.COST_LIMIT_EXCEEDED);
        assertThatThrownBy(() -> parser.parse("(".repeat(40) + "1" + ")".repeat(40)))
                .isInstanceOf(ExpressionException.class)
                .extracting(e -> ((ExpressionException) e).errorCode())
                .isEqualTo(ErrorCodes.COST_LIMIT_EXCEEDED);
        assertThatThrownBy(() -> parser.parse("1e101"))
                .isInstanceOf(ExpressionException.class)
                .extracting(e -> ((ExpressionException) e).errorCode())
                .isEqualTo(ErrorCodes.COST_LIMIT_EXCEEDED);

        List<Map<String, Object>> rows = List.of(
                Map.of("amount", new BigDecimal("1")),
                Map.of("amount", new BigDecimal("2")),
                Map.of("amount", new BigDecimal("3")));
        EvalContext ctx = new EvalContext(Map.of(), Map.of(), null, null,
                null, Map.of("lines", rows));
        assertThatThrownBy(() -> evaluator.evaluate(
                parser.parse("sum(lines.amount) + sum(lines.amount)"), ctx,
                new CostLimits(1000, 32, 256, 5)))
                .isInstanceOf(ExpressionException.class)
                .extracting(e -> ((ExpressionException) e).errorCode())
                .isEqualTo(ErrorCodes.COST_LIMIT_EXCEEDED);
    }

    @Test
    void loiParseCoViTri() {
        assertThatThrownBy(() -> parser.parse("a + ;"))
                .isInstanceOf(ExpressionException.class)
                .extracting(e -> ((ExpressionException) e).position())
                .isEqualTo(4);
    }

    @Test
    void hashAstCanonical() {
        String a = AstHash.sha256(parser.parse("amount*1.10 + 2"));
        String b = AstHash.sha256(parser.parse(" amount * 1.1 + 2.0 "));
        String c = AstHash.sha256(parser.parse("amount * 1.1 + 3"));
        assertThat(a).isEqualTo(b).hasSize(64);
        assertThat(a).isNotEqualTo(c);
    }

    @Test
    void typeCheckTheoSchema() {
        SchemaView schema = new SchemaView() {
            @Override
            public Optional<ExprType> fieldType(String field) {
                return Optional.ofNullable(Map.of(
                        "amount", ExprType.DECIMAL,
                        "lines", ExprType.CHILD_COLLECTION).get(field));
            }

            @Override
            public Optional<ExprType> childFieldType(String collection,
                                                     String field) {
                return Optional.ofNullable(Map.of(
                        "amount", ExprType.DECIMAL,
                        "qty", ExprType.DECIMAL).get(field));
            }

            @Override
            public Optional<ExprType> referenceFieldType(String field,
                                                         String targetField) {
                return Optional.empty();
            }
        };
        assertThat(typeChecker.check(
                parser.parse("sum(lines, qty * amount) + amount"), schema))
                .isEqualTo(ExprType.DECIMAL);
        assertThatThrownBy(() -> typeChecker.check(
                parser.parse("sum(lines, qty * unknown)"), schema))
                .isInstanceOf(ExpressionException.class)
                .extracting(e -> ((ExpressionException) e).errorCode())
                .isEqualTo(ErrorCodes.UNKNOWN_FIELD);
    }

    @Test
    void ngayVaMuiGio() {
        assertThat(eval("addDays(d, 1)", Map.of("d", LocalDate.of(2024, 2, 28))))
                .isEqualTo(LocalDate.of(2024, 2, 29));
        assertThat(eval("dateOf($now, 'Asia/Ho_Chi_Minh')", Map.of()))
                .isEqualTo(LocalDate.of(2026, 12, 23));
    }
}
