package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.EngineDefinitionLocks;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import com.example.spike.engineshared.api.ErrorCodes;
import com.example.spike.engineshared.api.EngineDefaults;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.EngineLock;
import com.example.spike.engineshared.api.EngineModelTypes;
import com.example.spike.engineshared.infrastructure.persistence.ModelingLockEntity;
import com.example.spike.engineshared.infrastructure.persistence.ModelingLockRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Edit locks for modeling definitions: one lock per tenant/type/key with a
 * 5-minute TTL. Acquiring as the current owner refreshes the TTL; another
 * owner's unexpired lock conflicts with 409 {@code MODELING_LOCKED}.
 * Expired locks are treated as absent and cleaned up on read. A missing
 * user (no X-User header) acts as {@code system}. Locking a key that has
 * no saved definition yet is allowed (editor opened before first save).
 */
@Service
public class ModelingLockService implements EngineDefinitionLocks {

    static final Duration LOCK_TTL = Duration.ofMinutes(5);

    private final ModelingLockRepository repository;
    private final TransactionTemplate transactionTemplate;

    public ModelingLockService(ModelingLockRepository repository,
                               PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /**
     * Acquires or refreshes the lock for {@code user}; 409 if another owner
     * holds it. The editor's StrictMode double-mount fires two acquires at
     * once: the loser of the insert race retries in a fresh transaction and
     * then sees the winner's row (refresh for the same owner, 409 for
     * another) instead of surfacing a 500 unique-index violation.
     */
    public EngineLock acquire(String tenantId, String user, String type, String key) {
        try {
            return transactionTemplate.execute(
                    status -> acquireInTransaction(tenantId, user, type, key));
        } catch (DataIntegrityViolationException race) {
            return transactionTemplate.execute(
                    status -> acquireInTransaction(tenantId, user, type, key));
        }
    }

    private synchronized EngineLock acquireInTransaction(
            String tenantId, String user, String type, String key) {
        requireSupportedType(type);
        String owner = effectiveUser(user);
        Instant now = Instant.now();
        Optional<ModelingLockEntity> existing = find(tenantId, type, key);
        if (existing.isPresent()) {
            ModelingLockEntity lock = existing.get();
            if (!lock.isExpired(now) && !lock.getOwner().equals(owner)) {
                throw locked(type, key, lock);
            }
            lock.acquire(owner, now, now.plus(LOCK_TTL));
            return view(repository.save(lock));
        }
        return view(repository.save(new ModelingLockEntity(
                tenantId, type, key, owner, now, now.plus(LOCK_TTL))));
    }

    /**
     * Releases the lock; only the owner may do so (another owner gets 409).
     * No lock (or an expired one) is an idempotent success: locked=false.
     */
    @Transactional
    public synchronized EngineLock release(String tenantId, String user, String type, String key) {
        requireSupportedType(type);
        String owner = effectiveUser(user);
        Optional<ModelingLockEntity> existing = find(tenantId, type, key);
        if (existing.isEmpty()) {
            return EngineLock.unlocked(type, key);
        }
        ModelingLockEntity lock = existing.get();
        if (lock.isExpired(Instant.now())) {
            repository.delete(lock);
            return EngineLock.unlocked(type, key);
        }
        if (!lock.getOwner().equals(owner)) {
            throw locked(type, key, lock);
        }
        repository.delete(lock);
        return EngineLock.unlocked(type, key);
    }

    /** Current lock state; an expired lock reads as unlocked and is removed. */
    @Transactional
    public synchronized EngineLock status(String tenantId, String type, String key) {
        requireSupportedType(type);
        Optional<ModelingLockEntity> existing = find(tenantId, type, key);
        if (existing.isEmpty()) {
            return EngineLock.unlocked(type, key);
        }
        ModelingLockEntity lock = existing.get();
        if (lock.isExpired(Instant.now())) {
            repository.delete(lock);
            return EngineLock.unlocked(type, key);
        }
        return view(lock);
    }

    /**
     * Save guard: an unexpired lock held by someone other than {@code user}
     * blocks the save with 409 {@code MODELING_LOCKED}.
     */
    @Transactional
    public void assertSaveAllowed(String tenantId, String user, String type, String key) {
        String owner = effectiveUser(user);
        Optional<ModelingLockEntity> existing = find(tenantId, type, key);
        if (existing.isEmpty()) {
            return;
        }
        ModelingLockEntity lock = existing.get();
        if (lock.isExpired(Instant.now())) {
            repository.delete(lock);
            return;
        }
        if (!lock.getOwner().equals(owner)) {
            throw locked(type, key, lock);
        }
    }

    private Optional<ModelingLockEntity> find(String tenantId, String type, String key) {
        return repository.findByTenantIdAndModelTypeAndDefinitionKey(tenantId, type, key);
    }

    private EngineException locked(String type, String key, ModelingLockEntity lock) {
        return new EngineException(ErrorCodes.LOCKED, 409,
                "Definition " + type + " '" + key + "' is locked by '" + lock.getOwner()
                        + "' until " + lock.getExpiresAt());
    }

    private String effectiveUser(String user) {
        return user == null || user.isBlank() ? EngineDefaults.SYSTEM_USER : user;
    }

    private void requireSupportedType(String type) {
        if (!EngineModelTypes.isSupported(type)) {
            throw new EngineException(ErrorCodes.TYPE_UNSUPPORTED, 400,
                    "type must be one of " + EngineModelTypes.ALL);
        }
    }

    private EngineLock view(ModelingLockEntity entity) {
        return new EngineLock(entity.getModelType(), entity.getDefinitionKey(),
                entity.getOwner(), entity.getAcquiredAt(), entity.getExpiresAt(), true);
    }
}
