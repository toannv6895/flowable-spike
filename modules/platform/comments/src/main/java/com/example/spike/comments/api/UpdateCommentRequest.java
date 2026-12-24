package com.example.spike.comments.api;

import java.util.List;

/**
 * PATCH /api/comments/{id} body. {@code expectedVersion} is required:
 * it must equal the version the client last saw, or the edit is a
 * 409 instead of a silent overwrite. {@code bodyHtml} follows the
 * same contract as on create: present means rich text (sanitized
 * server-side, {@code body} derived as plain text), absent means a
 * legacy plain-text edit that clears any stored HTML.
 */
public record UpdateCommentRequest(String body, Long expectedVersion,
                                   List<String> mentions,
                                   String bodyHtml) {
}
