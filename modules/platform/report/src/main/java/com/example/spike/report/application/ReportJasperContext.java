package com.example.spike.report.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

import net.sf.jasperreports.engine.DefaultJasperReportsContext;
import net.sf.jasperreports.engine.JasperReportsContext;
import net.sf.jasperreports.engine.SimpleJasperReportsContext;

/**
 * Fail-closed JasperReports context (parity28-d D1, 2026-12-28).
 * Production rewrite of the spike SandboxContext mechanism
 * (spike-ireport-model 94af5984, probed on JasperReports 7.1.1):
 * the report class filter is OFF by default
 * (net.sf.jasperreports.report.class.filter.enabled=false in
 * default.jasperreports.properties), so every compile/fill/export
 * path must run under a context with the filter on and a minimal
 * whitelist. Static JasperCompileManager/JasperFillManager
 * shortcuts and DynamicJasper's internal compile use the default
 * context, therefore the same fence is also installed on
 * DefaultJasperReportsContext: no path can silently fall back to
 * filter-off. The AST allowlist (JasperExpressionCompiler) stays
 * the primary boundary; this is defence in depth if a foreign
 * JRXML/expression ever reaches compile/fill.
 *
 * Whitelist beyond JasperReports defaults: only what generated
 * expressions actually reference (ReportMath,
 * ReportExpressionFunctions, StringConcatFactory for invokedynamic
 * concat, java.time field types, MathContext/RoundingMode).
 * Dangerous default groups are narrowed: java.sql.Connection,
 * EntityManager, InputStream, Document, Mondrian Member and the
 * CSV/JSON data sources are removed from the report-visible set.
 */
public final class ReportJasperContext {

    public static final String PROP_FILTER_ENABLED =
            "net.sf.jasperreports.report.class.filter.enabled";
    public static final String PROP_WHITELIST =
            "net.sf.jasperreports.report.class.whitelist.parity28d";

    static final List<String> EXTRA_WHITELIST = List.of(
            "java.lang.invoke.StringConcatFactory",
            "com.example.spike.report.domain.ReportMath",
            "com.example.spike.report.domain.ReportExpressionFunctions",
            "com.example.spike.report.domain.ReportImageSource",
            "com.example.spike.report.domain.ReportRotatedText",
            "com.example.spike.report.domain.ReportBarcodeRenderer",
            "com.example.spike.report.domain.ReportChartCustomizers",
            "com.example.spike.report.domain.ReportChartCustomizers$Doughnut",
            "com.example.spike.report.domain.ReportChartCustomizers$CategoryLabels",
            "com.example.spike.report.domain.ReportChartCustomizers$Sparkline",
            "com.example.spike.report.domain.ReportChartCustomizers$CoordinateMap",
            "java.time.LocalDate",
            "java.time.LocalDateTime",
            "java.time.OffsetDateTime",
            "java.time.Instant",
            "java.time.ZoneId",
            "java.time.format.DateTimeFormatter",
            "java.math.MathContext",
            "java.math.RoundingMode",
            // DynamicJasper generated expressions (server AST
            // CustomExpression objects, DJ scriptlet accessors).
            "ar.com.fdvs.dj.domain.CustomExpression",
            "ar.com.fdvs.dj.core.DJDefaultScriptlet");

    /** Narrowed replacement for the default jasperreports.java group. */
    static final String JAVA_GROUP = String.join(",",
            "java.lang.Object", "java.lang.String",
            "java.lang.Boolean", "java.lang.Integer",
            "java.lang.Long", "java.lang.Double",
            "java.lang.Float", "java.lang.Short",
            "java.lang.Byte", "java.lang.Character",
            "java.lang.Math", "java.lang.StringBuilder",
            "java.text.DecimalFormatSymbols",
            "java.util.Collection", "java.util.List", "java.util.Set",
            "java.util.Map", "java.util.HashMap", "java.util.ArrayList",
            "java.util.Arrays", "java.util.Locale", "java.util.TimeZone",
            "java.lang.Comparable", "java.util.Comparator",
            "java.text.Collator", "java.lang.CharSequence",
            "java.lang.Number", "java.math.BigInteger",
            "java.math.BigDecimal", "java.util.Date", "java.sql.Date",
            "java.sql.Time", "java.sql.Timestamp",
            "java.text.Format", "java.text.NumberFormat", "java.text.DecimalFormat",
            "java.text.DateFormat", "java.text.SimpleDateFormat",
            "java.awt.Color", "java.awt.Image",
            "java.awt.image.BufferedImage",
            "java.awt.Graphics2D", "java.awt.Font");

