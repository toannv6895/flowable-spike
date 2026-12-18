package com.example.spike.design.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.example.spike.design.domain.DesignDefaults;
import com.example.spike.design.domain.DesignException;
import com.example.spike.design.domain.ErrorCodes;
import com.example.spike.design.domain.ModelTypes;
import com.example.spike.design.infrastructure.persistence.DesignSequenceEntity;
import com.example.spike.design.infrastructure.persistence.DesignSequenceRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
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
 *
 * <p>Model type {@code sequence} [observed-demo shape
 * {@code {key,name,start,increment,max,cycle,format:{digits,prefix}}}]
 * wraps this same registry: allocation returns the formatted value
 * (prefix + zero-padded digits), past {@code max} it wraps to
 * {@code start} when {@code cycle} is on and fails 422
 * {@code DESIGN_SEQUENCE_EXHAUSTED} otherwise. The legacy field names
 * ({@code startValue/incrementBy}) and the model names
 * ({@code start/increment}) are both accepted; views carry both.
 * Delete is soft and blocked (409) while a model references the key;
 * a deleted sequence allocates nothing (404) and re-creating the key
 * revives it with the counter reset. App-package snapshots carry the
 * definition only, never the counter: rollback does not rewind
 * allocated values.
 */
@Service
public class SequenceService {

    public static final int MAX_BATCH = 1000;
    public static final String SEED_KEY = "caseSequence";
    public static final String SEED_NAME = "Case Sequence";

    public record Sequence(String key, String tenantId, String name,
                           long startValue, long incrementBy,
                           long currentValue, int version,
                           String updatedAt,
                           Long maxValue, boolean cycle,
                           String formatPrefix, Integer formatDigits,
                           long start, long increment, Long max,
                           Map<String, Object> format,
                           long usageCount) {
    }

    public record Allocation(String key, String tenantId, long value,
                             List<Long> values, long nextValue,
                             long incrementBy,
                             String formattedValue,
                             List<String> formattedValues) {
    }

    private final DesignSequenceRepository sequences;
    private final ModelReferenceScanner references;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public SequenceService(DesignSequenceRepository sequences,
                           ModelReferenceScanner references) {
        this.sequences = sequences;
        this.references = references;
    }

    @Transactional
    public List<Sequence> list(String tenantId) {
        String tenant = tenant(tenantId);
        ensureSeed(tenant);
        return sequences.findByTenantIdOrderBySequenceKeyAsc(tenant)
                .stream().filter(e -> !e.isDeleted())
                .map(e -> view(tenant, e)).toList();
    }

    @Transactional
    public Sequence getRequired(String tenantId, String key) {
        String tenant = tenant(tenantId);
        ensureSeed(tenant);
        return view(tenant, require(tenant, key));
    }

    /**
     * Creates a sequence from {key, name?, startValue?|start?,
     * incrementBy?|increment?, max?|maxValue?, cycle?,
     * format:{prefix,digits}|formatPrefix/formatDigits}. Re-creating
     * a soft-deleted key revives it (counter back to start).
     */
    @Transactional
    public Sequence create(String tenantId, JsonNode body) {
        String tenant = tenant(tenantId);
        String key = text(body, "key");
        requireKey(key);
        var existing = sequences.findByTenantIdAndSequenceKey(tenant, key);
        if (existing.isPresent() && !existing.get().isDeleted()) {
            throw new DesignException(ErrorCodes.SEQUENCE_EXISTS, 409,
                    "Sequence '" + key + "' already exists in tenant '"
                            + tenant + "'; PUT to redefine it");
        }
        Definition definition = definition(body, null);
        if (existing.isPresent()) {
            DesignSequenceEntity entity = existing.get();
            entity.redefine(definition.name(), definition.start(),
                    definition.increment(), definition.max(),
                    definition.cycle(), definition.prefix(),
                    definition.digits(), definition.start(),
                    Instant.now());
            return view(tenant, sequences.save(entity));
        }
        DesignSequenceEntity entity = new DesignSequenceEntity(tenant, key,
                definition.name(), definition.start(),
                definition.increment(), Instant.now());
        entity.define(definition.name(), definition.start(),
                definition.increment(), definition.max(),
                definition.cycle(), definition.prefix(),
                definition.digits(), Instant.now());
        return view(tenant, sequences.save(entity));
    }

