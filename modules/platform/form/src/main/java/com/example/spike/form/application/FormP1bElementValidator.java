package com.example.spike.form.application;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import com.example.spike.form.api.ComponentTypes;
import com.example.spike.form.api.ValidationProblem;
import com.example.spike.form.domain.ProblemIds;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Element P1 cụm B layout/input (cardList/smartInput/barcode/
 * mapPicker/unitDuration/codeEditor): kiểm cấu hình lúc deploy và
 * giá trị lúc nộp, tách lớp riêng một trách nhiệm. Schema riêng là
 * nguồn sự thật; khoá lạ trong config/giá trị object bị từ chối
 * (fail-closed), permissionGroups dùng chung FormElementValidator.
 *
 * <p>Giá trị: cardList chuỗi id thẻ; smartInput chuỗi theo kind
 * (phone VN chuẩn hoá 0xxxxxxxxx); barcode chuỗi mã quét; mapPicker
 * {lat,lng,address}; unitDuration object theo mode; codeEditor chuỗi
 * formula/json/markdown.
 */
final class FormP1bElementValidator {

    static final Set<String> ELEMENT_TYPES = Set.of(
            ComponentTypes.CARD_LIST, ComponentTypes.SMART_INPUT,
            ComponentTypes.BARCODE, ComponentTypes.MAP_PICKER,
            ComponentTypes.UNIT_DURATION, ComponentTypes.CODE_EDITOR);

    private static final Pattern VARIABLE = Pattern.compile(
            "[A-Za-z_$][A-Za-z0-9_$]*");
    private static final Pattern VN_PHONE = Pattern.compile(
            "(?:\\+84|84|0)([35789]\\d{8})");
    private static final Pattern EMAIL = Pattern.compile(
            "[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}");
    private static final Pattern COLOR = Pattern.compile(
            "#[0-9a-fA-F]{6}");
    private static final Pattern TIME = Pattern.compile(
            "([01]\\d|2[0-3]):[0-5]\\d");
    private static final Set<String> FORMULA_FUNCTIONS = Set.of(
            "min", "max", "abs", "round", "ceil", "floor", "sum", "avg",
            "if", "len", "upper", "lower", "trim", "coalesce", "today",
            "now");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** Trần độ dài pattern barcode (chống ReDoS). */
    static final int MAX_BARCODE_PATTERN = 200;
    /** Trần bước đọc ký tự khi khớp pattern (chống ReDoS lúc nộp). */
    private static final int MAX_PATTERN_STEPS = 100_000;

    private FormP1bElementValidator() {
    }

    static boolean isElement(String type) {
        return type != null && ELEMENT_TYPES.contains(type);
    }

    // ------------------------------------------------------ definition

    static void validateDefinition(JsonNode component, String type,
                                   List<ValidationProblem> problems) {
        // Config cụm B đặt trên type khác là lỗi định nghĩa (như cụm
        // A/C), không bỏ qua lặng lẽ.
        for (String field : ELEMENT_TYPES) {
            if (!field.equals(type) && component.hasNonNull(field)) {
                invalid(problems, field + " config is only allowed on "
                        + field + " components");
            }
        }
        if (!isElement(type)) {
            return;
        }
        switch (type) {
            case ComponentTypes.CARD_LIST ->
                    validateCardList(component, problems);
            case ComponentTypes.SMART_INPUT ->
                    validateSmartInput(component, problems);
            case ComponentTypes.BARCODE ->
                    validateBarcode(component, problems);
            case ComponentTypes.MAP_PICKER ->
                    validateMapPicker(component, problems);
            case ComponentTypes.UNIT_DURATION ->
                    validateUnitDuration(component, problems);
            case ComponentTypes.CODE_EDITOR ->
                    validateCodeEditor(component, problems);
            default -> {
            }
        }
    }

    private static void invalid(List<ValidationProblem> problems,
                                String message) {
        problems.add(ValidationProblem.of(
                ProblemIds.INVALID_COMPONENT_PROPS, message));
    }

