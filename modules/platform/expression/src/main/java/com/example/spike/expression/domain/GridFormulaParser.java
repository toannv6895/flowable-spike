package com.example.spike.expression.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.example.spike.expression.api.GridFormulaException;
import com.example.spike.expression.api.GridValue;

/**
 * Parser đệ quy xuống cho grammar hẹp structured-reference. Hàm là
 * allowlist đóng; INDIRECT/OFFSET/volatile bị cấm tường minh vì phá
 * DAG tĩnh và tính tái lập (dùng param(businessDate) đóng băng).
 * Trần chi phí: dài/nút/độ sâu — định nghĩa độc hại không treo server.
 */
final class GridFormulaParser {

    static final int MAX_LENGTH = 2000;
    static final int MAX_NODES = 256;
    static final int MAX_DEPTH = 32;

    static final Set<String> AGGREGATES =
            Set.of("SUM", "COUNT", "AVG", "MIN", "MAX");
    static final Set<String> SCALARS = Set.of("IF", "IFERROR", "ROUND",
            "ABS", "COALESCE", "CONCAT", "ISNULL", "LEN", "UPPER",
            "LOWER", "TRIM");
    static final Set<String> BANNED = Set.of("INDIRECT", "OFFSET",
            "TODAY", "NOW", "RAND", "RANDBETWEEN", "INDEX", "ADDRESS",
            "HYPERLINK", "IMPORTDATA", "IMPORTRANGE");

    private final String source;
    private int pos;
    private int nodes;

    private GridFormulaParser(String source) {
        this.source = source;
    }

    static GridAst parse(String source) {
        if (source == null || source.isBlank()) {
            throw new GridFormulaException("PARSE_ERROR",
                    "Công thức trống");
        }
        if (source.length() > MAX_LENGTH) {
            throw new GridFormulaException("COST_LIMIT",
                    "Công thức dài quá " + MAX_LENGTH + " ký tự");
        }
        GridFormulaParser parser = new GridFormulaParser(source.trim());
        GridAst ast = parser.or(0);
        parser.skipSpaces();
        if (parser.pos < parser.source.length()) {
            throw parser.error("Thừa nội dung sau công thức tại vị trí "
                    + parser.pos);
        }
        return ast;
    }

    private GridFormulaException error(String message) {
        return new GridFormulaException("PARSE_ERROR", message);
    }

    private void count(int depth) {
        if (++nodes > MAX_NODES) {
            throw new GridFormulaException("COST_LIMIT",
                    "Công thức quá " + MAX_NODES + " nút");
        }
        if (depth > MAX_DEPTH) {
            throw new GridFormulaException("COST_LIMIT",
                    "Công thức lồng sâu quá " + MAX_DEPTH + " cấp");
        }
    }

    private void skipSpaces() {
        while (pos < source.length()
                && Character.isWhitespace(source.charAt(pos))) {
            pos++;
        }
    }

    private boolean eat(String token) {
        skipSpaces();
        if (source.startsWith(token, pos)) {
            pos += token.length();
            return true;
        }
        return false;
    }

    private boolean eatWord(String word) {
        skipSpaces();
        if (source.regionMatches(true, pos, word, 0, word.length())) {
            int end = pos + word.length();
            if (end >= source.length()
                    || !isIdentPart(source.charAt(end))) {
                pos = end;
                return true;
            }
        }
        return false;
    }

    private void expect(String token) {
        if (!eat(token)) {
            throw error("Cần '" + token + "' tại vị trí " + pos);
        }
    }

    private GridAst or(int depth) {
        GridAst left = and(depth);
        while (eatWord("OR") || eat("||")) {
            count(depth);
            left = new GridAst.Binary("OR", left, and(depth + 1));
        }
        return left;
    }

    private GridAst and(int depth) {
        GridAst left = comparison(depth);
        while (eatWord("AND") || eat("&&")) {
            count(depth);
            left = new GridAst.Binary("AND", left,
                    comparison(depth + 1));
        }
        return left;
    }

