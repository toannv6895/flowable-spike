package com.example.spike.form.application;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.form.api.ComponentTypes;
import com.example.spike.form.api.FormDefaults;
import com.example.spike.form.api.ValidationProblem;
import com.example.spike.form.domain.ProblemIds;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * P1 cụm C viz/collab/a11y: miniChart/orgChart/a11yToolbar (display,
 * không payload), chatThread (bind mảng tin nhắn, append ở runtime)
 * và cấu hình documentGallery nâng cấp (lưới/lọc loại/tìm/xem lớn).
 * Kiểm cấu hình lúc deploy (khoá lạ trong config bị từ chối, config
 * đặt sai type bị từ chối) và giá trị chat lúc nộp — fail-closed,
 * permissionGroups dùng chung FormElementValidator.permissionAllowed.
 */
final class FormP1VizValidator {

    static final String MINI_CHART = "miniChart";
    static final String ORG_CHART = "orgChart";
    static final String CHAT_THREAD = "chatThread";
    static final String A11Y_TOOLBAR = "a11yToolbar";
    static final String DOCUMENT_GALLERY = "documentGallery";

    private static final Set<String> CONFIG_FIELDS = Set.of(
            MINI_CHART, ORG_CHART, CHAT_THREAD, A11Y_TOOLBAR,
            DOCUMENT_GALLERY);
    private static final Set<String> MINI_KINDS = Set.of(
            "gauge", "sparkline", "heatmap", "funnel");
    private static final Set<String> PRESENCE = Set.of(
            "online", "away", "offline");
    private static final Set<String> MESSAGE_KEYS = Set.of(
            "id", "authorId", "authorName", "text", "at", "mentions");
    private static final int MAX_POINTS = 60;
    private static final int MAX_NODES = 200;
    private static final int MAX_PARTICIPANTS = 100;
    private static final int MAX_MESSAGES_CAP = 1000;
    private static final int MAX_LENGTH_CAP = 4000;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private FormP1VizValidator() {
    }

    static boolean isChatThread(String type) {
        return ComponentTypes.CHAT_THREAD.equals(type);
    }

    // ------------------------------------------------------ definition

    static void validateDefinition(JsonNode component, String type,
                                   List<ValidationProblem> problems) {
        // Config cụm C đặt trên type khác là lỗi định nghĩa, không bỏ qua.
        for (String field : CONFIG_FIELDS) {
            if (!field.equals(type) && component.hasNonNull(field)) {
                invalid(problems, field + " config is only allowed on "
                        + field + " components");
            }
        }
        switch (type == null ? "" : type) {
            case ComponentTypes.MINI_CHART ->
                    validateMiniChart(component, problems);
            case ComponentTypes.ORG_CHART ->
                    validateOrgChart(component, problems);
            case ComponentTypes.CHAT_THREAD ->
                    validateChatThread(component, problems);
            case ComponentTypes.A11Y_TOOLBAR -> validateBooleanConfig(
                    component, A11Y_TOOLBAR, Set.of("fontScale", "contrast",
                            "reducedMotion", "focusHighlight",
                            "shortcutHelp", "persist"), problems);
            case ComponentTypes.DOCUMENT_GALLERY ->
                    validateDocumentGallery(component, problems);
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
                                   Set<String> allowedKeys,
                                   List<ValidationProblem> problems) {
        JsonNode node = component.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isObject()) {
            invalid(problems, field + " config must be an object");
            return null;
        }
        node.properties().forEach(entry -> {
            if (!allowedKeys.contains(entry.getKey())) {
                invalid(problems, field + " config has unknown field "
                        + entry.getKey());
            }
        });
        return node;
    }

    private static void validateBooleanConfig(JsonNode component,
                                              String field,
                                              Set<String> keys,
                                              List<ValidationProblem> problems) {
        JsonNode cfg = config(component, field, keys, problems);
        if (cfg == null) {
            return;
        }
        for (String key : keys) {
            JsonNode value = cfg.get(key);
            if (value != null && !value.isNull() && !value.isBoolean()) {
                invalid(problems, field + " " + key + " must be a boolean");
            }
        }
    }

