package com.example.spike.form.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import com.example.spike.form.api.ComponentTypes;
import com.example.spike.form.api.FormFields;
import com.example.spike.form.api.ValidationProblem;
import com.example.spike.form.domain.ProblemIds;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Element P0 đợt 1 lát A (lookup/tagbox/treeSelect/masked/currency/
 * dateRange): kiểm cấu hình lúc deploy và giá trị lúc nộp, tách khỏi
 * hai validator lớn để một trách nhiệm một lớp. Schema riêng là nguồn
 * sự thật; datasource dùng chung contract autocomplete (nguồn đã đăng
 * ký, không URL tùy ý), existence/tenant do PickerExistenceLookup lo.
 *
 * <p>Giá trị: lookup chuỗi; tagbox mảng chuỗi không trùng; treeSelect
 * chuỗi hoặc mảng chuỗi (multiple/checkable); masked chuỗi khớp mẫu
 * (thô hoặc đã format); currency decimal string; dateRange {from,to}.
 */
final class FormElementValidator {

    static final Set<String> ELEMENT_TYPES = Set.of(
            ComponentTypes.LOOKUP, ComponentTypes.TAGBOX,
            ComponentTypes.TREE_SELECT, ComponentTypes.MASKED,
            ComponentTypes.CURRENCY, ComponentTypes.DATE_RANGE,
            ComponentTypes.CARD_LIST, ComponentTypes.SMART_INPUT,
            ComponentTypes.BARCODE, ComponentTypes.MAP_PICKER,
            ComponentTypes.UNIT_DURATION, ComponentTypes.CODE_EDITOR);

    /** Element chọn từ datasource: existence kiểm như choice cũ. */
    static final Set<String> DATASOURCE_TYPES = Set.of(
            ComponentTypes.LOOKUP, ComponentTypes.TAGBOX,
            ComponentTypes.TREE_SELECT);

    static final String LOOKUP = "lookup";
    static final String TAGBOX = "tagbox";
    static final String TREE_SELECT = "treeSelect";
    static final String MASKED = "masked";
    static final String CURRENCY = "currency";
    static final String DATE_RANGE = "dateRange";
    static final String MIN_CHARS = "minChars";
    static final String ALLOW_CUSTOM = "allowCustom";
    static final String MAX_TAGS = "maxTags";
    static final String MAX_TAG_LENGTH = "maxTagLength";
    static final String TREE_OPTIONS = "treeOptions";
    static final String PARENT_FIELD = "parentField";
    static final String MULTIPLE = "multiple";
    static final String CHECKABLE = "checkable";
    static final String ONLY_LEAF = "onlyLeaf";
    static final String MASK = "mask";
    static final String STORE_RAW = "storeRaw";
    static final String SENSITIVE = "sensitive";
    static final String CODE = "code";
    static final String CODES = "codes";
    static final String CURRENCY_VARIABLE = "currencyVariable";
    static final String DECIMALS = "decimals";
    static final String ALLOW_NEGATIVE = "allowNegative";
    static final String SHOW_TIME = "showTime";
    static final String ALLOW_EMPTY_END = "allowEmptyEnd";
    static final String MAX_DAYS = "maxDays";
    static final String FROM_VARIABLE = "fromVariable";
    static final String TO_VARIABLE = "toVariable";
    static final String FROM = "from";
    static final String TO = "to";

    private static final Pattern CURRENCY_CODE = Pattern.compile("[A-Z]{3}");
    private static final Pattern VARIABLE = Pattern.compile(
            "[A-Za-z_$][A-Za-z0-9_$]*");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_TREE_NODES = 500;
    private static final int MAX_TAGS_CAP = 200;

    private FormElementValidator() {
    }

    static boolean isElement(String type) {
        return type != null && ELEMENT_TYPES.contains(type);
    }

    // ------------------------------------------------------ definition

