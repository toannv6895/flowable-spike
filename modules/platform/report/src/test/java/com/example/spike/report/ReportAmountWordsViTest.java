package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportMath;

/** Đội C 2026-12-26: số tiền bằng chữ cho hoá đơn GTGT/phiếu thu-chi/
 * giấy báo nợ (clean-room từ ảnh mẫu người dùng). Oracle khớp mẫu:
 * 4.016.200 -> "Bốn triệu không trăm mười sáu nghìn hai trăm đồng". */
class ReportAmountWordsViTest {

    @Test
    void oracleFromSampleDocuments() {
        assertEquals("Bốn triệu không trăm mười sáu nghìn hai trăm đồng",
                ReportMath.amountWordsVi(new BigDecimal("4016200")));
        assertEquals("Ba triệu đồng",
                ReportMath.amountWordsVi(3000000));
        assertEquals("Hai mươi bảy triệu năm trăm nghìn đồng",
                ReportMath.amountWordsVi(27500000));
        assertEquals("Năm mươi triệu đồng",
                ReportMath.amountWordsVi(50000000));
        assertEquals("Một triệu hai trăm nghìn đồng",
                ReportMath.amountWordsVi(1200000));
    }

    @Test
    void vietnameseReadingRules() {
        assertEquals("Không đồng", ReportMath.amountWordsVi(0));
        assertEquals("Mười lăm đồng", ReportMath.amountWordsVi(15));
        assertEquals("Hai mươi mốt đồng", ReportMath.amountWordsVi(21));
        assertEquals("Một trăm lẻ một đồng",
                ReportMath.amountWordsVi(101));
        assertEquals("Một nghìn không trăm mười đồng",
                ReportMath.amountWordsVi(1010));
        assertEquals("Âm năm nghìn đồng",
                ReportMath.amountWordsVi(-5000));
        assertEquals("Một tỷ đồng",
                ReportMath.amountWordsVi(1000000000L));
    }

    @Test
    void failClosedOnBadInput() {
        assertNull(ReportMath.amountWordsVi(null));
        assertNull(ReportMath.amountWordsVi("không phải số"));
        assertNull(ReportMath.amountWordsVi(
                new BigDecimal("1E+30")));
    }

    @Test
    void validatorAcceptsFunctionAndRejectsTextArg() {
        var validator = new ReportDefinitionValidator();
        Map<String, Object> definition = definitionWithWords("amount");
        assertTrue(validator.validate(definition).isEmpty(),
                () -> validator.validate(definition).toString());
        Map<String, Object> bad = definitionWithWords("item");
        assertTrue(validator.validate(bad).stream()
                .anyMatch(e -> e.code().contains("TYPE")
                        || e.code().contains("EXPRESSION")),
                () -> validator.validate(bad).toString());
    }

    private static Map<String, Object> definitionWithWords(String ref) {
        Map<String, Object> length = Map.of("value", 10, "unit", "mm");
        return Map.of(
                "schemaVersion", 1,
                "key", "qa_amount_words",
                "name", "Số tiền bằng chữ",
                "locale", "vi-VN",
                "page", Map.of("size", "A4", "orientation", "PORTRAIT",
                        "margins", Map.of("top", length, "right", length,
                                "bottom", length, "left", length)),
                "dataset", Map.of("sourceType", "SAMPLE",
                        "sourceKey", "qa_sample",
                        "fields", List.of(
                                Map.of("key", "item", "label", "Tên hàng",
                                        "type", "STRING"),
                                Map.of("key", "amount", "label", "Thành tiền",
                                        "type", "MONEY"))),
                "bands", List.of(Map.of(
                        "key", "detail", "type", "DETAIL",
                        "height", length,
                        "elements", List.of(Map.of(
                                "key", "words", "type", "FIELD",
                                "x", length, "y", length,
                                "width", Map.of("value", 150, "unit", "mm"),
                                "height", length,
                                "expression", Map.of(
                                        "kind", "FUNCTION",
                                        "function", "AMOUNT_WORDS_VI",
                                        "args", List.of(Map.of(
                                                "kind", "FIELD",
                                                "ref", ref))))))));
    }
}
