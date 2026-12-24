package com.example.spike.web.api;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Shared identity-header parsing (step 6a). The header stand-in
 * semantics differ per gate family and are <b>not</b> normalised
 * here: each {@link Policy} reproduces one existing parse site's
 * behaviour exactly (duplicate handling, blank/trim rules, empty
 * tokens), pinned by literal tests before any site delegated.
 * System-bypass vs fail-closed gate decisions stay in each module's
 * access control; this type only parses.
 *
 * <p>Which module may use which policy is frozen in the
 * architecture ratchet (POLICY_CONSUMERS): a module cannot adopt a
 * system-bypass-family policy by choice.
 */
public record HeaderIdentity(String userId, String tenantId,
                             Set<String> groups) {

    /** One existing parse family's exact semantics. */
    public enum Policy {
        /** split {@code \s*,\s*}, Set.of: duplicates throw, empty
         * middle token kept, blank header = empty set; user/tenant
         * blank becomes null, never trimmed. */
        LEGACY_SET_OF,
        /** As LEGACY_SET_OF but duplicates dedupe, never throw. */
        LEGACY_DEDUPE,
        /** split {@code ,}, trim each token, drop empties, dedupe
         * first-seen order; user/tenant blank becomes null, never
         * trimmed. */
        DEDUPE_TRIM,
        /** split {@code \s*,\s*}, drop blanks, trim, dedupe;
         * user/tenant trimmed, blank becomes null. The caller
         * throws its 401 for a blank user before delegating. */
        COMMENT,
        /** split {@code ,} only, Set.of: duplicates throw, spaces
         * inside tokens and empty tokens kept; user null becomes
         * {@code anonymous} (blank kept), tenant null becomes
         * {@code default} (blank kept). Defined + pinned only;
         * its two sites do not delegate yet (step 6a carry-over). */
        AUTHENTICATE_SET_OF
    }

    /**
     * Request attribute: group legacy bổ sung khi RBAC allow mở
     * bề mặt mà group legacy chưa đủ (lát 2). Chỉ interceptor
     * RBAC đặt sau quyết định allow, không từ header caller.
     */
    public static final String RBAC_AUGMENTED_GROUPS_ATTRIBUTE =
            "rbac.gate.augmentedGroups";

    /** Group của caller hợp nhất group bổ sung từ cổng RBAC. */
    public static Set<String> augmentedGroups(Set<String> groups) {
        var attributes = org.springframework.web.context.request
                .RequestContextHolder.getRequestAttributes();
        Object extra = attributes == null ? null
                : attributes.getAttribute(
                        RBAC_AUGMENTED_GROUPS_ATTRIBUTE,
                        org.springframework.web.context.request
                                .RequestAttributes.SCOPE_REQUEST);
        if (!(extra instanceof Set<?> extraGroups)
                || extraGroups.isEmpty()) {
            return groups == null ? Set.of() : groups;
        }
        Set<String> merged = new LinkedHashSet<>();
        if (groups != null) {
            merged.addAll(groups);
        }
        for (Object group : extraGroups) {
            if (group instanceof String text && !text.isBlank()) {
                merged.add(text);
            }
        }
        return merged;
    }

    public static HeaderIdentity parse(String user, String tenant,
                                       String groupsHeader,
                                       Policy policy) {
        return switch (policy) {
            case LEGACY_SET_OF, LEGACY_DEDUPE, DEDUPE_TRIM ->
                    new HeaderIdentity(blankToNull(user),
                            blankToNull(tenant),
                            parseGroups(groupsHeader, policy));
            case COMMENT -> new HeaderIdentity(trimToNull(user),
                    trimToNull(tenant),
                    parseGroups(groupsHeader, policy));
            case AUTHENTICATE_SET_OF -> new HeaderIdentity(
                    user == null ? "anonymous" : user,
                    tenant == null ? "default" : tenant,
                    parseGroups(groupsHeader, policy));
        };
    }

    public static Set<String> parseGroups(String groupsHeader,
                                          Policy policy) {
        if (groupsHeader == null || groupsHeader.isBlank()) {
            return Set.of();
        }
        return switch (policy) {
            case LEGACY_SET_OF ->
                    Set.of(groupsHeader.split("\\s*,\\s*"));
            case LEGACY_DEDUPE -> Set.copyOf(
                    Arrays.asList(groupsHeader.split("\\s*,\\s*")));
            case DEDUPE_TRIM -> Arrays.stream(groupsHeader.split(","))
                    .map(String::trim).filter(g -> !g.isEmpty())
                    .collect(Collectors.toCollection(
                            LinkedHashSet::new));
            case COMMENT -> {
                Set<String> groups = new LinkedHashSet<>();
                for (String group : groupsHeader.split("\\s*,\\s*")) {
                    if (!group.isBlank()) {
                        groups.add(group.trim());
                    }
                }
                yield Set.copyOf(groups);
            }
            case AUTHENTICATE_SET_OF ->
                    Set.of(groupsHeader.split(","));
        };
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
