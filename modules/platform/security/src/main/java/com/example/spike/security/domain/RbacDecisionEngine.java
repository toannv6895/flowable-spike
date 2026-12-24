package com.example.spike.security.domain;

import java.util.ArrayList;
import java.util.List;

import com.example.spike.security.api.RbacModels.Decision;
import com.example.spike.security.api.RbacModels.Grant;
import com.example.spike.security.api.RbacModels.Scope;

/**
 * Engine quyết định thuần (không framework, không persistence):
 * cho tập grant hiệu lực của một chủ thể và một yêu cầu cụ thể,
 * trả allow/deny kèm giải thích.
 *
 * <p>Luật chốt (research RBAC 2026-12-24): scope hẹp thắng scope
 * rộng khi xung đột; trong cùng một độ hẹp, deny thắng allow;
 * không grant nào khớp thì deny. Độ hẹp của một grant là vị trí
 * khớp sâu nhất của scope grant và scope gán trên đường scope của
 * yêu cầu (tenant = 0, phần tử thứ i của đường = i + 1); cả hai
 * scope đều phải khớp yêu cầu.
 */
public final class RbacDecisionEngine {

    /** Grant kèm nguồn gốc để giải thích quyết định. */
    public record EffectiveGrant(Grant grant, String roleKey,
                                 String subjectType, String subjectId,
                                 Scope assignmentScope) {
    }

    public Decision decide(List<EffectiveGrant> grants, String permission,
                           List<Scope> scopePath) {
        List<Scope> path = scopePath == null ? List.of() : scopePath;
        List<String> explanation = new ArrayList<>();
        EffectiveGrant winner = null;
        int winnerSpecificity = -1;
        for (EffectiveGrant candidate : grants == null
                ? List.<EffectiveGrant>of() : grants) {
            Grant grant = candidate.grant();
            if (!permissionMatches(grant.permission(), permission)) {
                continue;
            }
            int grantSpecificity = specificity(grant.scope(), path);
            int assignmentSpecificity = specificity(
                    candidate.assignmentScope(), path);
            if (grantSpecificity < 0 || assignmentSpecificity < 0) {
                explanation.add(describe(candidate)
                        + " không khớp phạm vi yêu cầu");
                continue;
            }
            int specificity = Math.max(grantSpecificity,
                    assignmentSpecificity);
            explanation.add(describe(candidate) + " khớp ở độ hẹp "
                    + specificity);
            if (specificity > winnerSpecificity
                    || specificity == winnerSpecificity && winner != null
                            && grant.denyEffect()
                            && !winner.grant().denyEffect()) {
                winner = candidate;
                winnerSpecificity = specificity;
            }
        }
        if (winner == null) {
            explanation.add("Không grant nào khớp: deny mặc định");
            return new Decision(false, permission, "no-matching-grant",
                    null, null, null, null, -1,
                    List.copyOf(explanation));
        }
        boolean allowed = !winner.grant().denyEffect();
        explanation.add("Grant thắng: " + describe(winner)
                + " ở độ hẹp " + winnerSpecificity + " -> "
                + (allowed ? "allow" : "deny"));
        Scope matchedScope = specificity(winner.grant().scope(), path)
                >= specificity(winner.assignmentScope(), path)
                        ? winner.grant().scope()
                        : winner.assignmentScope();
        return new Decision(allowed, permission,
                allowed ? "allow-grant" : "deny-grant", winner.roleKey(),
                winner.grant().permission(), winner.grant().effect(),
                matchedScope, winnerSpecificity,
                List.copyOf(explanation));
    }

    /** Mẫu permission khớp khoá cụ thể, {@code *} khớp một segment. */
    public static boolean permissionMatches(String pattern,
                                            String permission) {
        if (pattern == null || permission == null) {
            return false;
        }
        String[] patternParts = pattern.split(":", -1);
        String[] parts = permission.split(":", -1);
        if (patternParts.length != parts.length
                || (parts.length != 3 && parts.length != 4)) {
            return false;
        }
        for (int i = 0; i < parts.length; i++) {
            if (!"*".equals(patternParts[i])
                    && !patternParts[i].equals(parts[i])) {
                return false;
            }
        }
        return true;
    }

    /**
     * Độ hẹp của scope trên đường yêu cầu: tenant = 0, khớp phần tử
     * thứ i = i + 1, không khớp = -1.
     */
    public static int specificity(Scope scope, List<Scope> scopePath) {
        if (scope == null || scope.tenantScope()) {
            return 0;
        }
        List<Scope> path = scopePath == null ? List.of() : scopePath;
        for (int i = 0; i < path.size(); i++) {
            Scope step = path.get(i);
            if (step != null && scope.type().equals(step.type())
                    && scope.key() != null
                    && scope.key().equals(step.key())) {
                return i + 1;
            }
        }
        return -1;
    }

    private static String describe(EffectiveGrant grant) {
        return grant.grant().effect() + " " + grant.grant().permission()
                + " (role " + grant.roleKey() + ", gán cho "
                + grant.subjectType() + ":" + grant.subjectId() + ")";
    }
}
