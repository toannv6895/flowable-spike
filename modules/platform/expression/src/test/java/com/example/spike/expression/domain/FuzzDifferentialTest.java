package com.example.spike.expression.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;

import com.example.spike.expression.api.EvalContext;
import com.example.spike.expression.api.ExpressionException;

/**
 * Fuzz differential hạt giống cố định (cổng E2 phía Java): sinh cây
 * biểu thức có kiểu ngẫu nhiên, oracle tính giá trị ngay lúc sinh bằng
 * BigDecimal độc lập với parser/evaluator, rồi so kết quả chạy qua
 * chuỗi nguồn. Lệch = ca tối thiểu hoá đưa vào corpus. Differential
 * TS↔Java thuộc lát B/F khi evaluator TS v2 xong; test này không thay
 * thế nó.
 */
class FuzzDifferentialTest {

    private static final long SEED = 20261223L;
    private static final int CASES = 12_000;

    private final DefaultExpressionParser parser = new DefaultExpressionParser();
    private final DefaultEvaluator evaluator = new DefaultEvaluator();

    /** Cây sinh: chuỗi nguồn + giá trị oracle (null là null thật). */
    private record Gen(String source, Object value) {
    }

    private static final List<Map<String, Object>> LINES = List.of(
            row("2", "100", true), row("1", "0.1", true),
            row("0", "999", false), row(null, "50", true));

    private static Map<String, Object> row(String qty, String amount,
                                           boolean active) {
        Map<String, Object> row = new HashMap<>();
        row.put("qty", qty == null ? null : new BigDecimal(qty));
        row.put("amount", new BigDecimal(amount));
        row.put("active", active);
        return row;
    }

    private EvalContext context(Random random) {
        Map<String, Object> record = new HashMap<>();
        record.put("a", decimal(random));
        record.put("b", decimal(random));
        record.put("s", pick(random, "Đà Nẵng", "abc", "", "Tiếng Việt", "10"));
        record.put("flag", random.nextBoolean());
        record.put("d", LocalDate.of(2026, 1 + random.nextInt(12),
                1 + random.nextInt(28)));
        if (random.nextInt(5) == 0) {
            record.put("a", null);
        }
        if (random.nextInt(5) == 0) {
            record.put("s", null);
        }
        return new EvalContext(record, Map.of(), "user-fuzz",
                Instant.parse("2026-12-23T17:30:00Z"),
                ZoneId.of("Asia/Ho_Chi_Minh"), Map.of("lines", LINES));
    }

    private BigDecimal decimal(Random random) {
        return new BigDecimal(random.nextInt(20001) - 10000)
                .movePointLeft(random.nextInt(4));
    }

    private <T> T pick(Random random, T... values) {
        return values[random.nextInt(values.length)];
    }

    private BigDecimal norm(BigDecimal value) {
        return value.signum() == 0 ? BigDecimal.ZERO
                : value.stripTrailingZeros();
    }

    private Gen genDecimal(Random random, EvalContext ctx, int depth) {
        int choice = depth <= 0 ? random.nextInt(3) : random.nextInt(10);
        return switch (choice) {
            case 0 -> {
                BigDecimal value = decimal(random);
                yield new Gen(value.toPlainString(), norm(value));
            }
            case 1 -> new Gen("a", ctx.record().get("a"));
            case 2 -> new Gen("b", ctx.record().get("b"));
            case 3, 4, 5 -> {
                Gen left = genDecimal(random, ctx, depth - 1);
                Gen right = genDecimal(random, ctx, depth - 1);
                String op = pick(random, "+", "-", "*", "/", "%");
                Object value = null;
                if (left.value() != null && right.value() != null) {
                    BigDecimal x = (BigDecimal) left.value();
                    BigDecimal y = (BigDecimal) right.value();
                    value = switch (op) {
                        case "+" -> norm(x.add(y));
                        case "-" -> norm(x.subtract(y));
                        case "*" -> norm(x.multiply(y));
                        case "/" -> y.signum() == 0 ? null : norm(x.divide(y,
                                10, RoundingMode.HALF_UP));
                        default -> y.signum() == 0 ? null
                                : norm(x.remainder(y));
                    };
                }
                yield new Gen("(" + left.source() + " " + op + " "
                        + right.source() + ")", value);
            }
            case 6 -> {
                Gen inner = genDecimal(random, ctx, depth - 1);
                int digits = random.nextInt(5) - 1;
                Object value = inner.value() == null ? null : norm(
                        ((BigDecimal) inner.value())
                                .setScale(digits, RoundingMode.HALF_UP));
                yield new Gen("round(" + inner.source() + ", " + digits + ")",
                        value);
            }
            case 7 -> {
                Gen inner = genDecimal(random, ctx, depth - 1);
                Object value = inner.value() == null ? null
                        : norm(((BigDecimal) inner.value()).abs());
                yield new Gen("abs(" + inner.source() + ")", value);
            }
            case 8 -> {
                Gen left = genDecimal(random, ctx, depth - 1);
                Gen right = genDecimal(random, ctx, depth - 1);
                Object value = left.value() != null ? left.value()
                        : right.value();
                yield new Gen("coalesce(" + left.source() + ", "
                        + right.source() + ")", value);
            }
            default -> aggregate(random);
        };
    }

