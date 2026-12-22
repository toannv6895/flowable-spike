package com.example.spike.decisionservice.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.spike.decisionservice.domain.DecisionServiceConstants;
import com.example.spike.decisionservice.domain.DecisionServiceException;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionEntity;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionRepository;
import com.example.spike.design.application.ModelContentGuard;
import com.example.spike.design.application.ModelReferenceScanner;
import com.example.spike.design.domain.ModelTypes;
import com.example.spike.modeling.application.DmnRuntimeService;
import com.example.spike.modeling.application.ModelingDefinitionService;
import com.example.spike.modeling.domain.ModelingTypes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Decision service authoring (document/template pattern): deploying
 * stores a new version with the content verbatim, validates the
 * observed rules (empty -> {@code noDecisionService}, unlinked entry
 * -> {@code decisionWithoutDecisionTable}), checks every referenced
 * DMN model exists in the tenant and deploys it to the DMN engine.
 * Delete is soft, blocked 409 while a BPMN/CMMN/design model
 * references the key.
 */
@Service
public class DecisionServiceDefinitionService {

    private static final Pattern KEY_PATTERN = Pattern.compile(
            DecisionServiceConstants.MODEL_KEY_PATTERN);

    private final DecisionServiceDefinitionRepository repository;
    private final ModelReferenceScanner references;
    private final ModelingDefinitionService modelingDefinitions;
    private final DmnRuntimeService dmnRuntime;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DecisionServiceDefinitionService(
            DecisionServiceDefinitionRepository repository,
            ModelReferenceScanner references,
            ModelingDefinitionService modelingDefinitions,
            DmnRuntimeService dmnRuntime) {
        this.repository = repository;
        this.references = references;
        this.modelingDefinitions = modelingDefinitions;
        this.dmnRuntime = dmnRuntime;
    }

    /** One authored decision service (latest version of a key). */
    public record DecisionServiceModel(String id, String key, String name,
                                       int version, JsonNode content,
                                       long usageCount,
                                       Instant updatedAt) {
    }

    /** One decision entry, normalized from the accepted shapes. */
    public record Entry(String decisionKey, String decisionId,
                        boolean output,
                        List<Mapping> inputMappings,
                        List<Mapping> outputMappings) {
        public String id() {
            return decisionKey + "/"
                    + (decisionId == null ? decisionKey : decisionId);
        }
    }

    /** Variable mapping {source,target} (from/to also accepted). */
    public record Mapping(String source, String target) {
    }

    @Transactional
    public List<DecisionServiceModel> listModels(String tenant) {
        ensureSeed(tenant);
        Map<String, DecisionServiceDefinitionEntity> latest =
                new LinkedHashMap<>();
        for (DecisionServiceDefinitionEntity definition
                : repository.findByTenantIdOrderByNameAsc(tenant)) {
            latest.merge(definition.getDecisionServiceKey(), definition,
                    (a, b) -> a.getVersion() >= b.getVersion() ? a : b);
        }
        List<DecisionServiceModel> models = new ArrayList<>();
        for (DecisionServiceDefinitionEntity definition
                : latest.values()) {
            if (!definition.isDeleted()) {
                models.add(toModel(tenant, definition));
            }
        }
        return models;
    }

    @Transactional
    public DecisionServiceModel getModel(String tenant, String key) {
        return toModel(tenant, latestRequired(tenant, key));
    }

    /**
     * Snapshot content plus its version token, read from the same
     * row: {@code expectedVersion} lets a later package deploy
     * detect an editor save/delete that raced the snapshot (R4).
     */
    @Transactional
    public ObjectNode modelSnapshot(String tenant, String key) {
        DecisionServiceModel model = getModel(tenant, key);
        ObjectNode snapshot =
                (ObjectNode) model.content().deepCopy();
        snapshot.put("expectedVersion", model.version());
        return snapshot;
    }

    public int modelVersion(String tenant, String key) {
        return latestRequired(tenant, key).getVersion();
    }

    /**
     * Package snapshot redeploy (wave-5 EXP-W5-1): trusted internal
     * path like form/page deployForKeyInternal; without it, every
     * package containing a decisionService failed at redeploy and
     * earlier models were deployed repeatedly.
     *
     * <p>R4 (section 7.5): the per-app lock does not stop an editor
     * save/delete between package phase-1 snapshot and phase-2
     * deploy. A snapshot carrying {@code expectedVersion} (the
     * version it was captured at) is therefore honoured as an
     * optimistic lock: an edited (newer version) or deleted
     * (version 0) service conflicts 409 instead of being silently
     * overwritten/resurrected. Only a snapshot without the token --
     * an explicit rollback/compensate/governance restore, whose
     * caller strips it -- redeploys over the current version.
     */
    @Transactional
    public DecisionServiceModel deploySnapshot(String tenant, String key,
                                               JsonNode body) {
        ObjectNode content = body != null && body.isObject()
                ? (ObjectNode) body.deepCopy()
                : objectMapper.createObjectNode();
        if (!content.hasNonNull("expectedVersion")) {
            content.put("expectedVersion", currentVersion(tenant, key));
        }
        return deployModel(tenant, key, content);
    }

