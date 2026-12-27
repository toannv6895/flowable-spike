package com.example.spike.report.domain;

import java.util.List;
import java.util.Set;

/**
 * Bundled font registry (2026-12-27). Designer font choice is an
 * allowlist, never free-form: an unregistered family would
 * silently fall back at print/export time (RG-FNT-001).
 *
 * <p>Families come from jasperreports-fonts 7.1.1 (DejaVu,
 * permissive license, full Vietnamese coverage, pdfEmbedded)
 * plus the local Noto Emoji (SIL OFL 1.1) font set "Report Sans".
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
            "Noto Emoji");

    private static final Set<String> REGISTERED = Set.copyOf(FAMILIES);

    private ReportFonts() {
    }

    public static boolean isRegistered(String family) {
        return family != null && REGISTERED.contains(family);
    }

    /** Authored family if registered, else the default set. */
    public static String resolve(String family) {
        return isRegistered(family) ? family : DEFAULT;
    }

    /** First registered of the candidates, else default. */
    public static String resolve(String... candidates) {
        for (String candidate : candidates) {
            if (isRegistered(candidate)) {
                return candidate;
            }
        }
        return DEFAULT;
    }

    /** XLSX/DOCX have no font-set concept: the set and the emoji
     *  family export as DejaVu Sans, viewer falls back per run. */
    public static String exportFamily(String family) {
        String resolved = resolve(family);
        return DEFAULT.equals(resolved)
                || "Noto Emoji".equals(resolved)
                ? "DejaVu Sans" : resolved;
    }
}
