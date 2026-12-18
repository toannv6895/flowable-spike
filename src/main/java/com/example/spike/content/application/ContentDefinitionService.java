package com.example.spike.content.application;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.content.domain.ContentConstants;
import com.example.spike.content.domain.ContentException;
import com.example.spike.content.infrastructure.persistence.ContentDefinitionEntity;
import com.example.spike.content.infrastructure.persistence.ContentDefinitionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Document/content definitions (content types). This batch seeds the
 * three observed defaults per tenant on first use; authoring document
 * models in Design is DOC-04.
 */
@Service
public class ContentDefinitionService {

    private final ContentDefinitionRepository repository;

    public ContentDefinitionService(ContentDefinitionRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public List<ContentDefinitionEntity> list(String tenant) {
        ensureDefaults(tenant);
        return repository.findByTenantIdOrderByNameAsc(tenant);
    }

    /** Latest definition per key, as {items:[{id,key,name}]} views. */
    @Transactional
    public Map<String, Object> listView(String tenant) {
        Map<String, ContentDefinitionEntity> latestByKey = new LinkedHashMap<>();
        for (ContentDefinitionEntity definition : list(tenant)) {
            latestByKey.merge(definition.getDefinitionKey(), definition,
                    (a, b) -> a.getVersion() >= b.getVersion() ? a : b);
        }
        List<Map<String, Object>> items = latestByKey.values().stream()
                .map(d -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", d.getId());
                    item.put("key", d.getDefinitionKey());
                    item.put("name", d.getName());
                    return item;
                })
                .toList();
        return Map.of("items", items);
    }

    /** Validate a definitionId for attach; null clears the type. */
    @Transactional
    public ContentDefinitionEntity required(String tenant, String definitionId) {
        ensureDefaults(tenant);
        return repository.findByIdAndTenantId(definitionId, tenant)
                .orElseThrow(() -> ContentException.invalid(
                        ContentConstants.PROBLEM_DEFINITION_NOT_FOUND,
                        "Document definition " + definitionId + " not found"));
    }

    /** id -> name for view mapping; unknown ids resolve to null. */
    @Transactional
    public Map<String, String> namesById(String tenant) {
        Map<String, String> names = new HashMap<>();
        for (ContentDefinitionEntity definition : list(tenant)) {
            names.put(definition.getId(), definition.getName());
        }
        return names;
    }

    private void ensureDefaults(String tenant) {
        Instant now = Instant.now();
        for (ContentConstants.DefaultDefinition def
                : ContentConstants.DEFAULT_DEFINITIONS) {
            if (!repository.existsByTenantIdAndDefinitionKey(tenant, def.key())) {
                repository.save(new ContentDefinitionEntity(
                        UUID.randomUUID().toString(), tenant, def.key(),
                        def.name(), 1, now));
            }
        }
    }
}
