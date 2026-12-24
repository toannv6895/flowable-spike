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
        var row = new PromotionRegistry.RegistryRow("t", "order",
                "branch", "expression", null, "ready");
        String ddl = PromotionRegistry.expressionDdl(row,
                field("branch", "string"), "ix_test_v4");
        assertThat(ddl).contains(
                "(tenant_id, type_key, (data->>'branch'), id)")
                .doesNotContain("INCLUDE")
                .contains("WHERE deleted_at IS NULL "
                        + "AND tenant_id = 't' AND type_key = 'order'")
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
        assertThat(asc).contains("prom_num_1 ASC NULLS LAST, id ASC")
                .contains("WHERE deleted_at IS NULL "
                        + "AND tenant_id = 't' AND type_key = 'order'");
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
    void demotedOrRenamedFieldFreesItsSlot() {
        // m0..m3 aggregatable đầy trần NUM=4; demote m3 rồi thêm m4:
        // slot của m3 phải được giải phóng, không chặn m4 oan.
        var existing = List.of(
                new PromotionRegistry.RegistryRow("t", "order", "m0",
                        "promoted", "prom_num_1", "ready"),
                new PromotionRegistry.RegistryRow("t", "order", "m1",
                        "promoted", "prom_num_2", "ready"),
                new PromotionRegistry.RegistryRow("t", "order", "m2",
                        "promoted", "prom_num_3", "ready"),
                new PromotionRegistry.RegistryRow("t", "order", "m3",
                        "promoted", "prom_num_4", "ready"));
        var demoted = RecordStoreDomainTest.definition(List.of(
                RecordStoreDomainTest.field("m0", "decimal", false, false,
                        false, false, true),
                RecordStoreDomainTest.field("m1", "decimal", false, false,
                        false, false, true),
                RecordStoreDomainTest.field("m2", "decimal", false, false,
                        false, false, true),
                RecordStoreDomainTest.field("m3", "decimal", false, false,
                        false, false, false),
                RecordStoreDomainTest.field("m4", "decimal", false, false,
                        false, false, true)),
                List.of());
        assertThat(PromotionRegistry.assignSlots(demoted, existing))
                .containsEntry("m4", "prom_num_4")
                .doesNotContainKey("m3");
        // Đổi tên m3 -> m3_new (trường cũ vắng mặt) cũng giải phóng.
        var renamed = RecordStoreDomainTest.definition(List.of(
                RecordStoreDomainTest.field("m0", "decimal", false, false,
                        false, false, true),
                RecordStoreDomainTest.field("m1", "decimal", false, false,
                        false, false, true),
                RecordStoreDomainTest.field("m2", "decimal", false, false,
                        false, false, true),
                RecordStoreDomainTest.field("m3_new", "decimal", false,
                        false, false, false, true)),
                List.of());
        assertThat(PromotionRegistry.assignSlots(renamed, existing))
                .containsEntry("m3_new", "prom_num_4");
        // Hàng dropped không giữ slot kể cả trường còn đủ điều kiện.
        var dropped = List.of(new PromotionRegistry.RegistryRow("t",
                "order", "m0", "promoted", "prom_num_1", "dropped"));
        assertThat(PromotionRegistry.assignSlots(renamed, dropped))
                .containsEntry("m0", "prom_num_1");
    }

    @Test
    void staleRowsDetectedForDemoteAndRename() {
        var def = RecordStoreDomainTest.definition(List.of(
                RecordStoreDomainTest.field("branch", "string", false,
                        false, false, false, false)),
                List.of());
        assertThat(PromotionRegistry.isStale(def,
                new PromotionRegistry.RegistryRow("t", "order", "branch",
                        "promoted", "prom_text_1", "ready"))).isTrue();
        assertThat(PromotionRegistry.isStale(def,
                new PromotionRegistry.RegistryRow("t", "order", "old_name",
                        "promoted", "prom_text_1", "ready"))).isTrue();
        assertThat(PromotionRegistry.isStale(def,
                new PromotionRegistry.RegistryRow("t", "order", "branch",
                        "promoted", "prom_text_1", "dropped"))).isFalse();
    }

    @Test
    void ensureOffsetRotatesPastFirst200ReadyRows() {
        assertThat(PromotionRegistry.nextEnsureOffset(0, 200))
                .isEqualTo(200);
        assertThat(PromotionRegistry.nextEnsureOffset(200, 150))
                .isEqualTo(0);
        assertThat(PromotionRegistry.nextEnsureOffset(0, 0)).isEqualTo(0);
    }

    @Test
    void backfillSqlFillsAllSlotsInOnePassWithDistinctPredicate() {
        var rows = List.of(
                new PromotionRegistry.RegistryRow("t", "order", "branch",
                        "promoted", "prom_text_1", "pending"),
                new PromotionRegistry.RegistryRow("t", "order", "amount",
                        "promoted", "prom_num_1", "pending"));
        var fields = List.of(
                RecordStoreDomainTest.field("branch", "string", false,
                        false, true, false, false),
                RecordStoreDomainTest.field("amount", "decimal", false,
                        false, false, false, true));
        String sql = PromotionRegistry.backfillSql(rows, fields);
        assertThat(sql).contains("prom_text_1 = data->>'branch'")
                .contains("prom_num_1 = safe_numeric(data->>'amount')")
                .contains("prom_text_1 IS DISTINCT FROM (data->>'branch')")
                .contains("OR prom_num_1 IS DISTINCT FROM "
                        + "(safe_numeric(data->>'amount'))");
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
