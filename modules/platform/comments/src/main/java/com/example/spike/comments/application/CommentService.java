package com.example.spike.comments.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.example.spike.comments.application.CommentAccessControl.Identity;
import com.example.spike.comments.api.CommentConstants;
import com.example.spike.comments.api.CommentException;
import com.example.spike.comments.api.ErrorCodes;
import com.example.spike.comments.domain.CommentBodySanitizer;
import com.example.spike.comments.infrastructure.persistence.CommentAttachmentEntity;
import com.example.spike.comments.infrastructure.persistence.CommentAttachmentRepository;
import com.example.spike.comments.infrastructure.persistence.CommentEntity;
import com.example.spike.comments.infrastructure.persistence.CommentHistoryEntity;
import com.example.spike.comments.infrastructure.persistence.CommentHistoryRepository;
import com.example.spike.comments.infrastructure.persistence.CommentMentionEntity;
import com.example.spike.comments.infrastructure.persistence.CommentMentionRepository;
import com.example.spike.comments.infrastructure.persistence.CommentReactionEntity;
import com.example.spike.comments.infrastructure.persistence.CommentReactionRepository;
import com.example.spike.comments.infrastructure.persistence.CommentRepository;
import com.example.spike.identity.api.IdentityDirectory;
import com.example.spike.notification.api.NotificationDelivery;
import com.example.spike.audit.api.AuditDefaults;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.example.spike.audit.api.AuditTrail;

/**
 * Collaborative comments on TASK / CASE / PROCESS scopes.
 *
 * <p>Rules, all fail-closed: the scope must exist in the caller's
 * tenant (runtime or historic engine row); every row lookup is
 * tenant-scoped so another tenant's comment is the same 404 as a
 * missing one on every verb; only the author edits, the author or an
 * {@code admin}-group moderator soft-deletes; edits carry
 * expectedVersion and keep the replaced body in history; mentions
 * must resolve to users of the same tenant directory and notify
 * through the shared notification delivery email queue. Rich-text
 * bodies arrive as {@code bodyHtml}, are sanitized against the
 * comment allowlist before storage, and keep {@code body} as the
 * plain-text extract that mentions, search and notifications read;
 * without {@code bodyHtml} a comment stays legacy plain text.
 *
 * <p>Every successful effect (create/edit/delete/reaction/
 * attachment add+delete) writes exactly one scoped business audit
 * row through {@link AuditTrail} — the same trail work/
 * content comment events land on (TASK→task, CASE→cmmn,
 * PROCESS→bpmn) — after the mutation, so rejected, stale,
 * idempotent-repeat and cross-tenant calls write none. The detail
 * carries ids/counts only, never the comment body.
 */
@Service
public class CommentService {

    public record AttachmentView(Long id, String fileName,
                                 String contentType, long sizeBytes,
                                 String uploadedBy, String createdAt) {
    }

    public record ReactionView(String emoji, long count,
                               boolean reactedByMe) {
    }

    public record CommentView(Long id, String tenantId, String scopeType,
                              String scopeId, Long parentId, int depth,
                              String authorId, String body, String bodyHtml,
                              long version,
                              boolean deleted, boolean edited,
                              List<String> mentions,
                              List<AttachmentView> attachments,
                              List<ReactionView> reactions,
                              long replyCount, String createdAt,
                              String updatedAt, String deletedAt,
                              String deletedBy) {
    }

    public record CommentPage(String scopeType, String scopeId, long total,
                              List<CommentView> items) {
    }

    public record HistoryView(long version, String body, String bodyHtml,
                              String editedBy, String editedAt) {
    }

    public record DeleteResult(Long id, boolean deleted, long version) {
    }

    public record ReactionResult(Long commentId, String emoji,
                                 boolean reacted,
                                 List<ReactionView> reactions) {
    }

    public record ChangesView(String scopeType, String scopeId,
                              String serverTime,
                              List<CommentView> items) {
    }

    public record DownloadedAttachment(String fileName, String contentType,
                                       byte[] bytes) {
    }

    private static final Pattern MENTION_PATTERN =
            Pattern.compile("@([A-Za-z0-9_.\\-]+)");
    private static final int EMAIL_EXCERPT_LENGTH = 500;

