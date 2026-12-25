package com.example.spike.report.domain;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sanitises RICH_TEXT markup down to the JasperReports "styled"
 * subset this product allows: {@code <b> <i> <u> <br/>} and
 * {@code <font color="#rrggbb" size="6..72">}. Every other tag is
 * stripped (script/style content dropped entirely), text nodes are
 * escaped, and unclosed allowed tags are closed, so designer markup
 * can never inject styled-markup features outside the allowlist
 * (style references, anchors, expressions).
 */
public final class ReportRichTextSanitizer {

    private static final Set<String> ALLOWED = Set.of("b", "i", "u", "font");
    private static final Pattern TAG = Pattern.compile(
            "<\\s*(/?)\\s*([A-Za-z][A-Za-z0-9]*)([^>]*)>");
    private static final Pattern COLOR = Pattern.compile(
            "(?i)color\\s*=\\s*\"(#[0-9A-Fa-f]{6})\"");
    private static final Pattern SIZE = Pattern.compile(
            "(?i)size\\s*=\\s*\"([0-9]{1,2})\"");

    private ReportRichTextSanitizer() {
    }

    public static String sanitize(String markup) {
        if (markup == null || markup.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(markup.length());
        Deque<String> open = new ArrayDeque<>();
        Matcher matcher = TAG.matcher(markup);
        int cursor = 0;
        String dropping = null;
        while (matcher.find()) {
            if (dropping == null) {
                appendText(out, markup.substring(cursor, matcher.start()));
            }
            cursor = matcher.end();
            boolean closing = "/".equals(matcher.group(1));
            String name = matcher.group(2).toLowerCase(Locale.ROOT);
            String attrs = matcher.group(3) == null ? "" : matcher.group(3);
            if (dropping != null) {
                if (closing && dropping.equals(name)) {
                    dropping = null;
                }
                continue;
            }
            if (!closing && ("script".equals(name) || "style".equals(name))) {
                dropping = name;
                continue;
            }
            if ("br".equals(name)) {
                if (!closing) {
                    out.append("<br/>");
                }
                continue;
            }
            if (!ALLOWED.contains(name)) {
                continue;
            }
            if (closing) {
                if (open.contains(name)) {
                    while (!open.isEmpty()) {
                        String top = open.pop();
                        out.append("</").append(top).append('>');
                        if (top.equals(name)) {
                            break;
                        }
                    }
                }
                continue;
            }
            if (attrs.trim().endsWith("/")) {
                continue;
            }
            out.append('<').append(name);
            if ("font".equals(name)) {
                Matcher color = COLOR.matcher(attrs);
                if (color.find()) {
                    out.append(" color=\"").append(color.group(1)).append('"');
                }
                Matcher size = SIZE.matcher(attrs);
                if (size.find()) {
                    int points = Integer.parseInt(size.group(1));
                    if (points >= 6 && points <= 72) {
                        out.append(" size=\"").append(points).append('"');
                    }
                }
            }
            out.append('>');
            open.push(name);
        }
        if (dropping == null) {
            appendText(out, markup.substring(cursor));
        }
        while (!open.isEmpty()) {
            out.append("</").append(open.pop()).append('>');
        }
        return out.toString();
    }

    private static void appendText(StringBuilder out, String text) {
        out.append(text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\r\n", "<br/>")
                .replace("\n", "<br/>"));
    }
}
