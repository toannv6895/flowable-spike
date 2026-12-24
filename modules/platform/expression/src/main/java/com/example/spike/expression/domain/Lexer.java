package com.example.spike.expression.domain;

import java.util.ArrayList;
import java.util.List;

import com.example.spike.expression.api.ErrorCodes;
import com.example.spike.expression.api.ExpressionException;

/**
 * Tách token bề mặt cú pháp tương thích {@code expression.ts} cộng
 * tổng hợp/ngày: literal số thập phân (kể cả mũ), chuỗi nháy đơn/kép
 * với escape tường minh, định danh ASCII (kể cả {@code $}), toán tử.
 * Mọi ký tự khác ({@code ; = [ ] { } ` & |} đơn) là lỗi parse tại vị
 * trí của nó — không có gán, không truy cập chỉ số, không template.
 */
final class Lexer {

    enum Kind { NUMBER, STRING, IDENT, OP, END }

    record Token(Kind kind, String text, int position) {
    }

    /** Trần mũ literal: 1e1000000 không được tạo decimal khổng lồ. */
    static final int MAX_EXPONENT = 100;

    private final String source;
    private int index;

    private Lexer(String source) {
        this.source = source;
    }

    static List<Token> tokenize(String source) {
        return new Lexer(source).run();
    }

    private ExpressionException parseError(String message, int position) {
        return new ExpressionException(ErrorCodes.PARSE_ERROR, message, position);
    }

    private List<Token> run() {
        List<Token> tokens = new ArrayList<>();
        while (index < source.length()) {
            char ch = source.charAt(index);
            if (ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r') {
                index++;
            } else if (Character.isDigit(ch)
                    || (ch == '.' && index + 1 < source.length()
                            && Character.isDigit(source.charAt(index + 1)))) {
                tokens.add(number());
            } else if (ch == '\'' || ch == '"') {
                tokens.add(string(ch));
            } else if (isIdentStart(ch)) {
                tokens.add(ident());
            } else {
                tokens.add(operator());
            }
        }
        tokens.add(new Token(Kind.END, "", source.length()));
        return tokens;
    }

    private static boolean isIdentStart(char ch) {
        return (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z')
                || ch == '_' || ch == '$';
    }

    private static boolean isIdentPart(char ch) {
        return isIdentStart(ch) || Character.isDigit(ch);
    }

    private Token number() {
        int start = index;
        while (index < source.length() && Character.isDigit(source.charAt(index))) {
            index++;
        }
        if (index < source.length() && source.charAt(index) == '.'
                && index + 1 < source.length()
                && Character.isDigit(source.charAt(index + 1))) {
            index++;
            while (index < source.length()
                    && Character.isDigit(source.charAt(index))) {
                index++;
            }
        }
        if (index < source.length()
                && (source.charAt(index) == 'e' || source.charAt(index) == 'E')) {
            int expStart = index;
            index++;
            if (index < source.length()
                    && (source.charAt(index) == '+' || source.charAt(index) == '-')) {
                index++;
            }
            if (index >= source.length()
                    || !Character.isDigit(source.charAt(index))) {
                throw parseError("Số không hợp lệ tại vị trí " + start, start);
            }
            int expDigitsStart = index;
            while (index < source.length()
                    && Character.isDigit(source.charAt(index))) {
                index++;
            }
            String exp = source.substring(expDigitsStart, index);
            if (exp.length() > 3 || Integer.parseInt(exp) > MAX_EXPONENT) {
                throw new ExpressionException(ErrorCodes.COST_LIMIT_EXCEEDED,
                        "Số mũ vượt trần " + MAX_EXPONENT, expStart);
            }
        }
        if (index < source.length() && isIdentStart(source.charAt(index))) {
            throw parseError("Số không hợp lệ tại vị trí " + start, start);
        }
        return new Token(Kind.NUMBER, source.substring(start, index), start);
    }

    private Token string(char quote) {
        int start = index;
        index++;
        StringBuilder value = new StringBuilder();
        while (index < source.length()) {
            char ch = source.charAt(index);
            if (ch == quote) {
                index++;
                return new Token(Kind.STRING, value.toString(), start);
            }
            if (ch == '\n' || ch == '\r') {
                throw parseError("Chuỗi chưa đóng dấu nháy", start);
            }
            if (ch == '\\') {
                index++;
                if (index >= source.length()) {
                    break;
                }
                char esc = source.charAt(index);
                switch (esc) {
                    case 'n' -> value.append('\n');
                    case 't' -> value.append('\t');
                    case 'r' -> value.append('\r');
                    case '\\' -> value.append('\\');
                    case '\'' -> value.append('\'');
                    case '"' -> value.append('"');
                    case 'u' -> {
                        if (index + 4 >= source.length()) {
                            throw parseError("Escape \\u không hợp lệ", index - 1);
                        }
                        String hex = source.substring(index + 1, index + 5);
                        try {
                            value.append((char) Integer.parseInt(hex, 16));
                        } catch (NumberFormatException e) {
                            throw parseError("Escape \\u không hợp lệ", index - 1);
                        }
                        index += 4;
                    }
                    default -> throw parseError(
                            "Escape không được hỗ trợ: \\" + esc, index - 1);
                }
                index++;
            } else {
                value.append(ch);
                index++;
            }
        }
        throw parseError("Chuỗi chưa đóng dấu nháy", start);
    }

    private Token ident() {
        int start = index;
        while (index < source.length() && isIdentPart(source.charAt(index))) {
            index++;
        }
        return new Token(Kind.IDENT, source.substring(start, index), start);
    }

    private Token operator() {
        int start = index;
        String three = source.substring(index, Math.min(index + 3, source.length()));
        if (three.equals("===") || three.equals("!==")) {
            index += 3;
            return new Token(Kind.OP, three.equals("===") ? "==" : "!=", start);
        }
        String two = source.substring(index, Math.min(index + 2, source.length()));
        if (two.equals("==") || two.equals("!=") || two.equals(">=")
                || two.equals("<=") || two.equals("&&") || two.equals("||")) {
            index += 2;
            return new Token(Kind.OP, two, start);
        }
        char ch = source.charAt(index);
        if ("+-*/%()<>!?:.,".indexOf(ch) >= 0) {
            index++;
            return new Token(Kind.OP, String.valueOf(ch), start);
        }
        throw parseError("Ký tự không được phép: " + ch, start);
    }
}
