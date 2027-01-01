package com.example.spike.search.application;

import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.expression.api.CostLimits;
import com.example.spike.expression.api.EvalContext;
import com.example.spike.expression.api.ExprType;
import com.example.spike.expression.api.ExpressionAst;
import com.example.spike.expression.api.ExpressionException;
import com.example.spike.expression.api.SchemaView;
import com.example.spike.expression.api.Evaluator;
import com.example.spike.expression.api.ExpressionParser;
import com.example.spike.expression.api.TypeChecker;
import org.springframework.stereotype.Component;

/**
 * Spring bean over the expression module's api contracts only
 * (expression is API_ONLY in the architecture ratchet; importing
 * its application engine would be a hard violation). The single
 * expression bean implements all three contracts.
 *
 * <p>Transform expressions (B4, D5): the project expression AST
 * with a single binding, {@code value}. Aggregates and context
 * refs ({@code $record}, {@code $now}, ...) are rejected at deploy
 * time; the only field reference allowed is {@code value} itself.
 * Docs JUEL such as {@code ${value.toUpperCase()}} is unwrapped,
 * then the method call is rejected with a hint towards the closed
 * function catalog ({@code upper(value)}) [own-decision, security].
 * Evaluation errors raise {@link EvalException}; the indexing
 * engine (B3) turns them into warnings and never fails indexing.
 */
@Component
public class ExtractorTransform {

    /** Tight governor: one scalar in, one scalar out. */
    public static final CostLimits LIMITS =
            new CostLimits(500, 16, 128, 0);
    public static final String VALUE_BINDING = "value";
    private static final int CACHE_MAX_ENTRIES = 256;
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private static final Pattern METHOD_CALL = Pattern.compile(
            "([A-Za-z_][A-Za-z0-9_]*)\\s*\\.\\s*"
                    + "([A-Za-z_][A-Za-z0-9_]*)\\s*\\(");
    private static final Map<String, String> METHOD_HINTS = Map.of(
            "toUpperCase", "upper(value)",
            "toLowerCase", "lower(value)",
            "trim", "trim(value)",
            "length", "len(value)");

    private final ExpressionParser parser;
    private final TypeChecker typeChecker;
    private final Evaluator evaluator;
    private final ConcurrentHashMap<String, ExpressionAst> cache =
            new ConcurrentHashMap<>();

    /** value is the only known field, of unknown (dynamic) type. */
    private static final SchemaView SCHEMA = new SchemaView() {
        @Override
        public Optional<ExprType> fieldType(String field) {
            return VALUE_BINDING.equals(field)
                    ? Optional.of(ExprType.UNKNOWN) : Optional.empty();
        }

        @Override
        public Optional<ExprType> childFieldType(String collection,
                                                 String field) {
            return Optional.empty();
        }

        @Override
        public Optional<ExprType> referenceFieldType(String field,
                                                     String target) {
            return Optional.empty();
        }
    };

    public ExtractorTransform(ExpressionParser parser,
                              TypeChecker typeChecker,
                              Evaluator evaluator) {
        this.parser = parser;
        this.typeChecker = typeChecker;
        this.evaluator = evaluator;
    }

    /** Runtime evaluation failure; caller records a warning. */
    public static class EvalException extends RuntimeException {
        public EvalException(String message) {
            super(message);
        }
    }

    /**
     * Deploy-time validation: unwrap {@code ${...}}, reject method
     * calls with a hint, parse + type-check under {@link #LIMITS},
     * reject aggregate/context/other-field references. Returns the
     * normalized expression source.
     */
    public String validate(String expression) {
        compile(expression);
        return normalize(expression);
    }

    /**
     * Evaluate against one extracted scalar. Result is BigDecimal,
     * String, Boolean, LocalDate, Instant or null (expression
     * engine contract); type coercion to the declared field type is
     * the engine's job (B3).
     */
    public Object apply(String expression, Object value) {
        ExpressionAst ast = compile(expression);
        Map<String, Object> record = new LinkedHashMap<>();
        record.put(VALUE_BINDING, value);
        EvalContext context = new EvalContext(record, Map.of(), null,
                Instant.now(), ZONE, Map.of());
        try {
            return evaluator.evaluate(ast, context, LIMITS);
        } catch (ExpressionException e) {
            throw new EvalException(e.getMessage());
        }
    }

    static String normalize(String expression) {
        if (expression == null) {
            throw new ExtractorDefinitionException(
                    "transformExpression is required");
        }
        String trimmed = expression.trim();
        if (trimmed.startsWith("${") && trimmed.endsWith("}")
                && trimmed.length() > 3) {
            trimmed = trimmed.substring(2, trimmed.length() - 1)
                    .trim();
        }
        if (trimmed.isEmpty()) {
            throw new ExtractorDefinitionException(
                    "transformExpression must not be blank");
        }
        return trimmed;
    }

    private ExpressionAst compile(String expression) {
        String source = normalize(expression);
        ExpressionAst cached = cache.get(source);
        if (cached != null) {
            return cached;
        }
        rejectMethodCall(source);
        ExpressionAst ast;
        try {
            ast = parser.parse(source, LIMITS);
            requireAllowed(ast);
            typeChecker.check(ast, SCHEMA);
        } catch (ExpressionException e) {
            throw new ExtractorDefinitionException(
                    "transformExpression '" + source + "': "
                            + e.getMessage());
        }
        // Bounded cache: a full clear beats an unbounded map keyed
        // by designer input; recompiling is cheap and rare.
        if (cache.size() >= CACHE_MAX_ENTRIES) {
            cache.clear();
        }
        cache.putIfAbsent(source, ast);
        return ast;
    }

    private static void rejectMethodCall(String source) {
        Matcher matcher = METHOD_CALL.matcher(source);
        if (!matcher.find()) {
            return;
        }
        String hint = METHOD_HINTS.get(matcher.group(2));
        throw new ExtractorDefinitionException(
                "transformExpression '" + source + "': method calls "
                        + "are not supported; use the function catalog"
                        + (hint != null ? ", e.g. " + hint
                                : " (upper/lower/trim/len/coalesce/"
                                        + "...)"));
    }

    private static void requireAllowed(ExpressionAst ast) {
        switch (ast) {
            case ExpressionAst.Literal ignored -> {
            }
            case ExpressionAst.FieldRef ref -> {
                if (!ref.path().equals(List.of(VALUE_BINDING))) {
                    throw new ExtractorDefinitionException(
                            "transformExpression may only reference '"
                                    + VALUE_BINDING + "', not '"
                                    + String.join(".", ref.path())
                                    + "'");
                }
            }
            case ExpressionAst.ContextRef ref ->
                    throw new ExtractorDefinitionException(
                            "transformExpression may not use context "
                                    + "reference '" + ref.name() + "'");
            case ExpressionAst.Aggregate aggregate ->
                    throw new ExtractorDefinitionException(
                            "transformExpression may not use aggregate '"
                                    + aggregate.function() + "'");
            case ExpressionAst.Unary unary ->
                    requireAllowed(unary.operand());
            case ExpressionAst.Binary binary -> {
                requireAllowed(binary.left());
                requireAllowed(binary.right());
            }
            case ExpressionAst.Conditional conditional -> {
                requireAllowed(conditional.condition());
                requireAllowed(conditional.whenTrue());
                requireAllowed(conditional.whenFalse());
            }
            case ExpressionAst.Call call -> {
                for (ExpressionAst arg : call.args()) {
                    requireAllowed(arg);
                }
            }
        }
    }
}
