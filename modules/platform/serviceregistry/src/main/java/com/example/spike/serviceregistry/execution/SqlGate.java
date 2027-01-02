package com.example.spike.serviceregistry.execution;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Single-statement SQL verb gate for DATABASE operations.
 * SELECT/WITH-read is a read; INSERT/UPDATE/DELETE is a write;
 * everything else (DDL, CALL, multi-statement, comments,
 * SELECT INTO, locking reads, UPDATE/DELETE without WHERE)
 * is refused before any connection is opened.
 */
public final class SqlGate {

    public enum Kind { READ, WRITE, INVALID }

    private static final Pattern WORD = Pattern.compile(
            "[a-z]+");
    private static final Pattern LITERAL = Pattern.compile(
            "'(?:[^']|'')*'");

    private SqlGate() {
    }

    public static Kind classify(String sql) {
        if (sql == null || sql.isBlank()) {
            return Kind.INVALID;
        }
        String value = sql.trim();
        if (value.endsWith(";")) {
            value = value.substring(0, value.length() - 1).trim();
        }
        String scrubbed = LITERAL.matcher(value).replaceAll("''")
                .toLowerCase(Locale.ROOT);
        if (scrubbed.contains(";") || scrubbed.contains("--")
                || scrubbed.contains("/*")
                || scrubbed.indexOf(0) >= 0) {
            return Kind.INVALID;
        }
        var matcher = WORD.matcher(scrubbed);
        if (!matcher.find()) {
            return Kind.INVALID;
        }
        String verb = matcher.group();
        return switch (verb) {
            case "select" -> hasWord(scrubbed, "into")
                    || scrubbed.contains("for update")
                    || scrubbed.contains("for share")
                    ? Kind.INVALID : Kind.READ;
            case "with" -> hasWord(scrubbed, "insert")
                    || hasWord(scrubbed, "update")
                    || hasWord(scrubbed, "delete")
                    || hasWord(scrubbed, "merge")
                    || !hasWord(scrubbed, "select")
                    ? Kind.INVALID : Kind.READ;
            case "insert" -> Kind.WRITE;
            case "update", "delete" -> hasWord(scrubbed, "where")
                    ? Kind.WRITE : Kind.INVALID;
            default -> Kind.INVALID;
        };
    }

    public static String verb(String sql) {
        if (sql == null) {
            return "";
        }
        var matcher = WORD.matcher(
                sql.trim().toLowerCase(Locale.ROOT));
        return matcher.find() ? matcher.group() : "";
    }

    private static boolean hasWord(String scrubbed, String word) {
        return Pattern.compile("\\b" + word + "\\b")
                .matcher(scrubbed).find();
    }
}
