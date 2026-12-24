package com.example.spike.comments.http;

import com.example.spike.comments.api.ApiPaths;
import com.example.spike.comments.api.CreateCommentRequest;
import com.example.spike.comments.api.ReactionRequest;
import com.example.spike.comments.api.UpdateCommentRequest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

import com.example.spike.comments.application.CommentAccessControl;
import com.example.spike.comments.application.CommentAccessControl.Identity;
import com.example.spike.comments.application.CommentEventHub;
import com.example.spike.comments.application.CommentScopeValidator;
import com.example.spike.comments.application.CommentService;
import com.example.spike.comments.api.CommentConstants;
import com.example.spike.comments.api.CommentException;
import com.example.spike.kernel.http.ApiHeaders;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Collaborative comments API: threads on TASK / CASE / PROCESS
 * scopes, edit history, mentions, attachments, reactions and a
 * per-scope SSE stream. Identity comes from the same
 * X-User/X-Tenant/X-Groups headers as the other modules and is
 * required (401 without X-User) until real auth is integrated.
 * Note for the frontend: browser EventSource cannot set headers, so
 * consume /events with a fetch-based SSE client that sends them.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class CommentController {

    private final CommentService commentService;
    private final CommentAccessControl accessControl;
    private final CommentScopeValidator scopeValidator;
    private final CommentEventHub eventHub;

    public CommentController(CommentService commentService,
                             CommentAccessControl accessControl,
                             CommentScopeValidator scopeValidator,
                             CommentEventHub eventHub) {
        this.commentService = commentService;
        this.accessControl = accessControl;
        this.scopeValidator = scopeValidator;
        this.eventHub = eventHub;
    }

    @GetMapping
    public CommentService.CommentPage list(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestParam String scopeType,
            @RequestParam String scopeId,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) Integer offset) {
        return commentService.list(identity(user, tenant, groups),
                scopeType, scopeId, limit, offset);
    }

    @PostMapping
    public ResponseEntity<CommentService.CommentView> create(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) CreateCommentRequest request) {
        CommentService.CommentView view = commentService.create(
                identity(user, tenant, groups),
                request == null ? null : request.scopeType(),
                request == null ? null : request.scopeId(),
                request == null ? null : request.parentId(),
                request == null ? null : request.body(),
                request == null ? null : request.mentions(),
                request == null ? null : request.bodyHtml());
        return ResponseEntity.status(HttpStatus.CREATED).body(view);
    }

    @GetMapping(ApiPaths.COMMENT)
    public CommentService.CommentView get(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable Long commentId) {
        return commentService.get(identity(user, tenant, groups), commentId);
    }

    @PatchMapping(ApiPaths.COMMENT)
    public CommentService.CommentView update(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable Long commentId,
            @RequestBody(required = false) UpdateCommentRequest request) {
        return commentService.update(identity(user, tenant, groups),
                commentId,
                request == null ? null : request.body(),
                request == null ? null : request.expectedVersion(),
                request == null ? null : request.mentions(),
                request == null ? null : request.bodyHtml());
    }

    @DeleteMapping(ApiPaths.COMMENT)
    public CommentService.DeleteResult delete(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable Long commentId,
            @RequestParam(required = false) Long expectedVersion) {
        return commentService.delete(identity(user, tenant, groups),
                commentId, expectedVersion);
    }

    @GetMapping(ApiPaths.HISTORY)
    public Map<String, List<CommentService.HistoryView>> history(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable Long commentId) {
        return Map.of("items", commentService.history(
                identity(user, tenant, groups), commentId));
    }

    @PostMapping(value = ApiPaths.ATTACHMENTS,
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<CommentService.AttachmentView> addAttachment(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable Long commentId,
            @RequestParam("file") MultipartFile file) throws IOException {
        CommentService.AttachmentView view = commentService.addAttachment(
                identity(user, tenant, groups), commentId,
                file == null ? null : file.getOriginalFilename(),
                file == null ? null : file.getBytes());
        return ResponseEntity.status(HttpStatus.CREATED).body(view);
    }

    @GetMapping(ApiPaths.ATTACHMENTS)
    public Map<String, List<CommentService.AttachmentView>> attachments(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable Long commentId) {
        return Map.of("items", commentService.listAttachments(
                identity(user, tenant, groups), commentId));
    }

    @GetMapping(ApiPaths.ATTACHMENT_CONTENT)
    public ResponseEntity<byte[]> attachmentContent(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable Long commentId,
            @PathVariable Long attachmentId) {
        CommentService.DownloadedAttachment file =
                commentService.downloadAttachment(
                        identity(user, tenant, groups), commentId,
                        attachmentId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(file.contentType()));
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(file.fileName(), StandardCharsets.UTF_8).build());
        headers.set("Content-Security-Policy", "sandbox");
        headers.set("X-Content-Type-Options", "nosniff");
        return ResponseEntity.ok().headers(headers).body(file.bytes());
    }

    @DeleteMapping(ApiPaths.ATTACHMENT)
    public CommentService.DeleteResult deleteAttachment(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable Long commentId,
            @PathVariable Long attachmentId) {
        return commentService.deleteAttachment(
                identity(user, tenant, groups), commentId, attachmentId);
    }

    @PostMapping(ApiPaths.REACTIONS)
    public CommentService.ReactionResult toggleReaction(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable Long commentId,
            @RequestBody(required = false) ReactionRequest request) {
        return commentService.toggleReaction(
                identity(user, tenant, groups), commentId,
                request == null ? null : request.emoji());
    }

    /**
     * SSE stream for one scope. Authenticated and tenant/scope-checked
     * before subscribing; events: comment.ready, comment.created,
     * comment.updated, comment.deleted, comment.reaction.
     */
    @GetMapping(value = ApiPaths.EVENTS,
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestParam String scopeType,
            @RequestParam String scopeId) {
        Identity identity = identity(user, tenant, groups);
        String type = scopeType == null ? ""
                : scopeType.trim().toUpperCase(java.util.Locale.ROOT);
        if (!CommentConstants.SCOPE_TYPES.contains(type)
                || scopeId == null || scopeId.isBlank()) {
            throw CommentException.validation(
                    "scopeType and scopeId are required");
        }
        scopeValidator.requireScope(identity.effectiveTenant(), type,
                scopeId.trim());
        return eventHub.subscribe(identity.effectiveTenant(), type,
                scopeId.trim());
    }

    /** Poll fallback: changes after an ISO-8601 instant. */
    @GetMapping(ApiPaths.CHANGES)
    public CommentService.ChangesView changes(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestParam String scopeType,
            @RequestParam String scopeId,
            @RequestParam String since,
            @RequestParam(required = false) Integer limit) {
        Instant parsed;
        try {
            parsed = Instant.parse(since);
        } catch (DateTimeParseException | NullPointerException e) {
            throw CommentException.validation(
                    "since must be an ISO-8601 instant");
        }
        return commentService.changes(identity(user, tenant, groups),
                scopeType, scopeId, parsed, limit);
    }

    private Identity identity(String user, String tenant, String groups) {
        return accessControl.identity(user, tenant, groups);
    }
}
