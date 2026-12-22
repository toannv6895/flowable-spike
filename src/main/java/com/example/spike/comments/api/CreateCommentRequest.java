package com.example.spike.comments.api;

import java.util.List;

/**
 * POST /api/comments body. {@code mentions} is the explicit mention
 * list; @userId tokens in {@code body} are merged with it.
 */
public record CreateCommentRequest(String scopeType, String scopeId,
                                   Long parentId, String body,
                                   List<String> mentions) {
}
