package com.example.spike.recordmodel.application;

import static com.example.spike.recordmodel.application.RecordModelTestFixtures.definition;
import static com.example.spike.recordmodel.application.RecordModelTestFixtures.dictionary;
import static com.example.spike.recordmodel.application.RecordModelTestFixtures.field;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import com.example.spike.expression.api.ExprType;
import com.example.spike.expression.api.ExpressionAst;
import com.example.spike.recordmodel.api.DefinitionIssue;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.api.StateTransition;
import com.example.spike.recordmodel.domain.CanonicalDefinition;
import org.junit.jupiter.api.Test;

/** Máy trạng thái GĐ2 lát 1: validator + canonical hash. */
class StateTransitionTest {

    private final RecordDefinitionValidator validator =
            new RecordDefinitionValidator(
                    (source, limits) -> new ExpressionAst.Literal(
                            1, ExprType.BOOLEAN, "true"),
                    (ast, schema) -> ExprType.BOOLEAN,
                    key -> java.util.Optional.empty());

    private RecordTypeDefinition withTransitions(
            List<StateTransition> transitions) {
        RecordTypeDefinition base = definition("order",
                field("code", "string").required().build(),
                field("total", "decimal").build());
        return new RecordTypeDefinition(base.tenantId(), base.typeKey(),
                base.version(), base.status(), base.dictionaryKey(),
                base.safeFields(), base.safeAllowedGroups(), "DRAFT",
                null, base.safeLabels(), transitions);
    }

    private long errors(List<DefinitionIssue> issues) {
        return issues.stream()
                .filter(i -> i.severity() == DefinitionIssue.Severity.ERROR)
                .count();
    }

    @Test
    void validTransitionPassesAndChangesHash() {
        RecordTypeDefinition plain = withTransitions(List.of());
        RecordTypeDefinition with = withTransitions(List.of(
                new StateTransition("approve", List.of("DRAFT"), "APPROVED",
                        "total > 0", Map.of("vi", "Duyệt")),
                new StateTransition("cancel", List.of("DRAFT", "APPROVED"),
                        "CANCELLED", null, Map.of())));
        assertEquals(0, errors(validator.validate(with, dictionary())));
        assertNotEquals(CanonicalDefinition.contentHash(plain),
                CanonicalDefinition.contentHash(with));
        // Hash GĐ1 ổn định: không transitions = không khoá transitions.
        assertTrue(!CanonicalDefinition.canonicalJson(plain)
                .contains("transitions"));
        assertEquals("approve", with.transition("approve").name());
    }

    @Test
    void duplicateNameSelfLoopAndBadStatusAreErrors() {
        RecordTypeDefinition bad = withTransitions(List.of(
                new StateTransition("approve", List.of("DRAFT"), "DRAFT",
                        null, Map.of()),
                new StateTransition("approve", List.of(), "APPROVED",
                        null, Map.of()),
                new StateTransition("bad name", List.of("draft-1"),
                        "APPROVED", null, Map.of())));
        List<DefinitionIssue> issues = validator.validate(bad, dictionary());
        assertTrue(errors(issues) >= 4, issues.toString());
    }

    @Test
    void guardUnknownTypeFailsClosedAtPublish() {
        // F-04: UNKNOWN không còn được publish như BOOLEAN.
        RecordDefinitionValidator unknown = new RecordDefinitionValidator(
                (source, limits) -> new ExpressionAst.Literal(
                        1, ExprType.BOOLEAN, "true"),
                (ast, schema) -> ExprType.UNKNOWN,
                key -> java.util.Optional.empty());
        RecordTypeDefinition with = withTransitions(List.of(
                new StateTransition("approve", List.of("DRAFT"), "APPROVED",
                        "customer.tier = 'gold'", Map.of())));
        assertTrue(errors(unknown.validate(with, dictionary())) >= 1);
    }

    @Test
    void callerGroupsValidatedAndHashedOnlyWhenDeclared() {
        RecordTypeDefinition bad = withTransitions(List.of(
                new StateTransition("approve", List.of("DRAFT"), "APPROVED",
                        null, Map.of(), List.of("approver", " ", "approver"))));
        assertTrue(errors(validator.validate(bad, dictionary())) >= 2);
        RecordTypeDefinition plain = withTransitions(List.of(
                new StateTransition("approve", List.of("DRAFT"), "APPROVED",
                        null, Map.of())));
        RecordTypeDefinition grouped = withTransitions(List.of(
                new StateTransition("approve", List.of("DRAFT"), "APPROVED",
                        null, Map.of(), List.of("approver"))));
        assertEquals(0, errors(validator.validate(grouped, dictionary())));
        assertNotEquals(CanonicalDefinition.contentHash(plain),
                CanonicalDefinition.contentHash(grouped));
        assertTrue(!CanonicalDefinition.canonicalJson(plain)
                .contains("callerGroups"));
    }

    @Test
    void guardWithoutEngineFailsClosed() {
        RecordTypeDefinition with = withTransitions(List.of(
                new StateTransition("approve", List.of("DRAFT"), "APPROVED",
                        "total > 0", Map.of())));
        List<DefinitionIssue> issues = RecordDefinitionValidator
                .withoutExpressionEngine().validate(with, dictionary());
        assertTrue(errors(issues) >= 1, issues.toString());
    }
}