    private Gen aggregate(Random random) {
        String function = pick(random, "sum", "count", "avg", "min", "max");
        boolean filtered = random.nextBoolean();
        String source = function + "(lines.amount"
                + (filtered ? ", qty > 0" : "") + ")";
        List<BigDecimal> values = new ArrayList<>();
        for (Map<String, Object> row : LINES) {
            BigDecimal qty = (BigDecimal) row.get("qty");
            if (filtered && (qty == null || qty.signum() <= 0)) {
                continue;
            }
            values.add((BigDecimal) row.get("amount"));
        }
        Object value = switch (function) {
            case "count" -> BigDecimal.valueOf(values.size());
            case "sum" -> norm(values.stream().reduce(BigDecimal.ZERO,
                    BigDecimal::add));
            case "avg" -> values.isEmpty() ? null : norm(values.stream()
                    .reduce(BigDecimal.ZERO, BigDecimal::add)
                    .divide(BigDecimal.valueOf(values.size()), 10,
                            RoundingMode.HALF_UP));
            case "min" -> values.stream().min(BigDecimal::compareTo)
                    .map(this::norm).orElse(null);
            default -> values.stream().max(BigDecimal::compareTo)
                    .map(this::norm).orElse(null);
        };
        return new Gen(source, value);
    }

    private Gen genBoolean(Random random, EvalContext ctx, int depth) {
        int choice = depth <= 0 ? random.nextInt(2) : random.nextInt(6);
        return switch (choice) {
            case 0 -> new Gen("flag", ctx.record().get("flag"));
            case 1 -> {
                Gen left = genDecimal(random, ctx, depth - 1);
                Gen right = genDecimal(random, ctx, depth - 1);
                String op = pick(random, "==", "!=", "<", "<=", ">", ">=");
                Object value;
                if (op.equals("==") || op.equals("!=")) {
                    boolean equal = left.value() == null
                            ? right.value() == null
                            : right.value() != null
                                    && ((BigDecimal) left.value()).compareTo(
                                            (BigDecimal) right.value()) == 0;
                    value = op.equals("==") ? equal : !equal;
                } else if (left.value() == null || right.value() == null) {
                    value = null;
                } else {
                    int cmp = ((BigDecimal) left.value())
                            .compareTo((BigDecimal) right.value());
                    value = switch (op) {
                        case "<" -> cmp < 0;
                        case "<=" -> cmp <= 0;
                        case ">" -> cmp > 0;
                        default -> cmp >= 0;
                    };
                }
                yield new Gen("(" + left.source() + " " + op + " "
                        + right.source() + ")", value);
            }
            case 2, 3 -> {
                Gen left = genBoolean(random, ctx, depth - 1);
                Gen right = genBoolean(random, ctx, depth - 1);
                boolean and = choice == 2;
                Boolean x = (Boolean) left.value();
                Boolean y = (Boolean) right.value();
                Object value;
                if (and) {
                    value = Boolean.FALSE.equals(x) || Boolean.FALSE.equals(y)
                            ? Boolean.FALSE
                            : (x == null || y == null ? null : Boolean.TRUE);
                } else {
                    value = Boolean.TRUE.equals(x) || Boolean.TRUE.equals(y)
                            ? Boolean.TRUE
                            : (x == null || y == null ? null : Boolean.FALSE);
                }
                yield new Gen("(" + left.source() + (and ? " && " : " || ")
                        + right.source() + ")", value);
            }
            case 4 -> {
                Gen inner = genBoolean(random, ctx, depth - 1);
                Object value = inner.value() == null ? null
                        : !(Boolean) inner.value();
                yield new Gen("!(" + inner.source() + ")", value);
            }
            default -> {
                Object s = ctx.record().get("s");
                String needle = pick(random, "à", "x", "", "Việt");
                Object value = s == null ? null
                        : ((String) s).contains(needle);
                yield new Gen("contains(s, '" + needle + "')", value);
            }
        };
    }

