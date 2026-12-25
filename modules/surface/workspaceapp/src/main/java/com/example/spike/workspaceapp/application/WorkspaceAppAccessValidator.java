package com.example.spike.workspaceapp.application;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import com.example.spike.workspaceapp.domain.WorkspaceAppAccess;
import com.example.spike.workspaceapp.domain.WorkspaceAppFields;
import tools.jackson.databind.JsonNode;

/**
 * Validator fail-closed cho {@code appAccess} / {@code page.access}
 * (hợp đồng đóng băng 2026-12-25). Trường lạ, mode/type/operation lạ,
 * chủ thể/phạm vi sai hình dạng, predicate ngoài allowlist đều từ
 * chối toàn bộ lần lưu — không suy thành inherit/rỗng vì rỗng nghĩa
 * là mở quyền.
 *
 * <p>Predicate chỉ kiểm cấu trúc + allowlist op tại đây (kể cả
 * {@code startsWith/contains/endsWith/like/matches} của cụm row);
 * ngữ nghĩa sâu (trường tồn tại, regex an toàn, trường nhạy cảm) do
 * validator chính sách dữ liệu kiểm khi đồng bộ publish — lỗi ở đó
 * cũng làm lần lưu thất bại rõ, không đồng bộ lặng.
 */
public final class WorkspaceAppAccessValidator {

    static final int MAX_SUBJECTS = 256;
    static final int MAX_SCOPES = 64;
    static final int MAX_ROW_ACCESS = 128;
    static final int MAX_ID_LENGTH = 128;
    static final int MAX_PREDICATE_DEPTH = 8;
    static final int MAX_PREDICATE_NODES = 64;
    static final int MAX_PREDICATE_STRING = 256;
    static final int MAX_IN_VALUES = 200;
    static final int MAX_ARGS = 32;

    private static final Pattern ROLE_KEY =
            Pattern.compile("[a-z][a-z0-9-]{0,63}");
    private static final Pattern TYPE_KEY =
            Pattern.compile("[A-Za-z][A-Za-z0-9_.-]{0,127}");
    private static final Set<String> ACCESS_FIELDS = Set.of(
            WorkspaceAppFields.MODE, WorkspaceAppFields.SUBJECTS,
            WorkspaceAppFields.SCOPES, WorkspaceAppFields.ROW_ACCESS);
    private static final Set<String> SUBJECT_TYPES = Set.of(
            WorkspaceAppAccess.SUBJECT_USER,
            WorkspaceAppAccess.SUBJECT_GROUP,
            WorkspaceAppAccess.SUBJECT_ROLE);
    private static final Set<String> SCOPE_TYPES = Set.of(
            "tenant", "app", "menu", "page", "org");
    private static final Set<String> ROW_OPERATIONS = Set.of(
            "read", "search", "export");
    private static final Set<String> PREDICATE_KEYS = Set.of(
            "op", "args", "field", "cmp", "value", "subjectAttr");
    private static final Set<String> CMP_OPS = Set.of(
            "eq", "ne", "lt", "le", "gt", "ge", "in", "isNull",
            "isNotNull", "startsWith", "contains", "endsWith", "like",
            "matches");
    private static final Set<String> STRING_CMP_OPS = Set.of(
            "startsWith", "contains", "endsWith", "like", "matches");

    private WorkspaceAppAccessValidator() {
    }

    /**
     * Ngữ cảnh để kiểm khoá scope: scope app phải trỏ đúng app này,
     * menu/page phải nằm dưới app (và đúng trang khi ở cấp trang).
     */
    public record Context(String tenantId, String appKey, String pageKey) {
    }

