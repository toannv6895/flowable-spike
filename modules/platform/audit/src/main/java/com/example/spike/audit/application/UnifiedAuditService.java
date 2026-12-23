package com.example.spike.audit.application;

import com.example.spike.audit.api.AuditDefaults;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.example.spike.audit.infrastructure.AuditOutboxRepository;
import com.example.spike.audit.infrastructure.QuickwitProperties;
import tools.jackson.databind.ObjectMapper;
import jakarta.persistence.criteria.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.audit.api.AuditTrailReader;
import com.example.spike.audit.api.AuditMirror;
import com.example.spike.audit.infrastructure.UnifiedAuditEntity;
import com.example.spike.audit.infrastructure.UnifiedAuditRepository;

/**
 * Unified audit writer + tenant-scoped query. Failure/denied writes
 * run immediately in their own REQUIRES_NEW transaction so a denied
 * action that rolls back still leaves a row. Success-path writes
 * inside a caller transaction join that transaction instead: a
 * second transaction held a second pool connection while the caller
 * (engine + SLA transaction during process start) held the first,
 * which self-deadlocked the pool once concurrency reached the pool
 * size (prod-blocker 2026-12-23, thread dump: every request waiting
 * in Hikari getConnection under SlaAuditWriter.mirror; deferring to
 * afterCommit did not help either, because the committed caller
 * connection is only returned to the pool after the afterCommit
 * synchronizations run). Joining is also atomic: no phantom success
 * row when the caller rolls back, and the row is visible as soon as
 * the caller commits. The trade-off: a success-audit insert failure
 * inside a caller transaction marks it rollback-only, so the
 * business action fails with it instead of silently losing the
 * audit row; the insert is a plain capped row, so in practice that
 * means the database itself is failing. Audit failures with no
 * caller transaction never break the business action (logged
 * instead, null id). Detail text is redacted for credential-looking
 * assignments.
 *
 * <p>Two streams share the table (and the Quickwit outbox):
 * system audit via {@link #record(AuditEvent)} and scoped business
 * audit (Enterprise audit-instance semantics: scopeType/scopeId/
 * subScopeId/scopeDefinitionId, free-form type/subType, content,
 * creationType system|user, creatorId, structured payload) via
 * {@link #recordScoped(ScopedAudit)} / {@link #scopedBuilder()}.
 * Entries are immutable: there is no update/delete path.
 */
