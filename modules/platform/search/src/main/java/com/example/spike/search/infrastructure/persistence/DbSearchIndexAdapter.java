package com.example.spike.search.infrastructure.persistence;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.example.spike.search.application.ExtractorDefinition;
import com.example.spike.search.application.SearchIndexPort;
import com.example.spike.search.api.SearchConstants;
import com.example.spike.search.domain.SearchIndexItem;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.IncorrectResultSizeDataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * DB read-model adapter for {@link SearchIndexPort} (H2 local,
 * PostgreSQL AWS). Text search is tokenised {@code LIKE} over
 * {@code search_text} — deliberately not full-text/BM25; that arrives
 * with the external engine Olivia chooses later.
 */
@Component
public class DbSearchIndexAdapter implements SearchIndexPort {

    private final WorkIndexItemRepository items;
    private final WorkIndexVariableRepository variables;
    private final WorkIndexParticipantRepository participants;
    private final EntityManager entityManager;
    private final TransactionTemplate upsertTx;
    private final ObjectMapper mapper = new ObjectMapper();

    public DbSearchIndexAdapter(WorkIndexItemRepository items,
                                WorkIndexVariableRepository variables,
                                WorkIndexParticipantRepository participants,
                                EntityManager entityManager,
                                PlatformTransactionManager transactionManager) {
        this.items = items;
        this.variables = variables;
        this.participants = participants;
        this.entityManager = entityManager;
        // Each upsert attempt runs in its own transaction so a
        // concurrent-insert race can be retried cleanly: joining a
        // caller transaction would leave it rollback-only after the
        // unique-key violation, with no way to re-read the winner.
        this.upsertTx = new TransactionTemplate(transactionManager);
        this.upsertTx.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Upsert with retry on the concurrent-insert race: live
     * after-commit refresh and a rebuild (or two refreshes) can
     * upsert the same item at once. Both find no row, both insert;
     * the V9 unique keys let one win and the loser retries in a
     * fresh transaction, where it finds the winner's row and
     * updates it (or loses to the newer-row guard). Without the
     * retry the loser failed the whole rebuild (Hub flake
     * 2026-12-24: "Query did not return a unique result").
     */
    @Override
    public boolean upsert(SearchIndexItem item) {
        RuntimeException lastRace = null;
        // Bounded retry with backoff: each attempt replaces the
        // variable/participant rows, so many simultaneous writers
        // of one item can collide several times before one wins;
        // the bound keeps a genuinely broken write failing loudly.
        for (int attempt = 0; attempt < 20; attempt++) {
            try {
                Boolean written = upsertTx.execute(
                        status -> upsertOnce(item));
                return Boolean.TRUE.equals(written);
            } catch (RuntimeException e) {
                if (!isConcurrentInsertRace(e)) {
                    throw e;
                }
                lastRace = e;
                try {
                    Thread.sleep(Math.min(5L * (attempt + 1), 50L));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
        throw lastRace;
    }

    private static boolean isConcurrentInsertRace(RuntimeException e) {
        for (Throwable cause = e; cause != null;
                cause = cause.getCause()) {
            if (cause instanceof DataIntegrityViolationException
                    || cause instanceof
                            IncorrectResultSizeDataAccessException
                    || cause.getClass().getSimpleName()
                            .equals("ConstraintViolationException")) {
                return true;
            }
        }
        return false;
    }

    private boolean upsertOnce(SearchIndexItem item) {
        WorkIndexItemEntity entity = items
                .findByTenantIdAndItemTypeAndItemId(item.tenantId(),
                        item.type(), item.id())
                .orElseGet(() -> {
                    WorkIndexItemEntity created =
                            new WorkIndexItemEntity();
                    created.setId(UUID.randomUUID().toString());
                    return created;
                });
        // Newer-row guard: a snapshot built before a live refresh
        // or an extractor scrub (both bump indexedAt) must not
        // overwrite the newer row — that is how a rebuild used to
        // resurrect deleted items and scrubbed variables.
        if (entity.getIndexedAt() != null && item.indexedAt() != null
                && entity.getIndexedAt().isAfter(item.indexedAt())) {
            return false;
        }
        entity.setTenantId(item.tenantId());
        entity.setItemType(item.type());
        entity.setItemId(item.id());
        entity.setDefinitionKey(item.definitionKey());
        entity.setDefinitionName(item.definitionName());
        entity.setName(truncate(item.name(), 2000));
        entity.setBusinessKey(item.businessKey());
        entity.setBusinessStatus(item.businessStatus());
        entity.setState(item.state());
        entity.setStatus(item.status());
        entity.setAssignee(item.assignee());
        entity.setOwner(item.owner());
        entity.setStartedBy(item.startedBy());
        entity.setParentId(item.parentId());
        entity.setScopeType(item.scopeType());
        entity.setCandidateUsersJson(json(item.candidateUsers()));
        entity.setCandidateGroupsJson(json(item.candidateGroups()));
        entity.setParticipantsJson(json(item.participants()));
        entity.setWatchersJson(json(item.watchers()));
        entity.setPolicyKeysJson(json(new ArrayList<>(item.policyKeys())));
        entity.setVariablesJson(json(item.variables()));
        entity.setSearchText(item.searchText());
        entity.setStartTime(item.startTime());
        entity.setEndTime(item.endTime());
        entity.setDueDate(item.dueDate());
        entity.setCompleted(item.completed());
        entity.setDeleted(item.deleted());
        entity.setIndexedAt(item.indexedAt());
        items.save(entity);
        replaceVariables(item);
        replaceParticipants(item);
        // Flush inside the attempt so a unique-key violation from a
        // concurrent insert surfaces here (and is retried by the
        // caller) instead of at commit, after the retry boundary.
        entityManager.flush();
        return true;
    }

    @Override
    @Transactional
    public void delete(String tenantId, String type, String itemId) {
        variables.deleteByItem(tenantId, type, itemId);
        participants.deleteByItem(tenantId, type, itemId);
        items.findByTenantIdAndItemTypeAndItemId(tenantId, type, itemId)
                .ifPresent(items::delete);
    }

    @Override
    @Transactional
    public void deleteTenant(String tenantId) {
        variables.deleteByTenantId(tenantId);
        participants.deleteByTenantId(tenantId);
        items.deleteByTenantId(tenantId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SearchIndexItem> find(String tenantId, String type,
                                          String itemId) {
        return items.findByTenantIdAndItemTypeAndItemId(tenantId, type,
                itemId).map(entity -> toItem(entity,
                        extractedOf(tenantId, List.of(entity))
                                .getOrDefault(itemRefKey(entity),
                                        Extracted.empty())));
    }

    @Override
    @Transactional(readOnly = true)
    public List<SearchIndexItem> query(Criteria criteria) {
        StringBuilder jpql = new StringBuilder(
                "select e from WorkIndexItemEntity e"
                        + " where e.tenantId = :tenant");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("tenant", criteria.tenantId());
        if (criteria.types() != null && !criteria.types().isEmpty()) {
            jpql.append(" and e.itemType in :types");
            params.put("types", criteria.types());
        }
        if (!criteria.includeDeleted()) {
            jpql.append(" and e.deleted = false");
        }
        if (present(criteria.definitionKey())) {
            jpql.append(" and e.definitionKey = :definitionKey");
            params.put("definitionKey", criteria.definitionKey());
        }
        if (present(criteria.state())) {
            jpql.append(" and e.state = :state");
            params.put("state", criteria.state());
        }
        if (present(criteria.status())) {
            jpql.append(" and e.status = :status");
            params.put("status", criteria.status());
        }
        if (present(criteria.assignee())) {
            jpql.append(" and e.assignee = :assignee");
            params.put("assignee", criteria.assignee());
        }
        if (criteria.from() != null) {
            jpql.append(" and e.startTime >= :from");
            params.put("from", criteria.from());
        }
        if (criteria.to() != null) {
            jpql.append(" and e.startTime < :to");
            params.put("to", criteria.to());
        }
        if (present(criteria.text())) {
            int i = 0;
            for (String token : criteria.text().toLowerCase()
                    .split("\\s+")) {
                if (token.isBlank()) {
                    continue;
                }
                String param = "text" + i++;
                jpql.append(" and lower(e.searchText) like :")
                        .append(param).append(" escape '\\'");
                params.put(param, "%" + escapeLike(token) + "%");
            }
        }
        jpql.append(" order by e.startTime desc, e.itemId asc");
        TypedQuery<WorkIndexItemEntity> query = entityManager
                .createQuery(jpql.toString(), WorkIndexItemEntity.class);
        params.forEach(query::setParameter);
        List<WorkIndexItemEntity> entities = query.getResultList();
        Map<String, Extracted> extracted =
                extractedOf(criteria.tenantId(), entities);
        return entities.stream()
                .map(entity -> toItem(entity, extracted.getOrDefault(
                        itemRefKey(entity), Extracted.empty())))
                .toList();
    }

    private String itemRefKey(WorkIndexItemEntity entity) {
        return entity.getItemType() + "\n" + entity.getItemId();
    }

    /** Custom fields + virtual provenance read from EAV rows. */
    private record Extracted(
            Map<String, SearchIndexItem.CustomField> customFields,
            Map<String, SearchIndexItem.Provenance>
                    virtualProvenance) {

        static Extracted empty() {
            return new Extracted(Map.of(), Map.of());
        }
    }

    /**
     * Extracted rows for a batch of items, one query per chunk:
     * custom-field rows (field_name &lt;&gt; '') plus virtual rows
     * stamped with an extractor key (QA D1 provenance). Legacy
     * variable rows (field_name = '', extractor_key null) carry
     * no provenance and are not read here.
     */
    private Map<String, Extracted> extractedOf(
            String tenantId, List<WorkIndexItemEntity> entities) {
        Map<String, Extracted> result = new LinkedHashMap<>();
        if (entities.isEmpty()) {
            return result;
        }
        List<String> ids = entities.stream()
                .map(WorkIndexItemEntity::getItemId).distinct()
                .toList();
        for (int from = 0; from < ids.size(); from += 500) {
            List<String> chunk = ids.subList(from,
                    Math.min(from + 500, ids.size()));
            List<WorkIndexVariableEntity> rows = entityManager
                    .createQuery("select v from "
                            + "WorkIndexVariableEntity v"
                            + " where v.tenantId = :tenant"
                            + " and (v.fieldName <> ''"
                            + " or v.extractorKey is not null)"
                            + " and v.itemId in :ids",
                            WorkIndexVariableEntity.class)
                    .setParameter("tenant", tenantId)
                    .setParameter("ids", chunk)
                    .getResultList();
            for (WorkIndexVariableEntity row : rows) {
                Extracted extracted = result.computeIfAbsent(
                        row.getItemType() + "\n" + row.getItemId(),
                        key -> new Extracted(new LinkedHashMap<>(),
                                new LinkedHashMap<>()));
                if (row.getFieldName() != null
                        && !row.getFieldName().isEmpty()) {
                    extracted.customFields().put(row.getFieldName(),
                            new SearchIndexItem.CustomField(
                                    row.getFieldName(),
                                    typedValue(row),
                                    row.getAnalyzer(),
                                    row.getExtractorKey(),
                                    row.getExtractorVersion() == null
                                            ? 0 : row
                                                    .getExtractorVersion()));
                } else if (row.getExtractorKey() != null) {
                    extracted.virtualProvenance().put(
                            row.getVariableName(),
                            new SearchIndexItem.Provenance(
                                    row.getExtractorKey(),
                                    row.getExtractorVersion() == null
                                            ? 0 : row
                                                    .getExtractorVersion()));
                }
            }
        }
        return result;
    }

    /** Extracted rows of one item via the repository (scrub). */
    private Extracted extractedOfItem(String tenantId, String type,
                                      String itemId) {
        Map<String, SearchIndexItem.CustomField> custom =
                new LinkedHashMap<>();
        Map<String, SearchIndexItem.Provenance> provenance =
                new LinkedHashMap<>();
        for (WorkIndexVariableEntity row : variables
                .findByTenantIdAndItemTypeAndItemId(tenantId, type,
                        itemId)) {
            if (row.getFieldName() != null
                    && !row.getFieldName().isEmpty()) {
                custom.put(row.getFieldName(),
                        new SearchIndexItem.CustomField(
                                row.getFieldName(), typedValue(row),
                                row.getAnalyzer(),
                                row.getExtractorKey(),
                                row.getExtractorVersion() == null ? 0
                                        : row.getExtractorVersion()));
            } else if (row.getExtractorKey() != null) {
                provenance.put(row.getVariableName(),
                        new SearchIndexItem.Provenance(
                                row.getExtractorKey(),
                                row.getExtractorVersion() == null ? 0
                                        : row.getExtractorVersion()));
            }
        }
        return new Extracted(custom, provenance);
    }

    private Object typedValue(WorkIndexVariableEntity row) {
        return switch (row.getValueType() == null ? "string"
                : row.getValueType()) {
            case "boolean" -> row.getBooleanValue();
            case "long" -> row.getLongValue();
            case "double" -> row.getDoubleValue();
            case "date" -> row.getDateValue();
            default -> row.getTextValue();
        };
    }

    @Override
    @Transactional(readOnly = true)
    public long count(String tenantId) {
        return items.countByTenantId(tenantId);
    }

    private void replaceVariables(SearchIndexItem item) {
        variables.deleteByItem(item.tenantId(), item.type(), item.id());
        item.variables().forEach((name, value) -> {
            WorkIndexVariableEntity row = variableRow(item, name);
            row.setFieldName("");
            // QA D1 provenance stamp: model virtual variables
            // carry their definition key/version on the
            // field_name = '' row; legacy variables stay null so
            // a model scrub can never delete them.
            SearchIndexItem.Provenance provenance =
                    item.virtualProvenance().get(name);
            if (provenance != null) {
                row.setExtractorKey(provenance.extractorKey());
                row.setExtractorVersion(
                        provenance.extractorVersion());
            }
            fillTypedValue(row, value);
            variables.save(row);
        });
        // Custom fields (B6, D4): same EAV table, told apart by
        // field_name = declared field, stamped with analyzer +
        // extractor provenance for typed query and precise scrub.
        item.customFields().forEach((field, custom) -> {
            WorkIndexVariableEntity row = variableRow(item, field);
            row.setFieldName(field);
            row.setAnalyzer(custom.analyzer());
            row.setExtractorKey(custom.extractorKey());
            row.setExtractorVersion(custom.extractorVersion());
            fillTypedValue(row, custom.value());
            variables.save(row);
        });
    }

    private WorkIndexVariableEntity variableRow(SearchIndexItem item,
                                                String name) {
        WorkIndexVariableEntity row = new WorkIndexVariableEntity();
        row.setId(UUID.randomUUID().toString());
        row.setTenantId(item.tenantId());
        row.setItemType(item.type());
        row.setItemId(item.id());
        row.setVariableName(name);
        return row;
    }

    private void fillTypedValue(WorkIndexVariableEntity row,
                                Object value) {
        if (value instanceof Boolean bool) {
            row.setValueType("boolean");
            row.setBooleanValue(bool);
            row.setTextValue(String.valueOf(bool));
        } else if (value instanceof Instant instant) {
            row.setValueType("date");
            row.setDateValue(instant);
            row.setTextValue(instant.toString());
        } else if (value instanceof Number number) {
            boolean integral = value instanceof Long
                    || value instanceof Integer
                    || value instanceof Short
                    || value instanceof Byte;
            // QA D9: BigInteger/BigDecimal beyond long range keep
            // exact text + double approximation, never a wrapped
            // long_value.
            Long exactLong = null;
            if (integral) {
                exactLong = number.longValue();
            } else if (number instanceof java.math.BigInteger big) {
                try {
                    exactLong = big.longValueExact();
                    integral = true;
                } catch (ArithmeticException overflow) {
                    exactLong = null;
                }
            } else if (number instanceof java.math.BigDecimal dec
                    && dec.stripTrailingZeros().scale() <= 0) {
                try {
                    exactLong = dec.longValueExact();
                    integral = true;
                } catch (ArithmeticException overflow) {
                    exactLong = null;
                }
            }
            row.setValueType(integral ? "long" : "double");
            row.setLongValue(exactLong);
            row.setDoubleValue(number.doubleValue());
            row.setTextValue(String.valueOf(value));
        } else {
            row.setValueType("string");
            row.setTextValue(value == null ? null
                    : String.valueOf(value));
        }
    }

    private void replaceParticipants(SearchIndexItem item) {
        participants.deleteByItem(item.tenantId(), item.type(), item.id());
        addParticipants(item, SearchConstants.REL_CANDIDATE_USER,
                item.candidateUsers());
        addParticipants(item, SearchConstants.REL_CANDIDATE_GROUP,
                item.candidateGroups());
        addParticipants(item, SearchConstants.REL_PARTICIPANT,
                item.participants());
        addParticipants(item, SearchConstants.REL_WATCHER,
                item.watchers());
    }

    private void addParticipants(SearchIndexItem item, String relation,
                                 List<String> principals) {
        for (String principal : new LinkedHashSet<>(principals)) {
            if (principal == null || principal.isBlank()) {
                continue;
            }
            WorkIndexParticipantEntity row =
                    new WorkIndexParticipantEntity();
            row.setId(UUID.randomUUID().toString());
            row.setTenantId(item.tenantId());
            row.setItemType(item.type());
            row.setItemId(item.id());
            row.setRelation(relation);
            row.setPrincipal(principal);
            participants.save(row);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.List<String> staleCandidates(
            String tenantId, String type, Set<String> seenIds,
            Instant indexedBefore) {
        return items.findByTenantIdAndItemType(tenantId, type).stream()
                .filter(e -> !seenIds.contains(e.getItemId()))
                .filter(e -> e.getIndexedAt() == null
                        || e.getIndexedAt().isBefore(indexedBefore))
                .map(WorkIndexItemEntity::getItemId)
                .toList();
    }

    /**
     * Legacy scrub: only legacy variable rows (field_name = '',
     * extractor_key null) are removed. A model virtual variable
     * or custom field of the same name is another mode/owner and
     * survives (QA D1 cross-mode rule).
     */
    @Override
    @Transactional
    public ScrubResult scrubVariables(
            String tenantId, Collection<ItemRef> refs,
            Set<String> removedNames,
            java.util.function.Function<SearchIndexItem, String>
                    searchTextOf) {
        if (removedNames.isEmpty() || refs.isEmpty()) {
            return new ScrubResult(0, 0);
        }
        long itemsChanged = 0;
        long variablesRemoved = 0;
        for (ItemRef ref : refs) {
            var found = items.findByTenantIdAndItemTypeAndItemId(
                    tenantId, ref.type(), ref.itemId());
            if (found.isEmpty()) {
                continue;
            }
            WorkIndexItemEntity entity = found.get();
            Extracted extracted = extractedOfItem(tenantId,
                    ref.type(), ref.itemId());
            // Names a model definition produced are not legacy's
            // to scrub, even when the legacy target name matches.
            Set<String> legacyRemoved = new LinkedHashSet<>(
                    removedNames);
            legacyRemoved.removeAll(
                    extracted.virtualProvenance().keySet());
            Map<String, Object> kept = new LinkedHashMap<>(
                    variablesMap(entity.getVariablesJson()));
            long before = kept.size();
            kept.keySet().removeAll(legacyRemoved);
            List<WorkIndexVariableEntity> rows = variables
                    .findByTenantIdAndItemTypeAndItemId(tenantId,
                            ref.type(), ref.itemId()).stream()
                    .filter(row -> (row.getFieldName() == null
                                    || row.getFieldName().isEmpty())
                            && row.getExtractorKey() == null
                            && legacyRemoved.contains(
                                    row.getVariableName()))
                    .toList();
            if (kept.size() == before && rows.isEmpty()) {
                continue;
            }
            variables.deleteAll(rows);
            SearchIndexItem scrubbed = toItem(entity, extracted)
                    .withVariables(kept, null);
            entity.setVariablesJson(json(kept));
            entity.setSearchText(searchTextOf.apply(scrubbed));
            // Bump indexedAt: pre-scrub snapshots lose the upsert
            // guard against this row from now on.
            entity.setIndexedAt(scrubbed.indexedAt());
            items.save(entity);
            itemsChanged++;
            variablesRemoved += Math.max(before - kept.size(),
                    rows.size());
        }
        return new ScrubResult(itemsChanged, variablesRemoved);
    }

    /**
     * QA D1 scrub: candidate items come only from rows this
     * definition stamped (extractor_key = scope key), split by
     * mode; each candidate must also lie inside the scope
     * (extended type incl. inheriting tasks, scope definition
     * keys against own/parent definition). Legacy rows
     * (extractor_key null) and other definitions' same-named
     * targets are never deleted. No tenant-wide variables_json
     * name scan.
     */
    @Override
    @Transactional
    public ScrubResult scrubExtractor(
            String tenantId, ScrubScope scope,
            java.util.function.Function<SearchIndexItem, String>
                    searchTextOf) {
        if (scope.extractorKey() == null
                || scope.removedVariableTargets().isEmpty()
                        && scope.removedCustomTargets().isEmpty()) {
            return new ScrubResult(0, 0);
        }
        Map<ItemRef, List<WorkIndexVariableEntity>> stamped =
                new LinkedHashMap<>();
        for (WorkIndexVariableEntity row : variables
                .findByTenantIdAndExtractorKey(tenantId,
                        scope.extractorKey())) {
            boolean customRow = row.getFieldName() != null
                    && !row.getFieldName().isEmpty();
            boolean removed = customRow
                    ? scope.removedCustomTargets()
                            .contains(row.getFieldName())
                    : scope.removedVariableTargets()
                            .contains(row.getVariableName());
            if (removed) {
                stamped.computeIfAbsent(new ItemRef(
                                row.getItemType(), row.getItemId()),
                        key -> new ArrayList<>()).add(row);
            }
        }
        long itemsChanged = 0;
        long removed = 0;
        for (Map.Entry<ItemRef, List<WorkIndexVariableEntity>> entry
                : stamped.entrySet()) {
            ItemRef ref = entry.getKey();
            var found = items.findByTenantIdAndItemTypeAndItemId(
                    tenantId, ref.type(), ref.itemId());
            if (found.isEmpty()) {
                continue;
            }
            WorkIndexItemEntity entity = found.get();
            if (!inScrubScope(tenantId, entity, scope)) {
                continue;
            }
            Extracted extracted = extractedOfItem(tenantId,
                    ref.type(), ref.itemId());
            Map<String, Object> kept = new LinkedHashMap<>(
                    variablesMap(entity.getVariablesJson()));
            Map<String, SearchIndexItem.CustomField> custom =
                    new LinkedHashMap<>(extracted.customFields());
            Map<String, SearchIndexItem.Provenance> provenance =
                    new LinkedHashMap<>(
                            extracted.virtualProvenance());
            long before = kept.size() + custom.size();
            for (WorkIndexVariableEntity row : entry.getValue()) {
                boolean customRow = row.getFieldName() != null
                        && !row.getFieldName().isEmpty();
                if (customRow) {
                    SearchIndexItem.CustomField field =
                            custom.get(row.getFieldName());
                    if (field != null && scope.extractorKey()
                            .equals(field.extractorKey())) {
                        custom.remove(row.getFieldName());
                    }
                } else {
                    SearchIndexItem.Provenance stamp =
                            provenance.get(row.getVariableName());
                    if (stamp != null && scope.extractorKey()
                            .equals(stamp.extractorKey())) {
                        kept.remove(row.getVariableName());
                        provenance.remove(row.getVariableName());
                    }
                }
            }
            variables.deleteAll(entry.getValue());
            SearchIndexItem scrubbed = toItem(entity, extracted)
                    .withExtracted(kept, custom, provenance, null);
            entity.setVariablesJson(json(kept));
            entity.setSearchText(searchTextOf.apply(scrubbed));
            entity.setIndexedAt(scrubbed.indexedAt());
            items.save(entity);
            itemsChanged++;
            removed += before - kept.size() - custom.size();
        }
        return new ScrubResult(itemsChanged, removed);
    }

    /**
     * Scope gate for scrub candidates (QA D1): extended type
     * (tasks inherit case/process definitions via scopeType) and
     * scope definition keys against own/parent definition key.
     * A task whose parent row is missing cannot be proven
     * unrelated; its stamped row already proves this definition
     * produced the target, so it stays in scope.
     */
    private boolean inScrubScope(String tenantId,
                                 WorkIndexItemEntity entity,
                                 ScrubScope scope) {
        boolean direct = switch (scope.extendsType() == null
                ? "" : scope.extendsType()) {
            case ExtractorDefinition.EXTENDS_TASKS ->
                    SearchConstants.TYPE_TASK.equals(
                            entity.getItemType());
            case ExtractorDefinition.EXTENDS_CASE_INSTANCES ->
                    SearchConstants.TYPE_CASE.equals(
                            entity.getItemType());
            case ExtractorDefinition.EXTENDS_PROCESS_INSTANCES ->
                    SearchConstants.TYPE_PROCESS.equals(
                            entity.getItemType());
            case ExtractorDefinition.EXTENDS_WORK -> true;
            default -> false;
        };
        boolean inheritedTask = SearchConstants.TYPE_TASK
                .equals(entity.getItemType())
                && (ExtractorDefinition.EXTENDS_CASE_INSTANCES
                            .equals(scope.extendsType())
                            && "cmmn".equals(entity.getScopeType())
                        || ExtractorDefinition
                                    .EXTENDS_PROCESS_INSTANCES
                                    .equals(scope.extendsType())
                            && "bpmn".equals(entity.getScopeType()));
        if (!direct && !inheritedTask) {
            return false;
        }
        if (scope.scopeDefinitionKeys().isEmpty()
                || scope.scopeDefinitionKeys()
                        .contains(entity.getDefinitionKey())) {
            return true;
        }
        if (SearchConstants.TYPE_TASK.equals(entity.getItemType())
                && entity.getParentId() != null) {
            List<WorkIndexItemEntity> parents = items
                    .findByTenantIdAndItemId(tenantId,
                            entity.getParentId());
            return parents.isEmpty() || parents.stream().anyMatch(
                    parent -> scope.scopeDefinitionKeys()
                            .contains(parent.getDefinitionKey()));
        }
        return false;
    }

    @Override
    @Transactional
    public PurgeResult purgeOrphans(String tenantId) {
        return new PurgeResult(variables.deleteOrphans(tenantId),
                participants.deleteOrphans(tenantId));
    }

    private SearchIndexItem toItem(WorkIndexItemEntity e,
                                   Extracted extracted) {
        return new SearchIndexItem(e.getTenantId(), e.getItemType(),
                e.getItemId(), e.getDefinitionKey(),
                e.getDefinitionName(), e.getName(), e.getBusinessKey(),
                e.getBusinessStatus(), e.getState(), e.getStatus(),
                e.getAssignee(), e.getOwner(), e.getStartedBy(),
                e.getParentId(), e.getScopeType(),
                stringList(e.getCandidateUsersJson()),
                stringList(e.getCandidateGroupsJson()),
                stringList(e.getParticipantsJson()),
                stringList(e.getWatchersJson()),
                new LinkedHashSet<>(stringList(e.getPolicyKeysJson())),
                variablesMap(e.getVariablesJson()),
                extracted.customFields(),
                extracted.virtualProvenance(), Map.of(),
                e.getSearchText(),
                e.getStartTime(), e.getEndTime(), e.getDueDate(),
                e.isCompleted(), e.isDeleted(), e.getIndexedAt());
    }

    private String json(Object value) {
        try {
            return mapper.writeValueAsString(value == null
                    ? List.of() : value);
        } catch (RuntimeException e) {
            return "[]";
        }
    }

    private List<String> stringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> result = new ArrayList<>();
            for (JsonNode node : mapper.readTree(json)) {
                result.add(node.asText());
            }
            return List.copyOf(result);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private Map<String, Object> variablesMap(String json) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (json == null || json.isBlank()) {
            return result;
        }
        try {
            mapper.readTree(json).properties().forEach(entry -> {
                JsonNode value = entry.getValue();
                Object converted = value.isNull() ? null
                        : value.isBoolean() ? value.asBoolean()
                        : value.isIntegralNumber()
                                ? value.canConvertToLong()
                                        ? value.asLong()
                                        : value.decimalValue()
                        : value.isNumber() ? value.asDouble()
                        : value.asText();
                result.put(entry.getKey(), converted);
            });
        } catch (RuntimeException ignored) {
            // Corrupt snapshot reads as no variables; rebuild repairs.
        }
        return result;
    }

    private boolean present(String value) {
        return value != null && !value.isBlank();
    }

    private String escapeLike(String token) {
        return token.replace("\\", "\\\\").replace("%", "\\%")
                .replace("_", "\\_");
    }

    private String truncate(String value, int max) {
        return value == null || value.length() <= max ? value
                : value.substring(0, max);
    }
}
