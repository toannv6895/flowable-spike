package com.example.spike.comments.domain;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sanitizes a rich-text comment body and extracts its plain text.
 *
 * <p>Stored HTML may contain only {@code p, br, strong, em, u, ul, ol,
 * li, a} ({@code b}/{@code i} are normalized to {@code strong}/
 * {@code em}); the only surviving attribute is {@code a[href]} with an
 * absolute {@code http://} or {@code https://} URL. Script-like
 * elements ({@code script, style, iframe, object, embed, svg, math,
 * template, noscript, title, textarea}) are dropped with their
 * content; every other tag is stripped but its text is kept, and all
 * attributes — event handlers included — never survive. Unclosed or
 * mis-nested tags are rebalanced so the stored markup is always
 * well-nested. Text nodes are entity-decoded once and re-escaped, so
 * the output is canonical and safe to render as HTML.
 *
 * <p>The plain-text extract (block boundaries and {@code br} become
 * newlines) is what mention parsing, search and notification excerpts
 * consume; an {@code @userId} inside an {@code href} is not text and
 * therefore never becomes a mention.
 */
public final class CommentBodySanitizer {

    /** Sanitized HTML plus its plain-text extract. */
    public record SanitizedBody(String html, String text) {
    }

    private static final Set<String> ALLOWED_TAGS = Set.of(
            "p", "br", "strong", "em", "u", "ul", "ol", "li", "a");
    private static final Map<String, String> NORMALIZED_TAGS =
            Map.of("b", "strong", "i", "em");
    private static final Set<String> DROP_WITH_CONTENT = Set.of(
            "script", "style", "iframe", "object", "embed", "svg",
            "math", "template", "noscript", "title", "textarea");
    private static final Set<String> BLOCK_TAGS = Set.of(
            "p", "ul", "ol", "li");

    private static final Pattern TOKEN = Pattern.compile(
            "<!--.*?-->|<!--.*\\z"
                    + "|<!\\[CDATA\\[(.*?)]]>"
                    + "|<\\?.*?\\?>|<\\?.*\\z"
                    + "|<![^>]*>"
                    + "|<\\s*(/?)\\s*([a-zA-Z][a-zA-Z0-9]*)"
                    + "((?:[^>\"']|\"[^\"]*\"|'[^']*')*?)(/?)\\s*>",
            Pattern.DOTALL);
    private static final Pattern HREF = Pattern.compile(
            "(?i)(?<![-\\w])href\\s*=\\s*"
                    + "(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))");
    private static final Pattern ENTITY = Pattern.compile(
            "&(#\\d+|#[xX][0-9a-fA-F]+|[a-zA-Z][a-zA-Z0-9]+);");
    private static final Map<String, String> NAMED_ENTITIES = Map.ofEntries(
            Map.entry("amp", "&"), Map.entry("lt", "<"),
            Map.entry("gt", ">"), Map.entry("quot", "\""),
            Map.entry("apos", "'"), Map.entry("nbsp", "\u00a0"),
            Map.entry("Tab", "\t"), Map.entry("NewLine", "\n"),
            Map.entry("colon", ":"), Map.entry("sol", "/"),
            Map.entry("bsol", "\\"), Map.entry("lpar", "("),
            Map.entry("rpar", ")"), Map.entry("semi", ";"),
            Map.entry("equals", "="), Map.entry("quest", "?"),
            Map.entry("commat", "@"), Map.entry("period", "."));

    public SanitizedBody sanitize(String rawHtml) {
        if (rawHtml == null) {
            return new SanitizedBody(null, "");
        }
        StringBuilder html = new StringBuilder(rawHtml.length());
        StringBuilder text = new StringBuilder(rawHtml.length());
        Deque<String> open = new ArrayDeque<>();
        Matcher matcher = TOKEN.matcher(rawHtml);
        int cursor = 0;
        String dropping = null;
        int dropDepth = 0;
        while (matcher.find()) {
            if (dropping == null) {
                appendText(html, text,
                        rawHtml.substring(cursor, matcher.start()));
            }
            cursor = matcher.end();
            if (matcher.group(1) != null) {
                // CDATA: literal text, never markup.
                if (dropping == null) {
                    appendText(html, text, matcher.group(1));
                }
                continue;
            }
            if (matcher.group(3) == null) {
                // Comment, processing instruction or declaration.
                continue;
            }
            boolean closing = !matcher.group(2).isEmpty();
            boolean selfClosing = !matcher.group(5).isEmpty();
            String tag = matcher.group(3).toLowerCase(Locale.ROOT);
            tag = NORMALIZED_TAGS.getOrDefault(tag, tag);
            if (dropping != null) {
                if (tag.equals(dropping)) {
                    if (closing) {
                        if (--dropDepth == 0) {
                            dropping = null;
                        }
                    } else if (!selfClosing) {
                        dropDepth++;
                    }
                }
                continue;
            }
            if (DROP_WITH_CONTENT.contains(tag)) {
                if (!closing && !selfClosing) {
                    dropping = tag;
                    dropDepth = 1;
                }
                continue;
            }
            if (!ALLOWED_TAGS.contains(tag)) {
                continue;
            }
            if (closing) {
                closeTag(html, text, open, tag);
                continue;
            }
            if ("br".equals(tag)) {
                html.append("<br>");
                text.append('\n');
                continue;
            }
            prepareOpen(html, text, open, tag);
            if (BLOCK_TAGS.contains(tag)) {
                breakLine(text);
            }
            html.append('<').append(tag);
            if ("a".equals(tag)) {
                String href = safeHref(matcher.group(4));
                if (href != null) {
                    html.append(" href=\"")
                            .append(escapeAttribute(href)).append('"');
                }
            }
            html.append('>');
            if (selfClosing) {
                html.append("</").append(tag).append('>');
                if (BLOCK_TAGS.contains(tag)) {
                    breakLine(text);
                }
            } else {
                open.push(tag);
            }
        }
        if (dropping == null) {
            appendText(html, text, rawHtml.substring(cursor));
        }
        while (!open.isEmpty()) {
            String tag = open.pop();
            html.append("</").append(tag).append('>');
            if (BLOCK_TAGS.contains(tag)) {
                breakLine(text);
            }
        }
        return new SanitizedBody(html.toString().trim(),
                normalizeText(text.toString()));
    }

    /** Auto-close rules editors rely on: p/li/a never nest in themselves. */
    private void prepareOpen(StringBuilder html, StringBuilder text,
                             Deque<String> open, String tag) {
        if ("p".equals(tag) || "ul".equals(tag) || "ol".equals(tag)) {
            closeTag(html, text, open, "p");
        }
        if ("a".equals(tag)) {
            closeTag(html, text, open, "a");
        }
        if ("li".equals(tag)) {
            // Close a previous li of the same list, not an outer one.
            for (String candidate : open) {
                if ("ul".equals(candidate) || "ol".equals(candidate)) {
                    break;
                }
                if ("li".equals(candidate)) {
                    closeTag(html, text, open, "li");
                    break;
                }
            }
        }
    }

    private void closeTag(StringBuilder html, StringBuilder text,
                          Deque<String> open, String tag) {
        if ("br".equals(tag) || !open.contains(tag)) {
            return;
        }
        while (!open.isEmpty()) {
            String top = open.pop();
            html.append("</").append(top).append('>');
            if (BLOCK_TAGS.contains(top)) {
                breakLine(text);
            }
            if (top.equals(tag)) {
                break;
            }
        }
    }

    /** One newline at a block boundary, never a stack of them. */
    private void breakLine(StringBuilder text) {
        if (text.length() > 0
                && text.charAt(text.length() - 1) != '\n') {
            text.append('\n');
        }
    }

    private void appendText(StringBuilder html, StringBuilder text,
                            String raw) {
        if (raw.isEmpty()) {
            return;
        }
        String decoded = decodeEntities(raw)
                .replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", "");
        html.append(escapeText(decoded));
        text.append(decoded.replace('\u00a0', ' '));
    }

    /**
     * Only absolute http(s) URLs with a host survive. Entities are
     * decoded and whitespace/control characters removed before the
     * scheme check, because browsers do the same ({@code &#106;ava…},
     * {@code java&Tab;script:}). The first href wins, as in browsers.
     */
    private String safeHref(String attributes) {
        if (attributes == null) {
            return null;
        }
        Matcher matcher = HREF.matcher(attributes);
        if (!matcher.find()) {
            return null;
        }
        String href = matcher.group(1) != null ? matcher.group(1)
                : matcher.group(2) != null ? matcher.group(2)
                : matcher.group(3);
        if (href == null) {
            return null;
        }
        String compact = decodeEntities(href)
                .replaceAll("[\\s\\p{Cntrl}]", "");
        String lower = compact.toLowerCase(Locale.ROOT);
        int schemeEnd = lower.startsWith("https://") ? 8
                : lower.startsWith("http://") ? 7 : -1;
        if (schemeEnd < 0) {
            return null;
        }
        String authority = compact.substring(schemeEnd)
                .split("[/?#]", 2)[0];
        if (authority.isEmpty() || authority.contains("\\")) {
            return null;
        }
        return compact;
    }

    private String decodeEntities(String value) {
        Matcher matcher = ENTITY.matcher(value);
        StringBuilder out = new StringBuilder(value.length());
        while (matcher.find()) {
            String body = matcher.group(1);
            String replacement;
            if (body.startsWith("#")) {
                replacement = decodeNumeric(body);
            } else {
                replacement = NAMED_ENTITIES.get(body);
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(
                    replacement != null ? replacement : matcher.group()));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private String decodeNumeric(String body) {
        try {
            int codePoint = body.charAt(1) == 'x' || body.charAt(1) == 'X'
                    ? Integer.parseInt(body.substring(2), 16)
                    : Integer.parseInt(body.substring(1));
            if (codePoint <= 0 || codePoint > 0x10FFFF
                    || (codePoint >= 0xD800 && codePoint <= 0xDFFF)) {
                return "\ufffd";
            }
            return new String(Character.toChars(codePoint));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String normalizeText(String text) {
        StringBuilder out = new StringBuilder(text.length());
        int blankLines = 0;
        for (String line : text.split("\n", -1)) {
            String trimmed = line.replaceAll("[ \\t]+", " ").trim();
            if (trimmed.isEmpty()) {
                blankLines++;
                continue;
            }
            if (out.length() > 0) {
                out.append(blankLines > 0 ? "\n\n" : "\n");
            }
            out.append(trimmed);
            blankLines = 0;
        }
        return out.toString();
    }

    private String escapeText(String value) {
        return value.replace("&", "&amp;")
                .replace("<", "&lt;").replace(">", "&gt;")
                .replace("\u00a0", "&nbsp;");
    }

    private String escapeAttribute(String value) {
        return value.replace("&", "&amp;").replace("\"", "&quot;")
                .replace("<", "&lt;").replace(">", "&gt;");
    }
}
