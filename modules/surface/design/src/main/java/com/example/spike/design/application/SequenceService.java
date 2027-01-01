package com.example.spike.design.application;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.design.domain.DesignDefaults;
import com.example.spike.design.api.DesignException;
import com.example.spike.design.domain.ErrorCodes;
import com.example.spike.design.api.ModelTypes;
import com.example.spike.design.infrastructure.persistence.DesignSequenceAllocationEntity;
import com.example.spike.design.infrastructure.persistence.DesignSequenceAllocationRepository;
import com.example.spike.design.infrastructure.persistence.DesignSequenceCounterEntity;
import com.example.spike.design.infrastructure.persistence.DesignSequenceCounterRepository;
import com.example.spike.design.infrastructure.persistence.DesignSequenceEntity;
import com.example.spike.design.infrastructure.persistence.DesignSequenceRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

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
                           long usageCount,
                           String resetPeriod, String resetTimezone,
                           String scopeMode, String formatPattern,
                           String formatSuffix, Long minValue) {
    }

    /** One scope/period counter row, for Hub monitoring. */
    public record Counter(String scopeKey, String periodKey,
                          long nextValue, String updatedAt) {
    }

    public record Allocation(String key, String tenantId, long value,
                             List<Long> values, long nextValue,
                             long incrementBy,
                             String formattedValue,
                             List<String> formattedValues,
                             String scopeKey, String periodKey) {
    }

    private final DesignSequenceRepository sequences;
    private final DesignSequenceCounterRepository counters;
    private final DesignSequenceAllocationRepository allocations;
    private final ModelReferenceScanner references;
    private final ObjectProvider<PlatformTransactionManager> txManager;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private Clock clock = Clock.systemUTC();

    public SequenceService(DesignSequenceRepository sequences,
                           DesignSequenceCounterRepository counters,
                           DesignSequenceAllocationRepository allocations,
                           ModelReferenceScanner references,
                           ObjectProvider<PlatformTransactionManager>
                                   txManager) {
        this.sequences = sequences;
        this.counters = counters;
        this.allocations = allocations;
        this.references = references;
        this.txManager = txManager;
    }

    /** Test seam: deterministic allocation instant (reset/format). */
    public void setClock(Clock clock) {
        this.clock = clock;
    }

    private Instant now() {
        return Instant.now(clock);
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
                    now());
            applyExtended(entity, definition);
            counters.deleteBySequenceId(entity.getId());
            return view(tenant, sequences.save(entity));
        }
        DesignSequenceEntity entity = new DesignSequenceEntity(tenant, key,
                definition.name(), definition.start(),
                definition.increment(), now());
        entity.define(definition.name(), definition.start(),
                definition.increment(), definition.max(),
                definition.cycle(), definition.prefix(),
                definition.digits(), now());
        applyExtended(entity, definition);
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
                definition.digits(), resetTo, now());
        applyExtended(entity, definition);
        sequences.save(entity);
        if (body != null && body.path("reset").asBoolean(false)) {
            counters.deleteBySequenceId(entity.getId());
        } else if (resetTo != null) {
            String period = periodKey(entity, now());
            long resetValue = resetTo;
            var counter = counters
                    .findBySequenceIdAndScopeKeyAndPeriodKey(
                            entity.getId(), "", period)
                    .orElseGet(() -> new DesignSequenceCounterEntity(
                            entity.getId(), "", period, resetValue,
                            now()));
            counter.setCurrentValue(resetTo, now());
            counters.save(counter);
        }
        return view(tenant, entity);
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
        if (sequence.formatSuffix() != null) {
            format.put("suffix", sequence.formatSuffix());
        }
        if (sequence.formatPattern() != null) {
            format.put("pattern", sequence.formatPattern());
        }
        if (sequence.minValue() != null) {
            snapshot.put("min", sequence.minValue());
        }
        snapshot.put("resetPeriod", sequence.resetPeriod());
        snapshot.put("resetTimezone", sequence.resetTimezone());
        snapshot.put("scopeMode", sequence.scopeMode());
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
        entity.setDeleted(true, now());
        sequences.save(entity);
        return Map.of("key", key, "tenantId", entity.getTenantId(),
                "deleted", true);
    }

    /** Allocates the next single value (runtime ordering entry point). */
    public Allocation next(String tenantId, String key) {
        return allocate(tenantId, key, 1, null);
    }

    /** Allocates in a generic scope (branch, document type, ...). */
    public Allocation next(String tenantId, String key, String scope) {
        return allocate(tenantId, key, 1, scope);
    }

    /** Allocates {@code count} consecutive values in one locked step. */
    public Allocation nextBatch(String tenantId, String key, int count) {
        return nextBatch(tenantId, key, count, null);
    }

    public Allocation nextBatch(String tenantId, String key, int count,
                                String scope) {
        if (count < 1 || count > MAX_BATCH) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Field 'count' must be between 1 and " + MAX_BATCH);
        }
        return allocate(tenantId, key, count, scope);
    }

    /**
     * Allocation for a model reference (CMMN casesequence): an
     * undefined sequence fails closed with 422
     * {@code DESIGN_SEQUENCE_UNDEFINED}, like an undefined security
     * policy, instead of silently starting without a number.
     */
    public Allocation nextRequired(String tenantId, String key) {
        return nextRequired(tenantId, key, null);
    }

    public Allocation nextRequired(String tenantId, String key,
                                   String scope) {
        requireDefined(tenantId, key);
        return allocate(tenant(tenantId), key, 1, scope);
    }

    /** Counter rows for Hub monitoring (scope/period/next value). */
    @Transactional(readOnly = true)
    public List<Counter> counters(String tenantId, String key) {
        String tenant = tenant(tenantId);
        DesignSequenceEntity entity = require(tenant, key);
        return counters
                .findBySequenceIdOrderByScopeKeyAscPeriodKeyAsc(
                        entity.getId())
                .stream()
                .map(c -> new Counter(c.getScopeKey(), c.getPeriodKey(),
                        entity.wrapCursor(c.getCurrentValue()),
                        c.getUpdatedAt().toString()))
                .toList();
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

    /**
     * Allocation persists across caller transactions [docs]: it runs
     * in its own short transaction, so a caller rollback leaves a gap
     * instead of re-issuing the value, and the row lock is released
     * immediately. Without a transaction manager (unit tests) it runs
     * inline.
     */
    private Allocation allocate(String tenantId, String key, int count,
                                String scope) {
        PlatformTransactionManager manager =
                txManager == null ? null : txManager.getIfAvailable();
        if (manager == null
                || org.springframework.transaction.support
                        .TransactionSynchronizationManager
                        .isActualTransactionActive()) {
            // Inside an engine/caller transaction (sequence task,
            // seq bean): join it. REQUIRES_NEW would need a second
            // pool connection while the caller holds one — 30 such
            // jobs deadlock the pool, and a caller-held definition
            // lock would self-deadlock. Trade-off: rollback also
            // rolls the number back (no gap, still unique).
            return allocateInTransaction(tenantId, key, count, scope);
        }
        TransactionTemplate template = new TransactionTemplate(manager);
        template.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template.execute(status -> allocateInTransaction(
                tenantId, key, count, scope));
    }

    private Allocation allocateInTransaction(String tenantId, String key,
                                             int count, String scope) {
        String tenant = tenant(tenantId);
        ensureSeedSafely(tenant);
        DesignSequenceEntity entity = requireLocked(tenant, key);
        String scopeKey = validateScope(entity, scope);
        Instant instant = now();
        String period = periodKey(entity, instant);
        var counter = counters
                .findBySequenceIdAndScopeKeyAndPeriodKey(
                        entity.getId(), scopeKey, period)
                .orElseGet(() -> counters.save(
                        new DesignSequenceCounterEntity(entity.getId(),
                                scopeKey, period,
                                initialCursor(entity, scopeKey, period),
                                instant)));
        List<Long> values;
        try {
            values = entity.allocateValuesFrom(
                    counter.getCurrentValue(), count);
        } catch (IllegalStateException e) {
            throw new DesignException(ErrorCodes.SEQUENCE_EXHAUSTED, 422,
                    e.getMessage());
        }
        counter.setCurrentValue(entity.pendingCursor(), instant);
        counters.save(counter);
        if (scopeKey.isEmpty() && period.isEmpty()) {
            entity.setCurrentValueMirror(entity.pendingCursor(),
                    instant);
            sequences.save(entity);
        }
        List<String> formatted = values.stream()
                .map(v -> render(entity, v, scopeKey, instant))
                .toList();
        for (int i = 0; i < values.size(); i++) {
            allocations.save(new DesignSequenceAllocationEntity(
                    tenant, key, scopeKey, period, values.get(i),
                    formatted.get(i), instant));
        }
        return new Allocation(key, tenant, values.get(0), values,
                entity.wrapCursor(entity.pendingCursor()),
                entity.getIncrementBy(), formatted.get(0), formatted,
                scopeKey, period);
    }

    /** Legacy default counter seeds from the definition row cursor. */
    private long initialCursor(DesignSequenceEntity entity,
                               String scopeKey, String period) {
        if (scopeKey.isEmpty() && period.isEmpty()) {
            return entity.getCurrentValue();
        }
        return entity.getStartValue();
    }

    private String validateScope(DesignSequenceEntity entity,
                                 String scope) {
        String scopeKey = scope == null ? "" : scope.trim();
        if (scopeKey.length() > 128
                || scopeKey.chars().anyMatch(c -> c < 0x20)) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Field 'scope' must be at most 128 characters");
        }
        switch (entity.getScopeMode()) {
            case "REQUIRED" -> {
                if (scopeKey.isEmpty()) {
                    throw new DesignException(ErrorCodes.INVALID, 400,
                            "Sequence '" + entity.getSequenceKey()
                                    + "' requires a scope");
                }
            }
            case "OPTIONAL" -> {
                // any scope, including empty, is its own counter
            }
            default -> {
                if (!scopeKey.isEmpty()) {
                    throw new DesignException(ErrorCodes.INVALID, 400,
                            "Sequence '" + entity.getSequenceKey()
                                    + "' does not accept a scope");
                }
            }
        }
        return scopeKey;
    }

    /** Lazy period key in the definition timezone; '' = no reset. */
    private String periodKey(DesignSequenceEntity entity,
                             Instant instant) {
        LocalDate date = ZonedDateTime.ofInstant(instant,
                ZoneId.of(entity.getResetTimezone())).toLocalDate();
        return switch (entity.getResetPeriod()) {
            case "DAY" -> date.toString();
            case "MONTH" -> date.toString().substring(0, 7);
            case "YEAR" -> Integer.toString(date.getYear());
            default -> "";
        };
    }

    private static final Pattern TOKEN =
            Pattern.compile("\\{([^{}]+)\\}");

    /** Renders pattern/prefix tokens; validated at definition time. */
    private String render(DesignSequenceEntity entity, long value,
                          String scopeKey, Instant instant) {
        String pattern = entity.getFormatPattern();
        if (pattern == null) {
            String prefix = entity.getFormatPrefix() == null
                    ? "" : renderTokens(entity, entity.getFormatPrefix(),
                            value, scopeKey, instant, false);
            String digits = entity.getFormatDigits() == null
                    || entity.getFormatDigits() <= 0
                    ? Long.toString(value)
                    : String.format("%0" + entity.getFormatDigits() + "d",
                            value);
            String suffix = entity.getFormatSuffix() == null
                    ? "" : renderTokens(entity, entity.getFormatSuffix(),
                            value, scopeKey, instant, false);
            return prefix + digits + suffix;
        }
        return renderTokens(entity, pattern, value, scopeKey, instant,
                true);
    }

    private String renderTokens(DesignSequenceEntity entity,
                                String text, long value, String scopeKey,
                                Instant instant, boolean seqAllowed) {
        LocalDate date = ZonedDateTime.ofInstant(instant,
                ZoneId.of(entity.getResetTimezone())).toLocalDate();
        Matcher matcher = TOKEN.matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String token = matcher.group(1);
            if (!token.equals(token.trim())) {
                throw new DesignException(ErrorCodes.INVALID, 400,
                        "Format token must not contain"
                        + " spaces: {" + token + "}");
            }
            String replacement = switch (token) {
                case "yyyy" -> String.format("%04d", date.getYear());
                case "yy" -> String.format("%02d", date.getYear() % 100);
                case "MM" -> String.format("%02d", date.getMonthValue());
                case "dd" -> String.format("%02d", date.getDayOfMonth());
                case "scope" -> scopeKey;
                case "seq" -> seqAllowed
                        ? padded(entity, value, null) : matcher.group(0);
                default -> {
                    if (seqAllowed && token.startsWith("seq:")) {
                        yield padded(entity, value,
                                Integer.parseInt(token.substring(4)));
                    }
                    yield matcher.group(0);
                }
            };
            matcher.appendReplacement(out,
                    Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private String padded(DesignSequenceEntity entity, long value,
                          Integer width) {
        int digits = width != null ? width
                : entity.getFormatDigits() == null
                        ? 0 : entity.getFormatDigits();
        return digits <= 0 ? Long.toString(value)
                : String.format("%0" + digits + "d", value);
    }

    private void applyExtended(DesignSequenceEntity entity,
                               Definition definition) {
        entity.redefineExtended(definition.resetPeriod(),
                definition.resetTimezone(), definition.scopeMode(),
                definition.formatPattern());
        entity.setFormatSuffix(definition.suffix());
        entity.setMinValue(definition.min());
    }

    private record Definition(String name, long start, long increment,
                              Long max, boolean cycle, String prefix,
                              Integer digits, String suffix, Long min,
                              String resetPeriod, String resetTimezone,
                              String scopeMode, String formatPattern) {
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
        if (increment == 0) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Field 'increment' must not be zero");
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
        String suffix = base == null ? null : base.getFormatSuffix();
        String pattern = base == null ? null : base.getFormatPattern();
        if (format != null && format.isObject()) {
            if (format.has("suffix")) {
                suffix = format.hasNonNull("suffix")
                        ? text(format, "suffix") : null;
            }
            if (format.has("pattern")) {
                pattern = format.hasNonNull("pattern")
                        ? text(format, "pattern") : null;
            }
        }
        if (body != null && body.has("formatSuffix")) {
            suffix = body.hasNonNull("formatSuffix")
                    ? text(body, "formatSuffix") : null;
        }
        if (body != null && body.has("formatPattern")) {
            pattern = body.hasNonNull("formatPattern")
                    ? text(body, "formatPattern") : null;
        }
        Long min = base == null ? null : base.getMinValue();
        if (body != null && body.has("min")) {
            min = body.hasNonNull("min")
                    ? longField(body, "min", 0L) : null;
        } else if (body != null && body.has("minValue")) {
            min = body.hasNonNull("minValue")
                    ? longField(body, "minValue", 0L) : null;
        }
        if (increment < 0 && (min == null || min >= start)) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Descending sequence requires 'min' below start");
        }
        if ((prefix != null && prefix.length() > 255)
                || (suffix != null && suffix.length() > 255)
                || (pattern != null && pattern.length() > 255)) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Format prefix/suffix/pattern must be at most"
                            + " 255 characters");
        }
        if (min != null && min > start) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Field 'min' must be <= start (" + start + ")");
        }
        String resetPeriod = enumField(body, "resetPeriod",
                base == null ? "NONE" : base.getResetPeriod(),
                java.util.Set.of("NONE", "DAY", "MONTH", "YEAR"));
        String resetTimezone = body != null
                && body.hasNonNull("resetTimezone")
                ? text(body, "resetTimezone")
                : base == null ? "Asia/Ho_Chi_Minh"
                        : base.getResetTimezone();
        try {
            ZoneId.of(resetTimezone);
        } catch (RuntimeException e) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Field 'resetTimezone' must be a valid timezone");
        }
        String scopeMode = enumField(body, "scopeMode",
                base == null ? "NONE" : base.getScopeMode(),
                java.util.Set.of("NONE", "OPTIONAL", "REQUIRED"));
        validatePattern(pattern, prefix, suffix, resetPeriod, scopeMode);
        String name = body != null && body.has("name")
                ? text(body, "name")
                : base == null ? null : base.getName();
        return new Definition(name, start, increment, max, cycle,
                prefix, digits, suffix, min, resetPeriod, resetTimezone,
                scopeMode, pattern);
    }

    private String enumField(JsonNode body, String field,
                             String fallback,
                             java.util.Set<String> allowed) {
        if (body == null || !body.hasNonNull(field)) {
            return fallback;
        }
        String value = text(body, field);
        String normalised = value == null ? ""
                : value.trim().toUpperCase(java.util.Locale.ROOT);
        // Friendly aliases from the reference pattern vocabulary.
        normalised = switch (normalised) {
            case "DAILY" -> "DAY";
            case "MONTHLY" -> "MONTH";
            case "YEARLY" -> "YEAR";
            default -> normalised;
        };
        if (!allowed.contains(normalised)) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Field '" + field + "' must be one of " + allowed);
        }
        return normalised;
    }

    /**
     * Fail-closed format validation: unknown tokens, a pattern
     * without exactly one {seq}, a reset period whose date token is
     * missing (formatted values would repeat across periods) and a
     * {scope} token without a scope mode are all rejected at
     * definition time, never at allocation time.
     */
    private void validatePattern(String pattern, String prefix,
                                 String suffix, String resetPeriod,
                                 String scopeMode) {
        validateTokens(prefix, false);
        validateTokens(suffix, false);
        if (pattern != null) {
            int seqCount = validateTokens(pattern, true);
            if (seqCount != 1) {
                throw new DesignException(ErrorCodes.INVALID, 400,
                        "Field 'format.pattern' must contain exactly"
                                + " one {seq} token");
            }
        }
        String effective = pattern != null ? pattern
                : (prefix == null ? "" : prefix)
                        + (suffix == null ? "" : suffix);
        if ("YEAR".equals(resetPeriod)
                && !effective.contains("{yyyy}")
                && !effective.contains("{yy}")) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Yearly reset requires a {yyyy} token in the"
                            + " format so values stay unique");
        }
        if ("MONTH".equals(resetPeriod)
                && !(effective.contains("{yyyy}")
                        && effective.contains("{MM}"))) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Monthly reset requires {yyyy} and {MM} tokens"
                            + " in the format");
        }
        if ("DAY".equals(resetPeriod)
                && !(effective.contains("{yyyy}")
                        && effective.contains("{MM}")
                        && effective.contains("{dd}"))) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Daily reset requires {yyyy}, {MM} and {dd}"
                            + " tokens in the format");
        }
        if (effective.contains("{scope}")
                && "NONE".equals(scopeMode)) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Format uses {scope} but scopeMode is NONE");
        }
    }

    /** Returns the {seq} count; unknown tokens fail closed. */
    private int validateTokens(String text, boolean seqAllowed) {
        if (text == null) {
            return 0;
        }
        int seqCount = 0;
        Matcher matcher = TOKEN.matcher(text);
        StringBuffer rest = new StringBuffer();
        while (matcher.find()) {
            String token = matcher.group(1);
            if (!token.equals(token.trim())) {
                throw new DesignException(ErrorCodes.INVALID, 400,
                        "Format token must not contain"
                        + " spaces: {" + token + "}");
            }
            boolean seq = token.equals("seq")
                    || token.startsWith("seq:");
            if (seq && token.startsWith("seq:")) {
                try {
                    int width = Integer.parseInt(token.substring(4));
                    if (width < 1 || width > 18) {
                        throw new NumberFormatException();
                    }
                } catch (NumberFormatException e) {
                    throw new DesignException(ErrorCodes.INVALID, 400,
                            "Token {seq:N} needs N between 1 and 18");
                }
            }
            if (!java.util.Set.of("yyyy", "yy", "MM", "dd", "scope")
                    .contains(token) && !seq) {
                throw new DesignException(ErrorCodes.INVALID, 400,
                        "Unknown format token {" + token + "}");
            }
            if (seq) {
                if (!seqAllowed) {
                    throw new DesignException(ErrorCodes.INVALID, 400,
                            "{seq} belongs in format.pattern, not in"
                                    + " prefix/suffix");
                }
                seqCount++;
            }
            matcher.appendReplacement(rest, "");
        }
        matcher.appendTail(rest);
        if (rest.toString().contains("{")
                || rest.toString().contains("}")) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Format contains an unbalanced brace");
        }
        return seqCount;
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
                SEED_KEY, SEED_NAME, 1L, 1L, now());
        entity.define(SEED_NAME, 1L, 1L, 9999L, true, "Case-", 4,
                now());
        sequences.save(entity);
    }

    /**
     * Seed creation races under concurrent first allocations: the
     * insert runs in its own transaction and a unique-violation
     * (another node won) is success, not an allocation failure.
     */
    private void ensureSeedSafely(String tenant) {
        if (sequences.findByTenantIdAndSequenceKey(tenant, SEED_KEY)
                .isPresent()) {
            return;
        }
        PlatformTransactionManager manager =
                txManager == null ? null : txManager.getIfAvailable();
        try {
            if (manager == null) {
                ensureSeed(tenant);
                return;
            }
            TransactionTemplate template =
                    new TransactionTemplate(manager);
            template.setPropagationBehavior(
                    TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            template.executeWithoutResult(status -> ensureSeed(tenant));
        } catch (org.springframework.dao.DataIntegrityViolationException
                race) {
            // Another allocation seeded first; proceed to lock.
        }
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
        if (e.getFormatSuffix() != null) {
            format.put("suffix", e.getFormatSuffix());
        }
        if (e.getFormatPattern() != null) {
            format.put("pattern", e.getFormatPattern());
        }
        return new Sequence(e.getSequenceKey(), e.getTenantId(),
                e.getName(), e.getStartValue(), e.getIncrementBy(),
                e.nextValue(), e.getVersion(),
                e.getUpdatedAt().toString(), e.getMaxValue(), e.isCycle(),
                e.getFormatPrefix(), e.getFormatDigits(),
                e.getStartValue(), e.getIncrementBy(), e.getMaxValue(),
                format,
                references.usageCount(tenant, ModelTypes.SEQUENCE,
                        e.getSequenceKey()),
                e.getResetPeriod(), e.getResetTimezone(),
                e.getScopeMode(), e.getFormatPattern(),
                e.getFormatSuffix(), e.getMinValue());
    }

    private String tenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? DesignDefaults.DEFAULT_TENANT : tenantId;
    }
}
