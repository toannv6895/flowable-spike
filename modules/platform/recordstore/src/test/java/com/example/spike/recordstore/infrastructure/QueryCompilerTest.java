package com.example.spike.recordstore.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.expression.api.ExpressionSource;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStoreException;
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
                        true, null, null)),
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

    /** QA Q2 vong 4 root 2: CONTAINS cot he thong text. */
    @Test
    void systemTextContainsCompilesToIlike() {
        QueryCompiler compiler = new QueryCompiler(def(), Map.of(), actor,
                t -> null);
        var compiled = compiler.compileFilter(
                new RecordQuery.FilterNode.Or(List.of(
                        new RecordQuery.FilterNode.Comparison("status",
                                RecordQuery.FilterOp.CONTAINS, "pen"),
                        new RecordQuery.FilterNode.Comparison(
                                "businessKey",
                                RecordQuery.FilterOp.CONTAINS, "V-1"),
                        new RecordQuery.FilterNode.Comparison(
                                "externalId",
                                RecordQuery.FilterOp.CONTAINS, "V%"))),
                "r");
        assertThat(compiled.sql())
                .contains("r.status ILIKE ? ESCAPE '\\'")
                .contains("r.business_key ILIKE ? ESCAPE '\\'")
                .contains("r.external_id ILIKE ? ESCAPE '\\'");
        assertThat(compiled.params())
                .containsExactly("%pen%", "%V-1%", "%V\\%%");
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

    /** Cổng giả lập lát A: assert nêu trường khi ẩn/không đồng nhất. */
    private static final DataAccessGate GATE = new DataAccessGate() {
        @Override
        public CompiledAccess authorize(ActorContext actor,
                                        RecordTypeDefinition definition,
                                        Operation operation) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean rowMatches(ActorContext actor, DataGrant grant,
                                  Map<String, Object> row) {
            return true;
        }

        @Override
        public Set<String> readableFieldsForRow(ActorContext actor,
                                                CompiledAccess access,
                                                Map<String, Object> row) {
            return access.readableFieldsUniform();
        }

        @Override
        public void assertFieldQueryable(CompiledAccess access,
                                         String field) {
            if (access.hiddenFields().contains(field)
                    || !access.readableFieldsUniform().contains(field)) {
                throw new RecordStoreException(
                        ErrorCodes.FIELD_NOT_QUERYABLE,
                        "Trường " + field + " không được phép lọc");
            }
        }
    };

    private static CompiledAccess access(Set<String> uniform,
                                         Set<String> hidden) {
        return new CompiledAccess("TRUE", List.of(), uniform, hidden,
                List.of(), 1L, false);
    }

    @Test
    void sensitiveAndTaintBannedWithoutGate() {
        // Không cổng (đường nội bộ/test cũ): fail-closed cấm cứng
        // như QA GĐ5 #3, kể cả actor admin.
        QueryCompiler compiler = new QueryCompiler(def(), Map.of(), actor,
                t -> null);
        assertThatThrownBy(() -> compiler.compileFilter(
                new RecordQuery.FilterNode.Comparison("salary",
                        RecordQuery.FilterOp.GT, "1000"), "r"))
                .hasMessageContaining("salary");
        assertThatThrownBy(() -> compiler.compileSort(
                List.of(new RecordQuery.SortKey("salary", true)), "r"))
                .hasMessageContaining("salary");
        DefinitionSnapshot tainted = RecordStoreDomainTest.definition(
                List.of(
                        RecordStoreDomainTest.field("name", "string", true,
                                false, true, true, false),
                        new FieldDef("salary", "decimal", FieldKind.SCALAR,
                                false, false, true, false, true, null, null,
                                null, null, null, null, null, null, Map.of(),
                                null, false, true, null, null),
                        new FieldDef("salaryBand", "decimal",
                                FieldKind.SCALAR, false, false, true, false,
                                true, null,
                                ExpressionSource.of("salary / 1000", 2),
                                null, null, null, null, null, null, Map.of(),
                                null, false, false, null, null)),
                List.of());
        QueryCompiler taintCompiler = new QueryCompiler(tainted, Map.of(),
                actor, t -> null);
        assertThatThrownBy(() -> taintCompiler.compileFilter(
                new RecordQuery.FilterNode.Comparison("salaryBand",
                        RecordQuery.FilterOp.GT, "1"), "r"))
                .hasMessageContaining("salaryBand");
    }

    @Test
    void hiddenFieldFilterAndSortRejectedNamingField() {
        // T-ACC-02 mức compiler: trường ẩn cấm filter/sort, nêu trường.
        QueryCompiler compiler = new QueryCompiler(def(), Map.of(), actor,
                t -> null, GATE,
                access(Set.of("name", "note"), Set.of("amount", "salary")),
                t -> null);
        assertThatThrownBy(() -> compiler.compileFilter(
                new RecordQuery.FilterNode.Comparison("amount",
                        RecordQuery.FilterOp.GT, "100"), "r"))
                .isInstanceOf(RecordStoreException.class)
                .extracting(e -> ((RecordStoreException) e).errorCode())
                .isEqualTo(ErrorCodes.FIELD_NOT_QUERYABLE);
        assertThatThrownBy(() -> compiler.compileSort(
                List.of(new RecordQuery.SortKey("amount", true)), "r"))
                .hasMessageContaining("amount");
        assertThat(compiler.compileFilter(
                new RecordQuery.FilterNode.Comparison("name",
                        RecordQuery.FilterOp.EQ, "x"), "r").sql())
                .contains("name");
    }

    @Test
    void sensitiveQueryableOnlyWithUniformReadGrant() {
        // CRM lát B đối kháng ở compiler: có quyền đọc đồng nhất
        // salary thì lọc được; ẩn thì chối; EXPORT chối kể cả
        // uniform chứa salary (che xuất hàng loạt).
        QueryCompiler allowed = new QueryCompiler(def(), Map.of(),
                actor, t -> null, GATE,
                access(Set.of("name", "salary"), Set.of()), t -> null);
        assertThat(allowed.compileFilter(
                new RecordQuery.FilterNode.Comparison("salary",
                        RecordQuery.FilterOp.GT, "1000"), "r").sql())
                .contains("salary");
        QueryCompiler denied = new QueryCompiler(def(), Map.of(),
                actor, t -> null, GATE,
                access(Set.of("name"), Set.of("salary")), t -> null);
        assertThatThrownBy(() -> denied.compileFilter(
                new RecordQuery.FilterNode.Comparison("salary",
                        RecordQuery.FilterOp.GT, "1000"), "r"))
                .hasMessageContaining("salary");
        CompiledAccess exportAccess = new CompiledAccess(true,
                Operation.EXPORT, "TRUE", List.of(),
                Set.of("name", "salary"), Set.of(), Set.of(), Set.of(),
                Set.of("salary"), List.of(), Set.of(), true, null, 1);
        QueryCompiler export = new QueryCompiler(def(), Map.of(),
                actor, t -> null, GATE, exportAccess, t -> null);
        assertThatThrownBy(() -> export.compileFilter(
                new RecordQuery.FilterNode.Comparison("salary",
                        RecordQuery.FilterOp.GT, "1000"), "r"))
                .hasMessageContaining("salary");
    }

    @Test
    void childExistsEmbedsChildPredicateAndFieldGate() {
        DefinitionSnapshot parent = RecordStoreDomainTest.definition(
                List.of(
                        RecordStoreDomainTest.field("name", "string", true,
                                false, true, true, false),
                        new FieldDef("lines", "child",
                                FieldKind.CHILD_COLLECTION, false, false,
                                false, false, false, null, null, null, null,
                                null, null, null,
                                new FieldDef.ChildDef("line", null),
                                Map.of(), null, true, false, null, null)),
                List.of());
        DefinitionSnapshot child = new DefinitionSnapshot(
                new RecordTypeDefinition("tenant-a", "line", 1,
                        RecordTypeDefinition.DefinitionStatus.PUBLISHED,
                        "dict",
                        List.of(
                                RecordStoreDomainTest.field("amount",
                                        "decimal", false, false, false,
                                        false, true),
                                RecordStoreDomainTest.field("secret",
                                        "decimal", false, false, false,
                                        false, true)),
                        List.of(), "draft", null, Map.of()));
        CompiledAccess childAccess = new CompiledAccess(
                "r.data->>'region' = ?", List.of("HN"), Set.of("amount"),
                Set.of("secret"), List.of(), 1L, false);
        QueryCompiler compiler = new QueryCompiler(parent, Map.of(), actor,
                t -> child, GATE, access(Set.of("name", "lines"), Set.of()),
                t -> childAccess);
        var compiled = compiler.compileFilter(
                new RecordQuery.FilterNode.ChildExists("lines",
                        new RecordQuery.FilterNode.Comparison("amount",
                                RecordQuery.FilterOp.GT, "5")), "r");
        assertThat(compiled.sql()).contains("EXISTS")
                .contains("r.data->>'region' = ?");
        assertThat(compiled.params()).containsExactly(
                new BigDecimal("5"), "line", "HN");
        assertThatThrownBy(() -> compiler.compileFilter(
                new RecordQuery.FilterNode.ChildExists("lines",
                        new RecordQuery.FilterNode.Comparison("secret",
                                RecordQuery.FilterOp.GT, "5")), "r"))
                .hasMessageContaining("secret");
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
