package com.example.spike.report.domain;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * One hyperlink model for the whole report path (QASEC-02):
 * the definition validator, the Jasper design compiler and the
 * HTML href filter all derive from these patterns, so a target
 * the validator accepts can never be refused (500) by the
 * renderer, and a target the renderer would emit can never
 * bypass the validator. Targets are exactly one of: a fixed
 * http/https/mailto URL, or an internal bookmark anchor key
 * that must exist in the same definition (cross-checked by
 * the validator).
 */
public final class ReportHyperlinkPolicy {

    public static final Pattern ANCHOR_KEY =
            Pattern.compile("^[A-Za-z][A-Za-z0-9_-]{0,63}$");

    public static final Pattern URL = Pattern.compile(
            "^(?:https?://(?:[A-Za-z0-9-]+\\.)+[A-Za-z]{2,}"
                    + "(?::[0-9]{1,5})?(?:/[^\\s\"'<>]*)?"
                    + "|mailto:[A-Za-z0-9._%+-]+@"
                    + "(?:[A-Za-z0-9-]+\\.)+[A-Za-z]{2,})$");

    /**
     * JasperReports HTML href allow-patterns, one per target
     * kind above. The href filter refuses (throws) any href
     * matching no allow pattern, so this list must cover every
     * target {@link #urlIssue} accepts plus the "#anchor" href
     * a LOCAL_ANCHOR hyperlink prints as. Patterns are anchored
     * by the filter's full-match semantics the same way the
     * previous single https pattern was.
     */
    public static final List<String[]> HREF_ALLOW_PATTERNS =
            List.of(
                    new String[]{"https", "https://.*"},
                    new String[]{"http", "http://.*"},
                    new String[]{"mailto",
                            "mailto:[A-Za-z0-9._%+-]+@"
                                    + "(?:[A-Za-z0-9-]+\\.)+"
                                    + "[A-Za-z]{2,}"},
                    new String[]{"anchor",
                            "#[A-Za-z][A-Za-z0-9_-]{0,63}"});

    private ReportHyperlinkPolicy() {
    }

    public static boolean isAnchorKey(String anchor) {
        return anchor != null && ANCHOR_KEY.matcher(anchor).matches();
    }

    /** Null when the fixed URL target is acceptable. */
    public static String urlIssue(String url) {
        if (url == null) {
            return "missing";
        }
        String lower = url.toLowerCase(Locale.ROOT);
        boolean mailto = lower.startsWith("mailto:");
        // Length cap plus encoded-control/backslash refusal:
        // %0a/%0d/%00 and \ in an annotation URL are header/
        // viewer confusion tricks, never a fixed https link.
        if (url.length() > 2_048
                || !URL.matcher(url).matches()
                || (!mailto && url.contains("@"))
                || url.contains("\\")
                || lower.contains("%0a") || lower.contains("%0d")
                || lower.contains("%00") || !validPort(url)) {
            return "url";
        }
        return null;
    }

    private static boolean validPort(String url) {
        java.util.regex.Matcher matcher = Pattern
                .compile("^https?://[^/:]+:([0-9]{1,5})(?:/|$)")
                .matcher(url);
        return !matcher.find()
                || Integer.parseInt(matcher.group(1)) <= 65_535;
    }
}
