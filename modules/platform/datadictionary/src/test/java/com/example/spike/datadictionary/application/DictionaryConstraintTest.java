package com.example.spike.datadictionary.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.datadictionary.api.DataDictionaryException;
import com.example.spike.datadictionary.api.DictionaryFieldTaint;
import com.example.spike.datadictionary.api.TypeKinds;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** Q2 B2: dictionary constraints enforced at definition + value level. */
class DictionaryConstraintTest {

    private final DictionaryDefinitionValidator definitionValidator =
            new DictionaryDefinitionValidator();
    private final ValueValidator valueValidator = new ValueValidator();
    private final ObjectMapper mapper = new ObjectMapper();

    private DataDictionaryDefinition.FieldDef field(
            String name, String type, Boolean unique, Boolean indexed,
            Boolean searchable, String computed, String min, String max,
            String onDelete) {
        return new DataDictionaryDefinition.FieldDef(name, type, false, null,
                Map.of(), 1, null, unique, indexed, searchable, null, null,
                computed, min, max, onDelete, null);
    }

    private DataDictionaryDefinition dictionary(
            DataDictionaryDefinition.FieldDef... fields) {
        return new DataDictionaryDefinition("dict", "Dict", "t1", 1,
                List.of(new DataDictionaryDefinition.TypeDef("Order",
                        TypeKinds.OBJECT, List.of(fields), null, null,
                        Map.of())));
    }

    @Test
    void validConstraintsPass() {
        definitionValidator.validate(dictionary(
                field("code", "string", true, true, true, null, null, null,
                        null),
                field("amount", "decimal", null, true, null, null, "0",
                        "1000", null),
                field("total", "decimal", null, null, null, "amount * 2",
                        null, null, null),
                field("customerId", "string", null, null, null, null, null,
                        null, "RESTRICT")));
    }

    @Test
    void minAboveMaxRejected() {
        assertThatThrownBy(() -> definitionValidator.validate(dictionary(
                field("amount", "decimal", null, null, null, null, "10",
                        "5", null))))
                .isInstanceOf(DataDictionaryException.class)
                .hasMessageContaining("minValue exceeds maxValue");
    }

    @Test
    void unknownOnDeleteRejected() {
        assertThatThrownBy(() -> definitionValidator.validate(dictionary(
                field("customerId", "string", null, null, null, null, null,
                        null, "EXPLODE"))))
                .isInstanceOf(DataDictionaryException.class)
                .hasMessageContaining("onDeleteBehavior");
    }

    @Test
    void computedRequiredAndUniqueRejected() {
        var requiredComputed = new DataDictionaryDefinition.FieldDef(
                "total", "decimal", true, null, Map.of(), 1, null, null,
                null, null, null, null, "amount * 2", null, null, null,
                null);
        assertThatThrownBy(() -> definitionValidator.validate(
                dictionary(requiredComputed)))
                .hasMessageContaining("cannot be required");
        assertThatThrownBy(() -> definitionValidator.validate(dictionary(
                field("total", "decimal", true, null, null, "amount * 2",
                        null, null, null))))
                .hasMessageContaining("cannot be unique");
    }

    @Test
    void uniqueOnNonPrimitiveRejected() {
        var dictionary = new DataDictionaryDefinition("dict", "Dict", "t1", 1,
                List.of(
                        new DataDictionaryDefinition.TypeDef("Order",
                                TypeKinds.OBJECT,
                                List.of(field("customer", "Customer", true,
                                        null, null, null, null, null, null)),
                                null, null, Map.of()),
                        new DataDictionaryDefinition.TypeDef("Customer",
                                TypeKinds.OBJECT, List.of(), null, null,
                                Map.of())));
        assertThatThrownBy(() -> definitionValidator.validate(dictionary))
                .hasMessageContaining("primitive");
    }

