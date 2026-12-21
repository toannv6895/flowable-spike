package com.example.spike.action.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import com.example.spike.action.domain.ActionConstants;
import com.example.spike.action.domain.ActionException;
import com.example.spike.action.infrastructure.persistence.ActionDefinitionEntity;
import com.example.spike.action.infrastructure.persistence.ActionDefinitionRepository;
import com.example.spike.design.application.ModelReferenceScanner;
import com.example.spike.design.domain.ModelTypes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.annotation.Transactional;

/**
 * Action model authoring, following the document/template pattern:
 * deploying stores a new {@code action_definition} version with the
 * observed Enterprise content shape kept verbatim (unknown fields
 * round-trip for forward compatibility); runtime reads the latest
 * non-deleted version per key. A botKey without a registered handler
 * still deploys — execution then fails 422 unsupported, never faked.
 * Delete is soft and blocked (409) while a form/page/design model
 * references the key.
 */
@Service
public class ActionDefinitionService {

    private static final Pattern KEY_PATTERN =
            Pattern.compile(ActionConstants.MODEL_KEY_PATTERN);
    private static final Pattern BOT_PATTERN =
            Pattern.compile(ActionConstants.BOT_KEY_PATTERN);
    private static final List<String> STRING_ARRAY_FIELDS = List.of(
            "channels", "mappedTypes", "mappedSubTypes", "mappedStates",
            "mappedSubStates", "permissionGroups",
            "permissionUserIdentityLinkTypes");

    private final ActionDefinitionRepository repository;
    private final ModelReferenceScanner references;
    private final ObjectMapper objectMapper = new ObjectMapper();
    /** Per-tenant seed locks, held until the seeding transaction
     *  completes: concurrent first loads (Work menu + quick-menu)
     *  cannot both pass the exists-check and collide on the unique
     *  (tenant, key, version) constraint. The lock spans commit
     *  without a second transaction/connection, so waiters holding
     *  their own connection cannot starve the seeder. */
    private final ConcurrentHashMap<String, ReentrantLock> seedLocks =
            new ConcurrentHashMap<>();

    public ActionDefinitionService(ActionDefinitionRepository repository,
                                   ModelReferenceScanner references) {
        this.repository = repository;
        this.references = references;
    }

    /** One authored action model (latest version of a key). */
    public record ActionModel(String id, String key, String name,
                              int version, JsonNode content,
                              long usageCount, Instant updatedAt) {
        public String botKey() {
            return text(content, "botKey");
        }

        public String signalName() {
            return text(content, "signalName");
        }

        public String scopeType() {
            return text(content, "scopeType");
        }

        public boolean global() {
            return content != null
                    && content.path("global").asBoolean(false);
        }

        public List<String> stringArray(String field) {
            List<String> values = new ArrayList<>();
            JsonNode node = content == null ? null : content.get(field);
            if (node != null && node.isArray()) {
                node.forEach(item -> {
                    if (item.isString() && !item.asText().isBlank()) {
                        values.add(item.asText().trim());
                    }
                });
            }
            return values;
        }

        private static String text(JsonNode node, String field) {
            JsonNode value = node == null ? null : node.get(field);
            return value != null && value.isString()
                    && !value.asText().isBlank()
                    ? value.asText().trim() : null;
        }
    }

    @Transactional
    public List<ActionModel> listModels(String tenant) {
        ensureSeed(tenant);
        Map<String, ActionDefinitionEntity> latest = new LinkedHashMap<>();
        for (ActionDefinitionEntity definition
                : repository.findByTenantIdOrderByNameAsc(tenant)) {
            latest.merge(definition.getActionKey(), definition,
                    (a, b) -> a.getVersion() >= b.getVersion() ? a : b);
        }
        List<ActionModel> models = new ArrayList<>();
        for (ActionDefinitionEntity definition : latest.values()) {
            if (!definition.isDeleted()) {
                models.add(toModel(tenant, definition));
            }
        }
        return models;
    }