    private final CommentRepository comments;
    private final CommentHistoryRepository history;
    private final CommentAttachmentRepository attachments;
    private final CommentReactionRepository reactions;
    private final CommentMentionRepository mentions;
    private final CommentScopeValidator scopeValidator;
    private final CommentEventHub eventHub;
    private final IdentityDirectory identityService;
    private final NotificationDelivery notificationService;
    private final AuditTrail auditService;
    private final CommentBodySanitizer bodySanitizer =
            new CommentBodySanitizer();

    public CommentService(CommentRepository comments,
                          CommentHistoryRepository history,
                          CommentAttachmentRepository attachments,
                          CommentReactionRepository reactions,
                          CommentMentionRepository mentions,
                          CommentScopeValidator scopeValidator,
                          CommentEventHub eventHub,
                          IdentityDirectory identityService,
                          NotificationDelivery notificationService,
                          AuditTrail auditService) {
        this.comments = comments;
        this.history = history;
        this.attachments = attachments;
        this.reactions = reactions;
        this.mentions = mentions;
        this.scopeValidator = scopeValidator;
        this.eventHub = eventHub;
        this.identityService = identityService;
        this.notificationService = notificationService;
        this.auditService = auditService;
    }

    // --- read -----------------------------------------------------------

    @Transactional(readOnly = true)
    public CommentPage list(Identity identity, String scopeType,
                            String scopeId, Integer limit, Integer offset) {
        String type = validScopeType(scopeType);
        String id = validScopeId(scopeId);
        scopeValidator.requireScope(identity.effectiveTenant(), type, id);
        int cappedLimit = limit == null || limit <= 0
                ? CommentConstants.DEFAULT_LIST_LIMIT
                : Math.min(limit, CommentConstants.MAX_LIST_LIMIT);
        int cappedOffset = offset == null || offset < 0 ? 0
                : Math.min(offset, CommentConstants.MAX_LIST_OFFSET);
        // PageRequest is page-based; fetch offset+limit then slice so
        // any offset works without a custom query.
        List<CommentEntity> rows = comments
                .findByTenantIdAndScopeTypeAndScopeIdOrderByIdAsc(
                        identity.effectiveTenant(), type, id,
                        PageRequest.of(0, cappedOffset + cappedLimit));
        List<CommentEntity> page = rows.stream().skip(cappedOffset)
                .limit(cappedLimit).toList();
        long total = comments.countByTenantIdAndScopeTypeAndScopeId(
                identity.effectiveTenant(), type, id);
        return new CommentPage(type, id, total,
                views(identity, page));
    }

    @Transactional(readOnly = true)
    public CommentView get(Identity identity, Long commentId) {
        return view(identity, required(identity, commentId));
    }

    /**
     * Poll fallback for clients that cannot hold an SSE stream:
     * comments of the scope created/edited/deleted after {@code since}
     * (tombstones included), oldest change first.
     */
    @Transactional(readOnly = true)
    public ChangesView changes(Identity identity, String scopeType,
                               String scopeId, Instant since,
                               Integer limit) {
        String type = validScopeType(scopeType);
        String id = validScopeId(scopeId);
        scopeValidator.requireScope(identity.effectiveTenant(), type, id);
        if (since == null) {
            throw CommentException.validation("since is required");
        }
        int capped = limit == null || limit <= 0
                ? CommentConstants.DEFAULT_LIST_LIMIT
                : Math.min(limit, CommentConstants.MAX_LIST_LIMIT);
        List<CommentEntity> rows = comments
                .findByTenantIdAndScopeTypeAndScopeIdAndUpdatedAtAfterOrderByUpdatedAtAscIdAsc(
                        identity.effectiveTenant(), type, id, since,
                        PageRequest.of(0, capped));
        return new ChangesView(type, id, Instant.now().toString(),
                views(identity, rows));
    }

    /** Edit history: author or admin only — it holds replaced bodies. */
    @Transactional(readOnly = true)
    public List<HistoryView> history(Identity identity, Long commentId) {
        CommentEntity comment = required(identity, commentId);
        requireAuthorOrAdmin(identity, comment,
                "Only the author or an admin can view edit history");
        return history.findByTenantIdAndCommentIdOrderByVersionAsc(
                        identity.effectiveTenant(), commentId).stream()
                .map(row -> new HistoryView(row.getVersion(), row.getBody(),
                        row.getBodyHtml(), row.getEditedBy(),
                        iso(row.getEditedAt())))
                .toList();
    }

