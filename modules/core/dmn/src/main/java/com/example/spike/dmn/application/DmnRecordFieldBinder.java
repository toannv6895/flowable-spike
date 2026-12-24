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
        variables.put(variable, value);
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
