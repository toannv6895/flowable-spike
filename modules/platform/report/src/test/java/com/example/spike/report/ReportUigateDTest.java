package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.spike.report.domain.JasperExpressionCompiler;
import com.example.spike.report.domain.ReportMath;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** UI Gate D: AMOUNT_WORDS_VI for hoá đơn/phiếu thu/phiếu chi. */
class ReportUigateDTest {

    @Test
    void amountWordsViReadsPrintedFormAmounts() {
        assertEquals("Không", ReportMath.amountWordsVi(0));
        assertEquals("Mười lăm", ReportMath.amountWordsVi(15));
        assertEquals("Hai mươi mốt", ReportMath.amountWordsVi(21));
        assertEquals("Một trăm lẻ năm", ReportMath.amountWordsVi(105));
        assertEquals("Ba triệu", ReportMath.amountWordsVi(3_000_000));
        assertEquals("Bốn triệu không trăm mười sáu nghìn hai trăm",
                ReportMath.amountWordsVi(new BigDecimal("4016200")));
        assertEquals("Năm mươi triệu",
                ReportMath.amountWordsVi(50_000_000));
        assertEquals("Hai mươi bảy triệu năm trăm nghìn",
                ReportMath.amountWordsVi(27_500_000));
        assertEquals("Âm một nghìn năm trăm",
                ReportMath.amountWordsVi(-1500));
        assertEquals("Một phẩy năm",
                ReportMath.amountWordsVi(new BigDecimal("1.5")));
        assertEquals("Một nghìn tỷ", ReportMath.amountWordsVi(
                new BigDecimal("1000000000000")));
        assertNull(ReportMath.amountWordsVi(
                new BigDecimal("1000000000000000000")));
        assertNull(ReportMath.amountWordsVi("không phải số"));
        assertNull(ReportMath.amountWordsVi(null));
    }

    @Test
    void amountWordsViCompilesThroughAllowlistOnly() {
        String compiled = new JasperExpressionCompiler().compile(Map.of(
                "kind", "FUNCTION", "function", "AMOUNT_WORDS_VI",
                "args", List.of(Map.of(
                        "kind", "FIELD", "ref", "amount"))));
        assertTrue(compiled.contains("amountWordsVi($F{amount})"),
                compiled);
    }
}
