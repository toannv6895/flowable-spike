package com.example.spike.engineshared.api;

/**
 * Edit locks of the engine-definition store (step 7c2, contract
 * freeze). Home is {@code engineshared.api}; step 7d moves
 * this contract to {@code engineshared.api} unchanged. Consumer is
 * the design HTTP controller only; the save guard
 * ({@code assertSaveAllowed}) stays on the contract as frozen even
 * though the definition store also calls it internally.
 *
 * <p>Semantics delegate verbatim to the lock service: 5-minute TTL,
 * same-owner acquire refreshes, another owner's unexpired lock is
 * 409, expired locks read as absent, release is owner-only and
 * idempotent when unlocked, a missing user acts as {@code system},
 * and exception type/status/error code/message are unchanged.
 */
public interface EngineDefinitionLocks {

    EngineLock acquire(String tenantId, String user, String type,
                       String key);

    EngineLock release(String tenantId, String user, String type,
                       String key);

    EngineLock status(String tenantId, String type, String key);

    /** Save guard: another owner's unexpired lock blocks with 409. */
    void assertSaveAllowed(String tenantId, String user, String type,
                           String key);
}
