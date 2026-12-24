package com.example.spike.form.application;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * Server-side HTML sanitizer for {@code richText} values, applied on every
 * submit (including {@code ignoreValidation} outcomes) before the value is
 * stored, so a stored richText variable can be rendered as HTML elsewhere
 * without script injection.
 *
 * <p>Allowlist: {@code b, strong, i, em, u, s, p, h2, h3, blockquote,
 * code, pre, ul, ol, li, br, hr, a} — exactly the markup the richText
 * toolbar can produce. The only
 * surviving attribute is {@code a[href]} with an {@code http://} or
 * {@code https://} URL (a {@code javascript:}/relative href is dropped, the
 * link text stays). {@code script}/{@code style} elements are removed with
 * their content; every other tag is stripped but its text is kept. Event
 * handler attributes ({@code on*}) and all other attributes never survive.
 * Text nodes are escaped ({@code &} unless it starts an entity, {@code <},
 * {@code >}).
 */
@Component
public class RichTextSanitizer {

    private static final Set<String> ALLOWED_TAGS = Set.of(
            "b", "strong", "i", "em", "u", "s", "p", "h2", "h3",
            "blockquote", "code", "pre", "ul", "ol", "li", "br", "hr", "a");

    /** Elements removed together with their content. */
    private static final Set<String> DROP_WITH_CONTENT = Set.of("script", "style");

    private static final Pattern TAG = Pattern.compile(
            "<\\s*(/?)\\s*([a-zA-Z][a-zA-Z0-9]*)((?:[^>\"']|\"[^\"]*\"|'[^']*')*?)(/?)\\s*>");
    private static final Pattern HREF = Pattern.compile(
            "(?i)\\bhref\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))");
    private static final Pattern BARE_AMPERSAND = Pattern.compile(
            "&(?!(?:#\\d+|#[xX][0-9a-fA-F]+|[a-zA-Z][a-zA-Z0-9]+);)");

    public String sanitize(String html) {
        if (html == null) {
            return null;
        }
        StringBuilder out = new StringBuilder(html.length());
        Matcher matcher = TAG.matcher(html);
        int cursor = 0;
        String dropping = null;
        while (matcher.find()) {
            if (dropping == null) {
                out.append(escapeText(html.substring(cursor, matcher.start())));
            }
            cursor = matcher.end();
            boolean closing = !matcher.group(1).isEmpty();
            String tag = matcher.group(2).toLowerCase(Locale.ROOT);
            if (dropping != null) {
                if (closing && dropping.equals(tag)) {
                    dropping = null;
                }
                continue;
            }
            if (DROP_WITH_CONTENT.contains(tag)) {
                if (!closing && matcher.group(4).isEmpty()) {
                    dropping = tag;
                }
                continue;
            }
            if (!ALLOWED_TAGS.contains(tag)) {
                continue;
            }
            if (closing) {
                if (!"br".equals(tag) && !"hr".equals(tag)) {
                    out.append("</").append(tag).append('>');
                }
                continue;
            }
            if ("br".equals(tag) || "hr".equals(tag)) {
                out.append('<').append(tag).append('>');
                continue;
            }
            out.append('<').append(tag);
            if ("a".equals(tag)) {
                String href = safeHref(matcher.group(3));
                if (href != null) {
                    out.append(" href=\"").append(escapeAttribute(href)).append('"');
                }
            }
            out.append('>');
            if (!matcher.group(4).isEmpty()) {
                out.append("</").append(tag).append('>');
            }
        }
        if (dropping == null) {
            out.append(escapeText(html.substring(cursor)));
        }
        return out.toString();
    }

    /** Only absolute http(s) hrefs survive; anything else drops the attribute. */
    private String safeHref(String attributes) {
        if (attributes == null) {
            return null;
        }
        Matcher matcher = HREF.matcher(attributes);
        if (!matcher.find()) {
            return null;
        }
        String href = matcher.group(1) != null ? matcher.group(1)
                : matcher.group(2) != null ? matcher.group(2) : matcher.group(3);
        if (href == null) {
            return null;
        }
        // Browsers ignore whitespace/control characters inside the scheme,
        // so strip them before checking (e.g. "java\tscript:").
        String compact = href.replaceAll("[\\s\\p{Cntrl}]", "");
        String lower = compact.toLowerCase(Locale.ROOT);
        return lower.startsWith("http://") || lower.startsWith("https://") ? compact : null;
    }

    private String escapeText(String text) {
        return BARE_AMPERSAND.matcher(text).replaceAll("&amp;")
                .replace("<", "&lt;").replace(">", "&gt;");
    }

    private String escapeAttribute(String value) {
        return value.replace("&", "&amp;").replace("\"", "&quot;")
                .replace("<", "&lt;").replace(">", "&gt;");
    }
}