    /** Narrowed data-source group: no CSV/JSON/file-fed sources. */
    static final String DATA_SOURCE_GROUP = String.join(",",
            "net.sf.jasperreports.engine.JRDataSource",
            "net.sf.jasperreports.engine.fill.SortedDataSource",
            "net.sf.jasperreports.engine.JREmptyDataSource",
            "net.sf.jasperreports.engine.data.JRBeanCollectionDataSource",
            "net.sf.jasperreports.engine.data.JRMapCollectionDataSource");

    private static final List<String[]> FENCE = fence();

    private static List<String[]> fence() {
        List<String[]> fence =
                new java.util.ArrayList<>(List.of(
            new String[]{PROP_FILTER_ENABLED, "true"},
            new String[]{PROP_WHITELIST,
                    String.join(",", EXTRA_WHITELIST)},
            new String[]{"net.sf.jasperreports.report.class.whitelist"
                    + ".jasperreports.java", JAVA_GROUP},
            new String[]{"net.sf.jasperreports.report.class.whitelist"
                    + ".jasperreports.data.sources", DATA_SOURCE_GROUP},
            // Deserialization of compiled templates/prints stays
            // filtered (already default true; pin it explicitly).
            new String[]{"net.sf.jasperreports.deserialization"
                    + ".class.filter.enabled", "true"},
            // No file repository, no query clause tricks, no
            // repository URL loading, hyperlink hrefs filtered.
            new String[]{"net.sf.jasperreports.default.file"
                    + ".repository.enabled", "false"},
            new String[]{"net.sf.jasperreports.query.parameter"
                    + ".clause.enabled", "false"},
            new String[]{"net.sf.jasperreports.repository.url"
                    + ".filter.enabled", "true"},
            new String[]{"net.sf.jasperreports.web.resource"
                    + ".filter.enabled", "true"},
            new String[]{"net.sf.jasperreports.export.html.href"
                    + ".filter.enabled", "true"}
            // Only validator-accepted hyperlink targets survive
            // HTML export (QASEC-02 shared model): https/http/
            // mailto URLs and internal #anchor hrefs. A target
            // matching no allow pattern makes the href filter
            // throw, which is how mailto/anchor exports 500ed.
            ));
        fence.addAll(List.of(hrefAllowPatterns()));
        return List.copyOf(fence);
    }

    private static String[][] hrefAllowPatterns() {
        return com.example.spike.report.domain
                .ReportHyperlinkPolicy.HREF_ALLOW_PATTERNS.stream()
                .map(p -> new String[]{
                        "net.sf.jasperreports.export.html.href"
                                + ".allow.pattern." + p[0], p[1]})
                .toArray(String[][]::new);
    }

    static {
        installDefaults();
    }

    /**
     * Tenant font families for the render on this thread only
     * (lane D). Attached as context extensions in {@link
     * #create()}; never installed on the default context, so a
     * tenant font cannot leak into another tenant's render.
     */
    private static final ThreadLocal<java.util.List<
            net.sf.jasperreports.engine.fonts.FontFamily>>
            TENANT_FONTS = new ThreadLocal<>();

    private static final ThreadLocal<net.sf.jasperreports.repo
            .RepositoryService> TENANT_FONT_REPO =
            new ThreadLocal<>();