    private Gen genString(Random random, EvalContext ctx, int depth) {
        int choice = depth <= 0 ? 0 : random.nextInt(4);
        return switch (choice) {
            case 0 -> new Gen("s", ctx.record().get("s"));
            case 1 -> {
                Gen inner = genString(random, ctx, depth - 1);
                Object value = inner.value() == null ? null
                        : ((String) inner.value())
                                .toUpperCase(java.util.Locale.ROOT);
                yield new Gen("upper(" + inner.source() + ")", value);
            }
            case 2 -> {
                Gen left = genString(random, ctx, depth - 1);
                Gen right = genString(random, ctx, depth - 1);
                Object value = left.value() == null || right.value() == null
                        ? null : (String) left.value() + right.value();
                yield new Gen("(" + left.source() + " + " + right.source()
                        + ")", value);
            }
            default -> {
                Gen condition = genBoolean(random, ctx, depth - 1);
                Gen whenTrue = genString(random, ctx, depth - 1);
                Gen whenFalse = genString(random, ctx, depth - 1);
                Object value = condition.value() == null ? null
                        : (Boolean) condition.value() ? whenTrue.value()
                                : whenFalse.value();
                yield new Gen("(" + condition.source() + " ? "
                        + whenTrue.source() + " : " + whenFalse.source()
                        + ")", value);
            }
        };
    }

    @Test
    void fuzzDifferentialHatGiongCoDinh() {
        Random random = new Random(SEED);
        List<String> mismatches = new ArrayList<>();
        for (int i = 0; i < CASES; i++) {
            EvalContext ctx = context(random);
            Gen gen = switch (random.nextInt(3)) {
                case 0 -> genDecimal(random, ctx, 4);
                case 1 -> genBoolean(random, ctx, 4);
                default -> genString(random, ctx, 4);
            };
            Object actual;
            try {
                actual = evaluator.evaluate(parser.parse(gen.source()), ctx);
            } catch (RuntimeException e) {
                mismatches.add(gen.source() + " -> ném " + e
                        + ", oracle " + gen.value());
                continue;
            }
            boolean equal = gen.value() == null ? actual == null
                    : gen.value() instanceof BigDecimal expected
                            ? actual instanceof BigDecimal got
                                    && expected.compareTo(got) == 0
                            : gen.value().equals(actual);
            if (!equal) {
                mismatches.add(gen.source() + " -> " + actual
                        + ", oracle " + gen.value());
            }
            if (mismatches.size() >= 10) {
                break;
            }
        }
        if (!mismatches.isEmpty()) {
            fail("Fuzz lệch (seed " + SEED + "):\n"
                    + String.join("\n", mismatches));
        }
    }

    @Test
    void fuzzDotBienParserChiNemLoiBieuThuc() {
        Random random = new Random(SEED + 1);
        String alphabet = "abcxyz0123456789.+-*/%()<>!?:,'\"$&|;= []{}_";
        EvalContext ctx = context(new Random(SEED));
        for (int i = 0; i < 5_000; i++) {
            int length = random.nextInt(60);
            StringBuilder source = new StringBuilder();
            for (int j = 0; j < length; j++) {
                source.append(alphabet.charAt(
                        random.nextInt(alphabet.length())));
            }
            try {
                evaluator.evaluate(parser.parse(source.toString()), ctx);
            } catch (ExpressionException expected) {
                assertThat(expected.errorCode()).isNotBlank();
            }
            // Bất kỳ RuntimeException nào khác sẽ làm test đỏ: parser/
            // evaluator không được rò lỗi nội bộ ra ngoài vocabulary.
        }
    }
}
