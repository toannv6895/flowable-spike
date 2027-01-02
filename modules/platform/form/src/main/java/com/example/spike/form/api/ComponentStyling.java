package com.example.spike.form.api;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

/**
 * Safe component styling contract shared by Form and Page definitions:
 * button variant/size plus a style object limited to hex colors, align,
 * bounded border width/radius and preset style classes. No arbitrary
 * CSS/class names from a definition ever reach the renderer.
 */
public final class ComponentStyling {
    public static final Set<String> BUTTON_VARIANTS = Set.of(
            "primary", "default", "danger", "dashed", "link", "text");
    public static final Set<String> BUTTON_SIZES = Set.of(
            "small", "middle", "large");
    public static final Set<String> STYLE_CLASSES = Set.of(
            "card-shadow", "muted", "highlight", "compact", "bordered",
            "rounded");
    public static final Set<String> ALIGNS = Set.of("left", "center", "right");
    public static final Set<String> BUTTON_TYPES = Set.of(
            "button", "actionButton", "createInstanceButton",
            "userEventListenerButton", "expressionButton", "serviceButton",
            "modal");
    private static final Pattern HEX_COLOR =
            Pattern.compile("#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})");

    private ComponentStyling() {
    }

    /** Problem messages for variant/size/style on one component (empty = ok). */
    public static List<String> problems(JsonNode component, String type) {
        List<String> problems = new ArrayList<>();
        JsonNode variant = component.get(FormFields.VARIANT);
        if (variant != null && !variant.isNull()) {
            if (!BUTTON_TYPES.contains(type)) {
                problems.add("variant is only supported on button/modal components");
            } else if (!variant.isString()
                    || !BUTTON_VARIANTS.contains(variant.asString())) {
                problems.add("variant must be one of " + BUTTON_VARIANTS);
            }
        }
        JsonNode size = component.get(FormFields.SIZE);
        if (size != null && !size.isNull()) {
            if (!BUTTON_TYPES.contains(type)) {
                problems.add("size is only supported on button/modal components");
            } else if (!size.isString() || !BUTTON_SIZES.contains(size.asString())) {
                problems.add("size must be one of " + BUTTON_SIZES);
            }
        }
        JsonNode style = component.get(FormFields.STYLE);
        if (style != null && !style.isNull()) {
            if (!style.isObject()) {
                problems.add("style must be an object");
            } else {
                for (String field : List.of(FormFields.BACKGROUND,
                        FormFields.BORDER_COLOR, FormFields.TEXT_COLOR,
                        "hoverBackground", "hoverTextColor",
                        "hoverBorderColor")) {
                    JsonNode color = style.get(field);
                    if (color != null && !color.isNull()
                            && (!color.isString()
                                    || !HEX_COLOR.matcher(color.asString()).matches())) {
                        problems.add("style." + field + " must be a hex color");
                    }
                }
                boundedInt(style, FormFields.BORDER_WIDTH, 0, 8, problems);
                boundedInt(style, FormFields.BORDER_RADIUS, 0, 32, problems);
                // R57 style depth: chữ + đệm/lề từng cạnh + bóng/độ mờ.
                boundedInt(style, "fontSize", 10, 32, problems);
                for (String field : List.of("paddingTop", "paddingRight",
                        "paddingBottom", "paddingLeft")) {
                    boundedInt(style, field, 0, 48, problems);
                }
                boundedInt(style, "marginTop", -24, 64, problems);
                boundedInt(style, "marginBottom", -24, 64, problems);
                JsonNode fontWeight = style.get("fontWeight");
                if (fontWeight != null && !fontWeight.isNull()
                        && (!fontWeight.isIntegralNumber()
                                || !Set.of(400, 500, 600, 700)
                                        .contains(fontWeight.asInt()))) {
                    problems.add("style.fontWeight must be 400, 500, 600 or 700");
                }
                JsonNode shadow = style.get("shadow");
                if (shadow != null && !shadow.isNull()
                        && (!shadow.isString() || !Set.of("none", "sm", "md")
                                .contains(shadow.asString()))) {
                    problems.add("style.shadow must be none, sm or md");
                }
                JsonNode opacity = style.get("opacity");
                if (opacity != null && !opacity.isNull()
                        && (!opacity.isNumber() || opacity.asDouble() < 0.2
                                || opacity.asDouble() > 1)) {
                    problems.add("style.opacity must be between 0.2 and 1");
                }
                for (String field : List.of("italic", "underline")) {
                    JsonNode flag = style.get(field);
                    if (flag != null && !flag.isNull() && !flag.isBoolean()) {
                        problems.add("style." + field + " must be boolean");
                    }
                }
                JsonNode align = style.get(FormFields.ALIGN);
                if (align != null && !align.isNull()
                        && (!align.isString() || !ALIGNS.contains(align.asString()))) {
                    problems.add("style.align must be one of " + ALIGNS);
                }
                JsonNode styleClass = style.get(FormFields.STYLE_CLASS);
                if (styleClass != null && !styleClass.isNull()
                        && !isStyleClass(styleClass)) {
                    problems.add("style.styleClass must be one of " + STYLE_CLASSES);
                }
                style.properties().forEach(entry -> {
                    if (!Set.of(FormFields.BACKGROUND, FormFields.BORDER_COLOR,
                            FormFields.TEXT_COLOR, FormFields.BORDER_WIDTH,
                            FormFields.BORDER_RADIUS, FormFields.ALIGN,
                            FormFields.STYLE_CLASS, "fontSize", "fontWeight",
                            "paddingTop", "paddingRight", "paddingBottom",
                            "paddingLeft", "marginTop", "marginBottom",
                            "opacity", "shadow", "italic", "underline",
                            "hoverBackground", "hoverTextColor",
                            "hoverBorderColor")
                                .contains(entry.getKey())) {
                        problems.add("style." + entry.getKey() + " is not supported");
                    }
                });
            }
        }
        return problems;
    }

    public static boolean isStyleClass(JsonNode value) {
        return value != null && value.isString()
                && STYLE_CLASSES.contains(value.asString());
    }

    private static void boundedInt(JsonNode style, String field, int min,
            int max, List<String> problems) {
        JsonNode value = style.get(field);
        if (value != null && !value.isNull()
                && (!value.isIntegralNumber()
                        || value.asInt() < min || value.asInt() > max)) {
            problems.add("style." + field + " must be an integer between "
                    + min + " and " + max);
        }
    }
}
