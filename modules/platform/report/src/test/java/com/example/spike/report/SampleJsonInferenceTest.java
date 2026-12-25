package com.example.spike.report;

import com.example.spike.report.domain.SampleJsonInference;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Sample JSON inference/contract gate (design-time only). */
class SampleJsonInferenceTest {

    private final SampleJsonInference inference = new SampleJsonInference();

    private static Map<String, Object> row(Object... pairs) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            row.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return row;
    }

    @Test
    void infersMergedKeysTypesAndNullableAcrossRows() {
        Object sample = Map.of("data", List.of(
                row("tenHang", "Gạch 60x60", "soLuong", 10,
                        "donGia", 150000, "ngayBan", "2026-01-15",
                        "maHang", "00123", "ghiChu", null),
                row("tenHang", "Xi măng", "soLuong", 2.5,
                        "donGia", 90000, "ngayBan", "2026-01-16",
                        "maHang", "00456", "khachHang",
                        Map.of("ten", "Công ty An Phát",
                                "luongNhanVien", 5000000))));
        var result = inference.infer(sample, "$.data[*]");
        assertEquals(2, result.rowCount());
        Map<String, SampleJsonInference.ContractField> byId =
                new LinkedHashMap<>();
        result.fields().forEach(f -> byId.put(f.fieldId(), f));
        assertEquals("STRING", byId.get("tenHang").type());
        assertEquals("NUMBER", byId.get("soLuong").type());
        assertEquals("DATE", byId.get("ngayBan").type());
        // Numeric-looking code stays a string.
        assertEquals("STRING", byId.get("maHang").type());
        assertTrue(byId.get("ghiChu").nullable());
        assertTrue(byId.get("khachHang__ten").nullable(),
                "key missing in some rows is nullable");
        assertTrue(byId.get("khachHang__luongNhanVien").sensitiveHint());
        assertEquals("$.data[*].tenHang", byId.get("tenHang").samplePath());
        assertEquals(null, byId.get("tenHang").sourcePath(),
                "contract is separate from the real source until mapped");
        // Flatten keeps contract ids, nested joined with __.
        var rows = inference.resolveRows(sample, "$.data[*]");
        var flat = inference.flattenRows(rows, result);
        assertEquals("Công ty An Phát", flat.get(1).get("khachHang__ten"));
        // Sample dataset is explicitly SAMPLE, never a real source.
        assertEquals("SAMPLE",
                inference.sampleDataset(result).get("sourceType"));
    }

    @Test
    void typeConflictAndChildArrayAreReportedNotCoerced() {
        Object sample = List.of(
                row("giaTri", "một", "chiTiet", List.of(Map.of("a", 1))),
                row("giaTri", 42, "chiTiet", List.of()));
        var result = inference.infer(sample, "$[*]");
        var field = result.fields().stream()
                .filter(f -> f.fieldId().equals("giaTri")).findFirst()
                .orElseThrow();
        assertTrue(field.conflict());
        assertTrue(result.problems().stream()
                .anyMatch(p -> p.contains("xung đột")));
        assertTrue(result.problems().stream()
                .anyMatch(p -> p.contains("mảng con")));
    }

    @Test
    void rowsPathIsRestrictedAndDangerousKeysRefused() {
        Object sample = Map.of("data", List.of(row("a", 1)));
        for (String bad : List.of("$.data[?(@.a>0)]", "$..a",
                "$.data[0]", "$.data[*].a", "data", "$.data;DROP")) {
            assertThrows(SampleJsonInference.SampleRefused.class,
                    () -> inference.resolveRows(sample, bad), bad);
        }
        assertThrows(SampleJsonInference.SampleRefused.class,
                () -> inference.infer(
                        List.of(row("__proto__", Map.of("x", 1))), "$[*]"));
        assertThrows(SampleJsonInference.SampleRefused.class,
                () -> inference.infer(sample, "$.missing[*]"));
    }

    @Test
    void mappingToRealSourceStates() {
        var contract = inference.infer(List.of(
                row("tenHang", "A", "soLuong", 1, "gia", 2,
                        "chiCoTrongMau", "x")), "$[*]").fields();
        List<Map<String, Object>> source = List.of(
                Map.of("key", "tenHang", "type", "STRING"),
                Map.of("key", "soLuong", "type", "MONEY"),
                Map.of("key", "giaBan", "type", "STRING"),
                Map.of("key", "luong", "type", "MONEY",
                        "sensitive", true));
        var mapping = inference.mapToSource(contract, source,
                Map.of("gia", "giaBan", "chiCoTrongMau", "luong"));
        Map<String, SampleJsonInference.MappingState> byId =
                new LinkedHashMap<>();
        mapping.forEach(m -> byId.put(m.fieldId(), m.state()));
        assertEquals(SampleJsonInference.MappingState.MATCHED,
                byId.get("tenHang"));
        assertEquals(SampleJsonInference.MappingState.MATCHED,
                byId.get("soLuong"), "NUMBER sample maps to MONEY source");
        assertEquals(SampleJsonInference.MappingState.TYPE_MISMATCH,
                byId.get("gia"));
        assertEquals(SampleJsonInference.MappingState.SENSITIVE_MASKED,
                byId.get("chiCoTrongMau"),
                "sensitive real field stays masked whatever sample said");
        var unmapped = inference.mapToSource(contract, source, Map.of());
        assertTrue(unmapped.stream().anyMatch(m -> m.state()
                == SampleJsonInference.MappingState.UNMAPPED));
        assertFalse(contract.isEmpty());
    }

    @Test
    void unicodeDotSpaceAndNormalizeCollisionsKeepOwnValues() {
        Object sample = List.of(
                row("tên hàng", "Gạch", "a.b", 1, "a b", 2,
                        "a__b", 3, "a", Map.of("b", 4),
                        "lương", 9000000, "amstel", "bia"),
                row("tên hàng", "Xi măng", "truongMuon", true));
        var result = inference.infer(sample, "$[*]");
        var ids = result.fields().stream()
                .map(SampleJsonInference.ContractField::fieldId).toList();
        assertEquals(ids.size(), new java.util.HashSet<>(ids).size(),
                "field ids unique after normalize: " + ids);
        var flat = inference.flattenRows(
                inference.resolveRows(sample, "$[*]"), result);
        // Every distinct key keeps its own value after flattening.
        assertTrue(flat.get(0).containsValue("Gạch"));
        assertTrue(flat.get(0).containsValue(1));
        assertTrue(flat.get(0).containsValue(2));
        assertTrue(flat.get(0).containsValue(3));
        assertTrue(flat.get(0).containsValue(4));
        // Late field appended last (stable column order), nullable.
        var last = result.fields().get(result.fields().size() - 1);
        assertEquals("truongMuon", last.fieldId());
        assertTrue(last.nullable());
        // Sensitive hint: Vietnamese lương matches, amstel does not
        // match the mst token.
        var byId = new LinkedHashMap<String,
                SampleJsonInference.ContractField>();
        result.fields().forEach(f -> byId.put(f.fieldId(), f));
        assertTrue(result.fields().stream()
                .filter(f -> f.segments().equals(List.of("lương")))
                .findFirst().orElseThrow().sensitiveHint());
        assertFalse(byId.get("amstel").sensitiveHint());
    }

    @Test
    void dateDatetimeWidenAndInvalidDatesStayString() {
        Object sample = List.of(
                row("luc", "2026-01-15", "xau", "2026-13-45",
                        "xau2", "2026-01-01T99:99:00"),
                row("luc", "2026-01-16T09:30:00", "xau", "2026-02-01",
                        "xau2", "2026-01-02"));
        var result = inference.infer(sample, "$[*]");
        var byId = new LinkedHashMap<String,
                SampleJsonInference.ContractField>();
        result.fields().forEach(f -> byId.put(f.fieldId(), f));
        assertEquals("DATETIME", byId.get("luc").type());
        assertFalse(byId.get("luc").conflict());
        assertTrue(byId.get("xau").conflict(),
                "invalid date is STRING, so STRING+DATE conflicts");
        assertTrue(byId.get("xau2").conflict());
    }

    @Test
    void objectScalarMixAndCapsFailClosed() {
        var mixed = inference.infer(List.of(
                row("khach", Map.of("ten", "An")),
                row("khach", "An")), "$[*]");
        assertTrue(mixed.fields().stream()
                .filter(f -> f.fieldId().equals("khach"))
                .findFirst().orElseThrow().conflict());
        // >200 fields refused, not cut.
        Map<String, Object> wide = new LinkedHashMap<>();
        for (int i = 0; i < 201; i++) {
            wide.put("f" + i, i);
        }
        assertThrows(SampleJsonInference.SampleRefused.class,
                () -> inference.infer(List.of(wide), "$[*]"));
        // Blank/control keys refused.
        assertThrows(SampleJsonInference.SampleRefused.class,
                () -> inference.infer(List.of(row(" ", 1)), "$[*]"));
    }
}
