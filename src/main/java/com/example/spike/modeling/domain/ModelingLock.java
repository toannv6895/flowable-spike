package com.example.spike.modeling.domain;

import java.time.Instant;

/**
 * API view of the edit lock on one modeling definition. When
 * {@code locked} is false there is no active lock (never taken, released,
 * or expired) and {@code owner}/{@code acquiredAt}/{@code expiresAt} are
 * null.
 */
public record ModelingLock(String type, String key, String owner,
                           Instant acquiredAt, Instant expiresAt, boolean locked) {

    public static ModelingLock unlocked(String type, String key) {
        return new ModelingLock(type, key, null, null, null, false);
    }
}