    /**
     * Redefines name/start/increment/max/cycle/format (absent fields
     * keep their values). The counter only moves on explicit
     * {@code currentValue} or {@code reset:true} (back to start).
     */
    @Transactional
    public Sequence update(String tenantId, String key, JsonNode body) {
        requireKey(key);
        String tenant = tenant(tenantId);
        ensureSeed(tenant);
        DesignSequenceEntity entity = requireLocked(tenant, key);
        Definition definition = definition(body, entity);
        Long resetTo = null;
        if (body != null && body.hasNonNull("currentValue")) {
            resetTo = longField(body, "currentValue",
                    entity.getCurrentValue());
        } else if (body != null && body.path("reset").asBoolean(false)) {
            resetTo = definition.start();
        }
        entity.redefine(definition.name(), definition.start(),
                definition.increment(), definition.max(),
                definition.cycle(), definition.prefix(),
                definition.digits(), resetTo, Instant.now());
        return view(tenant, sequences.save(entity));
    }

    /**
     * Model deploy (PUT sequence-models/{key}): create-or-redefine in
     * one call, counter preserved unless reset/currentValue is given.
     */
    @Transactional
    public Sequence deployModel(String tenantId, String key, JsonNode body) {
        requireKey(key);
        String tenant = tenant(tenantId);
        ensureSeed(tenant);
        var existing = sequences.findByTenantIdAndSequenceKey(tenant, key);
        if (existing.isEmpty() || existing.get().isDeleted()) {
            ObjectNode create = body != null && body.isObject()
                    ? ((ObjectNode) body.deepCopy())
                    : objectMapper.createObjectNode();
            create.put("key", key);
            return create(tenant, create);
        }
        return update(tenant, key, body);
    }

    /** Model JSON snapshot for app-package deploy (observed shape). */
    @Transactional
    public ObjectNode modelSnapshot(String tenantId, String key) {
        Sequence sequence = getRequired(tenantId, key);
        ObjectNode snapshot = objectMapper.createObjectNode();
        snapshot.put("key", sequence.key());
        snapshot.put("name", sequence.name());
        snapshot.put("start", sequence.startValue());
        snapshot.put("increment", sequence.incrementBy());
        if (sequence.maxValue() != null) {
            snapshot.put("max", sequence.maxValue());
        }
        snapshot.put("cycle", sequence.cycle());
        ObjectNode format = snapshot.putObject("format");
        if (sequence.formatDigits() != null) {
            format.put("digits", sequence.formatDigits());
        }
        if (sequence.formatPrefix() != null) {
            format.put("prefix", sequence.formatPrefix());
        }
        return snapshot;
    }

    public int modelVersion(String tenantId, String key) {
        return getRequired(tenantId, key).version();
    }