    @Test
    void duplicateFieldAndBadPatternRejected() {
        assertThatThrownBy(() -> definitionValidator.validate(dictionary(
                field("code", "string", null, null, null, null, null, null,
                        null),
                field("code", "string", null, null, null, null, null, null,
                        null))))
                .hasMessageContaining("Duplicate field");
        var badPattern = new DataDictionaryDefinition.FieldDef("code",
                "string", false, "[unclosed", Map.of(), 1);
        assertThatThrownBy(() -> definitionValidator.validate(
                dictionary(badPattern)))
                .hasMessageContaining("Invalid pattern");
    }

    @Test
    void valueMinMaxEnforced() throws Exception {
        var dictionary = dictionary(field("amount", "decimal", null, null,
                null, null, "0", "1000", null));
        assertThat(valueValidator.validate(dictionary, "Order",
                mapper.readTree("{\"amount\": 500}"))).isEmpty();
        assertThat(valueValidator.validate(dictionary, "Order",
                mapper.readTree("{\"amount\": -1}")))
                .anyMatch(e -> e.contains(">= 0"));
        assertThat(valueValidator.validate(dictionary, "Order",
                mapper.readTree("{\"amount\": 1001}")))
                .anyMatch(e -> e.contains("<= 1000"));
    }

    @Test
    void valueDateRangeLexical() throws Exception {
        var dictionary = dictionary(field("due", "date", null, null, null,
                null, "2027-01-01", "2027-12-31", null));
        assertThat(valueValidator.validate(dictionary, "Order",
                mapper.readTree("{\"due\": \"2026-06-01\"}")))
                .anyMatch(e -> e.contains("2027-01-01"));
        assertThat(valueValidator.validate(dictionary, "Order",
                mapper.readTree("{\"due\": \"2027-06-01\"}"))).isEmpty();
    }

    private DataDictionaryDefinition.FieldDef sensitive(String name) {
        return new DataDictionaryDefinition.FieldDef(name, "decimal", false,
                null, Map.of(), 1, null, null, null, null, null, null, null,
                null, null, null, true);
    }

    /** QA Q2 vong 2: pay2 suy duoc taint thi deploy duoc, runtime mask. */
    @Test
    void computedFromSensitiveDeploysAndTaintsTransitively() {
        var dict = dictionary(
                field("amount", "decimal", null, null, null, null, null,
                        null, null),
                sensitive("salary"),
                field("total", "decimal", null, null, null, "amount * 2",
                        null, null, null),
                field("pay2", "decimal", null, null, null, "salary * 2",
                        null, null, null),
                field("pay4", "decimal", null, null, null,
                        "round(pay2 * 2, 0)", null, null, null));
        definitionValidator.validate(dict);
        var tainted = DictionaryFieldTaint.taintedFieldNames(dict,
                dict.type("Order"));
        assertThat(tainted).containsExactlyInAnyOrder("salary", "pay2",
                "pay4");
    }

    /** Khong suy duoc taint + co sensitive: chan deploy. */
    @Test
    void unprovableComputedWithSensitiveRejectedAtDeploy() {
        assertThatThrownBy(() -> definitionValidator.validate(dictionary(
                field("amount", "decimal", null, null, null, null, null,
                        null, null),
                sensitive("salary"),
                field("calc", "decimal", null, null, null, "amount * (2",
                        null, null, null))))
                .isInstanceOf(DataDictionaryException.class)
                .hasMessageContaining("cannot be proven free of sensitive");
        assertThatThrownBy(() -> definitionValidator.validate(dictionary(
                field("amount", "decimal", null, null, null, null, null,
                        null, null),
                sensitive("salary"),
                field("calc", "decimal", null, null, null,
                        "secretFn(amount)", null, null, null))))
                .isInstanceOf(DataDictionaryException.class)
                .hasMessageContaining("unknown identifier secretFn");
    }

    /** Khong co sensitive thi bieu thuc la khong bi chan/mask oan. */
    @Test
    void unprovableComputedWithoutSensitiveStillDeploys() {
        var dict = dictionary(
                field("amount", "decimal", null, null, null, null, null,
                        null, null),
                field("calc", "decimal", null, null, null,
                        "secretFn(amount)", null, null, null));
        definitionValidator.validate(dict);
        assertThat(DictionaryFieldTaint.taintedFieldNames(dict,
                dict.type("Order"))).isEmpty();
    }
}