    @Transactional
    public ActionModel getModel(String tenant, String key) {
        return toModel(tenant, latestRequired(tenant, key));
    }

    /** Model JSON snapshot for app-package deploy (observed shape). */
    @Transactional
    public ObjectNode modelSnapshot(String tenant, String key) {
        return (ObjectNode) getModel(tenant, key).content().deepCopy();
    }

    public int modelVersion(String tenant, String key) {
        return latestRequired(tenant, key).getVersion();
    }

    /**
     * Deploy an action as a new version. Body is the observed model
     * content; {@code botKey} is required, {@code signalName} is
     * required for the start-case and inject-subprocess bots.
     */
    @Transactional
    public ActionModel deployModel(String tenant, String key,
                                   JsonNode body) {
        if (key == null || !KEY_PATTERN.matcher(key).matches()) {
            throw ActionException.invalid("Action key must match "
                    + ActionConstants.MODEL_KEY_PATTERN);
        }
        ensureSeed(tenant);
        if (body == null || !body.isObject()) {
            throw ActionException.invalid(
                    "Action model body must be a JSON object");
        }
        ObjectNode content = (ObjectNode) body.deepCopy();
        content.put("key", key);
        String name = text(content, "name");
        if (name == null) {
            name = key;
            content.put("name", name);
        }
        validate(content);
        List<ActionDefinitionEntity> versions = repository
                .findByTenantIdAndActionKeyOrderByVersionDesc(tenant, key);
        int nextVersion = versions.isEmpty()
                ? 1 : versions.get(0).getVersion() + 1;
        ActionDefinitionEntity definition = new ActionDefinitionEntity(
                UUID.randomUUID().toString(), tenant, key, name,
                nextVersion, content.toString(), Instant.now());
        repository.save(definition);
        return toModel(tenant, definition);
    }