    /** Config object + khoá lạ bị từ chối; null khi vắng/hỏng. */
    private static JsonNode config(JsonNode component, String field,
                                   Set<String> allowed,
                                   List<ValidationProblem> problems) {
        JsonNode node = component.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isObject()) {
            invalid(problems, field + " config must be an object");
            return null;
        }
        node.properties().forEach(entry -> { String key = entry.getKey();
            if (!allowed.contains(key)) {
                invalid(problems, field + " config has unknown key: "
                        + key);
            }
        });
        return node;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    private static boolean enumOk(JsonNode cfg, String field,
                                  Set<String> allowed, String label,
                                  List<ValidationProblem> problems) {
        JsonNode node = cfg == null ? null : cfg.get(field);
        if (node != null && !node.isNull()
                && (!node.isString() || !allowed.contains(node.asString()))) {
            invalid(problems, label + " " + field + " must be one of "
                    + allowed);
            return false;
        }
        return true;
    }

    private static void boolOk(JsonNode cfg, String field, String label,
                               List<ValidationProblem> problems) {
        JsonNode node = cfg == null ? null : cfg.get(field);
        if (node != null && !node.isNull() && !node.isBoolean()) {
            invalid(problems, label + " " + field + " must be a boolean");
        }
    }

    private static void stringOk(JsonNode cfg, String field, String label,
                                 List<ValidationProblem> problems) {
        JsonNode node = cfg == null ? null : cfg.get(field);
        if (node != null && !node.isNull() && !node.isString()) {
            invalid(problems, label + " " + field + " must be a string");
        }
    }

    /** Nhãn địa phương hoá: chuỗi hoặc {vi,en} không khoá lạ. */
    private static void localizedOk(JsonNode cfg, String field,
                                    String label,
                                    List<ValidationProblem> problems) {
        JsonNode node = cfg == null ? null : cfg.get(field);
        if (node == null || node.isNull() || node.isString()) {
            return;
        }
        boolean ok = node.isObject();
        if (ok) {
            for (var entry : node.properties()) {
                if (!Set.of("vi", "en").contains(entry.getKey())
                        || !entry.getValue().isString()) {
                    ok = false;
                }
            }
        }
        if (!ok) {
            invalid(problems, label + " " + field
                    + " must be a localized text");
        }
    }

    private static void intRange(JsonNode cfg, String field, int min,
                                 int max, String label,
                                 List<ValidationProblem> problems) {
        JsonNode value = cfg == null ? null : cfg.get(field);
        if (value != null && !value.isNull()
                && (!value.isIntegralNumber() || value.asInt() < min
                || value.asInt() > max)) {
            invalid(problems, label + " " + field + " must be between "
                    + min + " and " + max);
        }
    }

    private static void validateCardList(JsonNode component,
                                         List<ValidationProblem> problems) {
        JsonNode cfg = config(component, "cardList",
                Set.of("layout", "columns", "selectable", "items"),
                problems);
        if (cfg == null) {
            return;
        }
        enumOk(cfg, "layout", Set.of("card", "gallery", "section"),
                "cardList", problems);
        boolOk(cfg, "selectable", "cardList", problems);
        intRange(cfg, "columns", 1, 4, "cardList", problems);
        JsonNode items = cfg.get("items");
        if (items == null || items.isNull()) {
            return;
        }
        if (!items.isArray() || items.size() > 200) {
            invalid(problems,
                    "cardList items must be an array of at most 200");
            return;
        }
        Set<String> seen = new HashSet<>();
        Set<String> itemKeys = Set.of("id", "title", "subtitle",
                "description", "avatarText", "imageSrc", "badge",
                "status", "progress", "disabled");
        for (JsonNode item : items) {
            if (!item.isObject()) {
                invalid(problems, "cardList items must be objects");
                return;
            }
            item.properties().forEach(entry -> { String key = entry.getKey();
                if (!itemKeys.contains(key)) {
                    invalid(problems,
                            "cardList item has unknown key: " + key);
                }
            });
            String id = text(item, "id");
            if (id == null || id.isBlank() || !seen.add(id)) {
                invalid(problems, "cardList item ids must be non-blank "
                        + "and unique");
                return;
            }
            enumOk(item, "status",
                    Set.of("info", "success", "warning", "danger"),
                    "cardList item", problems);
            boolOk(item, "disabled", "cardList item", problems);
            localizedOk(item, "title", "cardList item", problems);
            localizedOk(item, "subtitle", "cardList item", problems);
            localizedOk(item, "description", "cardList item", problems);
            localizedOk(item, "badge", "cardList item", problems);
            stringOk(item, "avatarText", "cardList item", problems);
            String imageSrc = text(item, "imageSrc");
            if (item.hasNonNull("imageSrc") && (imageSrc == null
                    || !(imageSrc.startsWith("https://")
                    || imageSrc.startsWith("http://")
                    || imageSrc.startsWith("data:image/")
                    || imageSrc.startsWith("/")))) {
                invalid(problems, "cardList item imageSrc must be an "
                        + "http(s)/data:image/relative URL");
            }
            JsonNode progress = item.get("progress");
            if (progress != null && !progress.isNull()
                    && (!progress.isNumber()
                    || progress.asDouble() < 0
                    || progress.asDouble() > 100)) {
                invalid(problems,
                        "cardList item progress must be 0-100");
            }
        }
    }