    /** Parse access object; node vắng/null trả {@code null} (legacy). */
    public static WorkspaceAppAccess parse(JsonNode node, String at,
                                           Context context) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isObject()) {
            throw WorkspaceAppValidator.invalid(at + " must be an object");
        }
        WorkspaceAppValidator.requireOnlyFields(node, ACCESS_FIELDS, at);
        String mode = WorkspaceAppValidator.textField(node,
                WorkspaceAppFields.MODE, at);
        if (mode == null) {
            mode = WorkspaceAppAccess.MODE_INHERIT;
        }
        if (!WorkspaceAppAccess.MODE_INHERIT.equals(mode)
                && !WorkspaceAppAccess.MODE_RESTRICTED.equals(mode)) {
            throw WorkspaceAppValidator.invalid(at
                    + ".mode must be inherit or restricted");
        }
        List<WorkspaceAppAccess.Subject> subjects =
                parseSubjects(node.get(WorkspaceAppFields.SUBJECTS), at);
        List<WorkspaceAppAccess.ScopeRef> scopes =
                parseScopes(node.get(WorkspaceAppFields.SCOPES), at,
                        context);
        List<WorkspaceAppAccess.RowAccess> rowAccess =
                parseRowAccess(node.get(WorkspaceAppFields.ROW_ACCESS),
                        at);
        return finish(mode, subjects, scopes, rowAccess, at);
    }

    /**
     * Gộp {@code rowAccess} cấp trang (ngoài access object) vào access
     * đã parse; trùng nguyên văn (typeKey + operations + predicate)
     * chỉ giữ một bản.
     */
    public static WorkspaceAppAccess withExtraRowAccess(
            WorkspaceAppAccess access, JsonNode extraNode, String at,
            Context context) {
        List<WorkspaceAppAccess.RowAccess> extra =
                parseRowAccess(extraNode, at);
        if (extra.isEmpty()) {
            return access;
        }
        WorkspaceAppAccess base = access == null
                ? WorkspaceAppAccess.INHERIT : access;
        List<WorkspaceAppAccess.RowAccess> merged =
                new ArrayList<>(base.rowAccess());
        for (WorkspaceAppAccess.RowAccess row : extra) {
            if (!merged.contains(row)) {
                merged.add(row);
            }
        }
        return finish(base.mode(), base.subjects(), base.scopes(),
                merged, at);
    }

    /** Legacy cấp app: rỗng = inherit, có danh sách = restricted. */
    public static WorkspaceAppAccess fromLegacyApp(List<String> users,
                                                   List<String> groups) {
        List<WorkspaceAppAccess.Subject> subjects = new ArrayList<>();
        users.forEach(id -> subjects.add(new WorkspaceAppAccess.Subject(
                WorkspaceAppAccess.SUBJECT_USER, id)));
        groups.forEach(id -> subjects.add(new WorkspaceAppAccess.Subject(
                WorkspaceAppAccess.SUBJECT_GROUP, id)));
        return subjects.isEmpty() ? WorkspaceAppAccess.INHERIT
                : new WorkspaceAppAccess(
                        WorkspaceAppAccess.MODE_RESTRICTED, subjects,
                        List.of(), List.of());
    }

    /** Legacy cấp trang: accessPermissions là danh sách group. */
    public static WorkspaceAppAccess fromLegacyPage(List<String> groups) {
        return fromLegacyApp(List.of(), groups);
    }

    private static WorkspaceAppAccess finish(
            String mode, List<WorkspaceAppAccess.Subject> subjects,
            List<WorkspaceAppAccess.ScopeRef> scopes,
            List<WorkspaceAppAccess.RowAccess> rowAccess, String at) {
        if (WorkspaceAppAccess.MODE_INHERIT.equals(mode)
                && (!subjects.isEmpty() || !scopes.isEmpty())) {
            throw WorkspaceAppValidator.invalid(at
                    + " mode inherit must not declare subjects/scopes");
        }
        if (!rowAccess.isEmpty()
                && (!WorkspaceAppAccess.MODE_RESTRICTED.equals(mode)
                        || subjects.isEmpty())) {
            // Grant hàng cần chủ thể tường minh: inherit không có
            // chủ thể để đồng bộ, suy thành "mọi người" là mở dữ liệu.
            throw WorkspaceAppValidator.invalid(at
                    + ".rowAccess requires mode restricted with subjects");
        }
        return new WorkspaceAppAccess(mode, subjects, scopes, rowAccess);
    }

    private static List<WorkspaceAppAccess.Subject> parseSubjects(
            JsonNode node, String at) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray() || node.size() > MAX_SUBJECTS) {
            throw WorkspaceAppValidator.invalid(at + ".subjects must be"
                    + " an array of at most " + MAX_SUBJECTS);
        }
        Set<WorkspaceAppAccess.Subject> subjects = new LinkedHashSet<>();
        int index = 0;
        for (JsonNode item : node) {
            String itemAt = at + ".subjects[" + index++ + "]";
            if (!item.isObject()) {
                throw WorkspaceAppValidator.invalid(
                        itemAt + " must be an object");
            }
            WorkspaceAppValidator.requireOnlyFields(item,
                    Set.of(WorkspaceAppFields.TYPE,
                            WorkspaceAppFields.ID), itemAt);
            String type = WorkspaceAppValidator.textField(item,
                    WorkspaceAppFields.TYPE, itemAt);
            String id = WorkspaceAppValidator.textField(item,
                    WorkspaceAppFields.ID, itemAt);
            if (type == null || !SUBJECT_TYPES.contains(type)) {
                throw WorkspaceAppValidator.invalid(itemAt
                        + ".type must be user, group or role");
            }
            requireId(id, itemAt + ".id");
            if (WorkspaceAppAccess.SUBJECT_ROLE.equals(type)
                    && !ROLE_KEY.matcher(id).matches()) {
                throw WorkspaceAppValidator.invalid(itemAt
                        + ".id must be a role key");
            }
            subjects.add(new WorkspaceAppAccess.Subject(type, id));
        }
        return List.copyOf(subjects);
    }

    private static List<WorkspaceAppAccess.ScopeRef> parseScopes(
            JsonNode node, String at, Context context) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray() || node.size() > MAX_SCOPES) {
            throw WorkspaceAppValidator.invalid(at + ".scopes must be"
                    + " an array of at most " + MAX_SCOPES);
        }
        Set<WorkspaceAppAccess.ScopeRef> scopes = new LinkedHashSet<>();
        int index = 0;
        for (JsonNode item : node) {
            String itemAt = at + ".scopes[" + index++ + "]";
            if (!item.isObject()) {
                throw WorkspaceAppValidator.invalid(
                        itemAt + " must be an object");
            }
            WorkspaceAppValidator.requireOnlyFields(item,
                    Set.of(WorkspaceAppFields.TYPE,
                            WorkspaceAppFields.KEY), itemAt);
            String type = WorkspaceAppValidator.textField(item,
                    WorkspaceAppFields.TYPE, itemAt);
            String key = WorkspaceAppValidator.textField(item,
                    WorkspaceAppFields.KEY, itemAt);
            if (type == null || !SCOPE_TYPES.contains(type)) {
                throw WorkspaceAppValidator.invalid(itemAt
                        + ".type must be tenant, app, menu, page or org");
            }
            if (context != null && context.pageKey() == null
                    && ("menu".equals(type) || "page".equals(type))) {
                // Scope menu/page ở cấp app không bao giờ khớp đường
                // quyết định app: từ chối thay vì đồng bộ gán trơ.
                throw WorkspaceAppValidator.invalid(itemAt
                        + ".type menu/page is only valid on page access");
            }
            scopes.add(new WorkspaceAppAccess.ScopeRef(type,
                    requireScopeKey(type, key, itemAt, context)));
        }
        return List.copyOf(scopes);
    }

    private static String requireScopeKey(String type, String key,
                                          String at, Context context) {
        String appKey = context == null ? null : context.appKey();
        switch (type) {
            case "tenant" -> {
                if (key != null && context != null
                        && context.tenantId() != null
                        && !key.equals(context.tenantId())) {
                    throw WorkspaceAppValidator.invalid(at
                            + ".key must be empty or the tenant id");
                }
                return "";
            }
            case "app" -> {
                requireId(key, at + ".key");
                if (appKey != null && !key.equals(appKey)) {
                    throw WorkspaceAppValidator.invalid(at
                            + ".key must be the app key " + appKey);
                }
                return key;
            }
            case "menu", "page" -> {
                requireId(key, at + ".key");
                String[] parts = key.split("/", -1);
                if (parts.length != 2 || parts[0].isBlank()
                        || parts[1].isBlank()
                        || (appKey != null
                                && !parts[0].equals(appKey))) {
                    throw WorkspaceAppValidator.invalid(at
                            + ".key must be <appKey>/<segment>");
                }
                if ("page".equals(type) && context != null
                        && context.pageKey() != null
                        && !parts[1].equals(context.pageKey())) {
                    throw WorkspaceAppValidator.invalid(at
                            + ".key must be <appKey>/"
                            + context.pageKey());
                }
                return key;
            }
            default -> {
                requireId(key, at + ".key");
                return key;
            }
        }
    }

    static List<WorkspaceAppAccess.RowAccess> parseRowAccess(
            JsonNode node, String at) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray() || node.size() > MAX_ROW_ACCESS) {
            throw WorkspaceAppValidator.invalid(at + ".rowAccess must"
                    + " be an array of at most " + MAX_ROW_ACCESS);
        }
        List<WorkspaceAppAccess.RowAccess> rows = new ArrayList<>();
        int index = 0;
        for (JsonNode item : node) {
            String itemAt = at + ".rowAccess[" + index++ + "]";
            if (!item.isObject()) {
                throw WorkspaceAppValidator.invalid(
                        itemAt + " must be an object");
            }
            WorkspaceAppValidator.requireOnlyFields(item, Set.of(
                    WorkspaceAppFields.TYPE_KEY,
                    WorkspaceAppFields.OPERATIONS,
                    WorkspaceAppFields.PREDICATE), itemAt);
            String typeKey = WorkspaceAppValidator.textField(item,
                    WorkspaceAppFields.TYPE_KEY, itemAt);
            if (typeKey == null
                    || !TYPE_KEY.matcher(typeKey).matches()) {
                throw WorkspaceAppValidator.invalid(
                        itemAt + ".typeKey is invalid");
            }
            List<String> operations = parseOperations(
                    item.get(WorkspaceAppFields.OPERATIONS), itemAt);
            JsonNode predicate = item.get(WorkspaceAppFields.PREDICATE);
            if (predicate == null || predicate.isNull()
                    || !predicate.isObject()) {
                throw WorkspaceAppValidator.invalid(
                        itemAt + ".predicate must be an object");
            }
            int[] nodes = {0};
            requirePredicate(predicate, itemAt + ".predicate", 1, nodes);
            WorkspaceAppAccess.RowAccess row =
                    new WorkspaceAppAccess.RowAccess(typeKey, operations,
                            predicate.toString());
            if (!rows.contains(row)) {
                rows.add(row);
            }
        }
        return List.copyOf(rows);
    }

    private static List<String> parseOperations(JsonNode node, String at) {
        if (node == null || !node.isArray() || node.isEmpty()) {
            throw WorkspaceAppValidator.invalid(
                    at + ".operations must be a non-empty array");
        }
        Set<String> operations = new LinkedHashSet<>();
        for (JsonNode item : node) {
            if (!item.isString()
                    || !ROW_OPERATIONS.contains(item.asString().trim())) {
                throw WorkspaceAppValidator.invalid(at
                        + ".operations must be read, search or export");
            }
            operations.add(item.asString().trim());
        }
        return List.copyOf(operations);
    }

    /** Kiểm cấu trúc AST + allowlist op, không parse regex sâu. */
    private static void requirePredicate(JsonNode node, String at,
                                         int depth, int[] nodes) {
        if (depth > MAX_PREDICATE_DEPTH
                || ++nodes[0] > MAX_PREDICATE_NODES) {
            throw WorkspaceAppValidator.invalid(at
                    + " exceeds predicate depth/node limits");
        }
        if (node == null || !node.isObject()) {
            throw WorkspaceAppValidator.invalid(
                    at + " node must be an object");
        }
        WorkspaceAppValidator.requireOnlyFields(node, PREDICATE_KEYS, at);
        String op = WorkspaceAppValidator.textField(node, "op", at);
        if (op == null) {
            throw WorkspaceAppValidator.invalid(at + " node needs op");
        }
        switch (op) {
            case "true" -> WorkspaceAppValidator.requireOnlyFields(
                    node, Set.of("op"), at);
            case "and", "or", "not" -> {
                WorkspaceAppValidator.requireOnlyFields(node,
                        Set.of("op", "args"), at);
                JsonNode args = node.get("args");
                if (args == null || !args.isArray() || args.isEmpty()
                        || args.size() > MAX_ARGS
                        || ("not".equals(op) && args.size() != 1)) {
                    throw WorkspaceAppValidator.invalid(at
                            + " args must be 1.." + MAX_ARGS + " nodes");
                }
                for (JsonNode child : args) {
                    requirePredicate(child, at, depth + 1, nodes);
                }
            }
            case "cmp" -> requireCmp(node, at);
            default -> throw WorkspaceAppValidator.invalid(
                    at + " op is not supported: " + op);
        }
    }

    private static void requireCmp(JsonNode node, String at) {
        String field = WorkspaceAppValidator.textField(node, "field", at);
        String cmp = WorkspaceAppValidator.textField(node, "cmp", at);
        if (field == null || field.length() > MAX_ID_LENGTH
                || cmp == null || !CMP_OPS.contains(cmp)) {
            throw WorkspaceAppValidator.invalid(at
                    + " cmp needs a field and a supported cmp");
        }
        boolean hasValue = node.has("value")
                && !node.get("value").isNull();
        String subjectAttr = WorkspaceAppValidator.textField(node,
                "subjectAttr", at);
        if ("isNull".equals(cmp) || "isNotNull".equals(cmp)) {
            if (hasValue || subjectAttr != null) {
                throw WorkspaceAppValidator.invalid(at + " " + cmp
                        + " takes no value/subjectAttr");
            }
            return;
        }
        if (hasValue == (subjectAttr != null)) {
            throw WorkspaceAppValidator.invalid(at
                    + " cmp needs exactly one of value/subjectAttr");
        }
        if (!hasValue) {
            return;
        }
        JsonNode value = node.get("value");
        if ("in".equals(cmp)) {
            if (!value.isArray() || value.isEmpty()
                    || value.size() > MAX_IN_VALUES) {
                throw WorkspaceAppValidator.invalid(at
                        + " in needs 1.." + MAX_IN_VALUES + " values");
            }
            for (JsonNode item : value) {
                requireScalar(item, at);
            }
        } else if (STRING_CMP_OPS.contains(cmp)) {
            if (!value.isString() || value.asString().isEmpty()
                    || value.asString().length()
                            > MAX_PREDICATE_STRING) {
                throw WorkspaceAppValidator.invalid(at + " " + cmp
                        + " needs a non-empty string value");
            }
        } else {
            requireScalar(value, at);
        }
    }

    private static void requireScalar(JsonNode value, String at) {
        if (value.isString()) {
            if (value.asString().length() > MAX_PREDICATE_STRING) {
                throw WorkspaceAppValidator.invalid(at
                        + " string literal is too long");
            }
            return;
        }
        if (!value.isBoolean() && !value.isNumber()) {
            throw WorkspaceAppValidator.invalid(at
                    + " literal must be a string, number or boolean");
        }
    }

    private static void requireId(String id, String at) {
        if (id == null || id.length() > MAX_ID_LENGTH
                || id.chars().anyMatch(Character::isWhitespace)
                || id.chars().anyMatch(Character::isISOControl)) {
            throw WorkspaceAppValidator.invalid(at
                    + " must be a non-blank id without whitespace");
        }
    }
}