    /**
     * Soft delete; blocked (409) while a design/modeling/form/page
     * model references the key. The counter row stays so a deleted
     * seed is not re-seeded and history is kept.
     */
    @Transactional
    public Map<String, Object> delete(String tenantId, String key) {
        String tenant = tenant(tenantId);
        ensureSeed(tenant);
        DesignSequenceEntity entity = require(tenant, key);
        List<String> refs = references.references(tenant,
                ModelTypes.SEQUENCE, key);
        if (!refs.isEmpty()) {
            throw new DesignException(ErrorCodes.MODEL_IN_USE, 409,
                    "Sequence '" + key + "' is referenced by " + refs);
        }
        entity.setDeleted(true, Instant.now());
        sequences.save(entity);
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

    /**
     * Allocation for a model reference (CMMN casesequence): an
     * undefined sequence fails closed with 422
     * {@code DESIGN_SEQUENCE_UNDEFINED}, like an undefined security
     * policy, instead of silently starting without a number.
     */
    @Transactional
    public Allocation nextRequired(String tenantId, String key) {
        requireDefined(tenantId, key);
        return allocate(tenant(tenantId), key, 1);
    }

    /** Fail-closed definition check without allocating a value. */
    @Transactional
    public void requireDefined(String tenantId, String key) {
        String tenant = tenant(tenantId);
        ensureSeed(tenant);
        if (sequences.findByTenantIdAndSequenceKey(tenant, key)
                .filter(e -> !e.isDeleted()).isEmpty()) {
            throw new DesignException(ErrorCodes.SEQUENCE_UNDEFINED, 422,
                    "Sequence '" + key + "' has no definition in tenant '"
                            + tenant + "'; the case start is blocked "
                            + "until the sequence is defined "
                            + "(PUT /api/platform-api/sequence-models/"
                            + key + ")");
        }
    }

    private Allocation allocate(String tenantId, String key, int count) {
        String tenant = tenant(tenantId);
        ensureSeed(tenant);
        DesignSequenceEntity entity = requireLocked(tenant, key);
        List<Long> values;
        try {
            values = entity.allocateValues(count, Instant.now());
        } catch (IllegalStateException e) {
            throw new DesignException(ErrorCodes.SEQUENCE_EXHAUSTED, 422,
                    e.getMessage());
        }
        sequences.save(entity);
        List<String> formatted = values.stream().map(entity::format)
                .toList();
        return new Allocation(key, tenant, values.get(0), values,
                entity.nextValue(), entity.getIncrementBy(),
                formatted.get(0), formatted);
    }

    private record Definition(String name, long start, long increment,
                              Long max, boolean cycle, String prefix,
                              Integer digits) {
    }

    /** Parses + validates a definition body over an optional base. */
    private Definition definition(JsonNode body,
                                  DesignSequenceEntity base) {
        long start = longField(body, "start",
                longField(body, "startValue",
                        base == null ? 1L : base.getStartValue()));
        long increment = longField(body, "increment",
                longField(body, "incrementBy",
                        base == null ? 1L : base.getIncrementBy()));
        if (increment <= 0) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Field 'increment' must be positive");
        }
        Long max = base == null ? null : base.getMaxValue();
        if (body != null && body.has("max")) {
            max = body.hasNonNull("max")
                    ? longField(body, "max", 0L) : null;
        } else if (body != null && body.has("maxValue")) {
            max = body.hasNonNull("maxValue")
                    ? longField(body, "maxValue", 0L) : null;
        }
        if (max != null && max < start) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Field 'max' must be >= start (" + start + ")");
        }
        boolean cycle = body != null && body.hasNonNull("cycle")
                ? body.get("cycle").asBoolean(false)
                : base != null && base.isCycle();
        String prefix = base == null ? null : base.getFormatPrefix();
        Integer digits = base == null ? null : base.getFormatDigits();
        JsonNode format = body == null ? null : body.get("format");
        if (format != null && format.isObject()) {
            if (format.has("prefix")) {
                prefix = format.hasNonNull("prefix")
                        ? text(format, "prefix") : null;
            }
            if (format.has("digits")) {
                digits = format.hasNonNull("digits")
                        ? (int) longField(format, "digits", 0L) : null;
            }
        }
        if (body != null && body.has("formatPrefix")) {
            prefix = body.hasNonNull("formatPrefix")
                    ? text(body, "formatPrefix") : null;
        }
        if (body != null && body.has("formatDigits")) {
            digits = body.hasNonNull("formatDigits")
                    ? (int) longField(body, "formatDigits", 0L) : null;
        }
        if (digits != null && (digits < 1 || digits > 18)) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Field 'format.digits' must be between 1 and 18");
        }
        String name = body != null && body.has("name")
                ? text(body, "name")
                : base == null ? null : base.getName();
        return new Definition(name, start, increment, max, cycle,
                prefix, digits);
    }

    /**
     * Clean-room seed equivalent of the demo case sequence: own key,
     * name and prefix. Seeded once per tenant on first list/get; the
     * soft-delete row keeps a deleted seed deleted.
     */
    private void ensureSeed(String tenant) {
        if (sequences.findByTenantIdAndSequenceKey(tenant, SEED_KEY)
                .isPresent()) {
            return;
        }
        DesignSequenceEntity entity = new DesignSequenceEntity(tenant,
                SEED_KEY, SEED_NAME, 1L, 1L, Instant.now());
        entity.define(SEED_NAME, 1L, 1L, 9999L, true, "Case-", 4,
                Instant.now());
        sequences.save(entity);
    }

    private DesignSequenceEntity require(String tenant, String key) {
        return sequences.findByTenantIdAndSequenceKey(tenant, key)
                .filter(e -> !e.isDeleted())
                .orElseThrow(() -> notFound(tenant, key));
    }

    private DesignSequenceEntity requireLocked(String tenant, String key) {
        return sequences.findForUpdate(tenant, key)
                .filter(e -> !e.isDeleted())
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

    private Sequence view(String tenant, DesignSequenceEntity e) {
        Map<String, Object> format = new java.util.LinkedHashMap<>();
        if (e.getFormatDigits() != null) {
            format.put("digits", e.getFormatDigits());
        }
        if (e.getFormatPrefix() != null) {
            format.put("prefix", e.getFormatPrefix());
        }
        return new Sequence(e.getSequenceKey(), e.getTenantId(),
                e.getName(), e.getStartValue(), e.getIncrementBy(),
                e.nextValue(), e.getVersion(),
                e.getUpdatedAt().toString(), e.getMaxValue(), e.isCycle(),
                e.getFormatPrefix(), e.getFormatDigits(),
                e.getStartValue(), e.getIncrementBy(), e.getMaxValue(),
                format,
                references.usageCount(tenant, ModelTypes.SEQUENCE,
                        e.getSequenceKey()));
    }

    private String tenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? DesignDefaults.DEFAULT_TENANT : tenantId;
    }
}
