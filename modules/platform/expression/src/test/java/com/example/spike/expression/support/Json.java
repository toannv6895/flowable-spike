package com.example.spike.expression.support;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * JSON parser tối thiểu cho test đọc corpus hợp đồng — module
 * expression không kéo dependency JSON chỉ để chạy corpus. Số thành
 * BigDecimal, object thành LinkedHashMap, mảng thành List.
 */
public final class Json {

    private final String text;
    private int index;

    private Json(String text) {
        this.text = text;
    }

    public static Object parse(String text) {
        Json json = new Json(text);
        Object value = json.value();
        json.whitespace();
        if (json.index != text.length()) {
            throw new IllegalArgumentException(
                    "JSON thừa nội dung tại " + json.index);
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> object(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> array(Object value) {
        return (List<Object>) value;
    }

    private void whitespace() {
        while (index < text.length()
                && Character.isWhitespace(text.charAt(index))) {
            index++;
        }
    }

    private Object value() {
        whitespace();
        char ch = text.charAt(index);
        return switch (ch) {
            case '{' -> objectValue();
            case '[' -> arrayValue();
            case '"' -> stringValue();
            case 't' -> literal("true", Boolean.TRUE);
            case 'f' -> literal("false", Boolean.FALSE);
            case 'n' -> literal("null", null);
            default -> numberValue();
        };
    }

    private Object literal(String word, Object value) {
        if (!text.startsWith(word, index)) {
            throw new IllegalArgumentException("JSON không hợp lệ tại " + index);
        }
        index += word.length();
        return value;
    }

    private Map<String, Object> objectValue() {
        Map<String, Object> map = new LinkedHashMap<>();
        index++;
        whitespace();
        if (text.charAt(index) == '}') {
            index++;
            return map;
        }
        while (true) {
            whitespace();
            String key = stringValue();
            whitespace();
            expect(':');
            map.put(key, value());
            whitespace();
            char ch = text.charAt(index++);
            if (ch == '}') {
                return map;
            }
            if (ch != ',') {
                throw new IllegalArgumentException("JSON cần ',' tại " + index);
            }
        }
    }

    private List<Object> arrayValue() {
        List<Object> list = new ArrayList<>();
        index++;
        whitespace();
        if (text.charAt(index) == ']') {
            index++;
            return list;
        }
        while (true) {
            list.add(value());
            whitespace();
            char ch = text.charAt(index++);
            if (ch == ']') {
                return list;
            }
            if (ch != ',') {
                throw new IllegalArgumentException("JSON cần ',' tại " + index);
            }
        }
    }

    private String stringValue() {
        expect('"');
        StringBuilder out = new StringBuilder();
        while (true) {
            char ch = text.charAt(index++);
            if (ch == '"') {
                return out.toString();
            }
            if (ch == '\\') {
                char esc = text.charAt(index++);
                switch (esc) {
                    case 'n' -> out.append('\n');
                    case 't' -> out.append('\t');
                    case 'r' -> out.append('\r');
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'u' -> {
                        out.append((char) Integer.parseInt(
                                text.substring(index, index + 4), 16));
                        index += 4;
                    }
                    default -> out.append(esc);
                }
            } else {
                out.append(ch);
            }
        }
    }

    private BigDecimal numberValue() {
        int start = index;
        while (index < text.length()
                && "-+0123456789.eE".indexOf(text.charAt(index)) >= 0) {
            index++;
        }
        return new BigDecimal(text.substring(start, index));
    }

    private void expect(char ch) {
        if (text.charAt(index) != ch) {
            throw new IllegalArgumentException(
                    "JSON cần '" + ch + "' tại " + index);
        }
        index++;
    }
}