@Service
public class UnifiedAuditService
        implements AuditTrail, AuditTrailReader {

    private static final Logger LOG =
            LoggerFactory.getLogger(UnifiedAuditService.class);
    private static final String SECRET_NAMES =
            "password|passwd|pwd|secret|token|api[-_]?key"
                    + "|private[-_]?key|access[-_]?key|authorization"
                    + "|auth[-_]?header|credential|session[-_]?id"
                    + "|cookie|bearer|jwt";
    // JSON form: "password": "value with spaces" / 'token': 'v'
    private static final Pattern SECRET_JSON = Pattern.compile(
            "(?i)([\"\']?[A-Za-z0-9_-]*(?:" + SECRET_NAMES
                    + ")[A-Za-z0-9_-]*[\"\']?\\s*:\\s*)"
                    + "(\"(?:\\\\.|[^\"\\\\])*\""
                    + "|'(?:\\\\.|[^'\\\\])*'|\\S+)");
    // Assignment form, incl. compound names (apiToken=...,
    // clientSecret=...): secret word may sit inside an identifier
    // (wave1b inspect adversarial-1).
    private static final Pattern SECRET_ASSIGNMENT = Pattern.compile(
            "(?i)([A-Za-z0-9_-]*(?:" + SECRET_NAMES + ")[A-Za-z0-9_-]*)"
                    + "(\\s*[:=]\\s*)"
                    + "(?!secret://)"
                    + "(\"(?:\\\\.|[^\"\\\\])*\""
                    + "|'(?:\\\\.|[^'\\\\])*'|\\S+)");
    private static final Pattern BEARER = Pattern.compile(
            "(?i)\\b(Bearer)\\s+\\S+");
    private static final Pattern SECRET_KEY = Pattern.compile(
            "(?i).*(password|passwd|pwd|secret|token|api[-_]?key"
                    + "|private[-_]?key|access[-_]?key|authorization"
                    + "|auth[-_]?header|credential|session|cookie"
                    + "|bearer|jwt).*");
    /** Cap for the stored payload JSON; larger payloads are marked. */
    static final int MAX_PAYLOAD_JSON = 32768;
    static final int MAX_CONTENT = 2000;

    private final UnifiedAuditRepository repository;
    private final AuditOutboxRepository outboxRepository;
    private final QuickwitProperties quickwitProperties;
    private final AuditEventDocument auditEventDocument;
    private final ObjectProvider<UnifiedAuditService> self;
    private final ObjectMapper mapper = new ObjectMapper();

    @Autowired
    public UnifiedAuditService(UnifiedAuditRepository repository,
                               AuditOutboxRepository outboxRepository,
                               QuickwitProperties quickwitProperties,
                               AuditEventDocument auditEventDocument,
                               ObjectProvider<UnifiedAuditService> self) {
        this.repository = repository;
        this.outboxRepository = outboxRepository;
        this.quickwitProperties = quickwitProperties;
        this.auditEventDocument = auditEventDocument;
        this.self = self;
    }

    /** Unit-test constructor: no proxy, writes run inline. */
    public UnifiedAuditService(UnifiedAuditRepository repository,
                               AuditOutboxRepository outboxRepository,
                               QuickwitProperties quickwitProperties,
                               AuditEventDocument auditEventDocument) {
        this(repository, outboxRepository, quickwitProperties,
                auditEventDocument, null);
    }

    /**
     * Records one audit event. Success/allow outcomes join the
     * caller transaction when one is active (see class doc);
     * failure/denied outcomes write immediately in their own
     * transaction so they survive the caller's rollback. Returns the
     * row id, or null when the write failed (logged).
     */
    public Long record(AuditEvent event) {
        if (event == null) {
            return null;
        }
        if (joinable(event.outcome()) && callerTransactionWritable()) {
            return self().recordJoined(event);
        }
        return self().recordNow(event);
    }

    @Override
    public Long recordInCallerTransaction(AuditEvent event) {
        if (event == null) {
            return null;
        }
        return callerTransactionWritable()
                ? self().recordJoined(event)
                : self().recordNow(event);
    }

    /** Write joining the caller transaction (REQUIRED). */
    @Transactional(propagation = Propagation.REQUIRED)
    public Long recordJoined(AuditEvent event) {
        return write(event);
    }

    /** Immediate write in its own transaction; see {@link #record}. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Long recordNow(AuditEvent event) {
        return write(event);
    }

    private Long write(AuditEvent event) {
        if (event == null) {
            return null;
        }
        try {
            UnifiedAuditEntity row = new UnifiedAuditEntity();
            row.setTenantId(AuditDefaults.normalizeTenant(event.tenantId()));
            row.setCategory(normalizeCategory(event.category()));
            row.setAction(truncate(blank(event.action(), "event"), 255));
            row.setActorType(normalizeActorType(event.actorType(),
                    event.actor()));
            row.setActor(truncate(event.actor(), 255));
            row.setResourceType(truncate(event.resourceType(), 255));
            row.setResourceId(truncate(event.resourceId(), 255));
            row.setOutcome(normalizeOutcome(event.outcome()));
            row.setDetail(truncate(redact(event.detail()), MAX_CONTENT));
            row.setCorrelationId(truncate(blankToNull(event.correlationId()),
                    255));
            if (event.scope() != null) {
                row.setScopeType(truncate(
                        lower(event.scope().scopeType()), 255));
                row.setScopeId(truncate(event.scope().scopeId(), 255));
                row.setSubScopeId(truncate(
                        blankToNull(event.scope().subScopeId()), 255));
                row.setAuditType(truncate(
                        blankToNull(event.scope().auditType()), 255));
                row.setSubType(truncate(
                        blankToNull(event.scope().subType()), 255));
            }
            return persist(row);
        } catch (RuntimeException e) {
            LOG.warn("Unified audit write failed category={} action={}: {}",
                    event.category(), event.action(), e.getMessage());
            return null;
        }
    }

    /** Convenience: user/system event in one call. */
    public Long record(String tenant, String category, String action,
                       String actor, String resourceType, String resourceId,
                       String outcome, String detail) {
        return record(AuditEvent.user(tenant, category, action, actor,
                resourceType, resourceId, outcome, detail));
    }

    /**
     * Write one scoped business audit entry with the same contract
     * as {@link #record}: scoped entries are success-path, so inside
     * a caller transaction the write joins it; otherwise it writes
     * in its own transaction + outbox. Returns the row id (null when
     * the write failed, logged). Missing scopeType/scopeId/type is a
     * caller bug and throws IllegalArgumentException before any
     * write.
     */
    public Long recordScoped(ScopedAudit audit) {
        validateScoped(audit);
        return callerTransactionWritable()
                ? self().recordScopedJoined(audit)
                : self().recordScopedNow(audit);
    }

    /** Scoped write joining the caller transaction (REQUIRED). */
    @Transactional(propagation = Propagation.REQUIRED)
    public Long recordScopedJoined(ScopedAudit audit) {
        return writeScoped(audit);
    }

    /** Immediate scoped write in its own transaction. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Long recordScopedNow(ScopedAudit audit) {
        return writeScoped(audit);
    }

    private Long writeScoped(ScopedAudit audit) {
        validateScoped(audit);
        try {
            return persist(scopedRow(audit));
        } catch (RuntimeException e) {
            LOG.warn("Scoped audit write failed scope={}/{} type={}: {}",
                    audit.scopeType(), audit.scopeId(), audit.type(),
                    e.getMessage());
            return null;
        }
    }

    /** Proxied self for REQUIRES_NEW writes; this when unproxied. */
    private UnifiedAuditService self() {
        return self == null ? this : self.getObject();
    }

    /**
     * Success/allow outcomes may join the caller transaction: they
     * describe work it is committing. Failure/denied outcomes must
     * not: they are exactly the rows that have to survive a rollback.
     */
    static boolean joinable(String outcome) {
        String value = upper(outcome);
        return AuditDefaults.SUCCESS.equals(value)
                || AuditDefaults.ALLOW.equals(value)
                || "OK".equals(value) || "ALLOWED".equals(value);
    }

    /**
     * True when a writable caller transaction is active to join. A
     * read-only caller transaction cannot take the insert (flush
     * mode is manual), so those writes keep the old REQUIRES_NEW
     * path; audit writes inside read-only transactions are rare and
     * not on the process-start hot path.
     */
    static boolean callerTransactionWritable() {
        return TransactionSynchronizationManager
                .isActualTransactionActive()
                && !TransactionSynchronizationManager
                        .isCurrentTransactionReadOnly();
    }

    /**
     * Agent audit entry (invocation/exchange/knowledge) through the
     * scoped trail: type is fixed to {@code agent}, subType must be
     * one of {@link AuditDefaults#AGENT_SUB_TYPES}. Scope is the
     * case/process/task the agent ran in (or a custom agent scope);
     * creatorId is the invoking user when known. There is no agent
     * runtime locally yet — this is the write core it will call, so
     * agent audit is readable via audit-trail/type-info and the
     * central search from day one.
     */
    public Long recordAgent(String tenantId, String scopeType,
                            String scopeId, String subScopeId,
                            String subType, String content,
                            String creatorId,
                            Map<String, Object> payload,
                            String correlationId) {
        String sub = lower(subType);
        if (sub == null
                || !AuditDefaults.AGENT_SUB_TYPES.contains(sub)) {
            throw new IllegalArgumentException(
                    "agent subType must be invocation, exchange"
                            + " or knowledge");
        }
        return recordScoped(AuditTrail.scopedBuilder()
                .tenantId(tenantId).scopeType(scopeType).scopeId(scopeId)
                .subScopeId(subScopeId)
                .type(AuditDefaults.TYPE_AGENT).subType(sub)
                .content(content).creatorId(creatorId)
                .payload(payload).correlationId(correlationId));
    }

    /** Builder convenience: {@code recordScoped(AuditTrail.scopedBuilder()…)}. */
    public Long recordScoped(ScopedAuditBuilder builder) {
        return recordScoped(builder == null ? null : builder.build());
    }

    static void validateScoped(ScopedAudit audit) {
        if (audit == null) {
            throw new IllegalArgumentException("scoped audit is required");
        }
        require(audit.scopeType(), "scopeType");
        require(audit.scopeId(), "scopeId");
        require(audit.type(), "type");
        String creation = lower(audit.creationType());
        if (creation != null
                && !AuditDefaults.CREATION_SYSTEM.equals(creation)
                && !AuditDefaults.CREATION_USER.equals(creation)) {
            throw new IllegalArgumentException(
                    "creationType must be system or user");
        }
        if (audit.content() != null
                && audit.content().length() > MAX_CONTENT) {
            throw new IllegalArgumentException(
                    "content exceeds " + MAX_CONTENT + " characters");
        }
    }

    private UnifiedAuditEntity scopedRow(ScopedAudit audit) {
        String scopeType = lower(audit.scopeType());
        String scopeId = audit.scopeId().trim();
        String type = audit.type().trim();
        boolean user = AuditDefaults.CREATION_USER.equals(
                lower(audit.creationType()))
                || (audit.creationType() == null
                        && audit.creatorId() != null
                        && !audit.creatorId().isBlank());
        // A user entry without a creator cannot be attributed; it
        // degrades to system instead of inventing a creator.
        if (user && (audit.creatorId() == null
                || audit.creatorId().isBlank())) {
            user = false;
        }
        UnifiedAuditEntity row = new UnifiedAuditEntity();
        row.setTenantId(AuditDefaults.normalizeTenant(audit.tenantId()));
        row.setCategory(AuditDefaults.BUSINESS);
        // action/resource mirror type/scope so the central audit
        // search finds scoped entries without scope filters too.
        row.setAction(truncate(type, 255));
        row.setActorType(user ? AuditDefaults.ACTOR_USER
                : AuditDefaults.ACTOR_SYSTEM);
        row.setActor(user ? truncate(audit.creatorId().trim(), 255) : null);
        row.setResourceType(truncate(scopeType, 255));
        row.setResourceId(truncate(scopeId, 255));
        row.setOutcome(AuditDefaults.SUCCESS);
        row.setDetail(truncate(redact(audit.content()), MAX_CONTENT));
        row.setScopeType(truncate(scopeType, 255));
        row.setScopeId(truncate(scopeId, 255));
        row.setSubScopeId(truncate(blankToNull(audit.subScopeId()), 255));
        row.setScopeDefinitionId(truncate(
                blankToNull(audit.scopeDefinitionId()), 255));
        row.setAuditType(truncate(type, 255));
        row.setSubType(truncate(blankToNull(audit.subType()), 255));
        row.setPayloadJson(payloadJson(audit.payload()));
        row.setCorrelationId(truncate(blankToNull(audit.correlationId()),
                255));
        return row;
    }

    /** Save + transactional outbox row (Quickwit projection). */
    private Long persist(UnifiedAuditEntity row) {
        UnifiedAuditEntity saved = repository.save(row);
        // Transactional outbox for the Quickwit projection: same
        // REQUIRES_NEW transaction, payload built from the saved
        // (already redacted) row. Capture is independent of
        // Quickwit being enabled, so enabling it later loses
        // nothing. A capture failure fails the audit write and is
        // logged by the caller like any other audit failure.
        if (quickwitProperties.isCaptureEnabled()) {
            outboxRepository.save(auditEventDocument.newOutboxRow(saved));
        }
        return saved.getId();
    }

    // ---- Scoped audit-trail reads (tenant always bound) ----

    @Transactional(readOnly = true)
    public ScopedTrailPage scopedTrail(String tenantId, String scopeType,
                                       String scopeId, String type,
                                       String subType,
                                       boolean includePayload,
                                       int page, int size,
                                       boolean ascending) {
        String tenant = AuditDefaults.normalizeTenant(tenantId);
        int cappedSize = size <= 0 ? 50
                : Math.min(size, AuditDefaults.MAX_LIMIT);
        int cappedPage = Math.max(0, page);
        Specification<UnifiedAuditEntity> spec = (root, cq, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("tenantId"), tenant));
            if (AuditDefaults.SCOPE_TASK.equals(lower(scopeType))) {
                // Task events live on the parent case/process trail
                // with the task as sub-scope (created/claim/comment/
                // document/variable); a task trail must find them
                // there as well as rows scoped to the task itself
                // (wave1b adversarial-1).
                String taskId = scopeId == null ? null : scopeId.trim();
                predicates.add(cb.or(
                        cb.and(cb.equal(root.get("scopeType"),
                                        AuditDefaults.SCOPE_TASK),
                                cb.equal(root.get("scopeId"), taskId)),
                        cb.equal(root.get("subScopeId"), taskId)));
            } else {
                predicates.add(cb.equal(root.get("scopeType"),
                        lower(scopeType)));
                predicates.add(cb.equal(root.get("scopeId"),
                        scopeId == null ? null : scopeId.trim()));
            }
            eq(cb, predicates, root.get("auditType"), type);
            eq(cb, predicates, root.get("subType"), subType);
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        Sort sort = Sort.by(ascending ? Sort.Direction.ASC
                : Sort.Direction.DESC, "createdAt", "id");
        Page<UnifiedAuditEntity> result = repository.findAll(spec,
                PageRequest.of(cappedPage, cappedSize, sort));
        return new ScopedTrailPage(
                result.getContent().stream()
                        .map(row -> scopedView(row, includePayload))
                        .toList(),
                result.getTotalElements(), cappedPage, cappedSize);
    }

    @Transactional(readOnly = true)
    public List<TypeInfo> scopedTypeInfo(String tenantId, String scopeType,
                                         String scopeId) {
        Map<String, List<String>> subTypes = new LinkedHashMap<>();
        Map<String, Long> counts = new LinkedHashMap<>();
        List<Object[]> rows = AuditDefaults.SCOPE_TASK.equals(
                lower(scopeType))
                ? repository.taskScopedTypeCounts(
                        AuditDefaults.normalizeTenant(tenantId),
                        scopeId == null ? null : scopeId.trim())
                : repository.scopedTypeCounts(
                        AuditDefaults.normalizeTenant(tenantId),
                        lower(scopeType),
                        scopeId == null ? null : scopeId.trim());
        for (Object[] row : rows) {
            String type = (String) row[0];
            String subType = (String) row[1];
            long count = ((Number) row[2]).longValue();
            counts.merge(type, count, Long::sum);
            List<String> subs = subTypes.computeIfAbsent(type,
                    k -> new ArrayList<>());
            if (subType != null && !subs.contains(subType)) {
                subs.add(subType);
            }
        }
        return counts.keySet().stream()
                .map(type -> new TypeInfo(type,
                        List.copyOf(subTypes.get(type)), counts.get(type)))
                .toList();
    }

    @Transactional(readOnly = true)
    public boolean scopedExistsInTenant(String tenantId, String scopeType,
                                        String scopeId) {
        String id = scopeId == null ? null : scopeId.trim();
        return repository.existsByTenantIdAndScopeTypeAndScopeId(
                AuditDefaults.normalizeTenant(tenantId), lower(scopeType),
                id)
                || (AuditDefaults.SCOPE_TASK.equals(lower(scopeType))
                        && repository.existsByTenantIdAndSubScopeId(
                                AuditDefaults.normalizeTenant(tenantId),
                                id));
    }

    @Transactional(readOnly = true)
    public boolean scopedExistsAnyTenant(String scopeType, String scopeId) {
        String id = scopeId == null ? null : scopeId.trim();
        return repository.existsByScopeTypeAndScopeId(lower(scopeType), id)
                || (AuditDefaults.SCOPE_TASK.equals(lower(scopeType))
                        && repository.existsBySubScopeId(id));
    }

    /** Read one scoped entry back (POST response / tests). */
    @Transactional(readOnly = true)
    public ScopedAuditView scopedById(String tenantId, Long id,
                                      boolean includePayload) {
        return repository.findById(id)
                .filter(row -> AuditDefaults.normalizeTenant(tenantId)
                        .equals(row.getTenantId()))
                .map(row -> scopedView(row, includePayload))
                .orElse(null);
    }

    public ScopedAuditView scopedView(UnifiedAuditEntity row,
                                      boolean includePayload) {
        boolean user = AuditDefaults.ACTOR_USER.equals(row.getActorType());
        return new ScopedAuditView(
                AuditDefaults.AUDIT_ID_PREFIX + row.getId(), row.getId(),
                row.getScopeId(), row.getScopeType(), row.getSubScopeId(),
                row.getScopeDefinitionId(), row.getAuditType(),
                row.getSubType(), row.getDetail(),
                row.getCreatedAt() == null ? null
                        : row.getCreatedAt().toString(),
                user ? AuditDefaults.CREATION_USER
                        : AuditDefaults.CREATION_SYSTEM,
                user ? row.getActor() : null, row.getOutcome(),
                row.getCorrelationId(),
                includePayload ? parsePayload(row.getPayloadJson()) : null);
    }

    @Transactional(readOnly = true)
    public List<AuditView> query(String tenantId, Query query) {
        String tenant = AuditDefaults.normalizeTenant(tenantId);
        int limit = query == null || query.limit() <= 0 ? 100
                : Math.min(query.limit(), AuditDefaults.MAX_EXPORT);
        int offset = query == null ? 0 : Math.max(0, query.offset());
        Specification<UnifiedAuditEntity> spec = (root, cq, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("tenantId"), tenant));
            if (query != null) {
                eq(cb, predicates, root.get("category"),
                        upper(query.category()));
                eq(cb, predicates, root.get("actor"), query.actor());
                eq(cb, predicates, root.get("action"), query.action());
                eq(cb, predicates, root.get("resourceType"),
                        query.resourceType());
                eq(cb, predicates, root.get("resourceId"),
                        query.resourceId());
                eq(cb, predicates, root.get("outcome"),
                        upper(query.outcome()));
                if (query.from() != null) {
                    predicates.add(cb.greaterThanOrEqualTo(
                            root.get("createdAt"), query.from()));
                }
                if (query.to() != null) {
                    predicates.add(cb.lessThanOrEqualTo(
                            root.get("createdAt"), query.to()));
                }
                if (query.q() != null && !query.q().isBlank()) {
                    String like = "%" + query.q().trim().toLowerCase()
                            .replace("%", "\\%").replace("_", "\\_")
                            + "%";
                    predicates.add(cb.or(
                            cb.like(cb.lower(root.get("detail")), like),
                            cb.like(cb.lower(root.get("action")), like),
                            cb.like(cb.lower(root.get("actor")), like),
                            cb.like(cb.lower(root.get("resourceId")),
                                    like)));
                }
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        // Offset paging without a count query: page size = limit,
        // page index derived only when offset aligns; otherwise fetch
        // offset+limit and slice (bounded by MAX_EXPORT+offset cap).
        int fetch = Math.min(offset + limit, AuditDefaults.MAX_EXPORT);
        List<UnifiedAuditEntity> rows = repository.findAll(spec,
                PageRequest.of(0, Math.max(1, fetch),
                        Sort.by(Sort.Direction.DESC, "createdAt", "id")))
                .getContent();
        return rows.stream().skip(Math.min(offset, rows.size()))
                .limit(limit).map(UnifiedAuditService::view).toList();
    }

    public static AuditView view(UnifiedAuditEntity row) {
        return new AuditView(row.getId(), row.getTenantId(),
                row.getCategory(), row.getAction(), row.getActorType(),
                row.getActor(), row.getResourceType(), row.getResourceId(),
                row.getOutcome(), row.getDetail(), row.getScopeType(),
                row.getScopeId(), row.getSubScopeId(),
                row.getScopeDefinitionId(), row.getAuditType(),
                row.getSubType(), row.getCorrelationId(),
                row.getCreatedAt() == null ? null
                        : row.getCreatedAt().toString());
    }

    public static String redact(String detail) {
        if (detail == null) {
            return null;
        }
        // Bearer first: otherwise authorization: Bearer <token>
        // would redact only the word Bearer and leak the token.
        String out = BEARER.matcher(detail)
                .replaceAll("$1 [redacted]");
        out = SECRET_JSON.matcher(out)
                .replaceAll("$1\"[redacted]\"");
        return SECRET_ASSIGNMENT.matcher(out)
                .replaceAll("$1$2[redacted]");
    }

    /** Redacted payload JSON, or null when no payload was given. */
    String payloadJson(Map<String, Object> payload) {
        if (payload == null || payload.isEmpty()) {
            return null;
        }
        String json = mapper.writeValueAsString(redactPayload(payload));
        if (json.length() > MAX_PAYLOAD_JSON) {
            return "{\"truncated\":true,\"originalLength\":"
                    + json.length() + "}";
        }
        return json;
    }

    /**
     * Deep-redact a payload: credential-looking keys lose their value
     * (secret:// references stay, they are pointers not secrets) and
     * string values go through the assignment redactor.
     */
    static Object redactPayload(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey());
                Object v = entry.getValue();
                if (SECRET_KEY.matcher(key).matches()
                        && !(v instanceof String s
                                && s.startsWith("secret://"))) {
                    out.put(key, "[redacted]");
                } else {
                    out.put(key, redactPayload(v));
                }
            }
            return out;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(UnifiedAuditService::redactPayload)
                    .toList();
        }
        if (value instanceof String s) {
            return redact(s);
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parsePayload(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) {
            return null;
        }
        try {
            return mapper.readValue(payloadJson, Map.class);
        } catch (RuntimeException e) {
            return Map.of("unparsed", payloadJson);
        }
    }

    private static void require(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
    }

    private static void eq(jakarta.persistence.criteria.CriteriaBuilder cb,
                           List<Predicate> predicates,
                           jakarta.persistence.criteria.Path<String> path,
                           String value) {
        if (value != null && !value.isBlank()) {
            predicates.add(cb.equal(path, value.trim()));
        }
    }

    private static String normalizeCategory(String category) {
        String value = upper(category);
        return value != null && AuditDefaults.CATEGORIES.contains(value)
                ? value : AuditDefaults.CONFIG;
    }

    private static String normalizeActorType(String actorType, String actor) {
        String value = upper(actorType);
        if (AuditDefaults.ACTOR_ASYNC.equals(value)
                || AuditDefaults.ACTOR_SYSTEM.equals(value)
                || AuditDefaults.ACTOR_USER.equals(value)) {
            return value;
        }
        return actor == null || actor.isBlank() ? AuditDefaults.ACTOR_SYSTEM
                : AuditDefaults.ACTOR_USER;
    }

    private static String normalizeOutcome(String outcome) {
        String value = upper(outcome);
        return switch (value == null ? "" : value) {
            case AuditDefaults.ALLOW, AuditDefaults.DENY,
                    AuditDefaults.SUCCESS, AuditDefaults.FAILURE -> value;
            case "OK", "ALLOWED" -> AuditDefaults.SUCCESS;
            case "DENIED", "REJECTED" -> AuditDefaults.DENY;
            default -> AuditDefaults.SUCCESS;
        };
    }

    private static String upper(String value) {
        return value == null || value.isBlank() ? null
                : value.trim().toUpperCase();
    }

    private static String lower(String value) {
        return value == null || value.isBlank() ? null
                : value.trim().toLowerCase();
    }

    private static String blank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value
                : value.substring(0, max);
    }

    /**
     * Marker scan for backfill idempotency: same LIKE shape the hub
     * backfill used per row ({@code %source=<silo>#<id>;%}), batched
     * into one read of the tenant's marked details.
     */
    @Override
    @Transactional(readOnly = true)
    public java.util.Set<Long> mirroredSourceIds(String tenantId,
                                                 String source) {
        String tenant = AuditDefaults.normalizeTenant(tenantId);
        String prefix = "source=" + source + "#";
        Specification<UnifiedAuditEntity> spec = (root, cq, cb) -> cb.and(
                cb.equal(root.get("tenantId"), tenant),
                cb.like(root.get("detail"), "%" + prefix + "%"));
        java.util.Set<Long> ids = new java.util.HashSet<>();
        java.util.regex.Pattern marker = java.util.regex.Pattern.compile(
                java.util.regex.Pattern.quote(prefix) + "(\\d+);");
        for (UnifiedAuditEntity row : repository.findAll(spec)) {
            if (row.getDetail() == null) {
                continue;
            }
            java.util.regex.Matcher m = marker.matcher(row.getDetail());
            while (m.find()) {
                ids.add(Long.parseLong(m.group(1)));
            }
        }
        return ids;
    }
}
