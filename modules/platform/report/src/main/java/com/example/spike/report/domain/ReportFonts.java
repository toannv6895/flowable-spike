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
    public static String resolve(String family) {
        if (!isRegistered(family)) {
            return DEFAULT;
        }
        return switch (family) {
            case "DejaVu Sans Mono" -> "Report Mono";
            case "Noto Emoji" -> DEFAULT;
            default -> family;
        };
    }

    /** First registered of the candidates, else default. */
    public static String resolve(String... candidates) {
        for (String candidate : candidates) {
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
            case DEFAULT -> "DejaVu Sans";
            default -> resolve(family);
        };
    }
}
