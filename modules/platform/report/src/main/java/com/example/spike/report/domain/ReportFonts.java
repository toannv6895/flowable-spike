package com.example.spike.report.domain;

import java.awt.Font;
import java.io.InputStream;
import java.util.ArrayList;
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
     *  Coverage is the real cmap union of the three fonts
     *  present in every font set (DejaVu Sans + Noto Sans CJK
     *  SC subset + Noto Emoji), read from the bundled files
     *  themselves. Đội A seeded fix (2026-12-29): the old
     *  Unicode-block allowlist claimed whole blocks covered
     *  (U+3400-4DBF, U+4E00-9FFF, U+AC00-D7AF, U+20000-2FA1F)
     *  while the CJK subset only carries GB2312 + KS X 1001 +
     *  kana, so rare glyphs U+9FFF/U+3400/U+20000/U+D7AF
     *  passed the guard and vanished silently in PDF. Now
     *  anything no bundled font can display fails closed at
     *  export instead of printing blank/tofu silently. If a
     *  bundled font cannot be loaded, coverage is empty for
     *  it and the guard fails closed rather than guessing. */
    private static final List<Font> COVERAGE_FONTS = loadCoverageFonts();

    private static List<Font> loadCoverageFonts() {
        String[] resources = {
            "net/sf/jasperreports/fonts/dejavu/DejaVuSans.ttf",
            "fonts/report/NotoSansCJKsc-Subset.otf",
            "fonts/report/NotoEmoji.ttf",
        };
        List<Font> fonts = new ArrayList<>();
        for (String resource : resources) {
            try (InputStream in = ReportFonts.class.getClassLoader()
                    .getResourceAsStream(resource)) {
                if (in != null) {
                    fonts.add(Font.createFont(Font.TRUETYPE_FONT, in));
                }
            } catch (Exception ignored) {
                // Fail closed: an unloadable bundled font
                // contributes no coverage (see class contract).
            }
        }
        return List.copyOf(fonts);
    }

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
        // Joiners / BOM carry no glyph of their own; the
        // clusters around them are checked code point by code
        // point. Control whitespace is layout, not a glyph.
        if (cp == 0x200C || cp == 0x200D || cp == 0xFEFF
                || cp == '\n' || cp == '\r' || cp == '\t') {
            return true;
        }
        for (Font font : COVERAGE_FONTS) {
            if (font.canDisplay(cp)) {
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
