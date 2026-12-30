package com.example.spike.form.api;

import java.util.List;

import tools.jackson.databind.JsonNode;

/**
 * Shared definition-schema validation for page definitions (step 4
 * contract): the same condition graph, binding, component-contract
 * and attachment checks forms run, returning problems in the same
 * order. Consumer modules are allowlisted in
 * ArchitectureRatchetTest (page). The constants mirror the form
 * definition validator's limits; pinned equal by
 * Step4PortSemanticsTest.
 */
public interface FormValidationService {

    String KEY_GRAMMAR = "[A-Za-z0-9][A-Za-z0-9_-]*";
    int MAX_KEY_LENGTH = 255;
    int MAX_NAME_LENGTH = 255;

    boolean localizedTextTooLong(JsonNode value, int max);

    /** Phiên bản ngữ nghĩa biểu thức của định nghĩa: 2 khi khai v2, còn lại v1. */
    static int semanticsVersion(JsonNode definition) {
        JsonNode version = definition == null
                ? null : definition.get("expressionSemanticsVersion");
        return version != null && version.isIntegralNumber()
                && version.asInt() == 2 ? 2 : 1;
    }

    List<ValidationProblem> validateConditionGraph(JsonNode content,
                                                   JsonNode components);

    List<String> bindingProblems(JsonNode value, String field);

    /** Binding theo phiên bản ngữ nghĩa biểu thức của định nghĩa. */
    default List<String> bindingProblems(JsonNode value, String field,
                                         int semanticsVersion) {
        return bindingProblems(value, field);
    }

    List<ValidationProblem> contractProblems(JsonNode component);

    /** Contract theo phiên bản ngữ nghĩa biểu thức của định nghĩa. */
    default List<ValidationProblem> contractProblems(JsonNode component,
                                                     int semanticsVersion) {
        return contractProblems(component);
    }

    List<ValidationProblem> attachmentProblems(JsonNode component,
                                               String type);

    List<String> stylingProblems(JsonNode component, String type);

    /** P0 slice B element config (gridData/propertyGrid/splitter/masterDetail). */
    List<ValidationProblem> p0GridProblems(JsonNode component, String type);

    /**
     * Security-relevant per-component checks shared by Form and Page
     * (Robert 30/12/2026): link/image/iframe/pdf URL schemes, action and
     * expression script literal-only, image gallery URLs, and column
     * linkTemplate scheme. Page previously ran none of these, so the
     * same component JSON deployed on Page and was rejected on Form.
     */
    List<ValidationProblem> securityProblems(JsonNode component, String type);

    /**
     * Nhóm kiểm tra component trước đây chỉ Form có (choice/slider/
     * container/display/datasource/element/P1/base-props/condition tree),
     * dùng chung cho Page để cùng JSON cùng verdict (Robert vòng 2).
     */
    default List<ValidationProblem> sharedComponentProblems(
            JsonNode component, String type, int semanticsVersion) {
        return List.of();
    }

    /** Layout span/offset dùng chung Page/Form. */
    default List<ValidationProblem> layoutProblems(JsonNode component) {
        return List.of();
    }

    /**
     * Kiểm tra cấp định nghĩa dùng chung: trần component, computed
     * graph, outcomes, condition cấp trên, variable bắt buộc/trùng.
     */
    default List<ValidationProblem> sharedDefinitionProblems(JsonNode content) {
        return List.of();
    }
}
