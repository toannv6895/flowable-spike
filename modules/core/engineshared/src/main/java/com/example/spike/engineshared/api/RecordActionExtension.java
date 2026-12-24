package com.example.spike.engineshared.api;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.w3c.dom.Element;

/**
 * Vocabulary field-first lát B2 (ADR-0009): service task hiện có
 * (BPMN {@code serviceTask}, CMMN task {@code flowable:type=java})
 * thêm field cấu hình qua extension
 * {@code <sr:recordAction actionKey targetVariable resultVariable
 * inputVariables idempotency/>} — không builder/element riêng.
 * Compiler deploy gắn delegate {@code ${recordActionTask}};
 * XML lưu giữ nguyên dạng editor.
 *
 * <p>Ngữ nghĩa field:
 * <ul>
 *   <li>{@code actionKey} bắt buộc: hành động khai báo đã publish
 *       của tenant.</li>
 *   <li>{@code targetVariable}: tên biến chứa UUID bản ghi đích
 *       chính; trống = hành động không đích.</li>
 *   <li>{@code inputVariables}: danh sách tên biến phân tách dấu
 *       phẩy, nạp làm đầu vào cùng tên; biến thiếu = lỗi, không
 *       bỏ qua im lặng.</li>
 *   <li>{@code resultVariable}: biến nhận kết quả thi hành;
 *       trống = {@code actionResult}.</li>
 *   <li>{@code idempotency}: mẫu khóa idempotency, placeholder
 *       {@code {processInstanceId} {caseInstanceId} {activityId}
 *       {executionId} {planItemInstanceId} {var:tênBiến}}; trống =
 *       {@code {processInstanceId}:{activityId}} (BPMN) hoặc
 *       {@code {caseInstanceId}:{activityId}} (CMMN) nên job retry
 *       cùng activity là replay, không ghi movement hai lần.
 *       Activity lặp (loop/repetition) phải tự thêm
 *       {@code {var:...}} phân biệt vòng.</li>
 * </ul>
 */
public final class RecordActionExtension {

    public static final String SR_NAMESPACE =
            "http://orchestrate.example/sr";
    public static final String ELEMENT = "recordAction";
    public static final String DELEGATE = "${recordActionTask}";
    public static final String DEFAULT_RESULT_VARIABLE =
            "actionResult";

    private static final Pattern ACTION_KEY =
            Pattern.compile("[A-Za-z][A-Za-z0-9_.-]{0,127}");
    private static final Pattern VARIABLE =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,127}");
    private static final Pattern PLACEHOLDER =
            Pattern.compile("\\{([^{}]+)}");
    private static final java.util.Set<String> PLACEHOLDERS =
            java.util.Set.of("processInstanceId", "caseInstanceId",
                    "activityId", "executionId",
                    "planItemInstanceId");

    public record Config(String actionKey, String targetVariable,
                         String resultVariable,
                         List<String> inputVariables,
                         String idempotency) {

        public String effectiveResultVariable() {
            return resultVariable == null
                    || resultVariable.isBlank()
                    ? DEFAULT_RESULT_VARIABLE
                    : resultVariable.trim();
        }
    }

    private RecordActionExtension() {
    }

    /** Extension sr:recordAction trực tiếp dưới extensionElements. */
    public static Element extensionElement(Element task) {
        for (Element extensions : XmlDom.children(task,
                "extensionElements")) {
            for (Element child : XmlDom.children(extensions,
                    ELEMENT)) {
                if (SR_NAMESPACE.equals(child.getNamespaceURI())) {
                    return child;
                }
            }
        }
        return null;
    }

    public static boolean hasExtension(Element task) {
        return extensionElement(task) != null;
    }

    /** Đọc cấu hình từ XML lưu/deploy; null khi không có extension. */
    public static Config read(Element task) {
        Element extension = extensionElement(task);
        if (extension == null) {
            return null;
        }
        return fromAttributes(Map.of(
                "actionKey", extension.getAttribute("actionKey"),
                "targetVariable",
                extension.getAttribute("targetVariable"),
                "resultVariable",
                extension.getAttribute("resultVariable"),
                "inputVariables",
                extension.getAttribute("inputVariables"),
                "idempotency",
                extension.getAttribute("idempotency")));
    }

    /** Đọc cấu hình từ attribute map của delegate runtime. */
    public static Config fromAttributes(
            Map<String, String> attributes) {
        List<String> inputs = new ArrayList<>();
        String rawInputs = blankToNull(
                attributes.get("inputVariables"));
        if (rawInputs != null) {
            for (String part : rawInputs.split(",")) {
                String name = part.trim();
                if (!name.isEmpty()) {
                    inputs.add(name);
                }
            }
        }
        return new Config(
                blankToNull(attributes.get("actionKey")),
                blankToNull(attributes.get("targetVariable")),
                blankToNull(attributes.get("resultVariable")),
                List.copyOf(inputs),
                blankToNull(attributes.get("idempotency")));
    }

    /** Lỗi cấu hình tĩnh; rỗng = hợp lệ. Dùng chung validator/compiler. */
    public static List<String> problems(Config config) {
        List<String> problems = new ArrayList<>();
        if (config == null || config.actionKey() == null) {
            problems.add("actionKey is required");
            return problems;
        }
        if (!ACTION_KEY.matcher(config.actionKey()).matches()) {
            problems.add("actionKey '" + config.actionKey()
                    + "' is not a valid action key");
        }
        checkVariable(problems, "targetVariable",
                config.targetVariable());
        checkVariable(problems, "resultVariable",
                config.resultVariable());
        for (String input : config.inputVariables()) {
            checkVariable(problems, "inputVariables", input);
        }
        if (config.idempotency() != null) {
            if (config.idempotency().length() > 512) {
                problems.add("idempotency template is too long");
            }
            Matcher matcher =
                    PLACEHOLDER.matcher(config.idempotency());
            while (matcher.find()) {
                String name = matcher.group(1).trim();
                if (PLACEHOLDERS.contains(name)) {
                    continue;
                }
                if (name.startsWith("var:")
                        && VARIABLE.matcher(name.substring(4))
                                .matches()) {
                    continue;
                }
                problems.add("idempotency placeholder '{" + name
                        + "}' is not supported");
            }
        }
        return problems;
    }

    private static void checkVariable(List<String> problems,
                                      String field, String value) {
        if (value != null
                && !VARIABLE.matcher(value).matches()) {
            problems.add(field + " '" + value
                    + "' is not a valid variable name");
        }
    }

    public static String blankToNull(String value) {
        return value == null || value.isBlank()
                ? null : value.trim();
    }
}