    // --- write ----------------------------------------------------------

    @Transactional
    public CommentView create(Identity identity, String scopeType,
                              String scopeId, Long parentId, String body,
                              List<String> explicitMentions,
                              String bodyHtml) {
        String type = validScopeType(scopeType);
        String id = validScopeId(scopeId);
        // Scope (tenant) check before body validation, so a
        // cross-tenant scope is the same 404 whatever the body holds.
        scopeValidator.requireScope(identity.effectiveTenant(), type, id);
        ResolvedBody resolved = resolveBody(body, bodyHtml);
        String text = resolved.text();
        int depth = 0;
        if (parentId != null) {
            CommentEntity parent = required(identity, parentId);
            if (!type.equals(parent.getScopeType())
                    || !id.equals(parent.getScopeId())) {
                throw CommentException.validation(
                        "Parent comment belongs to a different scope");
            }
            depth = parent.getDepth() + 1;
            if (depth > CommentConstants.MAX_DEPTH) {
                throw CommentException.validation(
                        "Reply thread is too deep");
            }
        }
        Set<String> mentioned = resolveMentions(identity, text,
                explicitMentions);
        Instant now = Instant.now();
        CommentEntity comment = comments.save(new CommentEntity(
                identity.effectiveTenant(), type, id, parentId, depth,
                identity.userId(), text, resolved.html(), now));
        notifyMentions(identity, comment, mentioned, now);
        audit(identity, comment, CommentConstants.AUDIT_CREATE,
                "parentId=" + parentId + " depth=" + depth
                        + " mentions=" + mentioned.size()
                        + " version=" + comment.getVersion());
        CommentView view = view(identity, comment);
        eventHub.publish(identity.effectiveTenant(), type, id,
                CommentConstants.EVENT_CREATED, view);
        return view;
    }

    @Transactional
    public CommentView update(Identity identity, Long commentId,
                              String body, Long expectedVersion,
                              List<String> explicitMentions,
                              String bodyHtml) {
        CommentEntity comment = required(identity, commentId);
        if (comment.isDeleted()) {
            throw CommentException.notFound();
        }
        if (!comment.getAuthorId().equals(identity.userId())) {
            throw CommentException.forbidden(
                    "Only the comment author can edit it");
        }
        if (expectedVersion == null) {
            throw CommentException.validation(
                    "expectedVersion is required");
        }
        if (expectedVersion != comment.getVersion()) {
            throw CommentException.versionConflict();
        }
        ResolvedBody resolved = resolveBody(body, bodyHtml);
        String text = resolved.text();
        Set<String> mentioned = resolveMentions(identity, text,
                explicitMentions);
        Instant now = Instant.now();
        history.save(new CommentHistoryEntity(identity.effectiveTenant(),
                comment.getId(), comment.getVersion(), comment.getBody(),
                comment.getBodyHtml(), identity.userId(), now));
        long previousVersion = comment.getVersion();
        comment.edit(text, resolved.html(), now);
        comments.save(comment);
        syncMentions(identity, comment, mentioned, now);
        audit(identity, comment, CommentConstants.AUDIT_EDIT,
                "version=" + previousVersion + "->" + comment.getVersion()
                        + " mentions=" + mentioned.size());
        CommentView view = view(identity, comment);
        eventHub.publish(identity.effectiveTenant(), comment.getScopeType(),
                comment.getScopeId(), CommentConstants.EVENT_UPDATED, view);
        return view;
    }

    @Transactional
    public DeleteResult delete(Identity identity, Long commentId,
                               Long expectedVersion) {
        CommentEntity comment = required(identity, commentId);
        requireAuthorOrAdmin(identity, comment,
                "Only the author or an admin can delete this comment");
        if (comment.isDeleted()) {
            return new DeleteResult(comment.getId(), true,
                    comment.getVersion());
        }
        if (expectedVersion != null
                && expectedVersion != comment.getVersion()) {
            throw CommentException.versionConflict();
        }
        comment.softDelete(identity.userId(), Instant.now());
        comments.save(comment);
        // Only the transitioning delete audits; the idempotent
        // repeat above returns before any effect (or audit row).
        audit(identity, comment, CommentConstants.AUDIT_DELETE,
                "authorId=" + comment.getAuthorId()
                        + " version=" + comment.getVersion());
        CommentView view = view(identity, comment);
        eventHub.publish(identity.effectiveTenant(), comment.getScopeType(),
                comment.getScopeId(), CommentConstants.EVENT_DELETED, view);
        return new DeleteResult(comment.getId(), true,
                comment.getVersion());
    }

