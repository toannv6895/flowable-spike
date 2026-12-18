package com.example.spike.search.infrastructure.persistence;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.example.spike.search.application.SearchIndexPort;
import com.example.spike.search.domain.SearchConstants;
import com.example.spike.search.domain.SearchIndexItem;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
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
    private final ObjectMapper mapper = new ObjectMapper();

    public DbSearchIndexAdapter(WorkIndexItemRepository items,
                                WorkIndexVariableRepository variables,
                                WorkIndexParticipantRepository participants,
                                EntityManager entityManager) {
        this.items = items;
        this.variables = variables;
        this.participants = participants;
        this.entityManager = entityManager;
    }

    @Override
    @Transactional
    public void upsert(SearchIndexItem item) {
        WorkIndexItemEntity entity = items
                .findByTenantIdAndItemTypeAndItemId(item.tenantId(),
                        item.type(), item.id())
                .orElseGet(() -> {
                    WorkIndexItemEntity created =
                            new WorkIndexItemEntity();
                    created.setId(UUID.randomUUID().toString());
                    return created;
                });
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
                itemId).map(this::toItem);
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
        return query.getResultList().stream().map(this::toItem).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public long count(String tenantId) {
        return items.countByTenantId(tenantId);
    }

    private void replaceVariables(SearchIndexItem item) {
        variables.deleteByItem(item.tenantId(), item.type(), item.id());
        item.variables().forEach((name, value) -> {
            WorkIndexVariableEntity row = new WorkIndexVariableEntity();
            row.setId(UUID.randomUUID().toString());
            row.setTenantId(item.tenantId());
            row.setItemType(item.type());
            row.setItemId(item.id());
            row.setVariableName(name);
            if (value instanceof Boolean bool) {
                row.setValueType("boolean");
                row.setBooleanValue(bool);
                row.setTextValue(String.valueOf(bool));
            } else if (value instanceof Number number) {
                boolean integral = value instanceof Long
                        || value instanceof Integer
                        || value instanceof Short
                        || value instanceof Byte;
                row.setValueType(integral ? "long" : "double");
                row.setLongValue(number.longValue());
                row.setDoubleValue(number.doubleValue());
                row.setTextValue(String.valueOf(value));
            } else {
                row.setValueType("string");
                row.setTextValue(value == null ? null
                        : String.valueOf(value));
            }
            variables.save(row);
        });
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

    private SearchIndexItem toItem(WorkIndexItemEntity e) {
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
                variablesMap(e.getVariablesJson()), e.getSearchText(),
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
                        : value.isIntegralNumber() ? value.asLong()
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
