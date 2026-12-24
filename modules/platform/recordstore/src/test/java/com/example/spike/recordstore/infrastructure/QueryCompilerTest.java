package com.example.spike.recordstore.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.domain.DefinitionSnapshot;
import com.example.spike.recordstore.domain.RecordStoreDomainTest;

/** Biên dịch truy vấn: bind parameter, allowlist, slot, keyset. */
class QueryCompilerTest {

    private final ActorContext actor = new ActorContext("tenant-a", "u1",
            Set.of("admin"), ActorContext.Source.API);

    private DefinitionSnapshot def() {
        return RecordStoreDomainTest.definition(List.of(
                RecordStoreDomainTest.field("name", "string", true, false,
                        false, true, false),
                RecordStoreDomainTest.field("amount", "decimal", false,
                        false, false, false, true),
                RecordStoreDomainTest.field("note", "string", false, false,
                        false, false, false),
                new FieldDef("salary", "decimal",
                        com.example.spike.recordmodel.api.FieldKind.SCALAR,
                        false, false, true, false, false, null, null, null,
                        null, null, null, null, null, Map.of(), null, false,
                        true)),
                List.of());
    }

    @Test
    void filterUsesSafeCastAndBindParams() {
        QueryCompiler compiler = new QueryCompiler(def(), Map.of(), actor,
                t -> null);
        var compiled = compiler.compileFilter(
                new RecordQuery.FilterNode.And(List.of(
                        new RecordQuery.FilterNode.Comparison("amount",
                                RecordQuery.FilterOp.GTE, "100.00"),
                        new RecordQuery.FilterNode.Comparison("name",
                                RecordQuery.FilterOp.CONTAINS, "a%b"))),
                "r");
        assertThat(compiled.sql())
                .contains("safe_numeric(r.data->>'amount') >= ?")
                .contains("ILIKE ? ESCAPE '\\'");
        assertThat(compiled.params()).containsExactly(
                new BigDecimal("100.00"), "%a\\%b%");
    }

    @Test
    void promotedReadySlotWinsOverJsonb() {
        QueryCompiler compiler = new QueryCompiler(def(),
                Map.of("amount", new PromotionRegistry.Slot("prom_num_1",
                        true)),
                actor, t -> null);
        var compiled = compiler.compileFilter(
                new RecordQuery.FilterNode.Comparison("amount",
                        RecordQuery.FilterOp.LT, "5"), "r");
        assertThat(compiled.sql()).isEqualTo("r.prom_num_1 < ?");
    }

    @Test
    void containsRequiresSearchableAndSortRequiresIndexed() {
        QueryCompiler compiler = new QueryCompiler(def(), Map.of(), actor,
                t -> null);
        assertThatThrownBy(() -> compiler.compileFilter(
                new RecordQuery.FilterNode.Comparison("note",
                        RecordQuery.FilterOp.CONTAINS, "x"), "r"))
                .hasMessageContaining("searchable");
        assertThatThrownBy(() -> compiler.compileSort(
                List.of(new RecordQuery.SortKey("note", true)), "r"))
                .hasMessageContaining("không sắp xếp được");
        assertThatThrownBy(() -> compiler.compileFilter(
                new RecordQuery.FilterNode.Comparison("unknown",
                        RecordQuery.FilterOp.EQ, "x"), "r"))
                .hasMessageContaining("không có trong định nghĩa");
    }

    @Test
    void sensitiveFieldIsNotFilterOracleForNonAdmin() {
        ActorContext sales = new ActorContext("tenant-a", "u2",
                Set.of("sales"), ActorContext.Source.API);
        QueryCompiler compiler = new QueryCompiler(def(), Map.of(), sales,
                t -> null);
        assertThatThrownBy(() -> compiler.compileFilter(
                new RecordQuery.FilterNode.Comparison("salary",
                        RecordQuery.FilterOp.GT, "1000"), "r"))
                .hasMessageContaining("không được phép lọc");
    }

    @Test
    void slotAssignmentKeepsExistingAndCaps() {
        DefinitionSnapshot def = def();
        Map<String, String> assigned = PromotionRegistry.assignSlots(def,
                List.of());
        assertThat(assigned).containsEntry("amount", "prom_num_1");

        List<FieldDef> many = new java.util.ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            many.add(RecordStoreDomainTest.field("amt" + i, "decimal",
                    false, false, false, false, true));
        }
        assertThatThrownBy(() -> PromotionRegistry.assignSlots(
                RecordStoreDomainTest.definition(many, List.of()), List.of()))
                .hasMessageContaining("vượt trần promotion 4");
    }
}