    private static boolean isLocalizedText(JsonNode node) {
        if (node == null || node.isNull()) {
            return false;
        }
        if (node.isString()) {
            return !node.asString().isBlank();
        }
        if (!node.isObject()) {
            return false;
        }
        boolean any = false;
        for (var entry : node.properties()) {
            if (!Set.of("vi", "en").contains(entry.getKey())) {
                return false;
            }
            JsonNode value = entry.getValue();
            if (!value.isNull()) {
                if (!value.isString()) {
                    return false;
                }
                any = any || !value.asString().isBlank();
            }
        }
        return any;
    }

    private static void validateMiniChart(JsonNode component,
                                          List<ValidationProblem> problems) {
        JsonNode cfg = config(component, MINI_CHART, Set.of("kind",
                "points", "min", "max", "unit", "showValues", "height"),
                problems);
        if (cfg == null) {
            return;
        }
        if (cfg.hasNonNull("kind")
                && (text(cfg, "kind") == null
                || !MINI_KINDS.contains(text(cfg, "kind")))) {
            invalid(problems, "miniChart kind must be gauge, sparkline, "
                    + "heatmap or funnel");
        }
        JsonNode points = cfg.get("points");
        if (points != null && !points.isNull()) {
            if (!points.isArray() || points.size() > MAX_POINTS) {
                invalid(problems, "miniChart points must be an array of "
                        + "at most " + MAX_POINTS + " points");
            } else {
                for (JsonNode point : points) {
                    JsonNode value = point == null ? null
                            : point.get("value");
                    if (point == null || !point.isObject()
                            || !isLocalizedText(point.get("label"))
                            || value == null || !value.isNumber()) {
                        invalid(problems, "miniChart points require "
                                + "{label, value:number}");
                        break;
                    }
                    boolean unknown = false;
                    for (var entry : point.properties()) {
                        if (!Set.of("label", "value")
                                .contains(entry.getKey())) {
                            unknown = true;
                        }
                    }
                    if (unknown) {
                        invalid(problems,
                                "miniChart points have unknown fields");
                        break;
                    }
                }
            }
        }
        JsonNode min = cfg.get("min");
        JsonNode max = cfg.get("max");
        if ((min != null && !min.isNull() && !min.isNumber())
                || (max != null && !max.isNull() && !max.isNumber())) {
            invalid(problems, "miniChart min/max must be numbers");
        } else if (min != null && min.isNumber()
                && max != null && max.isNumber()
                && min.doubleValue() >= max.doubleValue()) {
            invalid(problems, "miniChart min must be below max");
        }
        String unit = text(cfg, "unit");
        if (cfg.hasNonNull("unit")
                && (unit == null || unit.length() > 16)) {
            invalid(problems, "miniChart unit must be at most 16 chars");
        }
        JsonNode height = cfg.get("height");
        if (height != null && !height.isNull()
                && (!height.isNumber() || height.doubleValue() < 80
                || height.doubleValue() > 600)) {
            invalid(problems, "miniChart height must be between 80 and 600");
        }
        JsonNode showValues = cfg.get("showValues");
        if (showValues != null && !showValues.isNull()
                && !showValues.isBoolean()) {
            invalid(problems, "miniChart showValues must be a boolean");
        }
    }