    private GridAst comparison(int depth) {
        GridAst left = additive(depth);
        for (String op : List.of("<>", "!=", "<=", ">=", "==", "=",
                "<", ">")) {
            if (eat(op)) {
                count(depth);
                String normalized = switch (op) {
                    case "==" -> "=";
                    case "!=" -> "<>";
                    default -> op;
                };
                return new GridAst.Binary(normalized, left,
                        additive(depth + 1));
            }
        }
        return left;
    }

    private GridAst additive(int depth) {
        GridAst left = multiplicative(depth);
        while (true) {
            if (eat("+")) {
                count(depth);
                left = new GridAst.Binary("+", left,
                        multiplicative(depth + 1));
            } else if (eat("-")) {
                count(depth);
                left = new GridAst.Binary("-", left,
                        multiplicative(depth + 1));
            } else if (eat("&")) {
                count(depth);
                left = new GridAst.Binary("&", left,
                        multiplicative(depth + 1));
            } else {
                return left;
            }
        }
    }

    private GridAst multiplicative(int depth) {
        GridAst left = unary(depth);
        while (true) {
            if (eat("*")) {
                count(depth);
                left = new GridAst.Binary("*", left, unary(depth + 1));
            } else if (eat("/")) {
                count(depth);
                left = new GridAst.Binary("/", left, unary(depth + 1));
            } else if (eat("%")) {
                count(depth);
                left = new GridAst.Binary("%", left, unary(depth + 1));
            } else {
                return left;
            }
        }
    }

    private GridAst unary(int depth) {
        if (eatWord("NOT") || eat("!")) {
            count(depth);
            return new GridAst.Unary("NOT", unary(depth + 1));
        }
        if (eat("-")) {
            count(depth);
            return new GridAst.Unary("-", unary(depth + 1));
        }
        if (eat("+")) {
            return unary(depth + 1);
        }
        return primary(depth);
    }

    private GridAst primary(int depth) {
        count(depth);
        skipSpaces();
        if (pos >= source.length()) {
            throw error("Công thức kết thúc đột ngột");
        }
        char ch = source.charAt(pos);
        if (ch == '(') {
            pos++;
            GridAst inner = or(depth + 1);
            expect(")");
            return inner;
        }
        if (ch == '[') {
            return fieldRef();
        }
        if (ch == '"' || ch == '\'') {
            return new GridAst.Literal(
                    new GridValue.Str(stringLiteral(ch)));
        }
        if (Character.isDigit(ch)
                || (ch == '.' && pos + 1 < source.length()
                        && Character.isDigit(source.charAt(pos + 1)))) {
            return numberLiteral();
        }
        if (isIdentStart(ch)) {
            String ident = ident();
            String upper = ident.toUpperCase(Locale.ROOT);
            switch (upper) {
                case "TRUE" -> {
                    return new GridAst.Literal(new GridValue.Bool(true));
                }
                case "FALSE" -> {
                    return new GridAst.Literal(new GridValue.Bool(false));
                }
                case "NULL" -> {
                    return new GridAst.Literal(GridValue.NULL);
                }
                default -> {
                    // fall through to call
                }
            }
            if (!eat("(")) {
                throw error("Tham chiếu phải dạng [@field]/[field] hoặc "
                        + "row(code)/col(code)/cell(r,c)/param(code): "
                        + ident);
            }
            if (BANNED.contains(upper)) {
                throw new GridFormulaException("BANNED_FUNCTION",
                        "Hàm bị cấm (phá DAG/tái lập): " + upper);
            }
            if (Set.of("ROW", "COL", "PARAM").contains(upper)) {
                String code = codeLiteral();
                expect(")");
                return new GridAst.CodeRef(upper.toLowerCase(Locale.ROOT),
                        code, null);
            }
            if (upper.equals("CELL")) {
                String row = codeLiteral();
                expect(",");
                String col = codeLiteral();
                expect(")");
                return new GridAst.CodeRef("cell", row, col);
            }
            if (!AGGREGATES.contains(upper) && !SCALARS.contains(upper)) {
                throw new GridFormulaException("UNKNOWN_FUNCTION",
                        "Hàm không được phép: " + ident);
            }
            List<GridAst> args = new ArrayList<>();
            if (!eat(")")) {
                do {
                    args.add(or(depth + 1));
                } while (eat(","));
                expect(")");
            }
            validateArity(upper, args);
            return new GridAst.Call(upper, List.copyOf(args));
        }
        throw error("Ký tự không hợp lệ tại vị trí " + pos + ": " + ch);
    }

