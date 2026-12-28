package com.example.spike.report.domain;

import java.util.List;
import java.util.Set;

/**
 * Per-report ACL, evaluated on the server from stored entries —
 * never from the client-supplied definition, whose
 * {@code permissions} block is designer metadata only (an inline
 * definition can be edited by its sender, so trusting it would
 * let anyone grant themselves export).
 *
 * <p>Semantics (fail-closed once an ACL exists):
 * <ul>
 *   <li>no entries for the report: no ACL restriction; the flat
 *       RBAC permission plus the dataset EXPORT gate still apply
 *       (legacy reports keep working until an ACL is set);</li>
 *   <li>entries exist: the action needs an explicit allow for the
 *       user or one of their groups;</li>
 *   <li>a deny entry for the user or any of their groups wins
 *       over every allow, including admin;</li>
 *   <li>tenant admin is allowed view/design/publish when no deny
 *       matches, so a report cannot be locked away from its own
 *       tenant's admin by a stale ACL; export/print need an
 *       explicit allow even for admin (own-decision 2026-12-28,
 *       QA28-F-1: the admin group alone never grants export, and
 *       revoking the allow takes effect on the next request).</li>
 * </ul>
 * Actions: {@code view} (preview), {@code print}, {@code export},
 * {@code design}, {@code publish}.
 */
public final class ReportAclPolicy {

    public static final Set<String> ACTIONS = Set.of(
            "view", "print", "export", "design", "publish");

    public static final String ADMIN_GROUP = "admin";

    /** One stored ACL entry. */
    public record Entry(String subjectType, String subjectId,
                        String action, String effect) {

        public boolean isDeny() {
            return "deny".equals(effect);
        }

        public boolean isAllow() {
            return "allow".equals(effect);
        }
    }

    public enum Decision {
        /** No ACL entries: flat RBAC + dataset gates decide. */
        NO_ACL,
        ALLOWED,
        DENIED
    }

    private ReportAclPolicy() {
    }

    public static Decision evaluate(List<Entry> entries, String user,
                                    Set<String> groups,
                                    String action) {
        if (entries == null || entries.isEmpty()) {
            return Decision.NO_ACL;
        }
        Set<String> safeGroups = groups == null ? Set.of() : groups;
        boolean allowed = false;
        for (Entry entry : entries) {
            if (!action.equals(entry.action())
                    || !matches(entry, user, safeGroups)) {
                continue;
            }
            if (entry.isDeny()) {
                return Decision.DENIED;
            }
            if (entry.isAllow()) {
                allowed = true;
            }
        }
        boolean adminViewOnly = safeGroups.contains(ADMIN_GROUP)
                && !"export".equals(action)
                && !"print".equals(action);
        if (allowed || adminViewOnly) {
            return Decision.ALLOWED;
        }
        return Decision.DENIED;
    }

    private static boolean matches(Entry entry, String user,
                                   Set<String> groups) {
        // Trim khi khớp (phòng thủ chiều sâu): một deny lưu với
        // khoảng trắng thừa từng không khớp và allow thắng deny
        // (QA đội E 2026-12-26); requireValid chặn ghi mới.
        if ("user".equals(entry.subjectType())) {
            return entry.subjectId() != null
                    && entry.subjectId().trim().equals(user);
        }
        if ("group".equals(entry.subjectType())) {
            return entry.subjectId() != null
                    && groups.contains(entry.subjectId().trim());
        }
        return false;
    }

    /** Validates one entry before it is stored. */
    public static void requireValid(Entry entry) {
        if (entry == null
                || !("user".equals(entry.subjectType())
                        || "group".equals(entry.subjectType()))
                || entry.subjectId() == null
                || entry.subjectId().isBlank()
                || !entry.subjectId().equals(entry.subjectId().trim())
                || entry.subjectId().length() > 255
                || !ACTIONS.contains(entry.action())
                || !(entry.isAllow() || entry.isDeny())) {
            throw new IllegalArgumentException(
                    "Mục phân quyền báo cáo không hợp lệ");
        }
    }
}
