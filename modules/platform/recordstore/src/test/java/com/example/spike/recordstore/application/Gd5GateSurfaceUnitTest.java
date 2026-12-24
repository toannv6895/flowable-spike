package com.example.spike.recordstore.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.example.spike.recordstore.api.DataActionDefinition;
import tools.jackson.databind.ObjectMapper;

/**
 * Đơn vị lát C GĐ5: CSV xuất (quoting + formula injection), mặt
 * nạ trường, map hàng cho cổng, parse SoD, tương thích ngược
 * khai báo SoD trong định nghĩa hành động.
 */
class Gd5GateSurfaceUnitTest {

    @Test
    void csvEscapesAndBlocksFormulaInjection() {
        String csv = JdbcProjectionService.buildCsv(
                List.of("id", "name", "note"),
                List.of(List.of("1", "=2+2", "a,\"b\"\nc"),
                        List.of("2", "@SUM(A1)", "thường")));
        assertThat(csv).contains("'=2+2");
        assertThat(csv).contains("'@SUM(A1)");
        assertThat(csv).contains("\"a,\"\"b\"\"\nc\"");
        assertThat(csv).startsWith("id,name,note\r\n");
    }

    @Test
    void maskFieldsKeepsOnlyReadableAndDropsHidden() {
        Map<String, Object> fields = Map.of("name", "A", "cost", "9",
                "salary", "5");
        Map<String, Object> masked = JdbcProjectionService.maskFields(
                fields, Set.of("name", "cost"), Set.of("cost"));
        assertThat(masked).containsOnlyKeys("name");
    }

    @Test
    void rowMapCarriesSystemKeysForPredicate() {
        UUID id = UUID.randomUUID();
        Map<String, Object> row = JdbcProjectionService.rowMap("asset",
                "active", Map.of("ownerId", "staff-1"), "creator-1",
                "editor-1", id, "tenant-a");
        assertThat(row).containsEntry("ownerId", "staff-1")
                .containsEntry("status", "active")
                .containsEntry("createdBy", "creator-1")
                .containsEntry("updatedBy", "editor-1")
                .containsEntry("id", id.toString())
                .containsEntry("tenantId", "tenant-a");
    }

    @Test
    void parseSodRuleVariants() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        assertThat(JdbcDataActionExecutor.parseSodRule(null)
                .declared()).isFalse();
        assertThat(JdbcDataActionExecutor.parseSodRule(
                mapper.readTree("{\"notCreator\":true}")).notCreator())
                .isTrue();
        var both = JdbcDataActionExecutor.parseSodRule(mapper.readTree(
                "{\"notCreator\":true,\"notLastModifier\":true}"));
        assertThat(both.declared()).isTrue();
        assertThat(both.notLastModifier()).isTrue();
        assertThat(JdbcDataActionExecutor.parseSodRule(
                mapper.readTree("\"notCreator\"")).declared()).isFalse();
    }

    @Test
    void sodDeclarationBackwardCompatible() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        // Định nghĩa cũ không có sod: đọc được, không SoD.
        DataActionDefinition legacy = mapper.readValue(
                "{\"actionKey\":\"approve\",\"callerGroups\":[\"mgr\"],"
                        + "\"steps\":[]}",
                DataActionDefinition.class);
        assertThat(legacy.sod()).isNull();
        assertThat(legacy.sodDeclared()).isFalse();
        // Định nghĩa mới khai sod: giữ qua JSON round-trip.
        DataActionDefinition declared = mapper.readValue(
                "{\"actionKey\":\"approve\",\"callerGroups\":[\"mgr\"],"
                        + "\"steps\":[],\"sod\":{\"notCreator\":true}}",
                DataActionDefinition.class);
        assertThat(declared.sodDeclared()).isTrue();
        assertThat(declared.sod().notCreator()).isTrue();
        DataActionDefinition roundTrip = mapper.readValue(
                mapper.writeValueAsString(declared),
                DataActionDefinition.class);
        assertThat(roundTrip.sodDeclared()).isTrue();
        // Constructor 10 tham số cũ vẫn dùng được (25 call site).
        DataActionDefinition old = new DataActionDefinition("t", "k",
                1, DataActionDefinition.Status.DRAFT, Map.of(),
                List.of(), null, List.of(), List.of(), null);
        assertThat(old.sod()).isNull();
    }
}