    public static <T> T withFontFamilies(
            java.util.List<net.sf.jasperreports.engine.fonts
                    .FontFamily> families,
            java.util.concurrent.Callable<T> work) throws Exception {
        return withFontFamilies(families, null, work);
    }

    public static <T> T withFontFamilies(
            java.util.List<net.sf.jasperreports.engine.fonts
                    .FontFamily> families,
            net.sf.jasperreports.repo.RepositoryService repository,
            java.util.concurrent.Callable<T> work) throws Exception {
        if ((families == null || families.isEmpty())
                && repository == null) {
            return work.call();
        }
        java.util.List<net.sf.jasperreports.engine.fonts
                .FontFamily> previous = TENANT_FONTS.get();
        net.sf.jasperreports.repo.RepositoryService previousRepo =
                TENANT_FONT_REPO.get();
        TENANT_FONTS.set(families);
        TENANT_FONT_REPO.set(repository);
        try {
            return work.call();
        } finally {
            if (previous == null) {
                TENANT_FONTS.remove();
            } else {
                TENANT_FONTS.set(previous);
            }
            if (previousRepo == null) {
                TENANT_FONT_REPO.remove();
            } else {
                TENANT_FONT_REPO.set(previousRepo);
            }
        }
    }

    private ReportJasperContext() {
    }

    /** Install the fence on the JVM-wide default context so static
     * shortcuts and DynamicJasper internal compiles are fenced too. */
    public static void installDefaults() {
        JasperReportsContext defaults =
                DefaultJasperReportsContext.getInstance();
        for (String[] property : FENCE) {
            defaults.setProperty(property[0], property[1]);
        }
    }

    /** Fresh fenced context for one compile/fill/export operation. */
    public static JasperReportsContext create() {
        SimpleJasperReportsContext context =
                new SimpleJasperReportsContext();
        for (String[] property : FENCE) {
            context.setProperty(property[0], property[1]);
        }
        // Compiler classpath (fat-jar extraction) lives on the
        // default context; carry it over or expression javac
        // cannot see ReportMath inside the Boot jar.
        String classpath = DefaultJasperReportsContext.getInstance()
                .getProperty(
                        "net.sf.jasperreports.compiler.classpath");
        if (classpath != null && !classpath.isBlank()) {
            context.setProperty(
                    "net.sf.jasperreports.compiler.classpath",
                    classpath);
        }
        String tempDir = DefaultJasperReportsContext.getInstance()
                .getProperty("net.sf.jasperreports.compiler.temp.dir");
        if (tempDir != null && !tempDir.isBlank()) {
            context.setProperty(
                    "net.sf.jasperreports.compiler.temp.dir", tempDir);
        }
        java.util.List<net.sf.jasperreports.engine.fonts
                .FontFamily> tenantFonts = TENANT_FONTS.get();
        if (tenantFonts != null && !tenantFonts.isEmpty()) {
            context.setExtensions(
                    net.sf.jasperreports.engine.fonts
                            .FontFamily.class,
                    tenantFonts);
        }
        net.sf.jasperreports.repo.RepositoryService fontRepo =
                TENANT_FONT_REPO.get();
        if (fontRepo != null) {
            // Exact-name in-memory tenant font bytes only; the
            // default file repository stays disabled by fence.
            context.setExtensions(
                    net.sf.jasperreports.repo
                            .RepositoryService.class,
                    java.util.List.of(fontRepo));
        }
        return context;
    }

    /** Stable hash of the fence configuration; part of the compile
     * cache key so a whitelist change never serves a report
     * compiled under a different fence. */
    public static String configHash() {
        StringBuilder canonical = new StringBuilder();
        for (String[] property : FENCE) {
            canonical.append(property[0]).append('=')
                    .append(property[1]).append('\n');
        }
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256").digest(canonical.toString()
                            .getBytes(StandardCharsets.UTF_8)))
                    .substring(0, 16);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static boolean filterEnabled(JasperReportsContext context) {
        return "true".equals(context.getProperty(PROP_FILTER_ENABLED));
    }
}
