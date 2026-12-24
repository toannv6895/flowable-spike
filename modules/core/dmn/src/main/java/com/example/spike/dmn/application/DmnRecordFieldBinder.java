package com.example.spike.dmn.application;

import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.ErrorCodes;
import com.example.spike.engineshared.api.RecordFieldBinding;
import com.example.spike.engineshared.api.RecordFieldPort;
import com.example.spike.engineshared.api.RecordPortException;
import com.example.spike.engineshared.api.XmlDom;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * Nạp DMN input field binding lát B2 (ADR-0009) lúc evaluate:
 * input mang {@code sr:recordField} (loại bản ghi + biến chứa
 * recordId + field) được nạp giá trị thật của đúng tenant qua
 * {@link RecordFieldPort} vào biến inputExpression trỏ tới,
 * thắng giá trị caller tự cấp cùng tên. Mọi thiếu/sai — binding
 * không đủ field, biến recordId thiếu/không phải UUID, bản ghi
 * tenant khác/không tồn tại, field không khai, port vắng mặt —
 * đều chặn evaluate fail-closed, không chạy với giá trị đoán.
 */
final class DmnRecordFieldBinder {

    private static final Pattern VARIABLE =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private DmnRecordFieldBinder() {
    }

    static Map<String, Object> bind(String xml, String decisionKey,
                                    String tenantId,
                                    Map<String, Object> variables,
                                    RecordFieldPort port) {
        if (xml == null || !xml.contains(
                RecordFieldBinding.ELEMENT)) {
            return variables;
        }
        Document document;
        try {
            document = XmlDom.parse(xml);
        } catch (Exception e) {
            throw failed("DMN XML cannot be read for record "
                    + "field binding");
        }
        Map<String, Object> bound =
                new LinkedHashMap<>(variables);
        for (Element decision : XmlDom.elements(document,
                "decision")) {
            if (!decisionKey.equals(decision.getAttribute("id"))) {
                continue;
            }
            Element table = XmlDom.child(decision,
                    "decisionTable");
            if (table == null) {
                continue;
            }
            for (Element input : XmlDom.children(table, "input")) {
                RecordFieldBinding.Binding binding =
                        RecordFieldBinding.read(input);
                if (binding == null) {
                    continue;
                }
                bindInput(input, binding, tenantId, bound, port);
            }
        }
        return bound;
    }

    private static void bindInput(
            Element input, RecordFieldBinding.Binding binding,
            String tenantId, Map<String, Object> variables,
            RecordFieldPort port) {
        List<String> problems =
                RecordFieldBinding.problems(binding);
        if (!problems.isEmpty()) {
            throw failed("DMN input '" + input.getAttribute("id")
                    + "' record field binding is invalid: "
                    + String.join("; ", problems));
        }
        if (port == null) {
            throw failed("DMN input '" + input.getAttribute("id")
                    + "' record field binding cannot run: "
                    + RecordPortException.PORT_UNAVAILABLE);
        }
        Element expression = XmlDom.child(input,
                "inputExpression");
        String variable = expression == null ? null
                : variableName(firstNonBlank(
                        XmlDom.childText(expression, "text"),
                        XmlDom.directText(expression)));
        if (variable == null) {
            throw failed("DMN input '" + input.getAttribute("id")
                    + "' record field binding requires a plain "
                    + "variable input expression");
        }
        Object rawId = variables.get(binding.recordIdVariable());
        if (rawId == null) {
            throw failed("DMN input '" + input.getAttribute("id")
                    + "' record id variable '"
                    + binding.recordIdVariable()
                    + "' is missing");
        }
        UUID recordId;
        try {
            recordId = rawId instanceof UUID uuid ? uuid
                    : UUID.fromString(
                            String.valueOf(rawId).trim());
        } catch (IllegalArgumentException e) {
            throw failed("DMN input '" + input.getAttribute("id")
                    + "' record id variable '"
                    + binding.recordIdVariable()
                    + "' is not a record id");
        }
        Object value;
        try {
            value = port.loadField(tenantId, binding.typeKey(),
                    recordId, binding.fieldKey());
        } catch (RecordPortException e) {
            throw new EngineException(ErrorCodes.EVALUATE_FAILED,
                    422, "DMN input '"
                            + input.getAttribute("id")
                            + "' record field binding failed ("
                            + e.code() + "): " + e.getMessage());
        }
        // Decimal của bản ghi lưu dạng chuỗi: ép theo typeRef
        // của inputExpression như coercedVariables của đường
        // DmnEvaluation, nếu không engine so chuỗi với số và
        // rule lặng lẽ không khớp ở đường native.
        variables.put(variable, coerceValue(
                expression.getAttribute("typeRef"), value));
    }