    // --- attachments ------------------------------------------------------

    @Transactional
    public AttachmentView addAttachment(Identity identity, Long commentId,
                                        String originalFileName,
                                        byte[] bytes) {
        CommentEntity comment = required(identity, commentId);
        if (comment.isDeleted()) {
            throw CommentException.notFound();
        }
        if (!comment.getAuthorId().equals(identity.userId())) {
            throw CommentException.forbidden(
                    "Only the comment author can attach files");
        }
        String fileName = sanitizedFileName(originalFileName);
        String contentType = attachmentContentType(fileName);
        if (bytes == null || bytes.length == 0) {
            throw attachmentRejected("Attachment is empty");
        }
        if (bytes.length > CommentConstants.MAX_ATTACHMENT_BYTES) {
            throw attachmentRejected("Attachment exceeds the size limit");
        }
        long existing = attachments
                .countByTenantIdAndCommentIdAndDeletedFalse(
                        identity.effectiveTenant(), commentId);
        if (existing >= CommentConstants.MAX_ATTACHMENTS_PER_COMMENT) {
            throw attachmentRejected(
                    "Too many attachments on this comment");
        }
        CommentAttachmentEntity saved = attachments.save(
                new CommentAttachmentEntity(identity.effectiveTenant(),
                        commentId, fileName, contentType, bytes,
                        identity.userId(), Instant.now()));
        audit(identity, comment, CommentConstants.AUDIT_ATTACHMENT_ADD,
                "attachmentId=" + saved.getId() + " fileName=" + fileName
                        + " contentType=" + contentType
                        + " sizeBytes=" + bytes.length);
        eventHub.publish(identity.effectiveTenant(), comment.getScopeType(),
                comment.getScopeId(), CommentConstants.EVENT_UPDATED,
                view(identity, comment));
        return attachmentView(saved);
    }

    @Transactional(readOnly = true)
    public List<AttachmentView> listAttachments(Identity identity,
                                                Long commentId) {
        required(identity, commentId);
        return attachments
                .findByTenantIdAndCommentIdAndDeletedFalseOrderByIdAsc(
                        identity.effectiveTenant(), commentId).stream()
                .map(CommentService::attachmentView).toList();
    }

    @Transactional(readOnly = true)
    public DownloadedAttachment downloadAttachment(Identity identity,
                                                   Long commentId,
                                                   Long attachmentId) {
        required(identity, commentId);
        CommentAttachmentEntity attachment = requiredAttachment(identity,
                commentId, attachmentId);
        return new DownloadedAttachment(attachment.getFileName(),
                attachment.getContentType(), attachment.getContent());
    }

    @Transactional
    public DeleteResult deleteAttachment(Identity identity, Long commentId,
                                         Long attachmentId) {
        CommentEntity comment = required(identity, commentId);
        requireAuthorOrAdmin(identity, comment,
                "Only the author or an admin can delete attachments");
        CommentAttachmentEntity attachment = requiredAttachment(identity,
                commentId, attachmentId);
        attachment.softDelete();
        attachments.save(attachment);
        audit(identity, comment,
                CommentConstants.AUDIT_ATTACHMENT_DELETE,
                "attachmentId=" + attachment.getId()
                        + " fileName=" + attachment.getFileName());
        eventHub.publish(identity.effectiveTenant(), comment.getScopeType(),
                comment.getScopeId(), CommentConstants.EVENT_UPDATED,
                view(identity, comment));
        return new DeleteResult(attachmentId, true, comment.getVersion());
    }

    // --- reactions --------------------------------------------------------

