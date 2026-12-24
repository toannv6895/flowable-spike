package com.example.spike.comments.api;

import java.util.List;

/**
 * POST /api/comments body. {@code mentions} is the explicit mention
 * list; @userId tokens in the comment text are merged with it.
 *
 * <p>Rich text: when {@code bodyHtml} is present (even empty) it is
 * the source of truth — the server sanitizes it against the comment
 * allowlist and derives {@code body} as its plain-text extract, so a
 * {@code body} sent alongside is ignored. Without {@code bodyHtml}
 * the legacy plain-text {@code body} is stored as before and the
 * response {@code bodyHtml} is null.
 */
public record CreateCommentRequest(String scopeType, String scopeId,
                                   Long parentId, String body,
                                   List<String> mentions,
                                   String bodyHtml) {
}
