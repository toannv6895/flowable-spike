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
 *
 * <p>Arial (devH, 2026-12-30, Toàn chốt tự tìm/tải): Arial
 * itself is proprietary Monotype and is never bundled. The
 * catalogue shows "Arial" and definitions keep that name, but
 * lowering maps it to the "Report Arial" set whose first
 * family is Arimo — metric-compatible with Arial (same
 * advance widths, no reflow), SIL OFL 1.1, bundled static
 * instances (Regular/Bold/Italic/BoldItalic) instantiated
 * from the google/fonts variable font, Vietnamese subset
 * verified 137/137 codepoints per file (fontTools cmap).
 * This is a metric equivalent, never claimed as real Arial.
 * A tenant-uploaded licensed Arial (font upload) overrides
 * the Arimo mapping at prepare time
 * (ReportTenantFontRegistry). XLSX/DOCX/HTML export keeps
 * the name "Arial" so viewers with a real Arial use it.
 */
public final class ReportFonts {

    public static final String DEFAULT = "Report Sans";

    public static final List<String> FAMILIES = List.of(
            DEFAULT,
            "Arial",
            "DejaVu Sans",
            "DejaVu Serif",
            "DejaVu Sans Condensed",
            "DejaVu Serif Condensed",
            "DejaVu Sans Mono",
            "Noto Emoji",
            "Noto Sans CJK SC");

    private static final Set<String> REGISTERED = Set.copyOf(FAMILIES);

    /**
     * Tenant-uploaded font reference as authored in a definition:
     * {@code tenant:<key>@v<version>}. The definition never names
     * a file or a raw family; the tenant font registry resolves
     * the reference (tenant scope + pinned version, fail-closed)
     * and rewrites it to an internal family name before compile.
     */
    public static final java.util.regex.Pattern TENANT_REF =
            java.util.regex.Pattern.compile(
                    "^tenant:([a-z][a-z0-9-]{2,63})@v([1-9][0-9]*)$");

    /** Internal family-name prefix only the registry may mint.
     *  Authored definitions carrying it are rejected by the
     *  validator, so a tenant cannot forge another tenant's
     *  internal name. */
    public static final String TENANT_INTERNAL_PREFIX = "TenantFont-";

    public static boolean isTenantRef(String family) {
        return family != null
                && TENANT_REF.matcher(family).matches();
    }

    public static boolean isTenantInternal(String family) {
        return family != null
                && family.startsWith(TENANT_INTERNAL_PREFIX);
    }

    /** What an authored definition may name: a bundled family or
     *  a tenant font reference. */
    public static boolean isAllowedAuthored(String family) {
        return isRegistered(family) || isTenantRef(family);
    }

    /**
     * Validator acceptance, including registry-minted internal
     * names on a prepared definition (the renderer re-validates
     * after preparation). Safe against forgery: an internal
     * name only resolves when that exact font was resolved for
     * the caller's tenant and registered on this render's
     * context; another tenant's internal name has no family
     * registered and fails at fill, never silently prints.
     * The designer mirror stays strict (never authors these).
     */
    public static boolean isAllowedInDefinition(String family) {
        return isAllowedAuthored(family)
                || (isTenantInternal(family)
                        && family.matches(
                                "TenantFont-[0-9a-f]{8}"
                                        + "-[a-z][a-z0-9-]{2,63}"
                                        + "-v[1-9][0-9]*"));
    }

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
            "Report Serif Condensed", "Report CJK",
            "Report Arial");

    public static String resolve(String family) {
        if (isTenantInternal(family)
                || (family != null && SETS.contains(family))) {
            // Tenant-internal: registry-minted name, registered
            // in the per-render JasperReportsContext by the
            // tenant font registry, never globally. Font sets
            // pass through as themselves.
            return family;
        }
        if (!isRegistered(family)) {
            // Includes an unresolved tenant: reference: the
            // service materialises refs fail-closed before
            // compile, so reaching here means a direct compiler
            // call; default set, never a silent raw family.
            return DEFAULT;
        }
        // Round 3 Must 2: every authored family lowers to a font
        // SET with cross-script fallback. A bare family silently
        // lost glyphs outside its own coverage (case-16: CJK and
        // Vietnamese detail rows vanished in PDF while the text
        // layer stayed correct).
        return switch (family) {
            case "Arial" -> "Report Arial";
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
            "fonts/report/Arimo-Regular.ttf",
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

    /**
     * First usable of the candidates, else default. A
     * registry-minted tenant-internal name is usable (the
     * family is registered on this render's context by
     * prepare()); dropping it here silently fell back to the
     * default font for tenant fonts named through a style
     * (QA đội D FAIL-2, 2026-12-29). Authored forged internal
     * names never reach compile: prepare() refuses them.
     * Font-set names pass through resolve() unchanged.
     */
    public static String resolve(String... candidates) {
        for (String candidate : candidates) {
            if (isTenantInternal(candidate)
                    || (candidate != null && SETS.contains(candidate))
                    || isRegistered(candidate)) {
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
            case "Report Arial" -> "Arial";
            case DEFAULT -> "DejaVu Sans";
            default -> resolve(family);
        };
    }
}