    private int currentVersion(String tenant, String key) {
        List<DecisionServiceDefinitionEntity> existing = repository
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        tenant, key);
        return existing.isEmpty() || existing.get(0).isDeleted()
                ? 0 : existing.get(0).getVersion();
    }

    @Transactional
    public DecisionServiceModel deployModel(String tenant, String key,
                                            JsonNode body) {
        if (key == null || !KEY_PATTERN.matcher(key).matches()) {
            throw DecisionServiceException.invalid(
                    "Decision service key must match "
                            + DecisionServiceConstants.MODEL_KEY_PATTERN);
        }
        ensureSeed(tenant);
        if (body == null || !body.isObject()) {
            throw DecisionServiceException.invalid(
                    "Decision service body must be a JSON object");
        }
        ObjectNode content = (ObjectNode) body.deepCopy();
        // Optimistic locking like modeling save: overwriting an
        // existing service requires the version the caller read;
        // a missing/stale expectedVersion is a 409, never a silent
        // overwrite. Creating requires expectedVersion 0/absent.
        JsonNode expectedNode = content.remove("expectedVersion");
        Integer expectedVersion = expectedNode != null
                && expectedNode.isNumber()
                ? expectedNode.intValue() : null;
        List<DecisionServiceDefinitionEntity> existing = repository
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        tenant, key);
        int currentVersion = existing.isEmpty()
                || existing.get(0).isDeleted()
                ? 0 : existing.get(0).getVersion();
        if (expectedVersion == null ? currentVersion != 0
                : expectedVersion != currentVersion) {
            throw DecisionServiceException.conflict(
                    "Decision service '" + key + "' is at version "
                            + currentVersion + "; reload it and save "
                            + "with expectedVersion=" + currentVersion);
        }
        content.put("key", key);
        String name = text(content, "name");
        if (name == null) {
            name = key;
            content.put("name", name);
        }
        if (!content.hasNonNull("outputDecisions")) {
            content.putArray("outputDecisions");
        }
        if (!content.hasNonNull("encapsulatedDecisions")) {
            content.putArray("encapsulatedDecisions");
        }
        List<Entry> entries = validate(content);
        // Referenced DMN must exist in this tenant; deploy it now so
        // evaluation/task execution never hits an undeployed table.
        for (Entry entry : entries) {
            try {
                modelingDefinitions.getRequired(tenant, ModelingTypes.DMN,
                        entry.decisionKey());
            } catch (RuntimeException e) {
                throw DecisionServiceException.unprocessable(
                        DecisionServiceConstants.ERR_DMN_NOT_FOUND,
                        "DMN model '" + entry.decisionKey()
                                + "' not found in this tenant");
            }
            if (entry.decisionId() != null
                    && !dmnRuntime.decisionIds(tenant, entry.decisionKey())
                            .contains(entry.decisionId())) {
                throw DecisionServiceException.unprocessable(
                        DecisionServiceConstants.ERR_DMN_NOT_FOUND,
                        "DMN model '" + entry.decisionKey()
                                + "' has no decision '"
                                + entry.decisionId() + "'");
            }
        }
        for (String dmnKey : entries.stream()
                .map(Entry::decisionKey).distinct().toList()) {
            dmnRuntime.deploy(tenant, dmnKey);
        }
        List<DecisionServiceDefinitionEntity> versions = existing;
        int nextVersion = versions.isEmpty()
                ? 1 : versions.get(0).getVersion() + 1;
        DecisionServiceDefinitionEntity definition =
                new DecisionServiceDefinitionEntity(
                        UUID.randomUUID().toString(), tenant, key, name,
                        nextVersion, content.toString(), Instant.now());
        repository.save(definition);
        return toModel(tenant, definition);
    }

    @Transactional
    public void deleteModel(String tenant, String key) {
        ensureSeed(tenant);
        List<DecisionServiceDefinitionEntity> versions = repository
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        tenant, key);
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            throw DecisionServiceException.notFound(key);
        }
        List<String> refs = references.references(tenant,
                ModelTypes.DECISION_SERVICE, key);
        if (!refs.isEmpty()) {
            throw DecisionServiceException.conflict(
                    "Decision service " + key
                            + " is referenced by " + refs);
        }
        Instant now = Instant.now();
        for (DecisionServiceDefinitionEntity version : versions) {
            version.setDeleted(true);
            version.setUpdatedAt(now);
            repository.save(version);
        }
    }

    /** Normalized entries (encapsulated first, then output). */
    public static List<Entry> entries(JsonNode content) {
        List<Entry> entries = new ArrayList<>();
        entries.addAll(parseEntries(content.get("encapsulatedDecisions"),
                false));
        entries.addAll(parseEntries(content.get("outputDecisions"),
                true));
        return entries;
    }

    public static List<Mapping> mappings(JsonNode node) {
        List<Mapping> mappings = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (JsonNode item : node) {
                String source = firstText(item, "source", "from", "name");
                String target = firstText(item, "target", "to",
                        "variable");
                if (source != null && target != null) {
                    mappings.add(new Mapping(source, target));
                }
            }
        }
        return mappings;
    }

    private List<Entry> validate(ObjectNode content) {
        ModelContentGuard.rejectCredentials(content,
                DecisionServiceException::invalid);
        for (String field : List.of("outputDecisions",
                "encapsulatedDecisions")) {
            JsonNode node = content.get(field);
            if (node != null && !node.isNull() && !node.isArray()) {
                throw DecisionServiceException.invalid(
                        "Field '" + field + "' must be an array");
            }
        }
        List<Entry> entries = entries(content);
        if (entries.isEmpty()) {
            throw new DecisionServiceException(
                    DecisionServiceConstants.ERR_NO_DECISION_SERVICE, 400,
                    "noDecisionService: at least one output or "
                            + "encapsulated decision is required");
        }
        for (Entry entry : entries) {
            if (entry.decisionKey() == null) {
                throw new DecisionServiceException(
                        DecisionServiceConstants
                                .ERR_DECISION_WITHOUT_TABLE, 400,
                        "decisionWithoutDecisionTable: every decision "
                                + "must reference a DMN decision table");
            }
        }
        // Duplicate entries and dependency cycles are rejected at
        // deploy time, not discovered as a 422 at evaluate.
        DecisionServiceExecutionService.order(entries);
        return entries;
    }

    private static List<Entry> parseEntries(JsonNode node, boolean output) {
        List<Entry> entries = new ArrayList<>();
        if (node == null || !node.isArray()) {
            return entries;
        }
        for (JsonNode item : node) {
            if (item.isString()) {
                entries.add(new Entry(blankToNull(item.asText()), null,
                        output, List.of(), List.of()));
                continue;
            }
            if (!item.isObject()) {
                entries.add(new Entry(null, null, output, List.of(),
                        List.of()));
                continue;
            }
            String decisionKey = firstText(item, "decisionKey", "key",
                    "dmnKey", "decisionTableKey");
            String decisionId = firstText(item, "decisionId",
                    "decisionRef");
            // Observed stencil shape:
            // properties.decisiontablereference={id,key}
            JsonNode properties = item.get("properties");
            JsonNode reference = properties == null ? null
                    : properties.get("decisiontablereference");
            if (reference == null) {
                reference = item.get("decisiontablereference");
            }
            if (reference != null && reference.isObject()) {
                if (decisionKey == null) {
                    decisionKey = firstText(reference, "key",
                            "decisionKey");
                }
                if (decisionId == null) {
                    String id = firstText(reference, "id", "decisionId");
                    // id == key means the whole table (main decision).
                    if (id != null && !id.equals(decisionKey)) {
                        decisionId = id;
                    }
                }
            }
            entries.add(new Entry(decisionKey, decisionId, output,
                    mappings(item.get("inputMappings")),
                    mappings(item.get("outputMappings"))));
        }
        return entries;
    }

    private DecisionServiceDefinitionEntity latestRequired(String tenant,
                                                            String key) {
        ensureSeed(tenant);
        List<DecisionServiceDefinitionEntity> versions = repository
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        tenant, key);
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            throw DecisionServiceException.notFound(key);
        }
        return versions.get(0);
    }

    private DecisionServiceModel toModel(String tenant,
            DecisionServiceDefinitionEntity definition) {
        JsonNode content;
        try {
            content = objectMapper.readTree(definition.getContentJson());
        } catch (RuntimeException e) {
            throw DecisionServiceException.invalid(
                    "Stored decision service content is unreadable");
        }
        return new DecisionServiceModel(definition.getId(),
                definition.getDecisionServiceKey(), definition.getName(),
                definition.getVersion(), content,
                references.usageCount(tenant,
                        ModelTypes.DECISION_SERVICE,
                        definition.getDecisionServiceKey()),
                definition.getUpdatedAt());
    }

    /**
     * Clean-room seed over the loanDecision DMN seed. Direct save
     * (no DMN deploy): tenants without that DMN get a clear evaluate
     * error instead of a seed failure. Mappings are explicit (own
     * seed glue, verified 2026-12-19 bug: empty mappings plus the
     * loan form's {@code amount} variable produced {@code outputs:{}}
     * because the DMN input is {@code salary}): {@code amount} feeds
     * {@code salary} first, an explicit {@code salary} input wins,
     * {@code riskTier} passes through, and the DMN outputs
     * {@code approved}/{@code decision} are mapped by name. A
     * pre-existing untouched v1 seed with empty mappings is upgraded
     * in place; any user-edited version is left alone.
     */
    private void ensureSeed(String tenant) {
        List<DecisionServiceDefinitionEntity> versions = repository
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        tenant, DecisionServiceConstants.SEED_KEY);
        boolean dmnSeeded = modelingDefinitions.exists(tenant,
                ModelingTypes.DMN, "loanDecision");
        if (!versions.isEmpty()) {
            DecisionServiceDefinitionEntity latest = versions.get(0);
            if (latest.getVersion() == 1 && !latest.isDeleted()) {
                if (!dmnSeeded && isUntouchedSeed(latest)) {
                    // Broken seed from before this guard: the service
                    // listed in a fresh tenant but its DMN never
                    // existed there. Retire it instead of showing a
                    // service that cannot run.
                    latest.setDeleted(true);
                    latest.setUpdatedAt(Instant.now());
                    repository.save(latest);
                    return;
                }
                upgradeEmptySeedMappings(latest);
            }
            return;
        }
        if (!dmnSeeded) {
            // No loanDecision DMN in this tenant: do not seed a
            // service that would fail every evaluate.
            return;
        }
        repository.save(new DecisionServiceDefinitionEntity(
                UUID.randomUUID().toString(), tenant,
                DecisionServiceConstants.SEED_KEY,
                DecisionServiceConstants.SEED_NAME, 1,
                seedContent().toString(), Instant.now()));
    }

    private ObjectNode seedContent() {
        ObjectNode content = objectMapper.createObjectNode();
        content.put("key", DecisionServiceConstants.SEED_KEY);
        content.put("name", DecisionServiceConstants.SEED_NAME);
        content.put("description",
                "Loan decision as an output decision");
        ArrayNode output = content.putArray("outputDecisions");
        ObjectNode entry = output.addObject();
        entry.put("decisionKey",
                DecisionServiceConstants.SEED_DECISION_KEY);
        ArrayNode inputs = entry.putArray("inputMappings");
        addMapping(inputs, "amount", "salary");
        addMapping(inputs, "salary", "salary");
        addMapping(inputs, "riskTier", "riskTier");
        ArrayNode outputs = entry.putArray("outputMappings");
        addMapping(outputs, "approved", "approved");
        addMapping(outputs, "decision", "decision");
        content.putArray("encapsulatedDecisions");
        content.putArray("inputMappings");
        content.putArray("outputMappings");
        return content;
    }

    private void addMapping(ArrayNode mappings, String source,
                            String target) {
        ObjectNode mapping = mappings.addObject();
        mapping.put("source", source);
        mapping.put("target", target);
    }

    /** True for the untouched v1 seed (single loanDecision entry). */
    private boolean isUntouchedSeed(
            DecisionServiceDefinitionEntity seed) {
        try {
            JsonNode content = objectMapper.readTree(seed.getContentJson());
            List<Entry> entries = entries(content);
            return entries.size() == 1
                    && DecisionServiceConstants.SEED_DECISION_KEY
                            .equals(entries.get(0).decisionKey())
                    && DecisionServiceConstants.SEED_NAME.equals(
                            text(content, "name"));
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Untouched v1 seed (empty entry mappings) gains the mappings. */
    private void upgradeEmptySeedMappings(
            DecisionServiceDefinitionEntity seed) {
        try {
            JsonNode content = objectMapper.readTree(seed.getContentJson());
            List<Entry> entries = entries(content);
            boolean untouched = entries.size() == 1
                    && DecisionServiceConstants.SEED_DECISION_KEY
                            .equals(entries.get(0).decisionKey())
                    && entries.get(0).inputMappings().isEmpty()
                    && entries.get(0).outputMappings().isEmpty();
            if (untouched) {
                seed.setContentJson(seedContent().toString());
                seed.setUpdatedAt(Instant.now());
                repository.save(seed);
            }
        } catch (RuntimeException ignored) {
            // Unreadable stored content surfaces on read, not on seed.
        }
    }

    static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString()
                && !value.asText().isBlank()
                ? value.asText().trim() : null;
    }

    private static String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = text(node, field);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