    private static void validatePairs(JsonNode options, String label,
                                      List<ValidationProblem> problems) {
        if (options == null || options.isNull()) {
            return;
        }
        if (!options.isArray() || options.isEmpty()
                || options.size() > 100) {
            invalid(problems, label
                    + " must be a non-empty array of at most 100");
            return;
        }
        Set<String> seen = new HashSet<>();
        for (JsonNode option : options) {
            if (option.isObject()) {
                option.properties().forEach(entry -> {
                    if (!Set.of("value", "label").contains(entry.getKey())) {
                        invalid(problems, label + " has unknown key: "
                                + entry.getKey());
                    }
                });
                localizedOk(option, "label", label, problems);
            }
            String value = option.isObject() ? text(option, "value")
                    : null;
            if (value == null || value.isBlank() || !seen.add(value)) {
                invalid(problems, label
                        + " values must be non-blank and unique");
                return;
            }
        }
    }

    private static void validateSmartInput(JsonNode component,
                                           List<ValidationProblem> problems) {
        JsonNode cfg = config(component, "smartInput",
                Set.of("kind", "otpLength", "options", "swatches",
                        "maxLength"), problems);
        if (cfg == null) {
            invalid(problems, "smartInput requires a kind");
            return;
        }
        String kind = text(cfg, "kind");
        if (kind == null || !Set.of("phone", "email", "address", "otp",
                "segmented", "color").contains(kind)) {
            invalid(problems, "smartInput kind is required and must be "
                    + "phone/email/address/otp/segmented/color");
            return;
        }
        intRange(cfg, "otpLength", 4, 10, "smartInput", problems);
        intRange(cfg, "maxLength", 1, 2000, "smartInput", problems);
        if ("segmented".equals(kind)) {
            validatePairs(cfg.get("options"),
                    "smartInput segmented options", problems);
            if (cfg.get("options") == null) {
                invalid(problems,
                        "smartInput segmented requires options");
            }
        }
        JsonNode swatches = cfg.get("swatches");
        if (swatches != null && !swatches.isNull()) {
            if (!swatches.isArray() || swatches.size() > 32) {
                invalid(problems,
                        "smartInput swatches must be at most 32 colours");
            } else {
                for (JsonNode swatch : swatches) {
                    if (!swatch.isString()
                            || !COLOR.matcher(swatch.asString()).matches()) {
                        invalid(problems,
                                "smartInput swatches must be #rrggbb");
                        break;
                    }
                }
            }
        }
    }

    private static void validateBarcode(JsonNode component,
                                        List<ValidationProblem> problems) {
        JsonNode cfg = config(component, "barcode",
                Set.of("format", "displayValue", "showScanInput",
                        "pattern", "size"), problems);
        if (cfg == null) {
            return;
        }
        enumOk(cfg, "format", Set.of("qr", "barcode"), "barcode",
                problems);
        boolOk(cfg, "showScanInput", "barcode", problems);
        stringOk(cfg, "displayValue", "barcode", problems);
        stringOk(cfg, "pattern", "barcode", problems);
        intRange(cfg, "size", 80, 320, "barcode", problems);
        String pattern = text(cfg, "pattern");
        if (pattern != null) {
            if (pattern.length() > MAX_BARCODE_PATTERN) {
                invalid(problems, "barcode pattern is too long");
            } else if (dangerousPattern(pattern)) {
                invalid(problems, "barcode pattern is not allowed "
                        + "(nested quantifier or backreference)");
            } else {
                try {
                    Pattern.compile(pattern);
                } catch (RuntimeException e) {
                    invalid(problems,
                            "barcode pattern must be a valid regex");
                }
            }
        }
        String display = text(cfg, "displayValue");
        if (display != null && display.length() > 512) {
            invalid(problems, "barcode displayValue is too long");
        }
    }

