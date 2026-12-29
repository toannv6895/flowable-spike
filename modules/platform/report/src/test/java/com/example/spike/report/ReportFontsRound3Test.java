package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import com.example.spike.report.domain.ReportFonts;

/** Round 3 Must 2 seeded regression: no authored family lowers
 *  bare (case-16 silent glyph loss), coverage guard names the
 *  first uncovered code point, Vietnamese+CJK+emoji covered. */
class ReportFontsRound3Test {

    @Test
    void everyFamilyLowersToFallbackSet() {
        assertEquals("Report Sans", ReportFonts.resolve("DejaVu Sans"));
        assertEquals("Report Serif", ReportFonts.resolve("DejaVu Serif"));
        assertEquals("Report Sans Condensed",
                ReportFonts.resolve("DejaVu Sans Condensed"));
        assertEquals("Report Serif Condensed",
                ReportFonts.resolve("DejaVu Serif Condensed"));
        assertEquals("Report CJK",
                ReportFonts.resolve("Noto Sans CJK SC"));
        assertEquals("Report Mono",
                ReportFonts.resolve("DejaVu Sans Mono"));
        assertEquals("DejaVu Serif",
                ReportFonts.exportFamily("DejaVu Serif"));
        assertEquals("Noto Sans CJK SC",
                ReportFonts.exportFamily("Noto Sans CJK SC"));
    }

    @Test
    void vietnameseCjkEmojiAreCovered() {
        assertEquals(-1, ReportFonts.firstUncoveredCodePoint(
                "Hàng hóa ấầẩẫắẳẵẻếềểễỉỏốồổỗởủửỷ 中文 日本語 한국어 🧾 12,5%"));
        assertEquals(-1, ReportFonts.firstUncoveredCodePoint(null));
        assertEquals(-1, ReportFonts.firstUncoveredCodePoint(""));
    }

    @Test
    void uncoveredScriptFailsClosedWithCodePoint() {
        int cp = ReportFonts.firstUncoveredCodePoint("abc \u0E2A\u0E27\u0E31\u0E2A\u0E14\u0E35");
        assertEquals(0x0E2A, cp, "Thai has no bundled font yet");
        assertEquals(0xE000, ReportFonts
                .firstUncoveredCodePoint("\uE000"));
    }

    @Test
    void fontSetsDeclaredInXml() throws Exception {
        try (InputStream in = getClass().getClassLoader()
                .getResourceAsStream("fonts/report/report-fonts.xml")) {
            String xml = new String(in.readAllBytes(),
                    StandardCharsets.UTF_8);
            for (String set : new String[] {"Report Serif",
                    "Report Sans Condensed", "Report Serif Condensed",
                    "Report CJK"}) {
                assertTrue(xml.contains(
                        "<fontSet name=\"" + set + "\">"), set);
            }
        }
    }
}
