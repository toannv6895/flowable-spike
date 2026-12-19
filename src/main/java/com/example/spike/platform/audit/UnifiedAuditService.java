package com.example.spike.platform.audit;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import com.example.spike.platform.audit.quickwit.AuditEventDocument;
import com.example.spike.platform.audit.quickwit.AuditOutboxRepository;
import com.example.spike.platform.audit.quickwit.QuickwitProperties;
import jakarta.persistence.criteria.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Unified audit writer + tenant-scoped query. Writes run in their own
 * transaction so a denied action that rolls back still leaves a row;
 * audit failures never break the business action (logged instead).
 * Detail text is redacted for credential-looking assignments.
 */
@Service
public class UnifiedAuditService {

    private static final Logger LOG =
            LoggerFactory.getLogger(UnifiedAuditService.class);
    private static final Pattern SECRET_ASSIGNMENT = Pattern.compile(
            "(?i)(password|passwd|secret|token|api[-_]?key|authorization)"
                    + "(\\s*[:=]\\s*)(?!secret://)\\S+");

    public record AuditEvent(String tenantId, String category, String action,
                             String actorType, String actor,
                             String resourceType, String resourceId,
                             String outcome, String detail) {
        public static AuditEvent user(String tenant, String category,
                                      String action, String actor,
                                      String resourceType, String resourceId,
                                      String outcome, String detail) {
            return new AuditEvent(tenant, category, action,
                    actor == null || actor.isBlank()
                            ? AuditDefaults.ACTOR_SYSTEM
                            : AuditDefaults.ACTOR_USER,
                    actor, resourceType, resourceId, outcome, detail);
        }

        public static AuditEvent system(String tenant, String category,
                                        String action, String resourceType,
                                        String resourceId, String outcome,
                                        String detail) {
            return new AuditEvent(tenant, category, action,
                    AuditDefaults.ACTOR_SYSTEM, null, resourceType,
                    resourceId, outcome, detail);
        }

        public static AuditEvent async(String tenant, String category,
                                       String action, String resourceType,
                                       String resourceId, String outcome,
                                       String detail) {
            return new AuditEvent(tenant, category, action,
                    AuditDefaults.ACTOR_ASYNC, null, resourceType,
                    resourceId, outcome, detail);
        }
    }

    public record AuditView(Long id, String tenantId, String category,
                            String action, String actorType, String actor,
                            String resourceType, String resourceId,
                            String outcome, String detail,
                            String createdAt) {
    }

    public record Query(String category, String actor, String action,
                        String resourceType, String resourceId,
                        String outcome, Instant from, Instant to,
                        int limit, int offset) {
    }

    private final UnifiedAuditRepository repository;
    private final AuditOutboxRepository outboxRepository;
    private final QuickwitProperties quickwitProperties;
    private final AuditEventDocument auditEventDocument;

    public UnifiedAuditService(UnifiedAuditRepository repository,
                               AuditOutboxRepository outboxRepository,
                               QuickwitProperties quickwitProperties,
                               AuditEventDocument auditEventDocument) {
        this.repository = repository;
        this.outboxRepository = outboxRepository;
        this.quickwitProperties = quickwitProperties;
        this.auditEventDocument = auditEventDocument;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Long record(AuditEvent event) {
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
            row.setDetail(truncate(redact(event.detail()), 2000));
            UnifiedAuditEntity saved = repository.save(row);
            // Transactional outbox for the Quickwit projection: same
            // REQUIRES_NEW transaction, payload built from the saved
            // (already redacted) row. Capture is independent of
            // Quickwit being enabled, so enabling it later loses
            // nothing. A capture failure fails the audit write and is
            // logged below like any other audit failure.
            if (quickwitProperties.isCaptureEnabled()) {
                outboxRepository.save(
                        auditEventDocument.newOutboxRow(saved));
            }
            return saved.getId();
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
                row.getOutcome(), row.getDetail(),
                row.getCreatedAt() == null ? null
                        : row.getCreatedAt().toString());
    }

    static String redact(String detail) {
        if (detail == null) {
            return null;
        }
        return SECRET_ASSIGNMENT.matcher(detail)
                .replaceAll("$1$2[redacted]");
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

    private static String blank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value
                : value.substring(0, max);
    }
}
