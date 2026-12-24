package com.example.spike.dataobject.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import com.example.spike.dataobject.api.DataObjectDefinition;
import com.example.spike.dataobject.api.StorageTypes;
import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.datadictionary.api.TypeKinds;
import org.junit.jupiter.api.Test;

/** Chuyển đổi định nghĩa: allowedGroups rỗng, trường hệ thống, số. */
class DefinitionConverterTest {

    private final DefinitionConverter converter = new DefinitionConverter();

    @Test
    void emptyAllowedGroupsBecomeSyntheticLegacyOpenGroup() {
        var definition = new DataObjectDefinition("order", "Order", "t1", 3,
                "dict", "Order", StorageTypes.INTERNAL, null, Map.of(),
                "code", "code", List.of(), List.of());
        var dictionary = new DataDictionaryDefinition("dict", "Dict", "t1", 1,
                List.of(new DataDictionaryDefinition.TypeDef("Order",
                        TypeKinds.OBJECT,
                        List.of(
                                new DataDictionaryDefinition.FieldDef("id",
                                        "string", true, null, Map.of(), 1),
                                new DataDictionaryDefinition.FieldDef("code",
                                        "string", true, null, Map.of(), 2),
                                new DataDictionaryDefinition.FieldDef("amount",
                                        "decimal", false, null, Map.of(), 3)),
                        null, null, Map.of())));

        DefinitionConverter.Result result = converter.convert(definition, dictionary);

        assertThat(result.definition().allowedGroups())
                .containsExactly(DefinitionConverter.LEGACY_OPEN_GROUP);
        assertThat(result.numericFields()).containsExactly("amount");
        assertThat(result.warnings()).anyMatch(w -> w.startsWith("SYSTEM_FIELD_NAME"));
        assertThat(result.warnings()).anyMatch(w -> w.startsWith("ALLOWED_GROUPS_EMPTY"));
        assertThat(result.definition().fields()).hasSize(3);
        assertThat(result.definition().fields())
                .allMatch(f -> !f.indexed() && !f.searchable()
                        && !f.aggregatable() && !f.unique() && !f.projectable());
    }

    @Test
    void nonEmptyAllowedGroupsCopiedVerbatim() {
        var definition = new DataObjectDefinition("order", "Order", "t1", 1,
                null, null, StorageTypes.INTERNAL, null, Map.of(),
                null, null, List.of("sales", "ops"), List.of());
        DefinitionConverter.Result result = converter.convert(definition, null);
        assertThat(result.definition().allowedGroups())
                .containsExactly("sales", "ops");
        assertThat(result.warnings()).anyMatch(w -> w.startsWith("NO_DICTIONARY_TYPE"));
    }
}