    private static void validateOrgChart(JsonNode component,
                                         List<ValidationProblem> problems) {
        JsonNode cfg = config(component, ORG_CHART, Set.of("nodes",
                "orientation", "showPresence"), problems);
        if (cfg == null) {
            return;
        }
        if (cfg.hasNonNull("orientation")
                && (text(cfg, "orientation") == null
                || !Set.of("vertical", "horizontal")
                        .contains(text(cfg, "orientation")))) {
            invalid(problems,
                    "orgChart orientation must be vertical or horizontal");
        }
        JsonNode showPresence = cfg.get("showPresence");
        if (showPresence != null && !showPresence.isNull()
                && !showPresence.isBoolean()) {
            invalid(problems, "orgChart showPresence must be a boolean");
        }
        JsonNode nodes = cfg.get("nodes");
        if (nodes == null || nodes.isNull()) {
            return;
        }
        if (!nodes.isArray() || nodes.size() > MAX_NODES) {
            invalid(problems, "orgChart nodes must be an array of at most "
                    + MAX_NODES + " people");
            return;
        }
        Map<String, String> parentOf = new HashMap<>();
        for (JsonNode node : nodes) {
            if (node == null || !node.isObject()) {
                invalid(problems, "orgChart nodes must be objects");
                return;
            }
            for (var entry : node.properties()) {
                if (!Set.of("id", "name", "title", "parentId", "presence")
                        .contains(entry.getKey())) {
                    invalid(problems,
                            "orgChart nodes have unknown field "
                                    + entry.getKey());
                    return;
                }
            }
            String id = text(node, "id");
            if (id == null || id.isBlank()
                    || !isLocalizedText(node.get("name"))) {
                invalid(problems,
                        "orgChart nodes require id and name");
                return;
            }
            if (parentOf.containsKey(id)) {
                invalid(problems, "orgChart duplicate node id: " + id);
                return;
            }
            if (node.hasNonNull("presence")
                    && (text(node, "presence") == null
                    || !PRESENCE.contains(text(node, "presence")))) {
                invalid(problems, "orgChart presence must be online, "
                        + "away or offline");
                return;
            }
            if (node.hasNonNull("title")
                    && !isLocalizedText(node.get("title"))) {
                invalid(problems, "orgChart node title must be a "
                        + "localized text");
                return;
            }
            if (node.hasNonNull("parentId")
                    && text(node, "parentId") == null) {
                invalid(problems, "orgChart parentId must be a string");
                return;
            }
            parentOf.put(id, text(node, "parentId"));
        }
        for (Map.Entry<String, String> entry : parentOf.entrySet()) {
            String parent = entry.getValue();
            if (parent != null && !parent.isBlank()
                    && !parentOf.containsKey(parent)) {
                invalid(problems, "orgChart parentId not found: " + parent);
                return;
            }
            // Chu trình cha: đi lên tối đa số node bước.
            Set<String> seen = new HashSet<>();
            String cursor = entry.getKey();
            while (cursor != null && !cursor.isBlank()) {
                if (!seen.add(cursor)) {
                    invalid(problems, "orgChart parent cycle at " + cursor);
                    return;
                }
                cursor = parentOf.get(cursor);
            }
        }
    }

