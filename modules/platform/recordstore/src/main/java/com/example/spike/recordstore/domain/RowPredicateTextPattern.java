package com.example.spike.recordstore.domain;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Ngữ nghĩa chung của cmp chuỗi {@code startsWith/contains/endsWith/
 * like/matches} cho validator publish, biên dịch SQL và evaluator
 * Java — một nguồn duy nhất để ba đường không lệch nhau.
 *
 * <ul>
 * <li>{@code startsWith/contains/endsWith}: hằng là chuỗi literal,
 * SQL {@code LIKE ? ESCAPE '\'} với {@code % _ \} trong hằng được
 * escape, Java so literal tương ứng. Phân biệt hoa thường.</li>
 * <li>{@code like}: hằng là pattern LIKE của người thiết kế
 * ({@code %} = mọi dãy, {@code _} = một ký tự, {@code \} escape
 * {@code % _ \}); SQL {@code LIKE ? ESCAPE '\'}, Java dịch pattern
 * sang regex DOTALL tương đương (ký tự {@code _} khớp cả xuống
 * dòng như PostgreSQL).</li>
 * <li>{@code matches}: regex khớp một phần (partial-match), SQL
 * {@code ~ ?} bind param, Java {@code Matcher.find()}. Pattern
 * ≤ {@value #MAX_REGEX_PATTERN} ký tự, compile kiểm tra khi
 * publish; chặn backreference, lookaround, atomic/named group,
 * possessive quantifier, POSIX class, {@code \p{...}}, {@code \b}
 * (lệch ngữ nghĩa JDK/PostgreSQL), cờ inline ngoài {@code i},
 * nested quantifier và nhóm lặp chứa alternation chồng lấn rõ
 * ràng — các dạng ReDoS kinh điển. Guard là heuristic chặn dạng
 * nguy hiểm rõ ràng, không phải chứng minh an toàn tuyệt đối;
 * pattern do người thiết kế chính sách khai (không phải đầu vào
 * người dùng cuối) và bị chặn độ dài.</li>
 * </ul>
 *
 * Adopt-vs-build (2026-12-25): RE2/J (Google, BSD-3) cho regex
 * tuyến tính nhưng không hỗ trợ backreference/lookaround và cú
 * pháp lệch POSIX regex của PostgreSQL — đường SQL vẫn phải chạy
 * {@code ~} của PostgreSQL nên thêm dependency không xoá được
 * lệch ngữ nghĩa hai engine. Giữ engine sẵn JDK + PostgreSQL,
 * tự xây guard ở adapter này, không thêm dependency.
 */
final class RowPredicateTextPattern {

    static final int MAX_REGEX_PATTERN = 128;
    static final int MAX_TEXT_VALUE = 256;

    /** Cache pattern đã compile (pattern chính sách, số lượng ít). */
    private static final Map<String, Pattern> CACHE =
            new ConcurrentHashMap<>();
    private static final int CACHE_MAX = 256;

    private RowPredicateTextPattern() {
    }

    static boolean isTextOp(RowPredicate.CmpOp op) {
        return op == RowPredicate.CmpOp.STARTS_WITH
                || op == RowPredicate.CmpOp.CONTAINS
                || op == RowPredicate.CmpOp.ENDS_WITH
                || op == RowPredicate.CmpOp.LIKE
                || op == RowPredicate.CmpOp.MATCHES;
    }

    /**
     * Kiểm pattern/hằng của cmp chuỗi.
     *
     * @return issue tiếng Việt, {@code null} = hợp lệ
     */
    static String validate(RowPredicate.CmpOp op, String value) {
        if (value == null || value.isEmpty()) {
            return "Hằng/pattern chuỗi không được rỗng";
        }
        if (value.length() > MAX_TEXT_VALUE) {
            // Hằng literal đã bị parser chặn 256; trần này chặn
            // pattern/hằng đến từ thuộc tính chủ thể lúc chạy.
            return "Hằng/pattern chuỗi vượt " + MAX_TEXT_VALUE + " ký tự";
        }
        return switch (op) {
            case LIKE -> validateLike(value);
            case MATCHES -> validateRegex(value);
            default -> null;
        };
    }

    private static String validateLike(String pattern) {
        for (int i = 0; i < pattern.length(); i++) {
            if (pattern.charAt(i) == '\\') {
                if (i + 1 >= pattern.length()) {
                    return "Pattern like không được kết thúc bằng '\\'";
                }
                char next = pattern.charAt(i + 1);
                if (next != '%' && next != '_' && next != '\\') {
                    return "Pattern like chỉ escape được % _ \\";
                }
                i++;
            }
        }
        return null;
    }

    /**
     * Param bind cho SQL: pattern LIKE đã escape literal (hoặc
     * pattern like nguyên văn), regex nguyên văn cho {@code ~}.
     * {@code null} = pattern không hợp lệ (đóng hàng, không sinh
     * SQL đoán) — đường subjectAttr lúc chạy dựa vào đây.
     */
    static String sqlParam(RowPredicate.CmpOp op, String value) {
        if (validate(op, value) != null) {
            return null;
        }
        return switch (op) {
            case STARTS_WITH -> escapeLikeLiteral(value) + "%";
            case ENDS_WITH -> "%" + escapeLikeLiteral(value);
            case CONTAINS -> "%" + escapeLikeLiteral(value) + "%";
            case LIKE, MATCHES -> value;
            default -> null;
        };
    }

    static String escapeLikeLiteral(String literal) {
        StringBuilder out = new StringBuilder(literal.length() + 8);
        for (int i = 0; i < literal.length(); i++) {
            char c = literal.charAt(i);
            if (c == '\\' || c == '%' || c == '_') {
                out.append('\\');
            }
            out.append(c);
        }
        return out.toString();
    }

    /**
     * Đánh giá Java trên hàng đã có giá trị chuỗi. Pattern không
     * hợp lệ trả false (lá đóng, khớp SQL biên dịch FALSE).
     */
    static boolean matchesJava(RowPredicate.CmpOp op, String left,
                               String value) {
        if (validate(op, value) != null) {
            return false;
        }
        return switch (op) {
            case STARTS_WITH -> left.startsWith(value);
            case ENDS_WITH -> left.endsWith(value);
            case CONTAINS -> left.contains(value);
            case LIKE -> compileCached("like:" + value,
                    () -> Pattern.compile(likeToRegex(value),
                            Pattern.DOTALL))
                    .matcher(left).matches();
            case MATCHES -> compileCached("re:" + value,
                    () -> Pattern.compile(value))
                    .matcher(left).find();
            default -> false;
        };
    }

    private static Pattern compileCached(String key,
                                         java.util.function.Supplier<Pattern> supplier) {
        Pattern cached = CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        Pattern compiled = supplier.get();
        if (CACHE.size() >= CACHE_MAX) {
            CACHE.clear();
        }
        CACHE.put(key, compiled);
        return compiled;
    }

    /** Dịch pattern LIKE (đã validate) sang regex khớp toàn chuỗi. */
    private static String likeToRegex(String pattern) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            switch (c) {
                case '%' -> out.append(".*");
                case '_' -> out.append('.');
                case '\\' -> out.append(Pattern.quote(
                        String.valueOf(pattern.charAt(++i))));
                default -> out.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return out.toString();
    }

    // ---- Guard regex -------------------------------------------------

    /** Khung một nhóm trong lúc quét pattern. */
    private static final class Frame {
        boolean hasQuantifier;
        boolean hasAlternation;
        /** Ký tự literal đầu mỗi nhánh, null = không rõ/trống. */
        final List<Character> branchHeads = new ArrayList<>();
        Character currentHead;
        boolean currentHasAtom;
    }

    private record Quantifier(int end, boolean repeats) {
    }

    static String validateRegex(String pattern) {
        if (pattern.length() > MAX_REGEX_PATTERN) {
            return "Pattern matches vượt " + MAX_REGEX_PATTERN + " ký tự";
        }
        try {
            Pattern.compile(pattern);
        } catch (PatternSyntaxException e) {
            return "Pattern matches không phải regex hợp lệ";
        }
        Deque<Frame> stack = new ArrayDeque<>();
        stack.push(new Frame());
        int i = 0;
        int n = pattern.length();
        while (i < n) {
            char c = pattern.charAt(i);
            if (c == '\\') {
                if (i + 1 >= n) {
                    return "Pattern matches không hợp lệ";
                }
                char e = pattern.charAt(i + 1);
                String issue = escapeIssue(e);
                if (issue != null) {
                    return issue;
                }
                Character head = Character.isLetterOrDigit(e)
                        ? null : e;
                i = afterAtom(pattern, i + 2, stack, head);
                if (i < 0) {
                    return possessiveIssue();
                }
            } else if (c == '[') {
                int end = classEnd(pattern, i);
                if (end < 0) {
                    return "Pattern matches không hợp lệ";
                }
                if (pattern.substring(i, end).contains("[:")
                        || pattern.substring(i, end).contains(":]")) {
                    return "Pattern matches không hỗ trợ POSIX class [:...:]";
                }
                i = afterAtom(pattern, end, stack, null);
                if (i < 0) {
                    return possessiveIssue();
                }
            } else if (c == '(') {
                String rest = pattern.substring(i);
                if (rest.startsWith("(?=") || rest.startsWith("(?!")
                        || rest.startsWith("(?<=") || rest.startsWith("(?<!")) {
                    return "Pattern matches không hỗ trợ lookaround";
                }
                if (rest.startsWith("(?>")) {
                    return "Pattern matches không hỗ trợ atomic group";
                }
                if (rest.startsWith("(?<") || rest.startsWith("(?P")
                        || rest.startsWith("(?#")) {
                    return "Pattern matches không hỗ trợ named group/comment";
                }
                if (rest.startsWith("(?:") || rest.startsWith("(?i:")) {
                    markAtom(stack.peek(), null);
                    stack.push(new Frame());
                    i += rest.startsWith("(?:") ? 3 : 4;
                } else if (rest.startsWith("(?")) {
                    // Chỉ cờ i (bật/tắt) đứng riêng: (?i) / (?-i).
                    int close = pattern.indexOf(')', i);
                    String flags = close < 0 ? ""
                            : pattern.substring(i + 2, close);
                    if (!flags.matches("-?i")) {
                        return "Pattern matches chỉ hỗ trợ cờ inline i";
                    }
                    i = close + 1;
                } else {
                    markAtom(stack.peek(), null);
                    stack.push(new Frame());
                    i++;
                }
            } else if (c == ')') {
                if (stack.size() == 1) {
                    return "Pattern matches không hợp lệ";
                }
                Frame frame = stack.pop();
                frame.branchHeads.add(frame.currentHasAtom
                        ? frame.currentHead : null);
                Quantifier quantifier = quantifierAt(pattern, i + 1);
                if (quantifier != null && quantifier.repeats()) {
                    if (frame.hasQuantifier) {
                        return "Pattern matches chứa nested quantifier"
                                + " (nguy cơ ReDoS)";
                    }
                    if (frame.hasAlternation
                            && overlappingBranches(frame.branchHeads)) {
                        return "Pattern matches chứa nhóm lặp với"
                                + " alternation chồng lấn (nguy cơ ReDoS)";
                    }
                }
                if (frame.hasQuantifier) {
                    stack.peek().hasQuantifier = true;
                }
                i = afterAtom(pattern, i + 1, stack, null);
                if (i < 0) {
                    return possessiveIssue();
                }
            } else if (c == '|') {
                Frame frame = stack.peek();
                frame.hasAlternation = true;
                frame.branchHeads.add(frame.currentHasAtom
                        ? frame.currentHead : null);
                frame.currentHead = null;
                frame.currentHasAtom = false;
                i++;
            } else if (c == '*' || c == '+' || c == '?') {
                // Quantifier không có atom đứng trước: compile đã
                // chặn phần lớn; tới đây coi là không hợp lệ.
                return "Pattern matches không hợp lệ";
            } else {
                Character head = c == '.' || c == '^' || c == '$'
                        ? null : c;
                i = afterAtom(pattern, i + 1, stack, head);
                if (i < 0) {
                    return possessiveIssue();
                }
            }
        }
        return stack.size() == 1 ? null : "Pattern matches không hợp lệ";
    }

    private static String possessiveIssue() {
        return "Pattern matches không hỗ trợ possessive quantifier";
    }

    private static String escapeIssue(char e) {
        if (e >= '1' && e <= '9') {
            return "Pattern matches không hỗ trợ backreference";
        }
        return switch (e) {
            case 'k' -> "Pattern matches không hỗ trợ backreference";
            case 'b', 'B' -> "Pattern matches không hỗ trợ \\b/\\B"
                    + " (lệch ngữ nghĩa JDK/PostgreSQL)";
            case 'p', 'P' -> "Pattern matches không hỗ trợ \\p{...}";
            case 'Q', 'E', 'G' -> "Pattern matches không hỗ trợ \\" + e;
            default -> null;
        };
    }

    private static boolean overlappingBranches(List<Character> heads) {
        for (int a = 0; a < heads.size(); a++) {
            if (heads.get(a) == null) {
                // Nhánh trống hoặc đầu không rõ (., \d, class...)
                // trong nhóm lặp: không chứng minh được rời nhau.
                return true;
            }
            for (int b = a + 1; b < heads.size(); b++) {
                if (heads.get(a).equals(heads.get(b))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void markAtom(Frame frame, Character head) {
        if (!frame.currentHasAtom) {
            frame.currentHead = head;
            frame.currentHasAtom = true;
        }
    }

    /**
     * Sau một atom: ghi nhận atom vào khung hiện tại, tiêu thụ
     * quantifier nếu có (đánh dấu khung chứa quantifier).
     *
     * @return vị trí tiếp theo, -1 nếu possessive quantifier
     */
    private static int afterAtom(String pattern, int pos,
                                 Deque<Frame> stack, Character head) {
        markAtom(stack.peek(), head);
        Quantifier quantifier = quantifierAt(pattern, pos);
        if (quantifier == null) {
            return pos;
        }
        stack.peek().hasQuantifier = true;
        int end = quantifier.end();
        if (end < pattern.length()) {
            char suffix = pattern.charAt(end);
            if (suffix == '?') {
                end++; // lazy, cả hai engine đều hỗ trợ
            } else if (suffix == '+') {
                return -1; // possessive: PostgreSQL không hỗ trợ
            }
        }
        return end;
    }

    /** Quantifier tại vị trí, {@code null} nếu không phải. */
    private static Quantifier quantifierAt(String pattern, int pos) {
        if (pos >= pattern.length()) {
            return null;
        }
        char c = pattern.charAt(pos);
        if (c == '*' || c == '+') {
            return new Quantifier(pos + 1, true);
        }
        if (c == '?') {
            return new Quantifier(pos + 1, false);
        }
        if (c == '{') {
            int close = pattern.indexOf('}', pos);
            if (close < 0) {
                return null;
            }
            String body = pattern.substring(pos + 1, close);
            if (!body.matches("\\d+(,\\d*)?")) {
                return null; // { literal như JDK
            }
            String[] parts = body.split(",", -1);
            boolean repeats;
            if (parts.length == 1) {
                repeats = bigCount(parts[0]);
            } else if (parts[1].isEmpty()) {
                repeats = true;
            } else {
                repeats = bigCount(parts[1]);
            }
            return new Quantifier(close + 1, repeats);
        }
        return null;
    }

    /** Số lần lặp > 1, không tràn số với {999999999999}. */
    private static boolean bigCount(String digits) {
        return digits.length() > 6 || Long.parseLong(digits) > 1;
    }

    /** Vị trí sau {@code ]} đóng class, -1 nếu không đóng. */
    private static int classEnd(String pattern, int start) {
        int i = start + 1;
        if (i < pattern.length() && pattern.charAt(i) == '^') {
            i++;
        }
        if (i < pattern.length() && pattern.charAt(i) == ']') {
            i++; // ] đầu tiên là literal
        }
        while (i < pattern.length()) {
            char c = pattern.charAt(i);
            if (c == '\\') {
                i += 2;
                continue;
            }
            if (c == ']') {
                return i + 1;
            }
            i++;
        }
        return -1;
    }
}
