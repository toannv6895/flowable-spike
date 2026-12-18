package com.example.spike.content.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.assignment.application.AssignmentTargetService;
import com.example.spike.content.domain.ContentCaller;
import com.example.spike.content.domain.ContentConstants;
import com.example.spike.content.infrastructure.persistence.ContentItemEntity;
import com.example.spike.identity.sync.CanonicalMembershipService;
import org.springframework.stereotype.Component;

/**
 * Document permission derivation (own-decision rules for this batch;
 * Enterprise derives these from security policies, which stay partial):
 *
 * <ul>
 *   <li>System identity (no headers): all permissions. Tenant isolation
 *       is enforced before this service is consulted.</li>
 *   <li>Personal tree (scope user): only the owner; anyone else in the
 *       tenant gets no permission (403). Form-origin files are the
 *       exception: creator full, other tenant users view-only, so the
 *       legacy form-file download keeps working.</li>
 *   <li>Scope items (case/process/task): creator or a user related to
 *       the scope (task assignee/owner/candidate, case/process start
 *       user) gets all five; other tenant users view-only.</li>
 *   <li>Work root folder: view-only for everyone (readOnly root).</li>
 *   <li>Special folders (Personal/Work/scope) never expose
 *       edit/move-or-copy/delete: they cannot be renamed, moved or
 *       deleted even by their owner.</li>
 * </ul>
 *
 * <p>Effective groups mirror WorkTaskService: header groups union the
 * canonical membership read model and assignment virtual groups.
 */
@Component
public class ContentPermissionService {

    /** Per-operation cache so listing a folder resolves each scope once. */
    public static final class Context {
        private final ContentCaller caller;
        private Set<String> effectiveGroups;
        private final Map<String, Boolean> relatedCache = new HashMap<>();

        private Context(ContentCaller caller) {
            this.caller = caller;
        }

        public ContentCaller caller() {
            return caller;
        }
    }

    private final ScopeResolver scopeResolver;
    private final CanonicalMembershipService membership;
    private final AssignmentTargetService assignmentTargets;

    public ContentPermissionService(ScopeResolver scopeResolver,
                                    CanonicalMembershipService membership,
                                    AssignmentTargetService assignmentTargets) {
        this.scopeResolver = scopeResolver;
        this.membership = membership;
        this.assignmentTargets = assignmentTargets;
    }

    public Context context(ContentCaller caller) {
        return new Context(caller);
    }

    public List<String> permissions(Context ctx, ContentItemEntity item) {
        ContentCaller caller = ctx.caller;
        if (caller.system()) {
            return stripSpecial(item, ContentConstants.ALL_PERMISSIONS);
        }
        String user = caller.effectiveUser();
        boolean creator = user.equals(item.getCreatedBy());

        if (isWorkRoot(item)) {
            return List.of(ContentConstants.PERM_VIEW);
        }
        if ((ContentConstants.ORIGIN_FORM.equals(item.getOrigin())
                || com.example.spike.content.domain.TemplateConstants
                        .ORIGIN_GENERATED.equals(item.getOrigin()))
                && !item.isFolder()) {
            // Generated files are created by the system identity in a
            // scope (or Personal fallback) folder; tenant users must be
            // able to view/download the letter a task produced.
            return creator ? ContentConstants.ALL_PERMISSIONS
                    : List.of(ContentConstants.PERM_VIEW);
        }
        if (ContentConstants.SCOPE_USER.equals(item.getScopeType())) {
            if (!user.equals(item.getScopeId())) {
                return List.of();
            }
            return stripSpecial(item, ContentConstants.ALL_PERMISSIONS);
        }
        if (item.getScopeType() != null
                && ContentConstants.ENGINE_SCOPES.contains(item.getScopeType())) {
            if (creator || isRelated(ctx, item)) {
                return stripSpecial(item, ContentConstants.ALL_PERMISSIONS);
            }
            return List.of(ContentConstants.PERM_VIEW);
        }
        // Unscoped library/legacy item (e.g. migrated form file handled
        // above, system upload): creator full, tenant view-only.
        return creator ? stripSpecial(item, ContentConstants.ALL_PERMISSIONS)
                : List.of(ContentConstants.PERM_VIEW);
    }

    public boolean can(Context ctx, ContentItemEntity item, String permission) {
        return permissions(ctx, item).contains(permission);
    }

    /** Work root = special folder with no scope (Personal has scope user). */
    public boolean isWorkRoot(ContentItemEntity item) {
        return item.isFolder() && item.isSpecial() && item.getScopeType() == null;
    }

    private List<String> stripSpecial(ContentItemEntity item, List<String> base) {
        if (!item.isFolder() || !item.isSpecial()) {
            return base;
        }
        List<String> result = new ArrayList<>(base);
        result.remove(ContentConstants.PERM_EDIT);
        result.remove(ContentConstants.PERM_MOVE_OR_COPY);
        result.remove(ContentConstants.PERM_DELETE);
        return List.copyOf(result);
    }

    private boolean isRelated(Context ctx, ContentItemEntity item) {
        String key = item.getScopeType() + ":" + item.getScopeId();
        return ctx.relatedCache.computeIfAbsent(key, k -> scopeResolver.isRelated(
                ctx.caller.effectiveTenant(), item.getScopeType(), item.getScopeId(),
                ctx.caller.effectiveUser(), effectiveGroups(ctx)));
    }

    private Set<String> effectiveGroups(Context ctx) {
        if (ctx.effectiveGroups == null) {
            Set<String> groups = new LinkedHashSet<>(ctx.caller.effectiveGroups());
            if (!ctx.caller.system()) {
                groups.addAll(membership.authoritiesForUser(
                        ctx.caller.effectiveTenant(), ctx.caller.effectiveUser()));
                groups.addAll(assignmentTargets.virtualGroupsForUser(
                        ctx.caller.effectiveTenant(), ctx.caller.effectiveUser()));
            }
            ctx.effectiveGroups = groups;
        }
        return ctx.effectiveGroups;
    }
}