    private void validateArity(String fn, List<GridAst> args) {
        boolean ok = switch (fn) {
            case "IF" -> args.size() == 3;
            case "IFERROR", "ROUND" -> args.size() == 2;
            case "ABS", "ISNULL", "LEN", "UPPER", "LOWER", "TRIM" ->
                    args.size() == 1;
            case "COALESCE", "CONCAT" -> !args.isEmpty();
            default -> args.size() == 1
                    && args.get(0) instanceof GridAst.FieldRef ref
                    && !ref.thisRow();
        };
        if (!ok) {
            throw error("Hàm " + fn + " sai số/kiểu tham số"
                    + (AGGREGATES.contains(fn)
                            ? " (aggregate nhận đúng một [field])" : ""));
        }
    }

    private GridAst fieldRef() {
        expect("[");
        boolean thisRow = eat("@");
        skipSpaces();
        StringBuilder field = new StringBuilder();
        while (pos < source.length()) {
            char ch = source.charAt(pos);
            if (ch == ']') {
                break;
            }
            field.append(ch);
            pos++;
        }
        expect("]");
        String name = field.toString().trim();
        if (!name.matches("[A-Za-z_][A-Za-z0-9_.]*")) {
            throw error("Tên field không hợp lệ: [" + name + "]");
        }
        return new GridAst.FieldRef(name, thisRow);
    }

    private String stringLiteral(char quote) {
        pos++;
        StringBuilder out = new StringBuilder();
        while (pos < source.length()) {
            char ch = source.charAt(pos++);
            if (ch == quote) {
                if (pos < source.length() && source.charAt(pos) == quote) {
                    out.append(quote);
                    pos++;
                    continue;
                }
                return out.toString();
            }
            out.append(ch);
        }
        throw error("Chuỗi chưa đóng ngoặc");
    }

    private GridAst numberLiteral() {
        int start = pos;
        boolean dot = false;
        while (pos < source.length()) {
            char ch = source.charAt(pos);
            if (Character.isDigit(ch)) {
                pos++;
            } else if (ch == '.' && !dot) {
                dot = true;
                pos++;
            } else {
                break;
            }
        }
        try {
            return new GridAst.Literal(new GridValue.Num(
                    new BigDecimal(source.substring(start, pos))));
        } catch (NumberFormatException e) {
            throw error("Số không hợp lệ tại vị trí " + start);
        }
    }

    private String codeLiteral() {
        skipSpaces();
        if (pos < source.length()
                && (source.charAt(pos) == '"'
                        || source.charAt(pos) == '\'')) {
            return stringLiteral(source.charAt(pos));
        }
        int start = pos;
        while (pos < source.length()) {
            char ch = source.charAt(pos);
            if (isIdentPart(ch) || ch == '-' || ch == '.') {
                pos++;
            } else {
                break;
            }
        }
        if (start == pos) {
            throw error("Cần mã tại vị trí " + pos);
        }
        return source.substring(start, pos);
    }

    private String ident() {
        int start = pos;
        while (pos < source.length() && isIdentPart(source.charAt(pos))) {
            pos++;
        }
        return source.substring(start, pos);
    }

    private static boolean isIdentStart(char ch) {
        return Character.isLetter(ch) || ch == '_';
    }

    private static boolean isIdentPart(char ch) {
        return Character.isLetterOrDigit(ch) || ch == '_';
    }
}