    @Transactional
    public ReactionResult toggleReaction(Identity identity, Long commentId,
                                         String emoji) {
        CommentEntity comment = required(identity, commentId);
        if (comment.isDeleted()) {
            throw CommentException.notFound();
        }
        if (emoji == null
                || !CommentConstants.ALLOWED_EMOJIS.contains(emoji)) {
            throw CommentException.validation("Reaction is not allowed");
        }
        var existing = reactions
                .findByTenantIdAndCommentIdAndUserIdAndEmoji(
                        identity.effectiveTenant(), commentId,
                        identity.userId(), emoji);
        boolean reacted;
        if (existing.isPresent()) {
            reactions.delete(existing.get());
            reacted = false;
        } else {
            reactions.save(new CommentReactionEntity(
                    identity.effectiveTenant(), commentId,
                    identity.userId(), emoji, Instant.now()));
            reacted = true;
        }
        audit(identity, comment,
                reacted ? CommentConstants.AUDIT_REACTION_ADD
                        : CommentConstants.AUDIT_REACTION_REMOVE,
                "emoji=" + emoji);
        ReactionResult result = new ReactionResult(commentId, emoji, reacted,
                reactionViews(identity, List.of(commentId))
                        .getOrDefault(commentId, List.of()));
        eventHub.publish(identity.effectiveTenant(), comment.getScopeType(),
                comment.getScopeId(), CommentConstants.EVENT_REACTION,
                result);
        return result;
    }

    // --- audit -------------------------------------------------------------

    /**
     * One scoped business audit row per successful effect, on the
     * owning instance's trail (TASK→task with itself as sub-scope,
     * CASE→cmmn, PROCESS→bpmn, as work/content do). Called only
     * after the mutation succeeded, so validation, permission,
     * stale-version and cross-tenant rejections — which throw
     * before any mutation — never write a row. Detail is ids and
     * counts only; the body stays in the comment/history tables.
     * Audit write failures are logged inside AuditTrail
     * and never break the comment action (platform convention).
     */
    private void audit(Identity identity, CommentEntity comment,
                       String verb, String detail) {
        String auditScope = switch (comment.getScopeType()) {
            case CommentConstants.SCOPE_TASK -> AuditDefaults.SCOPE_TASK;
            case CommentConstants.SCOPE_CASE -> AuditDefaults.SCOPE_CMMN;
            case CommentConstants.SCOPE_PROCESS ->
                    AuditDefaults.SCOPE_BPMN;
            default -> comment.getScopeType().toLowerCase(Locale.ROOT);
        };
        String subScopeId = CommentConstants.SCOPE_TASK.equals(
                comment.getScopeType()) ? comment.getScopeId() : null;
        auditService.record(AuditTrail.AuditEvent.user(
                identity.effectiveTenant(), AuditDefaults.BUSINESS,
                CommentConstants.AUDIT_TYPE + "." + verb,
                identity.userId(), CommentConstants.AUDIT_RESOURCE,
                String.valueOf(comment.getId()), AuditDefaults.SUCCESS,
                detail)
                .withScope(auditScope, comment.getScopeId(), subScopeId,
                        CommentConstants.AUDIT_TYPE, verb));
    }

    // --- mentions + notification -----------------------------------------

    /**
     * Union of @userId tokens in the body and the explicit list, minus
     * the author. Every mentioned user must exist in the caller's
     * tenant directory — mentioning another tenant's user (or a
     * nonexistent one) is rejected, never silently dropped.
     */
    private Set<String> resolveMentions(Identity identity, String body,
                                        List<String> explicitMentions) {
        Set<String> mentioned = new LinkedHashSet<>();
        MENTION_PATTERN.matcher(body).results()
                .forEach(match -> mentioned.add(match.group(1)));
        if (explicitMentions != null) {
            for (String userId : explicitMentions) {
                if (userId != null && !userId.isBlank()) {
                    mentioned.add(userId.trim());
                }
            }
        }
        mentioned.remove(identity.userId());
        if (mentioned.size() > CommentConstants.MAX_MENTIONS) {
            throw CommentException.validation("Too many mentions");
        }
        if (!mentioned.isEmpty()) {
            Set<String> directory = tenantDirectory(identity).keySet();
            for (String userId : mentioned) {
                if (!directory.contains(userId)) {
                    throw new CommentException(
                            ErrorCodes.MENTION_NOT_IN_TENANT, 400,
                            "A mentioned user is not in this tenant");
                }
            }
        }
        return mentioned;
    }

