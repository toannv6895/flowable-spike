package com.example.spike.design.domain;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Catalog of the security-policy permission matrix [observed-demo
 * 2026-12-18]: 61 fine permission keys over three instance scopes
 * (case 20, process 20, task 21), each granted per instance relation
 * (owner / assignee / candidate / participant / watcher). Labels are
 * own wording; only the keys and relation names mirror the observed
 * schema. Also owns the coarse ABAC action to fine-key mapping used
 * when a policy carries a matrix, and the read/write/delete category
 * of a key for the validate-in-parent flags [inferred semantics].
 */
public final class SecurityPermissions {

    public static final String SCOPE_CASE = "case";
    public static final String SCOPE_PROCESS = "process";
    public static final String SCOPE_TASK = "task";
    public static final List<String> SCOPES =
            List.of(SCOPE_CASE, SCOPE_PROCESS, SCOPE_TASK);

    public static final String OWNER = "owner";
    public static final String ASSIGNEE = "assignee";
    public static final String CANDIDATE = "candidate";
    public static final String PARTICIPANT = "participant";
    public static final String WATCHER = "watcher";
    public static final List<String> RELATIONS =
            List.of(OWNER, ASSIGNEE, CANDIDATE, PARTICIPANT, WATCHER);

    /** Suffixes shared by case and process (20 each). */
    private static final List<String> INSTANCE_SUFFIXES = List.of(
            "view", "audittrail.view", "sub-items.view", "history.view",
            "edit", "delete", "change-assignee", "change-status",
            "identitylink.view", "identitylink.edit",
            "identitylink.create", "identitylink.delete",
            "document.view", "document.edit", "document.create",
            "document.delete",
            "comment.view", "comment.edit", "comment.create",
            "comment.delete");

    /** Task suffixes (21): no audittrail/sub-items/history/change-status
     * (task state moves via claim/complete), plus
     * claim/complete/name.edit/propagate-to-parent{,-on-complete-task}. */
    private static final List<String> TASK_SUFFIXES = List.of(
            "view", "edit", "delete", "change-assignee",
            "claim", "complete", "name.edit",
            "propagate-to-parent", "propagate-to-parent-on-complete-task",
            "identitylink.view", "identitylink.edit",
            "identitylink.create", "identitylink.delete",
            "document.view", "document.edit", "document.create",
            "document.delete",
            "comment.view", "comment.edit", "comment.create",
            "comment.delete");

    public static final List<String> ALL = buildAll();
    public static final Set<String> ALL_SET = Set.copyOf(ALL);

    private SecurityPermissions() {
    }

    private static List<String> buildAll() {
        List<String> all = new ArrayList<>();
        for (String suffix : INSTANCE_SUFFIXES) {
            all.add(SCOPE_CASE + "." + suffix);
        }
        for (String suffix : INSTANCE_SUFFIXES) {
            all.add(SCOPE_PROCESS + "." + suffix);
        }
        for (String suffix : TASK_SUFFIXES) {
            all.add(SCOPE_TASK + "." + suffix);
        }
        return List.copyOf(all);
    }

    public static List<String> forScope(String scope) {
        return ALL.stream().filter(key -> key.startsWith(scope + "."))
                .toList();
    }

    public static boolean isKnown(String permissionKey) {
        return permissionKey != null && ALL_SET.contains(permissionKey);
    }

    public static String scopeOf(String permissionKey) {
        if (permissionKey == null) {
            return null;
        }
        int dot = permissionKey.indexOf('.');
        return dot < 0 ? null : permissionKey.substring(0, dot);
    }

    public static String suffixOf(String permissionKey) {
        if (permissionKey == null) {
            return null;
        }
        int dot = permissionKey.indexOf('.');
        return dot < 0 ? permissionKey
                : permissionKey.substring(dot + 1);
    }

    /** Human label for the editor matrix (own wording). */
    public static String labelOf(String permissionKey) {
        String suffix = suffixOf(permissionKey);
        return suffix == null ? permissionKey
                : suffix.replace('.', ' ').replace('-', ' ');
    }

