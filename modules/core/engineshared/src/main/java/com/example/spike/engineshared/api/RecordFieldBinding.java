package com.example.spike.engineshared.api;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.w3c.dom.Element;

/**
 * Vocabulary DMN input field binding lát B2 (ADR-0009): input
 * clause hiện có thêm field cấu hình qua extension
 * {@code <sr:recordField typeKey recordIdVariable field/>} trong
 * {@code extensionElements} của {@code <input>}. Lúc evaluate,
 * giá trị trường của bản ghi (đúng tenant) nạp vào biến mà
 * inputExpression trỏ tới; không builder riêng.
 *
 * <p>Ba field phải đủ cả ba hoặc không có binding; thiếu một
 * phần là lỗi cấu hình fail-closed, không evaluate với giá trị
 * đoán/null lặng.
 */
public final class RecordFieldBinding {

    public static final String ELEMENT = "recordField";

    /** Namespace sr của phần tử binding (ADR-0009/0010). */
    public static final String NAMESPACE =
            RecordActionExtension.SR_NAMESPACE;

    private static final Pattern TYPE_KEY =
            Pattern.compile("[A-Za-z][A-Za-z0-9_.-]{0,127}");
    private static final Pattern VARIABLE =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,127}");
    private static final Pattern FIELD_KEY =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,127}");

    public record Binding(String typeKey, String recordIdVariable,
                          String fieldKey) {
    }

    private RecordFieldBinding() {
    }

    /** Binding của một DMN {@code <input>}; null khi không khai. */
    public static Binding read(Element input) {
        for (Element extensions : XmlDom.children(input,
                "extensionElements")) {
            for (Element child : XmlDom.children(extensions,
                    ELEMENT)) {
                if (RecordActionExtension.SR_NAMESPACE
                        .equals(child.getNamespaceURI())) {
                    return new Binding(
                            RecordActionExtension.blankToNull(
                                    child.getAttribute("typeKey")),
                            RecordActionExtension.blankToNull(
                                    child.getAttribute(
                                            "recordIdVariable")),
                            RecordActionExtension.blankToNull(
                                    child.getAttribute("field")));
                }
            }
        }
        return null;
    }

    /** Lỗi cấu hình tĩnh; rỗng = hợp lệ. */
    public static List<String> problems(Binding binding) {
        List<String> problems = new ArrayList<>();
        if (binding == null) {
            return problems;
        }
        if (binding.typeKey() == null
                || !TYPE_KEY.matcher(binding.typeKey()).matches()) {
            problems.add("recordField typeKey is required and "
                    + "must be a valid record type key");
        }
        if (binding.recordIdVariable() == null
                || !VARIABLE.matcher(binding.recordIdVariable())
                        .matches()) {
            problems.add("recordField recordIdVariable is "
                    + "required and must be a variable name");
        }
        if (binding.fieldKey() == null
                || !FIELD_KEY.matcher(binding.fieldKey())
                        .matches()) {
            problems.add("recordField field is required and "
                    + "must be a field key");
        }
        return problems;
    }
}
