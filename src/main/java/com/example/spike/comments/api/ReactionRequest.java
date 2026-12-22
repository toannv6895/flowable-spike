package com.example.spike.comments.api;

/** POST /api/comments/{id}/reactions body: toggle this emoji. */
public record ReactionRequest(String emoji) {
}