    @Transactional
    public void deleteModel(String tenant, String key) {
        ensureSeed(tenant);
        List<ActionDefinitionEntity> versions = repository
                .findByTenantIdAndActionKeyOrderByVersionDesc(tenant, key);
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            throw ActionException.notFound(key);
        }
        List<String> refs = references.references(tenant,
                ModelTypes.ACTION, key);
        if (!refs.isEmpty()) {
            throw ActionException.conflict("Action " + key
                    + " is referenced by " + refs);
        }
        Instant now = Instant.now();
        for (ActionDefinitionEntity version : versions) {
            version.setDeleted(true);
            version.setUpdatedAt(now);
            repository.save(version);
        }
    }

    private void validate(ObjectNode content) {
        String botKey = text(content, "botKey");
        if (botKey == null || !BOT_PATTERN.matcher(botKey).matches()) {
            throw ActionException.invalid(
                    "Field 'botKey' is required and must match "
                            + ActionConstants.BOT_KEY_PATTERN);
        }
        if ((ActionConstants.BOT_START_CASE.equals(botKey)
                || ActionConstants.BOT_INJECT_SUBPROCESS.equals(botKey))
                && text(content, "signalName") == null) {
            throw ActionException.invalid("Field 'signalName' is "
                    + "required for bot " + botKey);
        }
        String scopeType = text(content, "scopeType");
        if (scopeType != null
                && !ActionConstants.SCOPES.contains(scopeType)) {
            throw ActionException.invalid(
                    "Field 'scopeType' must be one of "
                            + ActionConstants.SCOPES);
        }
        for (String field : STRING_ARRAY_FIELDS) {
            JsonNode node = content.get(field);
            if (node == null || node.isNull()) {
                continue;
            }
            if (!node.isArray()) {
                throw ActionException.invalid(
                        "Field '" + field + "' must be an array");
            }
            for (JsonNode item : node) {
                if (!item.isString()) {
                    throw ActionException.invalid("Field '" + field
                            + "' must contain only strings");
                }
            }
        }
        for (String channel : strings(content, "channels")) {
            if (!ActionConstants.CHANNELS.contains(channel)) {
                throw ActionException.invalid(
                        "Field 'channels' must contain only "
                                + ActionConstants.CHANNELS);
            }
        }
        JsonNode form = content.get("form");
        if (form != null && !form.isNull()) {
            if (!form.isObject() || text(form, "key") == null) {
                throw ActionException.invalid(
                        "Field 'form' must be {key: <form key>}");
            }
        }
        for (String field : List.of("global",
                "ignoreConfirmationMessage")) {
            JsonNode node = content.get(field);
            if (node != null && !node.isNull() && !node.isBoolean()) {
                throw ActionException.invalid(
                        "Field '" + field + "' must be a boolean");
            }
        }
        // Picker editor fields [bundle]: i18n labels + confirmation.
        JsonNode labels = content.get("labels");
        if (labels != null && !labels.isNull()) {
            if (!labels.isObject()) {
                throw ActionException.invalid(
                        "Field 'labels' must be an object");
            }
            for (var entry : labels.properties()) {
                if (!java.util.Set.of("vi", "en")
                        .contains(entry.getKey())
                        || !entry.getValue().isObject()) {
                    throw ActionException.invalid(
                            "Field 'labels' keys must be vi/en objects");
                }
                for (var field : entry.getValue().properties()) {
                    if (!field.getValue().isString()) {
                        throw ActionException.invalid(
                                "labels." + entry.getKey() + "."
                                        + field.getKey()
                                        + " must be a string");
                    }
                }
            }
        }
        for (String field : List.of("confirmationMessage",
                "description", "icon")) {
            JsonNode node = content.get(field);
            if (node != null && !node.isNull() && !node.isString()) {
                throw ActionException.invalid(
                        "Field '" + field + "' must be a string");
            }
        }
        JsonNode config = content.get("config");
        if (config != null && !config.isNull() && !config.isObject()) {
            throw ActionException.invalid(
                    "Field 'config' must be an object");
        }
    }

    private ActionDefinitionEntity latestRequired(String tenant,
                                                  String key) {
        ensureSeed(tenant);
        List<ActionDefinitionEntity> versions = repository
                .findByTenantIdAndActionKeyOrderByVersionDesc(tenant, key);
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            throw ActionException.notFound(key);
        }
        return versions.get(0);
    }

    private ActionModel toModel(String tenant,
                                ActionDefinitionEntity definition) {
        JsonNode content;
        try {
            content = objectMapper.readTree(definition.getContentJson());
        } catch (RuntimeException e) {
            throw ActionException.invalid(
                    "Stored action content is unreadable");
        }
        return new ActionModel(definition.getId(),
                definition.getActionKey(), definition.getName(),
                definition.getVersion(), content,
                references.usageCount(tenant, ModelTypes.ACTION,
                        definition.getActionKey()),
                definition.getUpdatedAt());
    }

    /**
     * Clean-room seeds: create-loan-case (start-case bot + form) and
     * cancel-case (quick-menu on active cases). Seeded once per
     * tenant; deleting one sticks (soft-delete row remains).
     */
    private void ensureSeed(String tenant) {
        if (seedsPresent(tenant)) {
            return;
        }
        ReentrantLock lock = seedLocks.computeIfAbsent(tenant,
                key -> new ReentrantLock());
        lock.lock();
        boolean heldByTransaction = false;
        try {
            // Re-check under the lock: the previous seeder may have
            // committed while this caller waited.
            if (seedsPresent(tenant)) {
                return;
            }
            seedIfMissing(tenant, ActionConstants.SEED_CREATE_KEY,
                    this::createSeedContent);
            seedIfMissing(tenant, ActionConstants.SEED_CANCEL_KEY,
                    this::cancelSeedContent);
            // Keep the lock until this transaction commits or rolls
            // back; releasing at method return would let the next
            // caller re-check before the seed rows are visible and
            // insert duplicates. On rollback the next caller simply
            // seeds again.
            if (TransactionSynchronizationManager
                    .isSynchronizationActive()) {
                TransactionSynchronizationManager
                        .registerSynchronization(
                                new TransactionSynchronization() {
                                    @Override
                                    public void afterCompletion(
                                            int status) {
                                        lock.unlock();
                                    }
                                });
                heldByTransaction = true;
            }
        } finally {
            if (!heldByTransaction) {
                lock.unlock();
            }
        }
    }

    private boolean seedsPresent(String tenant) {
        return repository.existsByTenantIdAndActionKey(tenant,
                ActionConstants.SEED_CREATE_KEY)
                && repository.existsByTenantIdAndActionKey(tenant,
                        ActionConstants.SEED_CANCEL_KEY);
    }

    private void seedIfMissing(String tenant, String key,
                               Supplier<ObjectNode> content) {
        if (!repository.existsByTenantIdAndActionKey(tenant, key)) {
            ObjectNode node = content.get();
            saveSeed(tenant, key, node.path("name").asText(key), node);
        }
    }

    private ObjectNode createSeedContent() {
        ObjectNode content = objectMapper.createObjectNode();
        content.put("key", ActionConstants.SEED_CREATE_KEY);
        content.put("name", ActionConstants.SEED_CREATE_NAME);
        content.put("botKey", ActionConstants.BOT_START_CASE);
        content.put("signalName", ActionConstants.SEED_CREATE_CASE_KEY);
        content.putObject("form")
                .put("key", ActionConstants.SEED_CREATE_FORM_KEY);
        content.put("icon", "zap");
        content.put("ignoreConfirmationMessage", false);
        content.putObject("config");
        content.put("global", false);
        content.putArray("channels")
                .add(ActionConstants.CHANNEL_MENU);
        var labels = content.putObject("labels");
        labels.putObject("vi").put("name", "Tạo hồ sơ vay");
        labels.putObject("en").put("name",
                ActionConstants.SEED_CREATE_NAME);
        return content;
    }

    private ObjectNode cancelSeedContent() {
        ObjectNode content = objectMapper.createObjectNode();
        content.put("key", ActionConstants.SEED_CANCEL_KEY);
        content.put("name", ActionConstants.SEED_CANCEL_NAME);
        content.put("botKey", ActionConstants.BOT_CANCEL_CASE);
        content.put("icon", "archive/regular");
        content.put("ignoreConfirmationMessage", false);
        content.putObject("config");
        content.put("global", true);
        content.put("scopeType", ActionConstants.SCOPE_CMMN);
        content.putArray("channels")
                .add(ActionConstants.CHANNEL_QUICK_MENU);
        content.putArray("mappedTypes");
        content.putArray("mappedSubTypes");
        content.putArray("mappedStates").add("ACTIVE");
        content.putArray("mappedSubStates");
        content.putArray("permissionGroups");
        content.putArray("permissionUserIdentityLinkTypes");
        var labels = content.putObject("labels");
        labels.putObject("vi").put("name", "Hủy hồ sơ");
        labels.putObject("en").put("name",
                ActionConstants.SEED_CANCEL_NAME);
        return content;
    }

    private void saveSeed(String tenant, String key, String name,
                          ObjectNode content) {
        repository.saveAndFlush(new ActionDefinitionEntity(
                UUID.randomUUID().toString(), tenant, key, name, 1,
                content.toString(), Instant.now()));
    }

    private List<String> strings(JsonNode content, String field) {
        List<String> values = new ArrayList<>();
        JsonNode node = content == null ? null : content.get(field);
        if (node != null && node.isArray()) {
            node.forEach(item -> {
                if (item.isString()) {
                    values.add(item.asText().trim());
                }
            });
        }
        return values;
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString()
                && !value.asText().isBlank()
                ? value.asText().trim() : null;
    }
}
