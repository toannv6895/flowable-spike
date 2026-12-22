package com.example.spike.comments.api;

import java.util.List;

/**
 * PATCH /api/comments/{id} body. {@code expectedVersion} is required:
 * it must equal the version the client last saw, or the edit is a
 * 409 instead of a silent overwrite.
 */
public record UpdateCommentRequest(String body, Long expectedVersion,
                                   List<String> mentions) {
}
