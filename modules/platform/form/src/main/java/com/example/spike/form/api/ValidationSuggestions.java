package com.example.spike.form.api;

import java.util.Map;

/**
 * Gợi ý sửa cho structured validation error, dùng chung Page/Form.
 * Câu gợi ý cho người dùng đọc, không chứa mã thô (code/problemId).
 */
public final class ValidationSuggestions {

    private static final Map<String, String> BY_CODE = Map.ofEntries(
            Map.entry("required",
                    "Enter a value for the marked field and try again."),
            Map.entry("missingKey",
                    "Add a key for this definition."),
            Map.entry("keyTooLong",
                    "Shorten the definition key."),
            Map.entry("keyMismatch",
                    "Make the key match the definition being saved."),
            Map.entry("missingName",
                    "Add a name for this definition."),
            Map.entry("nameTooLong",
                    "Shorten the definition name."),
            Map.entry("invalidComponents",
                    "Add at least one component, or fix the component list."),
            Map.entry("duplicateComponentId",
                    "Rename one of the duplicated components."),
            Map.entry("duplicateVariable",
                    "Rename one of the duplicated variables."),
            Map.entry("missingComponentId",
                    "Add an identifier for the marked component."),
            Map.entry("missingComponentType",
                    "Choose a component type from the catalog."),
            Map.entry("invalidComponentType",
                    "Choose a supported component type from the catalog."),
            Map.entry("missingComponentVariable",
                    "Bind the marked component to a variable."),
            Map.entry("missingDatasource",
                    "Choose a data source for the marked component."),
            Map.entry("invalidDatasource",
                    "Review the data source settings of the marked component."),
            Map.entry("invalidColumns",
                    "Review the column settings of the marked component."),
            Map.entry("invalidLayout",
                    "Adjust the layout span or offset of the marked component."),
            Map.entry("invalidLink",
                    "Use a safe link address, for example one starting with https://."),
            Map.entry("invalidIframe",
                    "Use a safe embed address, for example one starting with https://."),
            Map.entry("invalidExpression",
                    "Review the expression on the marked component."),
            Map.entry("invalidValidationRule",
                    "Review the validation rule on the marked component."),
            Map.entry("invalidPermissionGroups",
                    "Review the permission groups on the marked component."),
            Map.entry("danglingConditionReference",
                    "Point the condition at a variable that exists."),
            Map.entry("conditionCycle",
                    "Remove the circular condition reference."),
            Map.entry("invalidDefinition",
                    "Review the definition structure and try again."));

    private ValidationSuggestions() {
    }

    public static String forCode(String code) {
        if (code == null || code.isBlank()) {
            return "Review the marked item and try again.";
        }
        String known = BY_CODE.get(code);
        if (known != null) {
            return known;
        }
        if (code.startsWith("missing")) {
            return "Add the missing value for the marked item.";
        }
        if (code.startsWith("duplicate")) {
            return "Rename one of the duplicated items.";
        }
        if (code.endsWith("TooLong")) {
            return "Shorten the marked value.";
        }
        if (code.endsWith("NotFound")) {
            return "Choose an item that exists, or create it first.";
        }
        return "Review the marked item, fix its settings, and try again.";
    }
}
