package com.example.spike.report.domain;

import java.util.List;
import java.util.Set;

/**
 * Bundled font registry (2026-12-27). Designer font choice is an
 * allowlist, never free-form: an unregistered family would
 * silently fall back at print/export time (RG-FNT-001).
 *
 * <p>Families come from jasperreports-fonts 7.1.1 (DejaVu,
 * permissive license, pdfEmbedded) plus the local Noto Emoji
 * (SIL OFL 1.1) font set "Report Sans". Glyph audit S16
 * (2026-12-28, fontTools cmap, 57 Vietnamese codepoints):
 * DejaVu Sans/Serif 57/57, DejaVu Sans Mono only 35/57
 * (missing ấầẩẫắẳẵẻếềểễỉỏốồổỗởủửỷ), Noto Emoji 0/57.
 * Mono and Noto Emoji therefore never lower as a bare family:
 * {@link #resolve} maps them to font sets whose fallback
 * (DejaVu Sans) carries the missing Vietnamese glyphs, so a
 * Mono/Noto-Emoji choice cannot print tofu silently. The
 * authored family stays in the definition; only the lowering
 * name changes. XLSX/DOCX/HTML have no font-set concept, so
 * the sets declare exportFonts (Report Sans → DejaVu Sans,
 * Report Mono → DejaVu Sans Mono) and the viewer falls back
 * per run — declared, not silent.
 * DynamicJasper-core-fonts was audited and rejected: LGPL pom but
 * proprietary Monotype/Microsoft TTFs (Arial/Times/Verdana/
 * Georgia/Courier/Comic Sans) with no per-font redistribution
 * license, stale since 2019, ~5MB, and Comic Sans/Georgia/
 * Liberation Mono in that bundle lack 49 Vietnamese glyphs.
 */
public final class ReportFonts {

    public static final String DEFAULT = "Report Sans";

    public static final List<String> FAMILIES = List.of(
            DEFAULT,
            "DejaVu Sans",
            "DejaVu Serif",
            "DejaVu Sans Condensed",
            "DejaVu Serif Condensed",
            "DejaVu Sans Mono",
            "Noto Emoji",
            "Noto Sans CJK SC");

    private static final Set<String> REGISTERED = Set.copyOf(FAMILIES);

    private ReportFonts() {
    }

    public static boolean isRegistered(String family) {
        return family != null && REGISTERED.contains(family);
    }

    /** Lowering name for an authored family: registered families
     *  pass through, except the two with incomplete Vietnamese
     *  coverage, which lower to their fallback font set (S16).
     *  Unregistered input lowers to the default set; rejecting
     *  it is the validator's fail-closed job, this is only the
     *  last-resort guard for already-stored definitions. */
    private static final Set<String> SETS = Set.of(DEFAULT,
            "Report Mono", "Report Serif", "Report Sans Condensed",
            "Report Serif Condensed", "Report CJK");

    public static String resolve(String family) {
        if (family != null && SETS.contains(family)) {
            return family;
        }
        if (!isRegistered(family)) {
            return DEFAULT;
        }
        // Round 3 Must 2: every authored family lowers to a font
        // SET with cross-script fallback. A bare family silently
        // lost glyphs outside its own coverage (case-16: CJK and
        // Vietnamese detail rows vanished in PDF while the text
        // layer stayed correct).
        return switch (family) {
            case "DejaVu Sans Mono" -> "Report Mono";
            case "DejaVu Serif" -> "Report Serif";
            case "DejaVu Sans Condensed" -> "Report Sans Condensed";
            case "DejaVu Serif Condensed" -> "Report Serif Condensed";
            case "Noto Sans CJK SC" -> "Report CJK";
            case "DejaVu Sans", "Noto Emoji" -> DEFAULT;
            default -> family;
        };
    }

    /** First code point no bundled font can render, or -1.
     *  Allowlist of blocks covered by DejaVu + Noto CJK subset
     *  + Noto Emoji; anything else (Thai, Indic, Myanmar,
     *  Khmer, Lao, Tibetan, private use...) must fail closed
     *  at export instead of printing blank/tofu silently. */
    public static int firstUncoveredCodePoint(String text) {
        if (text == null) {
            return -1;
        }
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (!isCovered(cp)) {
                return cp;
            }
        }
        return -1;
    }

    private static boolean isCovered(int cp) {
        if (cp == 0x200C || cp == 0x200D || cp == 0xFEFF) {
            return true;
        }
        int[][] ranges = {
            {0x0000, 0x024F}, {0x0250, 0x02FF}, {0x0300, 0x036F},
            {0x0370, 0x052F}, {0x0530, 0x058F}, {0x0590, 0x08FF},
            {0x10A0, 0x10FF}, {0x1AB0, 0x1AFF}, {0x1DC0, 0x1DFF},
            {0x1E00, 0x1FFF}, {0x2000, 0x27BF}, {0x2900, 0x297F},
            {0x2C60, 0x2C7F}, {0x2DE0, 0x2DFF}, {0x3000, 0x33FF},
            {0x3400, 0x4DBF}, {0x4E00, 0x9FFF}, {0xA640, 0xA69F},
            {0xA720, 0xA7FF}, {0xAB30, 0xAB6F}, {0xAC00, 0xD7AF},
            {0xF900, 0xFAFF}, {0xFB00, 0xFDFF}, {0xFE00, 0xFE6F},
            {0xFE70, 0xFEFF}, {0xFF00, 0xFFEF},
            {0x1F000, 0x1FAFF}, {0x20000, 0x2FA1F},
        };
        for (int[] range : ranges) {
            if (cp >= range[0] && cp <= range[1]) {
                return true;
            }
        }
        return false;
    }

    /** First registered of the candidates, else default. */
    public static String resolve(String... candidates) {
        for (String candidate : candidates) {
            if (candidate != null && SETS.contains(candidate)) {
                return candidate;
            }
            if (isRegistered(candidate)) {
                return resolve(candidate);
            }
        }
        return DEFAULT;
    }

    /** XLSX/DOCX have no font-set concept: Report Sans and the
     *  emoji family export as DejaVu Sans, Report Mono as
     *  DejaVu Sans Mono; the viewer falls back per run. Mirrors
     *  the exportFonts declared in report-fonts.xml. */
    public static String exportFamily(String family) {
        return switch (resolve(family)) {
            case "Report Mono" -> "DejaVu Sans Mono";
            case "Report Serif" -> "DejaVu Serif";
            case "Report Sans Condensed" -> "DejaVu Sans Condensed";
            case "Report Serif Condensed" -> "DejaVu Serif Condensed";
            case "Report CJK" -> "Noto Sans CJK SC";
            case DEFAULT -> "DejaVu Sans";
            default -> resolve(family);
        };
    }
}