    static void validateDefinition(JsonNode component, String type,
                                   List<ValidationProblem> problems) {
        // Cụm B tự kiểm cả config đặt sai type nên gọi cho mọi
        // component, kể cả type ngoài ELEMENT_TYPES.
        FormP1bElementValidator.validateDefinition(
                component, type, problems);
        if (!isElement(type) || FormP1bElementValidator.isElement(type)) {
            return;
        }
        switch (type) {
            case ComponentTypes.LOOKUP -> validateLookup(component, problems);
            case ComponentTypes.TAGBOX -> validateTagbox(component, problems);
            case ComponentTypes.TREE_SELECT ->
                    validateTreeSelect(component, problems);
            case ComponentTypes.MASKED -> validateMasked(component, problems);
            case ComponentTypes.CURRENCY ->
                    validateCurrency(component, problems);
            case ComponentTypes.DATE_RANGE ->
                    validateDateRange(component, problems);
            default -> {
            }
        }
    }

    private static void invalid(List<ValidationProblem> problems,
                                String message) {
        problems.add(ValidationProblem.of(
                ProblemIds.INVALID_COMPONENT_PROPS, message));
    }

    private static JsonNode config(JsonNode component, String field,
                                   List<ValidationProblem> problems,
                                   String type) {
        JsonNode node = component.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isObject()) {
            invalid(problems, type + " config " + field + " must be an object");
            return null;
        }
        return node;
    }

    private static boolean requireDatasource(JsonNode component, String type,
                                             List<ValidationProblem> problems) {
        JsonNode datasource = component.get(FormFields.DATASOURCE);
        JsonNode options = component.get(FormFields.OPTIONS);
        boolean has = (datasource != null && datasource.isObject())
                || (options != null && options.isArray() && !options.isEmpty());
        if (!has) {
            problems.add(ValidationProblem.of(ProblemIds.INVALID_DATASOURCE,
                    type + " requires a datasource or static options"));
        }
        return has;
    }

    private static void validateLookup(JsonNode component,
                                       List<ValidationProblem> problems) {
        requireDatasource(component, ComponentTypes.LOOKUP, problems);
        JsonNode cfg = config(component, LOOKUP, problems, "lookup");
        if (cfg != null) {
            JsonNode minChars = cfg.get(MIN_CHARS);
            if (minChars != null && !minChars.isNull()
                    && (!minChars.isNumber() || minChars.asInt() < 0
                    || minChars.asInt() > 32)) {
                invalid(problems, "lookup minChars must be between 0 and 32");
            }
        }
    }

    private static void validateTagbox(JsonNode component,
                                       List<ValidationProblem> problems) {
        JsonNode cfg = config(component, TAGBOX, problems, "tagbox");
        boolean allowCustom = cfg != null
                && cfg.path(ALLOW_CUSTOM).asBoolean(false);
        if (!allowCustom) {
            requireDatasource(component, ComponentTypes.TAGBOX, problems);
        }
        if (cfg != null) {
            JsonNode maxTags = cfg.get(MAX_TAGS);
            if (maxTags != null && !maxTags.isNull()
                    && (!maxTags.isNumber() || maxTags.asInt() < 1
                    || maxTags.asInt() > MAX_TAGS_CAP)) {
                invalid(problems, "tagbox maxTags must be between 1 and "
                        + MAX_TAGS_CAP);
            }
        }
    }

    private static void validateTreeSelect(JsonNode component,
                                           List<ValidationProblem> problems) {
        JsonNode cfg = config(component, TREE_SELECT, problems,
                "treeSelect");
        JsonNode treeOptions = cfg == null ? null
                : cfg.get(TREE_OPTIONS);
        boolean hasTree = treeOptions != null && treeOptions.isArray()
                && !treeOptions.isEmpty();
        if (!hasTree) {
            requireDatasource(component, ComponentTypes.TREE_SELECT, problems);
        } else {
            Set<String> seen = new HashSet<>();
            int[] count = {0};
            validateTreeNodes(treeOptions, seen, count, problems, 0);
        }
        if (cfg != null) {
            JsonNode parentField = cfg.get(PARENT_FIELD);
            if (parentField != null && !parentField.isNull()
                    && (!parentField.isString()
                    || !VARIABLE.matcher(parentField.asString()).matches())) {
                invalid(problems,
                        "treeSelect parentField must be an identifier");
            }
        }
    }

    private static void validateTreeNodes(JsonNode nodes, Set<String> seen,
                                          int[] count,
                                          List<ValidationProblem> problems,
                                          int depth) {
        if (depth > 12) {
            invalid(problems, "treeSelect treeOptions nested too deep");
            return;
        }
        for (JsonNode node : nodes) {
            count[0] += 1;
            if (count[0] > MAX_TREE_NODES) {
                invalid(problems, "treeSelect treeOptions must contain at most "
                        + MAX_TREE_NODES + " nodes");
                return;
            }
            JsonNode value = node == null ? null : node.get(FormFields.VALUE);
            if (value == null || !value.isString() || value.asString().isBlank()) {
                invalid(problems,
                        "treeSelect treeOptions nodes require a string value");
                return;
            }
            if (!seen.add(value.asString())) {
                invalid(problems, "treeSelect treeOptions duplicate value: "
                        + value.asString());
                return;
            }
            JsonNode children = node.get(FormFields.CHILDREN);
            if (children != null && !children.isNull()) {
                if (!children.isArray()) {
                    invalid(problems,
                            "treeSelect treeOptions children must be an array");
                    return;
                }
                validateTreeNodes(children, seen, count, problems, depth + 1);
            }
        }
    }

    private static void validateMasked(JsonNode component,
                                       List<ValidationProblem> problems) {
        JsonNode cfg = config(component, MASKED, problems, "masked");
        String mask = cfg == null ? null : text(cfg, MASK);
        if (!isValidMask(mask)) {
            invalid(problems, "masked requires a mask with at least one "
                    + "token (0 digit, A letter, * alphanumeric), max 64 chars");
        }
    }

    private static void validateCurrency(JsonNode component,
                                         List<ValidationProblem> problems) {
        JsonNode cfg = config(component, CURRENCY, problems,
                "currency");
        if (cfg == null) {
            return;
        }
        String code = text(cfg, CODE);
        if (code != null && !CURRENCY_CODE.matcher(code).matches()) {
            invalid(problems, "currency code must be a 3-letter ISO code");
        }
        JsonNode codes = cfg.get(CODES);
        if (codes != null && !codes.isNull()) {
            if (!codes.isArray() || codes.isEmpty() || codes.size() > 20) {
                invalid(problems, "currency codes must be a non-empty array "
                        + "of at most 20 codes");
            } else {
                for (JsonNode item : codes) {
                    if (!item.isString()
                            || !CURRENCY_CODE.matcher(item.asString()).matches()) {
                        invalid(problems,
                                "currency codes must be 3-letter ISO codes");
                        break;
                    }
                }
            }
        }
        JsonNode decimals = cfg.get(DECIMALS);
        if (decimals != null && !decimals.isNull()
                && (!decimals.isNumber() || decimals.asInt() < 0
                || decimals.asInt() > 6)) {
            invalid(problems, "currency decimals must be between 0 and 6");
        }
        BigDecimal min = decimal(cfg.get(FormFields.MIN));
        BigDecimal max = decimal(cfg.get(FormFields.MAX));
        if (cfg.hasNonNull(FormFields.MIN) && min == null
                || cfg.hasNonNull(FormFields.MAX) && max == null) {
            invalid(problems, "currency min/max must be decimal strings");
        } else if (min != null && max != null && min.compareTo(max) > 0) {
            invalid(problems, "currency min must not exceed max");
        }
        String currencyVariable = text(cfg, CURRENCY_VARIABLE);
        if (currencyVariable != null
                && !VARIABLE.matcher(currencyVariable).matches()) {
            invalid(problems, "currency currencyVariable must be an identifier");
        }
    }

    private static void validateDateRange(JsonNode component,
                                          List<ValidationProblem> problems) {
        JsonNode cfg = config(component, DATE_RANGE, problems,
                "dateRange");
        if (cfg == null) {
            return;
        }
        JsonNode maxDays = cfg.get(MAX_DAYS);
        if (maxDays != null && !maxDays.isNull()
                && (!maxDays.isNumber() || maxDays.asInt() < 0
                || maxDays.asInt() > 36500)) {
            invalid(problems, "dateRange maxDays must be between 0 and 36500");
        }
        for (String field : List.of(FROM_VARIABLE,
                TO_VARIABLE)) {
            String variable = text(cfg, field);
            if (variable != null && !VARIABLE.matcher(variable).matches()) {
                invalid(problems, "dateRange " + field
                        + " must be an identifier");
            }
        }
    }

    // ------------------------------------------------------ submission

    /** Giá trị đã chuẩn hoá, hoặc null kèm problem invalidType. */
    static JsonNode checkValue(JsonNode component, String type, JsonNode value,
                               String path, List<ValidationProblem> problems) {
        if (FormP1bElementValidator.isElement(type)) {
            return FormP1bElementValidator.checkValue(
                    component, type, value, path, problems);
        }
        JsonNode result = switch (type) {
            case ComponentTypes.LOOKUP -> value.isString()
                    && !value.asString().isBlank() ? value : null;
            case ComponentTypes.TAGBOX -> checkTagbox(component, value);
            case ComponentTypes.TREE_SELECT -> checkTreeSelect(component, value);
            case ComponentTypes.MASKED -> checkMasked(component, value);
            case ComponentTypes.CURRENCY -> checkCurrency(component, value);
            case ComponentTypes.DATE_RANGE -> checkDateRange(component, value);
            default -> value;
        };
        if (result == null) {
            problems.add(ValidationProblem.ofVariable(ProblemIds.INVALID_TYPE,
                    path, "Variable " + path
                            + " has an invalid value for type " + type));
        }
        return result;
    }

    private static JsonNode checkTagbox(JsonNode component, JsonNode value) {
        if (!value.isArray()) {
            return null;
        }
        JsonNode cfg = component.get(TAGBOX);
        int maxTags = cfg != null && cfg.path(MAX_TAGS).isNumber()
                ? cfg.path(MAX_TAGS).asInt()  : MAX_TAGS_CAP;
        int maxLength = cfg != null
                && cfg.path(MAX_TAG_LENGTH).isNumber()
                ? cfg.path(MAX_TAG_LENGTH).asInt() : 128;
        if (value.size() > Math.min(maxTags, MAX_TAGS_CAP)) {
            return null;
        }
        Set<String> seen = new HashSet<>();
        ArrayNode out = MAPPER.createArrayNode();
        for (JsonNode item : value) {
            if (!item.isString() || item.asString().isBlank()
                    || item.asString().trim().length() > maxLength
                    || !seen.add(item.asString().trim())) {
                return null;
            }
            out.add(item.asString().trim());
        }
        return out;
    }

    private static JsonNode checkTreeSelect(JsonNode component, JsonNode value) {
        JsonNode cfg = component.get(TREE_SELECT);
        boolean multiple = cfg != null
                && (cfg.path(MULTIPLE).asBoolean(false)
                || cfg.path(CHECKABLE).asBoolean(false));
        List<String> values = new ArrayList<>();
        if (value.isArray()) {
            if (!multiple) {
                return null;
            }
            for (JsonNode item : value) {
                if (!item.isString() || item.asString().isBlank()) {
                    return null;
                }
                values.add(item.asString());
            }
        } else if (value.isString() && !value.asString().isBlank()) {
            values.add(value.asString());
        } else {
            return null;
        }
        if (new HashSet<>(values).size() != values.size()) {
            return null;
        }
        // Cây tĩnh: membership + onlyLeaf kiểm ngay tại đây; datasource
        // động để existence lookup kiểm theo tenant.
        Set<String> allowed = staticTreeValues(component);
        if (allowed != null && !allowed.containsAll(values)) {
            return null;
        }
        return value;
    }

    /** Giá trị cho phép của cây tĩnh (onlyLeaf -> chỉ lá), null nếu động. */
    static Set<String> staticTreeValues(JsonNode component) {
        JsonNode cfg = component.get(TREE_SELECT);
        JsonNode treeOptions = cfg == null ? null
                : cfg.get(TREE_OPTIONS);
        if (treeOptions == null || !treeOptions.isArray()
                || treeOptions.isEmpty()) {
            return null;
        }
        boolean onlyLeaf = cfg.path(ONLY_LEAF).asBoolean(false);
        Set<String> out = new HashSet<>();
        collectTreeValues(treeOptions, onlyLeaf, out);
        return out;
    }

    private static void collectTreeValues(JsonNode nodes, boolean onlyLeaf,
                                          Set<String> out) {
        for (JsonNode node : nodes) {
            JsonNode children = node.get(FormFields.CHILDREN);
            boolean leaf = children == null || !children.isArray()
                    || children.isEmpty();
            JsonNode value = node.get(FormFields.VALUE);
            if (value != null && value.isString() && (!onlyLeaf || leaf)) {
                out.add(value.asString());
            }
            if (!leaf) {
                collectTreeValues(children, onlyLeaf, out);
            }
        }
    }

    static boolean isValidMask(String mask) {
        return mask != null && !mask.isBlank() && mask.length() <= 64
                && mask.chars().anyMatch(ch -> ch == '0' || ch == 'A'
                || ch == '*');
    }

    private static JsonNode checkMasked(JsonNode component, JsonNode value) {
        JsonNode cfg = component.get(MASKED);
        String mask = cfg == null ? null : text(cfg, MASK);
        if (!value.isString() || !isValidMask(mask)) {
            return null;
        }
        // Chấp nhận cả chuỗi thô lẫn đã format; phải khớp đủ token.
        String raw = extractRaw(value.asString(), mask);
        long capacity = mask.chars()
                .filter(ch -> ch == '0' || ch == 'A' || ch == '*').count();
        if (raw.length() != capacity) {
            return null;
        }
        boolean storeRaw = cfg == null
                || cfg.path(STORE_RAW).asBoolean(true);
        return MAPPER.getNodeFactory().textNode(
                storeRaw ? raw : applyMask(raw, mask));
    }

    static String extractRaw(String input, String mask) {
        List<Character> tokens = new ArrayList<>();
        for (char ch : mask.toCharArray()) {
            if (ch == '0' || ch == 'A' || ch == '*') {
                tokens.add(ch);
            }
        }
        StringBuilder out = new StringBuilder();
        for (char ch : input.toCharArray()) {
            if (out.length() >= tokens.size()) {
                break;
            }
            char token = tokens.get(out.length());
            boolean ok = switch (token) {
                case '0' -> Character.isDigit(ch);
                case 'A' -> Character.isLetter(ch);
                default -> Character.isLetterOrDigit(ch);
            };
            if (ok) {
                out.append(ch);
            }
        }
        return out.toString();
    }

    static String applyMask(String raw, String mask) {
        StringBuilder out = new StringBuilder();
        int index = 0;
        for (char ch : mask.toCharArray()) {
            if (index >= raw.length()) {
                break;
            }
            if (ch == '0' || ch == 'A' || ch == '*') {
                out.append(raw.charAt(index));
                index += 1;
            } else {
                out.append(ch);
            }
        }
        return out.toString();
    }

    private static JsonNode checkCurrency(JsonNode component, JsonNode value) {
        BigDecimal amount = decimal(value);
        if (amount == null) {
            return null;
        }
        JsonNode cfg = component.get(CURRENCY);
        int decimals = cfg != null && cfg.path(DECIMALS).isNumber()
                ? cfg.path(DECIMALS).asInt()
                : defaultDecimals(cfg == null ? null
                        : text(cfg, CODE));
        if (amount.scale() > decimals) {
            return null;
        }
        boolean allowNegative = cfg != null
                && cfg.path(ALLOW_NEGATIVE).asBoolean(false);
        if (!allowNegative && amount.signum() < 0) {
            return null;
        }
        BigDecimal min = cfg == null ? null : decimal(cfg.get(FormFields.MIN));
        BigDecimal max = cfg == null ? null : decimal(cfg.get(FormFields.MAX));
        if (min != null && amount.compareTo(min) < 0
                || max != null && amount.compareTo(max) > 0) {
            return null;
        }
        // Lưu decimal string chuẩn hoá theo scale cấu hình.
        return MAPPER.getNodeFactory().textNode(
                amount.setScale(decimals).toPlainString());
    }

    private static int defaultDecimals(String code) {
        return code == null || Set.of("VND", "JPY", "KRW").contains(code)
                ? 0 : 2;
    }

    private static JsonNode checkDateRange(JsonNode component, JsonNode value) {
        JsonNode cfg = component.get(DATE_RANGE);
        boolean showTime = cfg != null
                && cfg.path(SHOW_TIME).asBoolean(false);
        boolean allowEmptyEnd = cfg != null
                && cfg.path(ALLOW_EMPTY_END).asBoolean(false);
        String from;
        String to;
        if (value.isObject()) {
            from = text(value, FROM);
            to = text(value, TO);
        } else if (value.isArray() && value.size() == 2) {
            from = value.get(0).isString() ? value.get(0).asString() : null;
            to = value.get(1).isString() ? value.get(1).asString() : null;
        } else {
            return null;
        }
        if (from == null || from.isBlank() || !validDatePart(from, showTime)) {
            return null;
        }
        if (to == null || to.isBlank()) {
            if (!allowEmptyEnd) {
                return null;
            }
            to = "";
        } else if (!validDatePart(to, showTime) || from.compareTo(to) > 0) {
            return null;
        }
        JsonNode maxDays = cfg == null ? null : cfg.get(MAX_DAYS);
        if (!showTime && !to.isEmpty() && maxDays != null
                && maxDays.isNumber() && maxDays.asInt() > 0) {
            long days = ChronoUnit.DAYS.between(
                    LocalDate.parse(from), LocalDate.parse(to));
            if (days > maxDays.asInt()) {
                return null;
            }
        }
        ObjectNode out = MAPPER.createObjectNode();
        out.put(FROM, from.trim());
        out.put(TO, to.trim());
        return out;
    }

    private static boolean validDatePart(String text, boolean showTime) {
        try {
            if (showTime) {
                LocalDateTime.parse(text.trim());
            } else {
                LocalDate.parse(text.trim());
            }
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ------------------------------------------------------ permission

    /**
     * permissionGroups trên element nhập liệu: rỗng = mọi người; có khai
     * thì caller phải thuộc một nhóm (admin/system qua). Frontend ẩn
     * element, backend từ chối giá trị nộp lên — fail-closed.
     */
    static boolean permissionAllowed(JsonNode component, Set<String> groups,
                                     boolean system) {
        JsonNode permissionGroups = component.get(FormFields.PERMISSION_GROUPS);
        if (permissionGroups == null || !permissionGroups.isArray()
                || permissionGroups.isEmpty() || system) {
            return true;
        }
        if (groups == null) {
            return false;
        }
        if (groups.contains("admin")) {
            return true;
        }
        for (JsonNode group : permissionGroups) {
            if (group.isString() && groups.contains(group.asString())) {
                return true;
            }
        }
        return false;
    }

    /** masked sensitive: che trong audit như password. */
    static boolean isSensitive(JsonNode component, String type) {
        if (!ComponentTypes.MASKED.equals(type)) {
            return false;
        }
        JsonNode cfg = component.get(MASKED);
        return cfg != null && cfg.path(SENSITIVE).asBoolean(false);
    }

    private static BigDecimal decimal(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        try {
            if (node.isNumber()) {
                return node.decimalValue();
            }
            if (node.isString() && !node.asString().isBlank()) {
                return new BigDecimal(node.asString().trim());
            }
        } catch (RuntimeException e) {
            return null;
        }
        return null;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }
}