    /** userId -> email (nullable) for the caller's tenant directory. */
    private Map<String, String> tenantDirectory(Identity identity) {
        Map<String, String> directory = new LinkedHashMap<>();
        Object items = identityService.users(identity.effectiveTenant())
                .get("items");
        if (items instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> user
                        && user.get("id") instanceof String id) {
                    Object email = user.get("email");
                    directory.put(id,
                            email instanceof String text
                                    && !text.isBlank() ? text : null);
                }
            }
        }
        return directory;
    }

    /** On edit: drop removed mentions, notify only newly added ones. */
    private void syncMentions(Identity identity, CommentEntity comment,
                              Set<String> mentioned, Instant now) {
        List<CommentMentionEntity> existing = mentions
                .findByTenantIdAndCommentIdOrderByIdAsc(
                        identity.effectiveTenant(), comment.getId());
        Set<String> existingIds = existing.stream()
                .map(CommentMentionEntity::getMentionedUserId)
                .collect(Collectors.toSet());
        existing.stream()
                .filter(row -> !mentioned.contains(
                        row.getMentionedUserId()))
                .forEach(mentions::delete);
        Set<String> added = new LinkedHashSet<>(mentioned);
        added.removeAll(existingIds);
        notifyMentions(identity, comment, added, now);
    }

    /**
     * Records the mention and enqueues the notification email through
     * the shared notification delivery. A user without an email still
     * gets a mention row (NO_EMAIL) — the durable intent an in-app
     * inbox can surface once real auth lands.
     */
    private void notifyMentions(Identity identity, CommentEntity comment,
                                Set<String> mentioned, Instant now) {
        if (mentioned.isEmpty()) {
            return;
        }
        Map<String, String> directory = tenantDirectory(identity);
        for (String userId : mentioned) {
            String email = directory.get(userId);
            String status = CommentConstants.NOTIFY_NO_EMAIL;
            Long emailQueueId = null;
            if (email != null) {
                var queued = notificationService.enqueueRendered(
                        identity.effectiveTenant(), List.of(email),
                        List.of(), mentionSubject(identity),
                        mentionBody(identity, comment), null,
                        CommentConstants.NOTIFICATION_SOURCE,
                        CommentConstants.SCOPE_CASE.equals(
                                comment.getScopeType())
                                ? comment.getScopeId() : null,
                        CommentConstants.SCOPE_PROCESS.equals(
                                comment.getScopeType())
                                ? comment.getScopeId() : null,
                        null, null,
                        CommentConstants.SCOPE_TASK.equals(
                                comment.getScopeType())
                                ? comment.getScopeId() : null);
                emailQueueId = queued.queueId();
                status = switch (queued.status()) {
                    case SENT -> CommentConstants.NOTIFY_SENT;
                    case QUEUED_NOT_CONFIGURED ->
                            CommentConstants.NOTIFY_QUEUED;
                    case FAILED -> CommentConstants.NOTIFY_FAILED;
                };
            }
            mentions.save(new CommentMentionEntity(
                    identity.effectiveTenant(), comment.getId(), userId,
                    identity.userId(), status, emailQueueId, now));
        }
    }

    private String mentionSubject(Identity identity) {
        return identity.userId() + " đã nhắc tên bạn trong một bình luận";
    }

    private String mentionBody(Identity identity, CommentEntity comment) {
        String body = comment.getBody();
        String excerpt = body.length() <= EMAIL_EXCERPT_LENGTH ? body
                : body.substring(0, EMAIL_EXCERPT_LENGTH) + "…";
        return identity.userId() + " đã nhắc tên bạn trong bình luận ("
                + comment.getScopeType() + "):\n\n" + excerpt;
    }

    // --- views ------------------------------------------------------------

    private CommentView view(Identity identity, CommentEntity comment) {
        return views(identity, List.of(comment)).get(0);
    }

    private List<CommentView> views(Identity identity,
                                    List<CommentEntity> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        String tenant = identity.effectiveTenant();
        List<Long> ids = rows.stream().map(CommentEntity::getId).toList();
        Map<Long, List<String>> mentionsByComment = mentions
                .findByTenantIdAndCommentIdInOrderByIdAsc(tenant, ids)
                .stream().collect(Collectors.groupingBy(
                        CommentMentionEntity::getCommentId,
                        Collectors.mapping(
                                CommentMentionEntity::getMentionedUserId,
                                Collectors.toList())));
        Map<Long, List<AttachmentView>> attachmentsByComment = attachments
                .findByTenantIdAndCommentIdInAndDeletedFalseOrderByIdAsc(
                        tenant, ids).stream()
                .collect(Collectors.groupingBy(
                        CommentAttachmentEntity::getCommentId,
                        Collectors.mapping(
                                CommentService::attachmentView,
                                Collectors.toList())));
        Map<Long, List<ReactionView>> reactionsByComment =
                reactionViews(identity, ids);
        Map<Long, Long> replyCounts = comments
                .findByTenantIdAndParentIdIn(tenant, ids).stream()
                .collect(Collectors.groupingBy(CommentEntity::getParentId,
                        Collectors.counting()));
        return rows.stream().map(comment -> new CommentView(
                comment.getId(), comment.getTenantId(),
                comment.getScopeType(), comment.getScopeId(),
                comment.getParentId(), comment.getDepth(),
                comment.getAuthorId(),
                comment.isDeleted() ? null : comment.getBody(),
                comment.isDeleted() ? null : comment.getBodyHtml(),
                comment.getVersion(), comment.isDeleted(),
                comment.getVersion() > 1 && !comment.isDeleted(),
                comment.isDeleted() ? List.of()
                        : mentionsByComment.getOrDefault(comment.getId(),
                                List.of()),
                comment.isDeleted() ? List.of()
                        : attachmentsByComment.getOrDefault(comment.getId(),
                                List.of()),
                reactionsByComment.getOrDefault(comment.getId(), List.of()),
                replyCounts.getOrDefault(comment.getId(), 0L),
                iso(comment.getCreatedAt()), iso(comment.getUpdatedAt()),
                iso(comment.getDeletedAt()), comment.getDeletedBy()))
                .toList();
    }

    private Map<Long, List<ReactionView>> reactionViews(
            Identity identity, Collection<Long> commentIds) {
        Map<Long, Map<String, List<CommentReactionEntity>>> grouped =
                reactions.findByTenantIdAndCommentIdInOrderByIdAsc(
                                identity.effectiveTenant(), commentIds)
                        .stream().collect(Collectors.groupingBy(
                                CommentReactionEntity::getCommentId,
                                Collectors.groupingBy(
                                        CommentReactionEntity::getEmoji)));
        Map<Long, List<ReactionView>> result = new LinkedHashMap<>();
        grouped.forEach((commentId, byEmoji) -> {
            List<ReactionView> views = new ArrayList<>();
            byEmoji.forEach((emoji, rows) -> views.add(new ReactionView(
                    emoji, rows.size(), rows.stream().anyMatch(row ->
                            row.getUserId().equals(identity.userId())))));
            views.sort(Comparator.comparing(ReactionView::emoji));
            result.put(commentId, views);
        });
        return result;
    }

    private static AttachmentView attachmentView(
            CommentAttachmentEntity attachment) {
        return new AttachmentView(attachment.getId(),
                attachment.getFileName(), attachment.getContentType(),
                attachment.getSizeBytes(), attachment.getUploadedBy(),
                iso(attachment.getCreatedAt()));
    }

    // --- validation helpers ----------------------------------------------

    private CommentEntity required(Identity identity, Long commentId) {
        if (commentId == null) {
            throw CommentException.notFound();
        }
        return comments.findByIdAndTenantId(commentId,
                        identity.effectiveTenant())
                .orElseThrow(CommentException::notFound);
    }

    private CommentAttachmentEntity requiredAttachment(Identity identity,
                                                       Long commentId,
                                                       Long attachmentId) {
        if (attachmentId == null) {
            throw attachmentNotFound();
        }
        CommentAttachmentEntity attachment = attachments
                .findByIdAndTenantIdAndCommentId(attachmentId,
                        identity.effectiveTenant(), commentId)
                .orElseThrow(CommentService::attachmentNotFound);
        if (attachment.isDeleted()) {
            throw attachmentNotFound();
        }
        return attachment;
    }

    private static CommentException attachmentNotFound() {
        return new CommentException(ErrorCodes.ATTACHMENT_NOT_FOUND, 404,
                "Attachment not found");
    }

    private static CommentException attachmentRejected(String message) {
        return new CommentException(ErrorCodes.ATTACHMENT_REJECTED, 400,
                message);
    }

    private void requireAuthorOrAdmin(Identity identity,
                                      CommentEntity comment,
                                      String message) {
        if (!comment.getAuthorId().equals(identity.userId())
                && !identity.isAdmin()) {
            throw CommentException.forbidden(message);
        }
    }

    private String validScopeType(String scopeType) {
        String type = scopeType == null ? ""
                : scopeType.trim().toUpperCase(Locale.ROOT);
        if (!CommentConstants.SCOPE_TYPES.contains(type)) {
            throw CommentException.validation(
                    "scopeType must be TASK, CASE or PROCESS");
        }
        return type;
    }

    private String validScopeId(String scopeId) {
        if (scopeId == null || scopeId.isBlank()
                || scopeId.trim().length()
                        > CommentConstants.MAX_SCOPE_ID_LENGTH) {
            throw CommentException.validation("scopeId is required");
        }
        return scopeId.trim();
    }

    /** Plain text always present; html only for rich-text comments. */
    private record ResolvedBody(String text, String html) {
    }

    /**
     * Rich text wins when {@code bodyHtml} is present: it is sanitized
     * server-side and the plain-text extract becomes {@code body}, so
     * mention parsing, search and notification excerpts never see
     * markup (an @userId inside an href is not a mention). Without
     * {@code bodyHtml} the legacy plain-text path is unchanged and no
     * HTML is stored.
     */
    private ResolvedBody resolveBody(String body, String bodyHtml) {
        if (bodyHtml == null) {
            return new ResolvedBody(validBody(body), null);
        }
        if (bodyHtml.length()
                > CommentConstants.MAX_RAW_BODY_HTML_LENGTH) {
            throw CommentException.validation("Comment body is too long");
        }
        CommentBodySanitizer.SanitizedBody sanitized =
                bodySanitizer.sanitize(bodyHtml);
        if (sanitized.text().isBlank()) {
            throw CommentException.validation("Comment body is required");
        }
        if (sanitized.text().length()
                > CommentConstants.MAX_BODY_LENGTH
                || sanitized.html().length()
                        > CommentConstants.MAX_BODY_HTML_LENGTH) {
            throw CommentException.validation("Comment body is too long");
        }
        return new ResolvedBody(sanitized.text(), sanitized.html());
    }

    private String validBody(String body) {
        if (body == null || body.isBlank()) {
            throw CommentException.validation("Comment body is required");
        }
        String text = body.trim();
        if (text.length() > CommentConstants.MAX_BODY_LENGTH) {
            throw CommentException.validation("Comment body is too long");
        }
        return text;
    }

    /**
     * Display name only: strip any directory part (both separators),
     * control characters and leading dots, cap the length. The result
     * is never used as a filesystem path.
     */
    static String sanitizedFileName(String originalFileName) {
        if (originalFileName == null || originalFileName.isBlank()) {
            throw attachmentRejected("Attachment file name is required");
        }
        String name = originalFileName.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);
        name = name.replaceAll("[\\p{Cntrl}]", "").trim();
        while (name.startsWith(".")) {
            name = name.substring(1);
        }
        if (name.isBlank()) {
            throw attachmentRejected("Attachment file name is required");
        }
        if (name.length() > CommentConstants.MAX_FILE_NAME_LENGTH) {
            int dot = name.lastIndexOf('.');
            String extension = dot > 0 ? name.substring(dot) : "";
            name = name.substring(0, CommentConstants.MAX_FILE_NAME_LENGTH
                    - extension.length()) + extension;
        }
        return name;
    }

    private String attachmentContentType(String fileName) {
        int dot = fileName.lastIndexOf('.');
        String extension = dot < 0 ? ""
                : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        String contentType = CommentConstants.ATTACHMENT_TYPES.get(extension);
        if (contentType == null) {
            throw attachmentRejected("Attachment type is not allowed");
        }
        return contentType;
    }

    private static String iso(Instant instant) {
        return instant == null ? null : instant.toString();
    }
}