    private static void validateMapPicker(JsonNode component,
                                          List<ValidationProblem> problems) {
        JsonNode cfg = config(component, "mapPicker",
                Set.of("centerLat", "centerLng", "spanDegrees",
                        "requireAddress", "height"), problems);
        if (cfg == null) {
            return;
        }
        boolOk(cfg, "requireAddress", "mapPicker", problems);
        numberRange(cfg, "centerLat", -90, 90, problems);
        numberRange(cfg, "centerLng", -180, 180, problems);
        numberRange(cfg, "spanDegrees", 0.0001, 10, problems);
        intRange(cfg, "height", 160, 640, "mapPicker", problems);
    }

    private static void numberRange(JsonNode cfg, String field,
                                    double min, double max,
                                    List<ValidationProblem> problems) {
        JsonNode value = cfg == null ? null : cfg.get(field);
        if (value != null && !value.isNull()
                && (!value.isNumber() || value.asDouble() < min
                || value.asDouble() > max)) {
            invalid(problems, "mapPicker " + field + " must be between "
                    + min + " and " + max);
        }
    }

    private static void validateUnitDuration(JsonNode component,
                                             List<ValidationProblem> problems) {
        JsonNode cfg = config(component, "unitDuration",
                Set.of("mode", "units", "min", "max", "step"), problems);
        if (cfg == null) {
            invalid(problems, "unitDuration requires a mode");
            return;
        }
        String mode = text(cfg, "mode");
        if (mode == null || !Set.of("unit", "duration", "recurring")
                .contains(mode)) {
            invalid(problems, "unitDuration mode is required and must "
                    + "be unit/duration/recurring");
            return;
        }
        if ("unit".equals(mode)) {
            validatePairs(cfg.get("units"), "unitDuration units",
                    problems);
        }
        JsonNode step = cfg.get("step");
        if (step != null && !step.isNull()
                && (!step.isNumber() || step.asDouble() <= 0)) {
            invalid(problems, "unitDuration step must be a positive number");
        }
        JsonNode min = cfg.get("min");
        JsonNode max = cfg.get("max");
        if (min != null && !min.isNull() && !min.isNumber()
                || max != null && !max.isNull() && !max.isNumber()) {
            invalid(problems, "unitDuration min/max must be numbers");
        } else if (min != null && min.isNumber()
                && max != null && max.isNumber()
                && min.asDouble() > max.asDouble()) {
            invalid(problems, "unitDuration min must not exceed max");
        }
    }

    private static void validateCodeEditor(JsonNode component,
                                           List<ValidationProblem> problems) {
        JsonNode cfg = config(component, "codeEditor",
                Set.of("kind", "refs", "rows", "maxLength",
                        "showPreview"), problems);
        if (cfg == null) {
            invalid(problems, "codeEditor requires a kind");
            return;
        }
        String kind = text(cfg, "kind");
        if (kind == null || !Set.of("formula", "json", "markdown")
                .contains(kind)) {
            invalid(problems, "codeEditor kind is required and must be "
                    + "formula/json/markdown");
            return;
        }
        boolOk(cfg, "showPreview", "codeEditor", problems);
        intRange(cfg, "rows", 3, 30, "codeEditor", problems);
        intRange(cfg, "maxLength", 1, 100000, "codeEditor", problems);
        JsonNode refs = cfg.get("refs");
        if (refs != null && !refs.isNull()) {
            if (!refs.isArray() || refs.size() > 200) {
                invalid(problems,
                        "codeEditor refs must be at most 200 names");
            } else {
                for (JsonNode ref : refs) {
                    if (!ref.isString()
                            || !VARIABLE.matcher(ref.asString()).matches()) {
                        invalid(problems,
                                "codeEditor refs must be identifiers");
                        break;
                    }
                }
            }
        }
    }

    // ------------------------------------------------------ submission

