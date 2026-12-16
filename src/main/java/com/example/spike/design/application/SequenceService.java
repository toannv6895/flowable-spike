package com.example.spike.design.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.example.spike.design.domain.DesignDefaults;
import com.example.spike.design.domain.DesignException;
import com.example.spike.design.domain.ErrorCodes;
import com.example.spike.design.infrastructure.persistence.DesignSequenceEntity;
import com.example.spike.design.infrastructure.persistence.DesignSequenceRepository;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sequence registry + runtime ordering: named, tenant-scoped counters
 * (e.g. order numbers) defined in Design and allocated at runtime.
 * {@link #next} / {@link #nextBatch} take a pessimistic write lock on
 * the sequence row inside a transaction, so concurrent callers in this
 * instance (and, on a shared database, across instances) never receive
 * duplicate values; values are strictly increasing per tenant + key
 * and gaps are possible only when a caller allocates and then fails.
 * The first allocation returns {@code startValue}. Redefining a
 * sequence does not move the counter unless the body carries
 * {@code currentValue} or {@code reset:true} (explicit reset).
 */
@Service
public class SequenceService {

    public static final int MAX_BATCH = 1000;

    public record Sequence(String key, String tenantId, String name,
                           long startValue, long incrementBy,
                           long currentValue, int version,
                           String updatedAt) {
    }

    public record Allocation(String key, String tenantId, long value,
                             List<Long> values, long nextValue,
                             long incrementBy) {
    }

    private final DesignSequenceRepository sequences;

    public SequenceService(DesignSequenceRepository sequences) {
        this.sequences = sequences;
    }

    public List<Sequence> list(String tenantId) {
        return sequences.findByTenantIdOrderBySequenceKeyAsc(tenant(tenantId))
                .stream().map(this::view).toList();
    }

    public Sequence getRequired(String tenantId, String key) {
        return view(require(tenant(tenantId), key));
    }

    /** Creates a sequence from {key, name?, startValue?, incrementBy?}. */
    @Transactional
    public Sequence create(String tenantId, JsonNode body) {
        String tenant = tenant(tenantId);
        String key = text(body, "key");
        requireKey(key);
        if (sequences.findByTenantIdAndSequenceKey(tenant, key).isPresent()) {
            throw new DesignException(ErrorCodes.SEQUENCE_EXISTS, 409,
                    "Sequence '" + key + "' already exists in tenant '"
                            + tenant + "'; PUT to redefine it");
        }
        long startValue = longField(body, "startValue", 1L);
        long incrementBy = incrementField(body, 1L);
        return view(sequences.save(new DesignSequenceEntity(tenant, key,
                text(body, "name"), startValue, incrementBy, Instant.now())));
    }

    /**
     * Redefines name/startValue/incrementBy (absent fields keep their
     * values). The counter only moves on explicit {@code currentValue}
     * or {@code reset:true} (back to startValue).
     */
    @Transactional
    public Sequence update(String tenantId, String key, JsonNode body) {
        requireKey(key);
        DesignSequenceEntity entity = requireLocked(tenant(tenantId), key);
        long startValue = longField(body, "startValue", entity.getStartValue());
        long incrementBy = incrementField(body, entity.getIncrementBy());
        String name = body != null && body.has("name")
                ? text(body, "name") : entity.getName();
        Long resetTo = null;
        if (body != null && body.hasNonNull("currentValue")) {
            resetTo = longField(body, "currentValue", entity.getCurrentValue());
        } else if (body != null && body.path("reset").asBoolean(false)) {
            resetTo = startValue;
        }
        entity.redefine(name, startValue, incrementBy, resetTo, Instant.now());
        return view(sequences.save(entity));
    }

    @Transactional
    public Map<String, Object> delete(String tenantId, String key) {
        DesignSequenceEntity entity = require(tenant(tenantId), key);
        sequences.delete(entity);
        return Map.of("key", key, "tenantId", entity.getTenantId(),
                "deleted", true);
    }

    /** Allocates the next single value (runtime ordering entry point). */
    @Transactional
    public Allocation next(String tenantId, String key) {
        return allocate(tenantId, key, 1);
    }

    /** Allocates {@code count} consecutive values in one locked step. */
    @Transactional
    public Allocation nextBatch(String tenantId, String key, int count) {
        if (count < 1 || count > MAX_BATCH) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Field 'count' must be between 1 and " + MAX_BATCH);
        }
        return allocate(tenantId, key, count);
    }

    private Allocation allocate(String tenantId, String key, int count) {
        String tenant = tenant(tenantId);
        DesignSequenceEntity entity = requireLocked(tenant, key);
        long first;
        try {
            first = entity.allocate(count, Instant.now());
        } catch (IllegalStateException e) {
            throw new DesignException(ErrorCodes.INVALID, 422, e.getMessage());
        }
        sequences.save(entity);
        List<Long> values = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            values.add(first + entity.getIncrementBy() * i);
        }
        return new Allocation(key, tenant, first, values,
                entity.getCurrentValue(), entity.getIncrementBy());
    }

    private DesignSequenceEntity require(String tenant, String key) {
        return sequences.findByTenantIdAndSequenceKey(tenant, key)
                .orElseThrow(() -> notFound(tenant, key));
    }

    private DesignSequenceEntity requireLocked(String tenant, String key) {
        return sequences.findForUpdate(tenant, key)
                .orElseThrow(() -> notFound(tenant, key));
    }

    private DesignException notFound(String tenant, String key) {
        return new DesignException(ErrorCodes.SEQUENCE_NOT_FOUND, 404,
                "Sequence '" + key + "' not found in tenant '" + tenant + "'");
    }

    private void requireKey(String key) {
        if (key == null || !key.matches(DesignDefaults.KEY_PATTERN)) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Field 'key' is required and must match "
                            + DesignDefaults.KEY_PATTERN);
        }
    }

    private long incrementField(JsonNode body, long fallback) {
        long incrementBy = longField(body, "incrementBy", fallback);
        if (incrementBy <= 0) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Field 'incrementBy' must be positive");
        }
        return incrementBy;
    }

    private long longField(JsonNode body, String field, long fallback) {
        if (body == null || !body.hasNonNull(field)) {
            return fallback;
        }
        JsonNode node = body.get(field);
        if (!node.isNumber()) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Field '" + field + "' must be a number");
        }
        return node.asLong();
    }

    private String text(JsonNode body, String field) {
        if (body == null || !body.hasNonNull(field)
                || !body.get(field).isString()) {
            return null;
        }
        String value = body.get(field).asText().trim();
        return value.isEmpty() ? null : value;
    }

    private Sequence view(DesignSequenceEntity e) {
        return new Sequence(e.getSequenceKey(), e.getTenantId(), e.getName(),
                e.getStartValue(), e.getIncrementBy(), e.getCurrentValue(),
                e.getVersion(), e.getUpdatedAt().toString());
    }

    private String tenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? DesignDefaults.DEFAULT_TENANT : tenantId;
    }
}
