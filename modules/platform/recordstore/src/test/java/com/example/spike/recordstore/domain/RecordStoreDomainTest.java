package com.example.spike.recordstore.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.expression.api.ExpressionSource;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordStoreException;

/** Luật chuẩn hoá dữ liệu + sàn phân quyền + cursor, không cần DB. */
public class RecordStoreDomainTest {

    public static FieldDef field(String name, String typeRef, boolean required,
                          boolean unique, boolean indexed, boolean searchable,
                          boolean aggregatable) {
        return new FieldDef(name, typeRef, FieldKind.SCALAR, required, unique,
                indexed, searchable, aggregatable, null, null, null, null,
                null, null, null, null, Map.of(), null, false, false, null, null);
    }

    public static DefinitionSnapshot definition(List<FieldDef> fields,
                                         List<String> allowedGroups) {
        return new DefinitionSnapshot(new RecordTypeDefinition(
                "tenant-a", "order", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, "dict",
                fields, allowedGroups, "draft", null, Map.of()));
    }

    @Test
    void decimalStringKeptVerbatimNumberRejected() {
        DefinitionSnapshot def = definition(List.of(
                field("amount", "decimal", true, false, false, false, true),
                field("qty", "integer", false, false, false, false, false)),
                List.of());
        Map<String, Object> data = DataNormalizer.normalize(def,
                Map.of("amount", "1.00", "qty", "3"), Map.of());
        assertThat(data).containsEntry("amount", "1.00")
                .containsEntry("qty", "3");
        assertThatThrownBy(() -> DataNormalizer.normalize(def,
                Map.of("amount", 1.5d), Map.of()))
                .isInstanceOf(RecordStoreException.class)
                .hasMessageContaining("dạng chuỗi");
        assertThatThrownBy(() -> DataNormalizer.normalize(def,
                Map.of("amount", "10", "qty", "1.5"), Map.of()))
                .hasMessageContaining("số nguyên");
    }

    @Test
    void statusAndUnknownAndComputedRules() {
        FieldDef total = new FieldDef("total", "decimal", FieldKind.SCALAR,
                false, false, false, false, true, null,
                ExpressionSource.of("sum(lines.amount)", 2), null, null,
                null, null, null, null, Map.of(), null, false, false, null, null);
        DefinitionSnapshot def = definition(List.of(
                field("name", "string", true, false, false, true, false),
                total), List.of());
        assertThatThrownBy(() -> DataNormalizer.normalize(def,
                Map.of("name", "x", "status", "done"), Map.of()))
                .extracting(e -> ((RecordStoreException) e).errorCode())
                .isEqualTo(ErrorCodes.STATUS_READ_ONLY);
        assertThatThrownBy(() -> DataNormalizer.normalize(def,
                Map.of("name", "x", "la", 1), Map.of()))
                .hasMessageContaining("không có trong định nghĩa");
        // Giá trị computed client gửi bị bỏ, giá trị server thắng.
        Map<String, Object> data = DataNormalizer.normalize(def,
                Map.of("name", "x", "total", "999"),
                Map.of("total", "42.00"));
        assertThat(data).containsEntry("total", "42.00");
    }

    @Test
    void allowedGroupsFailClosed() {
        DefinitionSnapshot def = definition(List.of(), List.of());
        ActorContext nobody = new ActorContext("tenant-a", "u1", Set.of(),
                ActorContext.Source.API);
        ActorContext admin = new ActorContext("tenant-a", "u2",
                Set.of("admin"), ActorContext.Source.API);
        assertThat(def.actorAllowed(nobody)).isFalse();
        assertThat(def.actorAllowed(admin)).isTrue();

        DefinitionSnapshot grouped = definition(List.of(),
                List.of("sales"));
        ActorContext sales = new ActorContext("tenant-a", "u3",
                Set.of("sales"), ActorContext.Source.API);
        assertThat(grouped.actorAllowed(sales)).isTrue();
        assertThat(grouped.actorAllowed(nobody)).isFalse();
    }

    @Test
    void cursorRoundTripWithNull() {
        String cursor = CursorCodec.encode(
                java.util.Arrays.asList("10.00", null),
                "018f0000-0000-7000-8000-000000000001");
        assertThat(CursorCodec.decode(cursor, 2))
                .containsExactly("10.00", null,
                        "018f0000-0000-7000-8000-000000000001");
        assertThatThrownBy(() -> CursorCodec.decode(cursor, 1))
                .isInstanceOf(RecordStoreException.class);
        assertThatThrownBy(() -> CursorCodec.decode("!!!", 0))
                .isInstanceOf(RecordStoreException.class);
    }

    @Test
    void uuidV7Shape() {
        java.util.UUID id = RecordIds.newUuidV7();
        assertThat(id.version()).isEqualTo(7);
        assertThat(id.variant()).isEqualTo(2);
    }
}
