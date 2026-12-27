package com.example.spike.report.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Placeholder {{fieldKey}} trong phan tu TEXT: thay bang gia tri
 * truong dataset cua dong hien tai (dau chung tu o GROUP_HEADER,
 * dong con o DETAIL). Chi khoa truong da khai trong dataset
 * (validator chan khoa la), khong eval bieu thuc tuy tien, khong
 * markup: gia tri la du lieu thuong, null -> chuoi rong, truong
 * bi che -> phan tu bi taint va in *** nhu FIELD. Dung chung cho
 * validator, dependency graph va compiler de ba noi khong lech.
 */
public final class ReportPlaceholder {

    private static final Pattern PLACEHOLDER = Pattern.compile(
            "\\{\\{\\s*([A-Za-z][A-Za-z0-9_]{0,63})\\s*\\}\\}");

    private ReportPlaceholder() {
    }

    public static boolean hasPlaceholder(String text) {
        return text != null && PLACEHOLDER.matcher(text).find();
    }

    /** Khoa truong duoc tham chieu, theo thu tu xuat hien. */
    public static List<String> fields(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        Matcher matcher = PLACEHOLDER.matcher(text);
        while (matcher.find()) {
            out.add(matcher.group(1));
        }
        return out;
    }

    /**
     * Con "{{" hoac "}}" sau khi bo placeholder hop le la cu phap
     * hong (vd {{customer.name}}, {{ }}, {{x}) — validator bao
     * loi thay vi in nguyen van gay hieu nham la da thay du lieu.
     */
    public static boolean malformed(String text) {
        if (text == null) {
            return false;
        }
        String rest = PLACEHOLDER.matcher(text).replaceAll("");
        return rest.contains("{{") || rest.contains("}}");
    }

    /**
     * Bieu thuc Jasper noi chuoi: literal da escape + gia tri
     * truong (null -> ""). Gia tri khong qua eval/markup.
     */
    public static String jasperExpression(String text) {
        return jasperExpression(text, java.util.Set.of(), "");
    }

    /** Group-field placeholders print an explicit empty label
     *  instead of a blank master header ("Tên hàng: " with no
     *  value looks like lost data). */
    public static String jasperExpression(
            String text, java.util.Set<String> emptyLabelFields,
            String emptyLabel) {
        return jasperExpression(text, emptyLabelFields, emptyLabel,
                field -> "$F{" + field + "}");
    }

    /**
     * Same placeholder lowering with a caller-supplied field
     * reference: the native-table adapter binds free-band
     * placeholders to first-row hidden parameters
     * ({@code $P{__first_<field>}}) instead of main-dataset fields,
     * because the main report fills one empty row there. Literal
     * text is never rewritten, only the placeholder references.
     */
    public static String jasperExpression(
            String text, java.util.Set<String> emptyLabelFields,
            String emptyLabel,
            Function<String, String> fieldReference) {
        Function<String, String> reference = fieldReference == null
                ? field -> "$F{" + field + "}" : fieldReference;
        StringBuilder out = new StringBuilder();
        Matcher matcher = PLACEHOLDER.matcher(
                text == null ? "" : text);
        int pos = 0;
        boolean first = true;
        while (matcher.find()) {
            String literal = text.substring(pos, matcher.start());
            if (!literal.isEmpty() || first) {
                if (!first) {
                    out.append(" + ");
                }
                out.append(quoted(literal));
                first = false;
            }
            String field = matcher.group(1);
            String ref = reference.apply(field);
            if (emptyLabelFields != null
                    && emptyLabelFields.contains(field)) {
                out.append(" + (").append(ref)
                        .append(" == null || String.valueOf(")
                        .append(ref).append(").isBlank() ? ")
                        .append(quoted(emptyLabel == null
                                ? "" : emptyLabel))
                        .append(" : String.valueOf(")
                        .append(ref).append("))");
            } else {
                out.append(" + (").append(ref)
                        .append(" == null ? \"\" : String.valueOf(")
                        .append(ref).append("))");
            }
            pos = matcher.end();
        }
        String tail = text == null ? "" : text.substring(pos);
        if (!tail.isEmpty() || first) {
            if (!first) {
                out.append(" + ");
            }
            out.append(quoted(tail));
        }
        return out.toString();
    }

    private static String quoted(String literal) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : literal.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x",
                                (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