    /**
     * Maps a coarse ABAC action to the fine matrix key for a scope, or
     * null when the matrix does not govern the action (start / approve
     * / admin: no instance relation exists yet at start, and the
     * observed matrix has no such keys, so a matrix-only policy must
     * not block starting; legacy groups/rules still apply).
     */
    public static String fineKey(String scope, String coarseAction) {
        if (scope == null || coarseAction == null) {
            return null;
        }
        String suffix = switch (coarseAction) {
            case "view" -> "view";
            case "edit" -> "edit";
            case "assign" -> SCOPE_TASK.equals(scope)
                    ? "claim" : "change-assignee";
            case "document" -> "document.create";
            case "comment" -> "comment.create";
            case "complete" -> SCOPE_TASK.equals(scope)
                    ? "complete" : "change-status";
            default -> null;
        };
        return suffix == null ? null : scope + "." + suffix;
    }

    /** Read/write/delete category for the validate-in-parent flags. */
    public static String categoryOf(String permissionKey) {
        String suffix = suffixOf(permissionKey);
        if (suffix == null) {
            return "write";
        }
        if (suffix.equals("delete") || suffix.endsWith(".delete")) {
            return "delete";
        }
        if (suffix.equals("view") || suffix.endsWith(".view")) {
            return "read";
        }
        return "write";
    }

    /**
     * The parent-scope key a validate-in-parent check asks for: same
     * suffix on the parent scope when the catalog has it, otherwise
     * the closest parent write key (task claim/complete/name.edit and
     * propagate-to-parent have no case/process twin) [inferred].
     */
    public static String parentKey(String parentScope,
                                   String permissionKey) {
        String suffix = suffixOf(permissionKey);
        String candidate = parentScope + "." + suffix;
        if (ALL_SET.contains(candidate)) {
            return candidate;
        }
        return switch (suffix == null ? "" : suffix) {
            case "claim" -> parentScope + ".change-assignee";
            default -> parentScope + ".edit";
        };
    }

    /**
     * Default matrix seeded with the default policy, following the
     * observed pattern: view broad (watcher views but no audit trail /
     * history), create in the middle (owner/assignee/participant),
     * edit/delete narrow (mainly owner). Own values, not a copy of
     * the demo policy.
     */
    public static Map<String, Map<String, Boolean>> defaultMatrix() {
        Map<String, Map<String, Boolean>> matrix = new LinkedHashMap<>();
        for (String key : ALL) {
            matrix.put(key, defaultValues(key));
        }
        return matrix;
    }

    private static Map<String, Boolean> defaultValues(String key) {
        String suffix = suffixOf(key);
        boolean owner = true;
        boolean assignee;
        boolean candidate;
        boolean participant;
        boolean watcher;
        switch (suffix) {
            case "view", "document.view", "comment.view",
                    "identitylink.view" -> {
                assignee = candidate = participant = watcher = true;
            }
            case "audittrail.view", "history.view", "sub-items.view" -> {
                assignee = participant = true;
                candidate = watcher = false;
            }
            case "document.create", "comment.create",
                    "identitylink.create" -> {
                assignee = participant = true;
                candidate = watcher = false;
            }
            case "claim" -> {
                assignee = candidate = true;
                participant = watcher = false;
            }
            case "complete", "propagate-to-parent-on-complete-task" -> {
                assignee = true;
                candidate = participant = watcher = false;
            }
            case "edit", "name.edit", "change-status",
                    "propagate-to-parent" -> {
                assignee = true;
                candidate = participant = watcher = false;
            }
            case "change-assignee" -> {
                assignee = true;
                candidate = participant = watcher = false;
            }
            default -> {
                // delete / *.delete / document.edit / comment.edit /
                // identitylink.edit: owner only.
                assignee = candidate = participant = watcher = false;
            }
        }
        Map<String, Boolean> values = new LinkedHashMap<>();
        values.put(OWNER, owner);
        values.put(ASSIGNEE, assignee);
        values.put(CANDIDATE, candidate);
        values.put(PARTICIPANT, participant);
        values.put(WATCHER, watcher);
        return values;
    }
}