    /** Giá trị đã chuẩn hoá, hoặc null kèm problem invalidType. */
    static JsonNode checkValue(JsonNode component, String type,
                               JsonNode value, String path,
                               List<ValidationProblem> problems) {
        JsonNode result = switch (type) {
            case ComponentTypes.CARD_LIST ->
                    checkCardList(component, value);
            case ComponentTypes.SMART_INPUT ->
                    checkSmartInput(component, value);
            case ComponentTypes.BARCODE ->
                    checkBarcode(component, value);
            case ComponentTypes.MAP_PICKER ->
                    checkMapPicker(component, value);
            case ComponentTypes.UNIT_DURATION ->
                    checkUnitDuration(component, value);
            case ComponentTypes.CODE_EDITOR ->
                    checkCodeEditor(component, value);
            default -> value;
        };
        if (result == null) {
            problems.add(ValidationProblem.ofVariable(
                    ProblemIds.INVALID_TYPE, path,
                    "Variable " + path
                            + " has an invalid value for type " + type));
        }
        return result;
    }

    private static JsonNode textNode(String value) {
        return MAPPER.getNodeFactory().textNode(value);
    }

    private static JsonNode checkCardList(JsonNode component,
                                          JsonNode value) {
        JsonNode cfg = component.get("cardList");
        if (cfg != null && !cfg.path("selectable").asBoolean(true)) {
            return null; // chỉ hiển thị: giá trị nộp lên bị từ chối
        }
        if (!value.isString() || value.asString().isBlank()) {
            return null;
        }
        JsonNode items = cfg == null ? null : cfg.get("items");
        if (items != null && items.isArray() && !items.isEmpty()) {
            for (JsonNode item : items) {
                if (value.asString().equals(text(item, "id"))
                        && !item.path("disabled").asBoolean(false)) {
                    return value;
                }
            }
            return null;
        }
        return value; // datasource động: existence kiểm riêng
    }

    /** Chuẩn hoá số di động VN về 0xxxxxxxxx; null nếu không hợp lệ. */
    static String normalizeVnPhone(String input) {
        if (input == null) {
            return null;
        }
        String cleaned = input.replaceAll("[\\s.\\-()]", "");
        if (cleaned.startsWith("0084")) {
            cleaned = "+84" + cleaned.substring(4);
        }
        var matcher = VN_PHONE.matcher(cleaned);
        return matcher.matches() ? "0" + matcher.group(1) : null;
    }

    private static JsonNode checkSmartInput(JsonNode component,
                                            JsonNode value) {
        if (!value.isString()) {
            return null;
        }
        JsonNode cfg = component.get("smartInput");
        String kind = cfg == null ? null : text(cfg, "kind");
        if (kind == null) {
            return null;
        }
        String raw = value.asString();
        int maxLength = cfg.path("maxLength").isIntegralNumber()
                ? Math.min(2000, cfg.path("maxLength").asInt()) : 2000;
        if (raw.length() > maxLength) {
            return null;
        }
        return switch (kind) {
            case "phone" -> {
                String normalized = normalizeVnPhone(raw);
                yield normalized == null ? null : textNode(normalized);
            }
            case "email" -> EMAIL.matcher(raw.trim()).matches()
                    ? textNode(raw.trim().toLowerCase()) : null;
            case "address" -> raw.trim().length() >= 5
                    ? textNode(raw.trim()) : null;
            case "otp" -> {
                int length = cfg.path("otpLength").isIntegralNumber()
                        ? cfg.path("otpLength").asInt() : 6;
                yield raw.trim().matches("\\d{" + length + "}")
                        ? textNode(raw.trim()) : null;
            }
            case "segmented" -> {
                JsonNode options = cfg.get("options");
                boolean found = false;
                if (options != null && options.isArray()) {
                    for (JsonNode option : options) {
                        if (raw.equals(text(option, "value"))) {
                            found = true;
                            break;
                        }
                    }
                }
                yield found ? value : null;
            }
            case "color" -> COLOR.matcher(raw.trim()).matches()
                    ? textNode(raw.trim().toLowerCase()) : null;
            default -> null;
        };
    }

    private static JsonNode checkBarcode(JsonNode component,
                                         JsonNode value) {
        if (!value.isString()) {
            return null;
        }
        String raw = value.asString().trim();
        if (raw.isEmpty() || raw.length() > 512
                || raw.chars().anyMatch(ch -> ch < 0x20 || ch == 0x7f)) {
            return null;
        }
        JsonNode cfg = component.get("barcode");
        String pattern = cfg == null ? null : text(cfg, "pattern");
        if (pattern != null) {
            if (pattern.length() > MAX_BARCODE_PATTERN
                    || dangerousPattern(pattern)) {
                return null;
            }
            try {
                if (!Pattern.compile(pattern)
                        .matcher(new BoundedCharSequence(raw))
                        .matches()) {
                    return null;
                }
            } catch (RuntimeException e) {
                return null;
            }
        }
        return textNode(raw);
    }

