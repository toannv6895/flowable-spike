package com.example.spike.recordmodel.application;

import static com.example.spike.recordmodel.application.RecordModelTestFixtures.definition;
import static com.example.spike.recordmodel.application.RecordModelTestFixtures.dictionary;
import static com.example.spike.recordmodel.application.RecordModelTestFixtures.field;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.expression.api.ErrorCodes;
import com.example.spike.expression.api.ExprType;
import com.example.spike.expression.api.ExpressionAst;
import com.example.spike.expression.api.ExpressionException;
import com.example.spike.expression.api.ExpressionParser;
import com.example.spike.expression.api.TypeChecker;
import com.example.spike.recordmodel.api.DefinitionIssue;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import org.junit.jupiter.api.Test;

class RecordDefinitionValidatorTest {

    /**
     * Parser giả lập hợp đồng lát A: đủ để validator lấy tham chiếu
     * trường; cú pháp thật do corpus biểu thức kiểm chứng.
     */
    private final ExpressionParser parser = (source, limits) -> {
        if (source.contains("BAD")) {
            throw new ExpressionException(ErrorCodes.PARSE_ERROR,
                    "cú pháp sai", 0);
        }
        if (source.startsWith("sum(")) {
            return new ExpressionAst.Aggregate(1, "sum", "lines",
                    new ExpressionAst.FieldRef(1, List.of("amount")), null);
        }
        List<List<String>> refs = new ArrayList<>();
        Matcher matcher = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)?")
                .matcher(source);
        while (matcher.find()) {
            String token = matcher.group();
            if (!token.equals("true") && !token.equals("false")) {
                refs.add(List.of(token.split("\\.")));
            }
        }
        ExpressionAst ast = new ExpressionAst.Literal(1, ExprType.DECIMAL, "0");
        for (List<String> ref : refs) {
            ast = new ExpressionAst.Binary(1, ExpressionAst.BinaryOp.ADD, ast,
                    new ExpressionAst.FieldRef(1, ref));
        }
        return ast;
    };

    private final TypeChecker checker = (ast, schema) -> {
        if (ast instanceof ExpressionAst.Aggregate) {
            return ExprType.DECIMAL;
        }
        List<List<String>> refs = RecordDefinitionValidator.fieldRefs(ast);
        if (refs.isEmpty()) {
            return ExprType.DECIMAL;
        }
        List<String> first = refs.get(0);
        if (first.size() > 1) {
            return schema.referenceFieldType(first.get(0), first.get(1))
                    .orElse(ExprType.UNKNOWN);
        }
        return schema.fieldType(first.get(0)).orElse(ExprType.UNKNOWN);
    };

    private RecordDefinitionValidator validator() {
        return new RecordDefinitionValidator(parser, checker, key -> {
            String typeKey = key.substring(key.indexOf('\n') + 1);
            if (typeKey.equals("customer")) {
                return Optional.of(definition("customer",
                        field("name", "string").required().build(),
                        field("creditLimit", "decimal").build()));
            }
            if (typeKey.equals("order-line")) {
                return Optional.of(definition("order-line",
                        field("amount", "decimal").required().build()));
            }
            return Optional.empty();
        });
    }

    private List<DefinitionIssue> errors(RecordTypeDefinition definition) {
        return validator().validate(definition, dictionary()).stream()
                .filter(i -> i.severity() == DefinitionIssue.Severity.ERROR)
                .toList();
    }

    @Test
    void validDefinitionHasNoErrors() {
        RecordTypeDefinition def = definition("order",
                field("code", "string").required().unique().searchable().build(),
                field("total", "decimal").aggregatable().computedExpr("sum(lines.amount)").build(),
                field("customer", null).reference("customer").indexed().build(),
                field("lines", null).child("order-line", "amount").build(),
                field("state", "Status").defaultExpr("'NEW'").build());
        assertEquals(List.of(), errors(def));
    }

    @Test
    void systemFieldDuplicateAndUnknownTypeAreErrors() {
        List<DefinitionIssue> issues = errors(definition("order",
                field("status", "string").build(),
                field("code", "string").build(),
                field("code", "string").build(),
                field("mystery", "NoSuchType").build()));
        assertEquals(3, issues.size());
    }

    @Test
    void budgetsAreEnforcedWithNumbers() {
        List<FieldDef> many = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            many.add(field("f" + i, "string").indexed().build());
        }
        List<DefinitionIssue> indexed = errors(new RecordTypeDefinition(
                "tenant-a", "order", 0, RecordTypeDefinition.DefinitionStatus.DRAFT,
                "dict", many, List.of("sales"), "ACTIVE", null, java.util.Map.of()));
        assertTrue(indexed.stream().anyMatch(i -> i.message().contains("9 trường indexed")));

        List<FieldDef> slots = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            slots.add(field("u" + i, "string").unique().build());
        }
        List<DefinitionIssue> slotIssues = errors(new RecordTypeDefinition(
                "tenant-a", "order", 0, RecordTypeDefinition.DefinitionStatus.DRAFT,
                "dict", slots, List.of("sales"), "ACTIVE", null, java.util.Map.of()));
        assertTrue(slotIssues.stream()
                .anyMatch(i -> i.errorCode().equals("RECORD_PROMOTION_SLOT_EXCEEDED")));
    }

    @Test
    void flagCombinationsAreRejected() {
        List<DefinitionIssue> issues = errors(definition("order",
                field("name", "string").aggregatable().build(),
                field("amount", "decimal").searchable().build(),
                field("salary", "decimal").sensitive().projectable().build(),
                field("note", "string").sensitive().searchable().build(),
                field("total", "decimal").required().computedExpr("amount").build(),
                field("amount2", "decimal").build()));
        // note sensitive+searchable nay chỉ warning (CRM lát B:
        // tìm theo quyền), 4 lỗi còn lại vẫn chặn.
        assertTrue(issues.size() >= 4, issues.toString());
        assertTrue(issues.stream().noneMatch(
                i -> "note".equals(i.field())), issues.toString());
    }

    @Test
    void sensitiveSearchableAndAggregatableAreWarningsNotErrors() {
        // CRM: phone/email sensitive+searchable, amount
        // sensitive+aggregatable khai được; projectable vẫn lỗi.
        var def = definition("customer",
                field("phone", "string").sensitive().searchable().build(),
                field("email", "string").sensitive().searchable().build(),
                field("amount", "decimal").sensitive().aggregatable()
                        .build());
        assertEquals(List.of(), errors(def), errors(def).toString());
        assertTrue(validator().validate(def, dictionary()).stream().anyMatch(
                i -> i.severity() == DefinitionIssue.Severity.WARNING
                        && "phone".equals(i.field())));
    }

    @Test
    void computedTaintedBySensitiveCannotBeProjectable() {
        // QA GĐ4 F9: salaryBand suy diễn từ salary sensitive.
        List<DefinitionIssue> issues = errors(definition("employee",
                field("salary", "decimal").sensitive().build(),
                field("salaryBand", "decimal").projectable()
                        .computedExpr("salary / 1000").build(),
                field("bandLabel", "string").projectable()
                        .computedExpr("salaryBand").build()));
        assertTrue(issues.stream().anyMatch(
                i -> i.message().contains("taint")), issues.toString());
    }

    @Test
    void computedThroughReferenceCannotBeIndexed() {
        List<DefinitionIssue> issues = errors(definition("order",
                field("customer", null).reference("customer").build(),
                field("limit", "decimal").indexed()
                        .computedExpr("customer.creditLimit").build()));
        assertTrue(issues.stream().anyMatch(
                i -> i.message().contains("qua reference một cấp")));
    }

    @Test
    void missingReferenceTargetAndSelfChildAreErrors() {
        List<DefinitionIssue> issues = errors(definition("order",
                field("partner", null).reference("partner").build(),
                field("children", null).child("order", null).build()));
        assertEquals(2, issues.size());
    }

    @Test
    void expressionRulesNewVersusLegacyAndMissingEngine() {
        // Biểu thức mới sai kiểu: chặn.
        assertTrue(errors(definition("order",
                field("name", "string").build(),
                field("total", "decimal").computedExpr("name").build()))
                .stream().anyMatch(i -> i.errorCode()
                        .equals("RECORD_EXPRESSION_TYPE_ERROR")));
        // Legacy sai kiểu: cảnh báo, không lỗi.
        List<DefinitionIssue> legacy = validator().validate(definition("order",
                field("name", "string").build(),
                field("total", "decimal").computedLegacy("name").build()), dictionary());
        assertTrue(legacy.stream().noneMatch(
                i -> i.severity() == DefinitionIssue.Severity.ERROR));
        assertTrue(legacy.stream().anyMatch(
                i -> i.severity() == DefinitionIssue.Severity.WARNING
                        && i.message().contains("legacy")));
        // Chưa có máy biểu thức: biểu thức mới bị chặn fail-closed.
        RecordDefinitionValidator noEngine =
                RecordDefinitionValidator.withoutExpressionEngine();
        List<DefinitionIssue> blocked = noEngine.validate(definition("order",
                field("amount", "decimal").build(),
                field("total", "decimal").computedExpr("amount").build()), dictionary());
        assertTrue(blocked.stream().anyMatch(
                i -> i.severity() == DefinitionIssue.Severity.ERROR
                        && i.message().contains("chưa type-check được")));
    }

    @Test
    void computedCycleAndSelfReferenceAreErrors() {
        List<DefinitionIssue> cycle = errors(definition("order",
                field("a", "decimal").computedExpr("b").build(),
                field("b", "decimal").computedExpr("a").build()));
        assertTrue(cycle.stream().anyMatch(i -> i.message().contains("chu trình")));
        List<DefinitionIssue> self = errors(definition("order",
                field("a", "decimal").computedExpr("a").build()));
        assertTrue(self.stream().anyMatch(
                i -> i.message().contains("tham chiếu chính")));
    }

    @Test
    void constraintsAreValidated() {
        List<DefinitionIssue> issues = errors(definition("order",
                field("code", "string").pattern("[unclosed").build(),
                field("amount", "decimal").min("10").max("5").build(),
                field("due", "date").min("23/12/2026").build()));
        assertEquals(3, issues.size());
    }
}