    /**
     * Ép giá trị trường bản ghi theo typeRef khai trên input:
     * chuỗi số/boolean thành kiểu thật, còn lại giữ nguyên.
     * Dùng chung cho đường DmnEvaluation và executor native
     * (ADR-0010) để hai đường cho cùng một giá trị vào engine.
     */
    static Object coerceValue(String typeRef, Object value) {
        if (typeRef == null || !(value instanceof String text)) {
            return value;
        }
        return switch (typeRef.trim()) {
            case "number", "double" -> text.matches(
                    "-?\\d+(\\.\\d+)?")
                    ? Double.parseDouble(text) : value;
            case "integer", "long" -> text.matches(
                    "-?\\d+(\\.\\d+)?")
                    ? (long) Double.parseDouble(text) : value;
            case "boolean" -> "true".equals(text)
                    || "false".equals(text)
                    ? Boolean.parseBoolean(text) : value;
            default -> value;
        };
    }

    /**
     * Giá trị trường đã nạp có dùng được làm đầu vào không:
     * null, chuỗi rỗng/đệm khoảng trắng vô hình, hoặc sai kiểu
     * so với typeRef đều là thiếu đầu vào — đường native chặn
     * fail-closed thay vì để rule catch-all duyệt trên dữ liệu
     * không có thật. Null khi dùng được.
     */
    static String valueProblem(String typeRef, Object value) {
        if (value == null) {
            return "value is missing";
        }
        if (value instanceof String text
                && isBlankOrPadded(text)) {
            return "value is blank";
        }
        if (typeRef == null) {
            return null;
        }
        boolean matches = switch (typeRef.trim()) {
            case "number", "integer", "long", "double" ->
                    value instanceof Number
                            || (value instanceof String text
                                    && text.matches(
                                            "-?\\d+(\\.\\d+)?"));
            case "boolean" -> value instanceof Boolean
                    || "true".equals(value)
                    || "false".equals(value);
            case "string" -> value instanceof String;
            default -> true;
        };
        return matches ? null
                : "value does not match input type " + typeRef;
    }

    private static boolean isBlankOrPadded(String text) {
        return text.isEmpty()
                || isInvisiblePadding(text.charAt(0))
                || isInvisiblePadding(
                        text.charAt(text.length() - 1));
    }

    private static boolean isInvisiblePadding(char c) {
        return c <= 32 || c == 0x85 || c == 0xa0
                || c == 0x1680 || (c >= 0x2000 && c <= 0x200b)
                || c == 0x2028 || c == 0x2029 || c == 0x202f
                || c == 0x205f || c == 0x3000 || c == 0x2060
                || c == 0xfeff;
    }

    private static String variableName(String expression) {
        if (expression == null) {
            return null;
        }
        String name = expression.trim();
        if (name.startsWith("${") && name.endsWith("}")) {
            name = name.substring(2, name.length() - 1).trim();
        }
        return VARIABLE.matcher(name).matches() ? name : null;
    }

    private static String firstNonBlank(String first,
                                        String second) {
        return first != null && !first.isBlank() ? first : second;
    }

    private static EngineException failed(String message) {
        return new EngineException(ErrorCodes.EVALUATE_FAILED,
                422, message);
    }
}