    private static boolean onlyKeys(JsonNode value, Set<String> allowed) {
        boolean[] ok = {true};
        value.properties().forEach(entry -> { String key = entry.getKey();
            if (!allowed.contains(key)) {
                ok[0] = false;
            }
        });
        return ok[0];
    }

    private static JsonNode checkMapPicker(JsonNode component,
                                           JsonNode value) {
        if (!value.isObject()
                || !onlyKeys(value, Set.of("lat", "lng", "address"))) {
            return null;
        }
        JsonNode latNode = value.get("lat");
        JsonNode lngNode = value.get("lng");
        if (latNode == null || !latNode.isNumber()
                || lngNode == null || !lngNode.isNumber()) {
            return null;
        }
        double lat = latNode.asDouble();
        double lng = lngNode.asDouble();
        if (lat < -90 || lat > 90 || lng < -180 || lng > 180) {
            return null;
        }
        String address = text(value, "address");
        if (value.hasNonNull("address") && address == null) {
            return null;
        }
        address = address == null ? "" : address.trim();
        if (address.length() > 500) {
            return null;
        }
        JsonNode cfg = component.get("mapPicker");
        if (cfg != null && cfg.path("requireAddress").asBoolean(false)
                && address.length() < 5) {
            return null;
        }
        ObjectNode out = MAPPER.createObjectNode();
        out.put("lat", Math.round(lat * 1e6) / 1e6);
        out.put("lng", Math.round(lng * 1e6) / 1e6);
        out.put("address", address);
        return out;
    }

    private static boolean inRange(JsonNode cfg, double number) {
        JsonNode min = cfg == null ? null : cfg.get("min");
        JsonNode max = cfg == null ? null : cfg.get("max");
        return (min == null || !min.isNumber()
                || number >= min.asDouble())
                && (max == null || !max.isNumber()
                || number <= max.asDouble());
    }

    private static JsonNode checkUnitDuration(JsonNode component,
                                              JsonNode value) {
        JsonNode cfg = component.get("unitDuration");
        String mode = cfg == null ? null : text(cfg, "mode");
        if (mode == null || !value.isObject()) {
            return null;
        }
        return switch (mode) {
            case "unit" -> {
                if (!onlyKeys(value, Set.of("quantity", "unit"))) {
                    yield null;
                }
                JsonNode quantity = value.get("quantity");
                String unit = text(value, "unit");
                if (quantity == null || !quantity.isNumber()
                        || !inRange(cfg, quantity.asDouble())
                        || unit == null || unit.isBlank()) {
                    yield null;
                }
                JsonNode units = cfg.get("units");
                if (units != null && units.isArray()
                        && !units.isEmpty()) {
                    boolean found = false;
                    for (JsonNode item : units) {
                        if (unit.equals(text(item, "value"))) {
                            found = true;
                            break;
                        }
                    }
                    if (!found) {
                        yield null;
                    }
                }
                ObjectNode out = MAPPER.createObjectNode();
                out.set("quantity", quantity.deepCopy());
                out.put("unit", unit);
                yield out;
            }
            case "duration" -> {
                if (!onlyKeys(value, Set.of("amount", "unit"))) {
                    yield null;
                }
                JsonNode amount = value.get("amount");
                String unit = text(value, "unit");
                if (amount == null || !amount.isNumber()
                        || amount.asDouble() <= 0
                        || !inRange(cfg, amount.asDouble())
                        || !Set.of("minute", "hour", "day", "week")
                                .contains(unit)) {
                    yield null;
                }
                ObjectNode out = MAPPER.createObjectNode();
                out.set("amount", amount.deepCopy());
                out.put("unit", unit);
                yield out;
            }
            case "recurring" -> checkRecurring(value);
            default -> null;
        };
    }