    private static void validateChatThread(JsonNode component,
                                           List<ValidationProblem> problems) {
        JsonNode cfg = config(component, CHAT_THREAD, Set.of(
                "participants", "allowMention", "maxMessages",
                "maxLength"), problems);
        if (cfg == null) {
            return;
        }
        JsonNode allowMention = cfg.get("allowMention");
        if (allowMention != null && !allowMention.isNull()
                && !allowMention.isBoolean()) {
            invalid(problems, "chatThread allowMention must be a boolean");
        }
        JsonNode maxMessages = cfg.get("maxMessages");
        if (maxMessages != null && !maxMessages.isNull()
                && (!maxMessages.isIntegralNumber()
                || maxMessages.asLong() < 1
                || maxMessages.asLong() > MAX_MESSAGES_CAP)) {
            invalid(problems, "chatThread maxMessages must be between 1 "
                    + "and " + MAX_MESSAGES_CAP);
        }
        JsonNode maxLength = cfg.get("maxLength");
        if (maxLength != null && !maxLength.isNull()
                && (!maxLength.isIntegralNumber()
                || maxLength.asLong() < 1
                || maxLength.asLong() > MAX_LENGTH_CAP)) {
            invalid(problems, "chatThread maxLength must be between 1 "
                    + "and " + MAX_LENGTH_CAP);
        }
        JsonNode participants = cfg.get("participants");
        if (participants == null || participants.isNull()) {
            return;
        }
        if (!participants.isArray()
                || participants.size() > MAX_PARTICIPANTS) {
            invalid(problems, "chatThread participants must be an array "
                    + "of at most " + MAX_PARTICIPANTS + " people");
            return;
        }
        Set<String> seen = new HashSet<>();
        for (JsonNode participant : participants) {
            if (participant == null || !participant.isObject()) {
                invalid(problems,
                        "chatThread participants must be objects");
                return;
            }
            for (var entry : participant.properties()) {
                if (!Set.of("id", "name", "presence")
                        .contains(entry.getKey())) {
                    invalid(problems, "chatThread participants have "
                            + "unknown field " + entry.getKey());
                    return;
                }
            }
            String id = text(participant, "id");
            if (id == null || id.isBlank()
                    || !isLocalizedText(participant.get("name"))) {
                invalid(problems,
                        "chatThread participants require id and name");
                return;
            }
            if (!seen.add(id)) {
                invalid(problems,
                        "chatThread duplicate participant id: " + id);
                return;
            }
            if (participant.hasNonNull("presence")
                    && (text(participant, "presence") == null
                    || !PRESENCE.contains(text(participant, "presence")))) {
                invalid(problems, "chatThread presence must be online, "
                        + "away or offline");
                return;
            }
        }
    }

    private static void validateDocumentGallery(
            JsonNode component, List<ValidationProblem> problems) {
        JsonNode cfg = config(component, DOCUMENT_GALLERY, Set.of(
                "layout", "filterByType", "search", "lightbox",
                "pageSize"), problems);
        if (cfg == null) {
            return;
        }
        if (cfg.hasNonNull("layout")
                && (text(cfg, "layout") == null
                || !Set.of("grid", "list").contains(text(cfg, "layout")))) {
            invalid(problems,
                    "documentGallery layout must be grid or list");
        }
        for (String key : List.of("filterByType", "search", "lightbox")) {
            JsonNode value = cfg.get(key);
            if (value != null && !value.isNull() && !value.isBoolean()) {
                invalid(problems,
                        "documentGallery " + key + " must be a boolean");
            }
        }
        JsonNode pageSize = cfg.get("pageSize");
        if (pageSize != null && !pageSize.isNull()
                && (!pageSize.isIntegralNumber()
                || pageSize.asLong() < 1 || pageSize.asLong() > 100)) {
            invalid(problems,
                    "documentGallery pageSize must be between 1 and 100");
        }
    }

    // ------------------------------------------------------ submission

    /**
     * Giá trị chat đã chuẩn hoá, hoặc null kèm problem invalidType.
     * Mảng tin nhắn {id, authorId, authorName?, text, at, mentions?}:
     * khoá lạ, id trùng, text quá dài, at không phải ISO date-time,
     * mention ngoài participants (khi đã khai) đều bị từ chối.
     *
     * <p>Thẩm quyền (own-decision, dữ liệu form tự khai không phải sự
     * thật quy trình): tin mới phải mang authorId đúng actor đã xác
     * thực — mạo authorId bị từ chối và authorName của tin mới bị
     * đóng dấu lại từ participants (không tin client). Khi có giá trị
     * đã lưu của cùng scope ({@code previousValue}), phần tiền tố đã
     * lưu phải giữ nguyên (append-only: không sửa/xoá/đảo thứ tự) và
     * được ghi lại nguyên văn từ bản đã lưu. Không có actor (system)
     * hoặc không có bản đã lưu thì không kiểm được lịch sử: giá trị
     * vẫn chỉ là dữ liệu form tự khai.
     */
    static JsonNode checkChatValue(JsonNode component, JsonNode value,
                                   String path,
                                   List<ValidationProblem> problems) {
        return checkChatValue(component, value, path, problems, null, null);
    }

