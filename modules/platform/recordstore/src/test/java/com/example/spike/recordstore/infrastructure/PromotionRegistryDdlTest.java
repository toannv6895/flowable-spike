package com.example.spike.recordstore.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordstore.domain.RecordStoreDomainTest;

/**
 * Hình dạng chỉ mục cổng E6 gate2: NULLS LAST hai chiều + id
 * tie-break + INCLUDE slot số cho aggregate index-only. Đổi DDL
 * phải qua test này và explain_check.py cùng diff.
 */
class PromotionRegistryDdlTest {

    private FieldDef field(String name, String typeRef) {
        return RecordStoreDomainTest.field(name, typeRef, false, false,
                true, false, false);
    }

    @Test
    void expressionIndexHasIdTrailingNoInclude() {
        String ddl = PromotionRegistry.expressionDdl(
                field("branch", "string"), "ix_test_v3");
        assertThat(ddl).contains(
                "(tenant_id, type_key, (data->>'branch'), id)")
                .doesNotContain("INCLUDE")
                .contains("WHERE deleted_at IS NULL")
                .contains("CONCURRENTLY");
    }

    @Test
    void promotedSortIndexesCoverBothNullsLastDirections() {
        var row = new PromotionRegistry.RegistryRow("t", "order", "amount",
                "promoted", "prom_num_1", "ready");
        String asc = PromotionRegistry.promotedSortDdl(row, "ix_a_asc", true,
                List.of("prom_num_2"));
        String desc = PromotionRegistry.promotedSortDdl(row, "ix_a_desc",
                false, List.of("prom_num_2"));
        assertThat(asc).contains("prom_num_1 ASC NULLS LAST, id ASC");
        assertThat(desc).contains("prom_num_1 DESC NULLS LAST, id ASC");
        // INCLUDE chỉ slot measure aggregatable, không cả 4 slot số.
        assertThat(asc).contains("INCLUDE (prom_num_2)");
        assertThat(desc).doesNotContain("prom_num_1,");
    }

    @Test
    void promotedTextIndexIncludesMeasureSlotsForGroupBySum() {
        var row = new PromotionRegistry.RegistryRow("t", "order", "branch",
                "promoted", "prom_text_1", "ready");
        assertThat(PromotionRegistry.promotedSortDdl(row, "ix_b_asc", true,
                        List.of("prom_num_1", "prom_num_2")))
                .contains("prom_text_1 ASC NULLS LAST, id ASC")
                .contains("INCLUDE (prom_num_1, prom_num_2)");
    }

    @Test
    void uniqueDdlKeepsPartialPredicate() {
        var row = new PromotionRegistry.RegistryRow("t", "order", "code",
                "promoted", "prom_text_1", "ready");
        assertThat(PromotionRegistry.uniqueDdl(row, "ix_c_uq"))
                .contains("CREATE UNIQUE INDEX CONCURRENTLY")
                .contains("WHERE deleted_at IS NULL AND prom_text_1 "
                        + "IS NOT NULL AND tenant_id = 't' "
                        + "AND type_key = 'order'");
    }

    @Test
    void autoPromotionIndexedTextUntilSlotCapacity() {
        var def = RecordStoreDomainTest.definition(List.of(
                RecordStoreDomainTest.field("code", "string", true, true,
                        true, false, false),
                RecordStoreDomainTest.field("branch", "string", false,
                        false, true, false, false),
                RecordStoreDomainTest.field("status_code", "string", false,
                        false, true, false, false),
                RecordStoreDomainTest.field("customer", "reference", false,
                        false, true, false, false),
                RecordStoreDomainTest.field("extra", "string", false,
                        false, true, false, false),
                RecordStoreDomainTest.field("amount", "decimal", false,
                        false, false, false, true)),
                List.of());
        var assigned = PromotionRegistry.assignSlots(def, List.of());
        // code bắt buộc text_1; branch/status/customer auto text_2..4;
        // extra hết trần text -> không slot, đi chỉ mục biểu thức.
        assertThat(assigned).containsEntry("code", "prom_text_1")
                .containsEntry("branch", "prom_text_2")
                .containsEntry("status_code", "prom_text_3")
                .containsEntry("customer", "prom_text_4")
                .containsEntry("amount", "prom_num_1")
                .doesNotContainKey("extra");
    }

    @Test
    void deadlockIsTransientAndRetriedNotFailed() {
        assertThat(PromotionRegistry.isTransient(
                new java.sql.SQLException("deadlock detected", "40P01")))
                .isTrue();
        assertThat(PromotionRegistry.isTransient(new RuntimeException(
                new java.sql.SQLException("could not serialize", "40001"))))
                .isTrue();
        assertThat(PromotionRegistry.isTransient(
                new java.sql.SQLException("duplicate key", "23505")))
                .isFalse();
    }

    @Test
    void indexNamesAreStablePerFieldAndKind() {
        var a = new PromotionRegistry.RegistryRow("t", "order", "amount",
                "promoted", "prom_num_1", "ready");
        var b = new PromotionRegistry.RegistryRow("t", "order", "amount",
                "expression", null, "ready");
        assertThat(PromotionRegistry.indexName(a))
                .isEqualTo(PromotionRegistry.indexName(a))
                .isNotEqualTo(PromotionRegistry.indexName(b));
    }
}