    private static JsonNode checkRecurring(JsonNode value) {
        if (!onlyKeys(value, Set.of("frequency", "interval", "weekdays",
                "time", "endDate"))) {
            return null;
        }
        String frequency = text(value, "frequency");
        if (!Set.of("daily", "weekly", "monthly").contains(frequency)) {
            return null;
        }
        JsonNode interval = value.get("interval");
        if (interval == null || !interval.isIntegralNumber()
                || interval.asInt() < 1 || interval.asInt() > 365) {
            return null;
        }
        JsonNode weekdays = value.get("weekdays");
        if ("weekly".equals(frequency)
                && (weekdays == null || !weekdays.isArray()
                || weekdays.isEmpty())) {
            return null;
        }
        if (weekdays != null && !weekdays.isNull()) {
            if (!weekdays.isArray() || weekdays.size() > 7) {
                return null;
            }
            Set<Integer> seen = new HashSet<>();
            for (JsonNode day : weekdays) {
                if (!day.isIntegralNumber() || day.asInt() < 1
                        || day.asInt() > 7 || !seen.add(day.asInt())) {
                    return null;
                }
            }
        }
        String time = text(value, "time");
        if (value.hasNonNull("time")
                && (time == null || !TIME.matcher(time).matches())) {
            return null;
        }
        String endDate = text(value, "endDate");
        if (value.hasNonNull("endDate")) {
            if (endDate == null) {
                return null;
            }
            try {
                LocalDate.parse(endDate);
            } catch (RuntimeException e) {
                return null;
            }
        }
        return value.deepCopy();
    }

    private static JsonNode checkCodeEditor(JsonNode component,
                                            JsonNode value) {
        if (!value.isString()) {
            return null;
        }
        JsonNode cfg = component.get("codeEditor");
        String kind = cfg == null ? null : text(cfg, "kind");
        if (kind == null) {
            return null;
        }
        String raw = value.asString();
        int maxLength = cfg.path("maxLength").isIntegralNumber()
                ? Math.min(100000, cfg.path("maxLength").asInt()) : 20000;
        if (raw.length() > maxLength) {
            return null;
        }
        if ("markdown".equals(kind)) {
            // Sanitize khi lưu: HTML thô/thẻ nguy hiểm và scheme link
            // nguy hiểm bị khử khỏi bản ghi, cú pháp markdown giữ nguyên
            // (ngoài khối code fence). Bản đã lưu render ở đâu cũng an
            // toàn, không chỉ preview của element này.
            String sanitized = sanitizeMarkdown(raw);
            return sanitized.isBlank() && !raw.isBlank()
                    ? null : textNode(sanitized);
        }
        boolean ok = switch (kind) {
            case "json" -> {
                try {
                    MAPPER.readTree(raw);
                    yield true;
                } catch (RuntimeException e) {
                    yield false;
                }
            }
            case "formula" -> checkFormula(cfg, raw);
            default -> false;
        };
        return ok ? value : null;
    }

    /**
     * Pattern nguy hiểm kiểu ReDoS: lượng hoá lồng nhau
     * {@code (a+)+}, {@code (.*)*}, nhóm lượng hoá chứa lượng hoá,
     * backreference. Kiểm bảo thủ lúc deploy và lúc nộp; kèm trần
     * bước khớp {@link BoundedCharSequence} cho pattern còn lại.
     */
    static boolean dangerousPattern(String pattern) {
        if (pattern == null) {
            return false;
        }
        if (Pattern.compile("\\\\[1-9]").matcher(pattern).find()) {
            return true;
        }
        // Nhóm (...) có lượng hoá ngay sau và bên trong có lượng hoá.
        var group = Pattern.compile(
                "\\((?:\\?[:=!<>a-zA-Z-]+)?([^()]*)\\)"
                        + "(?:[+*]|\\{\\d+,?\\d*\\})")
                .matcher(pattern);
        while (group.find()) {
            String inside = group.group(1);
            if (Pattern.compile("[+*]|\\{\\d+,?\\d*\\}")
                    .matcher(inside).find()) {
                return true;
            }
        }
        // .*.* / .+.+ liên tiếp cũng là backtracking mũ trên chuỗi dài.
        return Pattern.compile("(\\.\\*|\\.\\+)\\s*(\\.\\*|\\.\\+)")
                .matcher(pattern).find();
    }

    /** CharSequence đếm bước đọc; vượt trần thì ném để khớp thất bại. */
    private static final class BoundedCharSequence
            implements CharSequence {
        private final String value;
        private int steps;

        private BoundedCharSequence(String value) {
            this.value = value;
        }

        private void step() {
            if (++steps > MAX_PATTERN_STEPS) {
                throw new IllegalStateException("pattern step budget");
            }
        }

        @Override
        public int length() {
            return value.length();
        }

        @Override
        public char charAt(int index) {
            step();
            return value.charAt(index);
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            step();
            return value.subSequence(start, end);
        }

        @Override
        public String toString() {
            return value;
        }
    }

