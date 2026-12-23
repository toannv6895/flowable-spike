package com.example.spike.sla.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.sla.api.SlaDefinitions;
import com.example.spike.sla.domain.SlaDefinition;
import com.example.spike.sla.infrastructure.persistence.SlaDefinitionEntity;
import com.example.spike.sla.infrastructure.persistence.SlaDefinitionRepository;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * SlaDefinitions over the definition service (and its repository
 * for reference-scan rows, same query and order the design scanner
 * used before); no transaction annotation of its own (step 6c).
 */
@Service
public class SlaDefinitionsAdapter implements SlaDefinitions {

    private final SlaDefinitionService definitions;
    private final SlaDefinitionRepository repository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public SlaDefinitionsAdapter(SlaDefinitionService definitions,
                                 SlaDefinitionRepository repository) {
        this.definitions = definitions;
        this.repository = repository;
    }

    @Override
    public Snapshot snapshot(String tenant, String key) {
        SlaDefinition definition =
                definitions.getRequired(tenant, key, null);
        return new Snapshot(objectMapper.valueToTree(definition),
                definition.version());
    }

    @Override
    public int deployDefinition(String tenant, JsonNode content,
                                String actor) {
        return definitions.deploy(tenant, content, actor).version();
    }

    @Override
    public void requireDefinition(String tenant, String key) {
        definitions.getRequired(tenant, key, null);
    }

    @Override
    public List<DefinitionSummary> listDefinitions(String tenant) {
        return definitions.list(tenant).stream()
                .map(d -> new DefinitionSummary(d.key(), d.name(),
                        d.description(), d.effectiveTenant(),
                        d.version(), d.effectiveSlaType(),
                        d.effectiveCalendarType(),
                        d.businessCalendarValue(), d.timezone(),
                        d.completionDueDateValue(),
                        d.completionDueDateTimeUnit(),
                        d.inProgressStartDueDateValue(),
                        d.inProgressStartDueDateTimeUnit()))
                .toList();
    }

    @Override
    public List<DefinitionRow> rows(String tenant) {
        Map<String, SlaDefinitionEntity> latest = new LinkedHashMap<>();
        for (SlaDefinitionEntity row : repository
                .findByTenantIdOrderBySlaKeyAscVersionDesc(tenant)) {
            latest.putIfAbsent(row.getSlaKey(), row);
        }
        return latest.values().stream()
                .map(row -> new DefinitionRow(row.getSlaKey(),
                        row.getDefinitionJson()))
                .toList();
    }
}