    static JsonNode checkChatValue(JsonNode component, JsonNode value,
                                   String path,
                                   List<ValidationProblem> problems,
                                   String actor, JsonNode previousValue) {
        JsonNode cfg = component.get(CHAT_THREAD);
        int maxMessages = cfg != null && cfg.path("maxMessages").isNumber()
                ? Math.min(MAX_MESSAGES_CAP,
                        cfg.path("maxMessages").asInt())
                : 200;
        int maxLength = cfg != null && cfg.path("maxLength").isNumber()
                ? Math.min(MAX_LENGTH_CAP, cfg.path("maxLength").asInt())
                : 1000;
        Set<String> participantIds = new HashSet<>();
        JsonNode participants = cfg == null ? null
                : cfg.get("participants");
        if (participants != null && participants.isArray()) {
            for (JsonNode participant : participants) {
                String id = text(participant, "id");
                if (id != null) {
                    participantIds.add(id);
                }
            }
        }
        JsonNode result = null;
        if (value.isArray() && value.size() <= maxMessages) {
            ArrayNode out = MAPPER.createArrayNode();
            Set<String> seen = new HashSet<>();
            boolean ok = true;
            for (JsonNode message : value) {
                if (!ok) {
                    break;
                }
                if (message == null || !message.isObject()) {
                    ok = false;
                    break;
                }
                for (var entry : message.properties()) {
                    if (!MESSAGE_KEYS.contains(entry.getKey())) {
                        ok = false;
                        break;
                    }
                }
                String id = text(message, "id");
                String authorId = text(message, "authorId");
                String messageText = text(message, "text");
                String at = text(message, "at");
                if (!ok || id == null || id.isBlank() || id.length() > 128
                        || !seen.add(id)
                        || authorId == null || authorId.isBlank()
                        || authorId.length() > 128
                        || messageText == null
                        || messageText.isBlank()
                        || messageText.trim().length() > maxLength
                        || at == null || !isIsoDateTime(at)) {
                    ok = false;
                    break;
                }
                ObjectNode clean = MAPPER.createObjectNode();
                clean.put("id", id);
                clean.put("authorId", authorId);
                String authorName = text(message, "authorName");
                if (message.hasNonNull("authorName")
                        && (authorName == null
                        || authorName.length() > 200)) {
                    ok = false;
                    break;
                }
                if (authorName != null && !authorName.isBlank()) {
                    clean.put("authorName", authorName);
                }
                clean.put("text", messageText.trim());
                clean.put("at", at);
                JsonNode mentions = message.get("mentions");
                if (mentions != null && !mentions.isNull()
                        && cfg != null
                        && !cfg.path("allowMention").asBoolean(true)
                        && mentions.isArray() && !mentions.isEmpty()) {
                    ok = false;
                    break;
                }
                if (mentions != null && !mentions.isNull()) {
                    if (!mentions.isArray() || mentions.size() > 20) {
                        ok = false;
                        break;
                    }
                    ArrayNode cleanMentions = MAPPER.createArrayNode();
                    Set<String> mentionSeen = new HashSet<>();
                    for (JsonNode mention : mentions) {
                        if (!mention.isString()
                                || mention.asString().isBlank()
                                || (!participantIds.isEmpty()
                                        && !participantIds.contains(
                                                mention.asString()))) {
                            ok = false;
                            break;
                        }
                        if (mentionSeen.add(mention.asString())) {
                            cleanMentions.add(mention.asString());
                        }
                    }
                    if (!ok) {
                        break;
                    }
                    if (!cleanMentions.isEmpty()) {
                        clean.set("mentions", cleanMentions);
                    }
                }
                out.add(clean);
            }
            result = ok ? out : null;
        }
        if (result != null) {
            result = enforceChatAuthority(component, (ArrayNode) result,
                    actor, previousValue);
        }
        if (result == null) {
            problems.add(ValidationProblem.ofVariable(
                    ProblemIds.INVALID_TYPE, path,
                    "Variable " + path
                            + " has an invalid value for type chatThread"));
        }
        return result;
    }

