package com.example.spike.engineshared.api;

import java.time.Instant;

/**
 * API view of the edit lock on one engine definition (step 7c2,
 * contract freeze). Home is {@code engineshared.api}; step 7d
 * moves this vocabulary to {@code engineshared.api} unchanged. When
 * {@code locked} is false there is no active lock (never taken,
 * released, or expired) and {@code owner}/{@code acquiredAt}/
 * {@code expiresAt} are null. Same components, in the same order,
 * as the former {@code modeling.domain.EngineLock}.
 */
public record EngineLock(String type, String key, String owner,
                         Instant acquiredAt, Instant expiresAt,
                         boolean locked) {

    public static EngineLock unlocked(String type, String key) {
        return new EngineLock(type, key, null, null, null, false);
    }
}
