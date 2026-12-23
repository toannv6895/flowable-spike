package com.example.spike.page.application;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.example.spike.form.api.PageDefinitionPort;
import com.example.spike.page.infrastructure.persistence.PageDefinitionRepository;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * Adapter for form's {@link PageDefinitionPort}. {@code getRequired}
 * delegates to the definition service (tenant normalisation and the
 * not-found exception are unchanged); the raw-JSON methods query the
 * repository with the exact tenant and never parse, so missing or
 * broken JSON keeps the component-permission fail-closed semantics.
 * No transaction annotation of its own.
 */
@Component
public class PageDefinitionAdapter implements PageDefinitionPort {

    private final PageDefinitionService definitionService;
    private final PageDefinitionRepository repository;

    public PageDefinitionAdapter(PageDefinitionService definitionService,
                                 PageDefinitionRepository repository) {
        this.definitionService = definitionService;
        this.repository = repository;
    }

    @Override
    public JsonNode getRequired(String tenantId, String key) {
        return definitionService.getRequired(tenantId, key, null);
    }

    @Override
    public String definitionJson(String tenantId, String key) {
        return repository
                .findFirstByTenantIdAndPageKeyOrderByVersionDesc(tenantId, key)
                .map(entity -> entity.getDefinitionJson()).orElse(null);
    }

    @Override
    public List<String> latestDefinitionJsons(String tenantId) {
        Set<String> seen = new HashSet<>();
        List<String> definitions = new ArrayList<>();
        repository.findByTenantIdOrderByPageKeyAscVersionDesc(tenantId)
                .forEach(entity -> {
                    if (seen.add(entity.getPageKey())) {
                        definitions.add(entity.getDefinitionJson());
                    }
                });
        return definitions;
    }
}