    /**
     * Append-only + đóng dấu actor cho tin mới; null khi vi phạm.
     * Tin đã lưu so theo id/authorId/text/at/mentions (authorName
     * không so vì bản ghi lại lấy nguyên văn bản đã lưu).
     */
    private static JsonNode enforceChatAuthority(JsonNode component,
            ArrayNode cleaned, String actor, JsonNode previousValue) {
        ArrayNode previous = previousValue != null
                && previousValue.isArray()
                ? (ArrayNode) previousValue : null;
        int prefix = previous == null ? 0 : previous.size();
        if (cleaned.size() < prefix) {
            return null; // xoá tin đã lưu
        }
        for (int i = 0; i < prefix; i++) {
            JsonNode stored = previous.get(i);
            JsonNode submitted = cleaned.get(i);
            if (!sameMessage(stored, submitted)) {
                return null; // sửa/đảo tin đã lưu
            }
        }
        boolean hasActor = actor != null && !actor.isBlank()
                && !FormDefaults.SYSTEM_ACTOR.equals(actor);
        // Tên đóng dấu từ participants đã khai, không tin authorName.
        String stampedName = null;
        JsonNode cfg = component.get(CHAT_THREAD);
        JsonNode participants = cfg == null ? null
                : cfg.get("participants");
        if (hasActor && participants != null && participants.isArray()) {
            for (JsonNode participant : participants) {
                if (actor.equals(text(participant, "id"))) {
                    JsonNode name = participant.get("name");
                    stampedName = name != null && name.isString()
                            ? name.asString()
                            : name != null && name.isObject()
                                    ? text(name, "vi") != null
                                            ? text(name, "vi")
                                            : text(name, "en")
                                    : null;
                }
            }
        }
        ArrayNode out = MAPPER.createArrayNode();
        for (int i = 0; i < prefix; i++) {
            out.add(previous.get(i).deepCopy());
        }
        for (int i = prefix; i < cleaned.size(); i++) {
            ObjectNode message = (ObjectNode) cleaned.get(i).deepCopy();
            if (hasActor) {
                if (!actor.equals(text(message, "authorId"))) {
                    return null; // mạo authorId
                }
                message.put("authorId", actor);
                if (stampedName != null && !stampedName.isBlank()) {
                    message.put("authorName", stampedName);
                } else {
                    message.remove("authorName");
                }
            }
            out.add(message);
        }
        return out;
    }

    private static boolean sameMessage(JsonNode stored, JsonNode submitted) {
        if (stored == null || !stored.isObject()
                || submitted == null || !submitted.isObject()) {
            return false;
        }
        for (String field : List.of("id", "authorId", "text", "at")) {
            String a = text(stored, field);
            String b = text(submitted, field);
            if (a == null ? b != null : !a.equals(b == null ? null
                    : "text".equals(field) ? b.trim() : b)) {
                return false;
            }
        }
        JsonNode a = stored.get("mentions");
        JsonNode b = submitted.get("mentions");
        boolean aEmpty = a == null || a.isNull()
                || (a.isArray() && a.isEmpty());
        boolean bEmpty = b == null || b.isNull()
                || (b.isArray() && b.isEmpty());
        return aEmpty && bEmpty || a != null && a.equals(b);
    }

    private static boolean isIsoDateTime(String text) {
        String trimmed = text.trim();
        try {
            Instant.parse(trimmed);
            return true;
        } catch (RuntimeException ignored) {
            // thử dạng offset/local bên dưới
        }
        try {
            OffsetDateTime.parse(trimmed);
            return true;
        } catch (RuntimeException ignored) {
            // thử dạng local bên dưới
        }
        try {
            LocalDateTime.parse(trimmed);
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }
}