    private static final Pattern MARKDOWN_DROP = Pattern.compile(
            "<\\s*(script|style|iframe|object|embed|form|link|meta|base)"
                    + "\\b[^>]*>.*?<\\s*/\\s*\\1\\s*>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern MARKDOWN_TAG = Pattern.compile(
            "<\\s*/?\\s*[a-zA-Z][a-zA-Z0-9-]*(?:\\s[^>]*)?/?\\s*>");
    private static final Pattern MARKDOWN_COMMENT = Pattern.compile(
            "<!--.*?-->", Pattern.DOTALL);
    private static final Pattern MARKDOWN_BAD_LINK = Pattern.compile(
            "(\\]\\()\\s*(?:javascript|data|vbscript)\\s*:[^)]*(\\))",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern MARKDOWN_BAD_REF = Pattern.compile(
            "(?im)^(\\s*\\[[^\\]]+\\]:\\s*)"
                    + "(?:javascript|data|vbscript)\\s*:\\S+");

    /** Khử HTML thô + scheme link nguy hiểm; giữ khối code fence. */
    static String sanitizeMarkdown(String raw) {
        StringBuilder out = new StringBuilder(raw.length());
        StringBuilder segment = new StringBuilder();
        boolean inFence = false;
        for (String line : raw.split("\n", -1)) {
            if (line.trim().startsWith("```")) {
                if (!inFence) {
                    out.append(sanitizeMarkdownSegment(segment.toString()));
                    segment.setLength(0);
                }
                inFence = !inFence;
                out.append(line).append('\n');
                continue;
            }
            if (inFence) {
                out.append(line).append('\n');
            } else {
                segment.append(line).append('\n');
            }
        }
        out.append(sanitizeMarkdownSegment(segment.toString()));
        String result = out.toString();
        return result.endsWith("\n")
                ? result.substring(0, result.length() - 1) : result;
    }

    private static String sanitizeMarkdownSegment(String segment) {
        String clean = MARKDOWN_COMMENT.matcher(segment).replaceAll("");
        clean = MARKDOWN_DROP.matcher(clean).replaceAll("");
        // Thẻ nguy hiểm không đóng: khử thẻ mở còn sót.
        clean = Pattern.compile(
                "<\\s*/?\\s*(script|style|iframe|object|embed|form|"
                        + "link|meta|base)\\b[^>]*>",
                Pattern.CASE_INSENSITIVE).matcher(clean).replaceAll("");
        clean = MARKDOWN_TAG.matcher(clean).replaceAll("");
        clean = MARKDOWN_BAD_LINK.matcher(clean).replaceAll("$1#$2");
        clean = MARKDOWN_BAD_REF.matcher(clean).replaceAll("$1#");
        return clean;
    }

    private static boolean checkFormula(JsonNode cfg, String raw) {
        String text = raw.trim();
        String withoutStrings = text.replaceAll("'[^']*'|\"[^\"]*\"",
                "''");
        if (text.isEmpty()
                || withoutStrings.matches(".*[;{}\\[\\]\\\\].*")) {
            return false;
        }
        int depth = 0;
        for (char ch : withoutStrings.toCharArray()) {
            if (ch == '(') {
                depth += 1;
            }
            if (ch == ')') {
                depth -= 1;
            }
            if (depth < 0) {
                return false;
            }
        }
        if (depth != 0) {
            return false;
        }
        Set<String> allowed = new HashSet<>();
        JsonNode refs = cfg.get("refs");
        if (refs != null && refs.isArray()) {
            refs.forEach(ref -> {
                if (ref.isString()) {
                    allowed.add(ref.asString());
                }
            });
        }
        var matcher = VARIABLE.matcher(withoutStrings);
        while (matcher.find()) {
            String name = matcher.group();
            String rest = withoutStrings.substring(matcher.end())
                    .stripLeading();
            if (rest.startsWith("(")) {
                if (!FORMULA_FUNCTIONS.contains(name)) {
                    return false;
                }
                continue;
            }
            if (Set.of("true", "false", "null").contains(name)) {
                continue;
            }
            if (!allowed.isEmpty() && !allowed.contains(name)) {
                return false;
            }
        }
        return true;
    }
}
