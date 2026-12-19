package com.example.spike.notification.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.spike.design.application.ModelContentGuard;
import com.example.spike.design.application.ModelReferenceScanner;
import com.example.spike.design.domain.ModelTypes;
import com.example.spike.notification.domain.NotificationException;
import com.example.spike.notification.domain.NotificationModelConstants;
import com.example.spike.notification.infrastructure.persistence.NotificationDefinitionEntity;
import com.example.spike.notification.infrastructure.persistence.NotificationDefinitionRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Notification model authoring (document/template pattern): deploying
 * stores a new version with the observed content shape verbatim.
 * Validation mirrors the demo where observed (empty entries ->
 * {@code missingNotificationEntries}) and is structural otherwise;
 * credential fields are refused (secret:// references only). Delete
 * is soft, blocked 409 while a BPMN/CMMN/SLA/design model references
 * the key.
 */
@Service
public class NotificationDefinitionService {

    private static final Pattern KEY_PATTERN = Pattern.compile(
            NotificationModelConstants.MODEL_KEY_PATTERN);

    private final NotificationDefinitionRepository repository;
    private final ModelReferenceScanner references;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public NotificationDefinitionService(
            NotificationDefinitionRepository repository,
            ModelReferenceScanner references) {
        this.repository = repository;
        this.references = references;
    }

    /** One authored notification model (latest version of a key). */
    public record NotificationModel(String id, String key, String name,
                                    int version, JsonNode content,
                                    long usageCount, Instant updatedAt) {
    }

    @Transactional
    public List<NotificationModel> listModels(String tenant) {
        ensureSeed(tenant);
        Map<String, NotificationDefinitionEntity> latest =
                new LinkedHashMap<>();
        for (NotificationDefinitionEntity definition
                : repository.findByTenantIdOrderByNameAsc(tenant)) {
            latest.merge(definition.getNotificationKey(), definition,
                    (a, b) -> a.getVersion() >= b.getVersion() ? a : b);
        }
        List<NotificationModel> models = new ArrayList<>();
        for (NotificationDefinitionEntity definition : latest.values()) {
            if (!definition.isDeleted()) {
                models.add(toModel(tenant, definition));
            }
        }
        return models;
    }

    @Transactional
    public NotificationModel getModel(String tenant, String key) {
        return toModel(tenant, latestRequired(tenant, key));
    }

    /** Latest model or null (runtime trigger probe). */
    @Transactional
    public NotificationModel findModel(String tenant, String key) {
        if (key == null || !KEY_PATTERN.matcher(key).matches()) {
            return null;
        }
        ensureSeed(tenant);
        List<NotificationDefinitionEntity> versions = repository
                .findByTenantIdAndNotificationKeyOrderByVersionDesc(
                        tenant, key);
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            return null;
        }
        return toModel(tenant, versions.get(0));
    }

    @Transactional
    public ObjectNode modelSnapshot(String tenant, String key) {
        return (ObjectNode) getModel(tenant, key).content().deepCopy();
    }

    public int modelVersion(String tenant, String key) {
        return latestRequired(tenant, key).getVersion();
    }

    @Transactional
    public NotificationModel deployModel(String tenant, String key,
                                         JsonNode body) {
        if (key == null || !KEY_PATTERN.matcher(key).matches()) {
            throw invalid("Notification key must match "
                    + NotificationModelConstants.MODEL_KEY_PATTERN);
        }
        ensureSeed(tenant);
        if (body == null || !body.isObject()) {
            throw invalid("Notification model body must be a JSON object");
        }
        ObjectNode content = (ObjectNode) body.deepCopy();
        content.put("key", key);
        String name = text(content, "name");
        if (name == null) {
            name = key;
            content.put("name", name);
        }
        if (!content.hasNonNull("inputParameters")) {
            content.putArray("inputParameters");
        }
        validate(content);
        List<NotificationDefinitionEntity> versions = repository
                .findByTenantIdAndNotificationKeyOrderByVersionDesc(
                        tenant, key);
        int nextVersion = versions.isEmpty()
                ? 1 : versions.get(0).getVersion() + 1;
        NotificationDefinitionEntity definition =
                new NotificationDefinitionEntity(
                        UUID.randomUUID().toString(), tenant, key, name,
                        nextVersion, content.toString(), Instant.now());
        repository.save(definition);
        return toModel(tenant, definition);
    }

    @Transactional
    public void deleteModel(String tenant, String key) {
        ensureSeed(tenant);
        List<NotificationDefinitionEntity> versions = repository
                .findByTenantIdAndNotificationKeyOrderByVersionDesc(
                        tenant, key);
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            throw notFound(key);
        }
        List<String> refs = references.references(tenant,
                ModelTypes.NOTIFICATION, key);
        if (!refs.isEmpty()) {
            throw new NotificationException(
                    NotificationModelConstants.ERR_CONFLICT, 409,
                    "Notification " + key + " is referenced by " + refs);
        }
        Instant now = Instant.now();
        for (NotificationDefinitionEntity version : versions) {
            version.setDeleted(true);
            version.setUpdatedAt(now);
            repository.save(version);
        }
    }

    private void validate(ObjectNode content) {
        ModelContentGuard.rejectCredentials(content,
                NotificationDefinitionService::invalid);
        JsonNode parameters = content.get("inputParameters");
        if (parameters != null && !parameters.isNull()) {
            if (!parameters.isArray()) {
                throw invalid("Field 'inputParameters' must be an array");
            }
            List<String> names = new ArrayList<>();
            for (JsonNode parameter : parameters) {
                String name = text(parameter, "name");
                if (name == null) {
                    throw invalid("inputParameters[].name is required");
                }
                if (names.contains(name)) {
                    throw invalid("Duplicate input parameter '" + name + "'");
                }
                names.add(name);
                String type = text(parameter, "type");
                if (type != null
                        && !NotificationModelConstants.PARAMETER_TYPES
                                .contains(type)) {
                    throw invalid("inputParameters '" + name
                            + "' type must be one of "
                            + NotificationModelConstants.PARAMETER_TYPES);
                }
            }
        }
        JsonNode entries = content.get("entries");
        if (entries == null || entries.isNull()
                || (entries.isArray() && entries.isEmpty())) {
            throw new NotificationException(
                    NotificationModelConstants.ERR_MISSING_ENTRIES, 400,
                    "missingNotificationEntries: at least one entry "
                            + "is required");
        }
        if (!entries.isArray()) {
            throw invalid("Field 'entries' must be an array");
        }
        for (JsonNode entry : entries) {
            validateEntry(entry);
        }
        JsonNode links = content.get("links");
        if (links != null && !links.isNull() && !links.isArray()) {
            throw invalid("Field 'links' must be an array");
        }
    }

    private void validateEntry(JsonNode entry) {
        if (entry == null || !entry.isObject()) {
            throw invalid("entries[] must be an object");
        }
        String event = text(entry, "event");
        if (event == null
                || !NotificationModelConstants.EVENTS.contains(event)) {
            throw invalid("entries[].event must be one of "
                    + NotificationModelConstants.EVENTS);
        }
        if ("custom".equals(event)
                && text(entry, "customEventKey") == null) {
            throw invalid("custom entry needs customEventKey");
        }
        JsonNode delivery = entry.get("deliveryMethods");
        if (delivery != null && !delivery.isNull()) {
            if (!delivery.isArray()) {
                throw invalid("deliveryMethods must be an array");
            }
            for (JsonNode method : delivery) {
                if (!method.isString()
                        || !NotificationModelConstants.DELIVERY_METHODS
                                .contains(method.asText())) {
                    throw invalid("deliveryMethods must be within "
                            + NotificationModelConstants.DELIVERY_METHODS);
                }
            }
        }
        JsonNode recipients = entry.get("recipients");
        if (recipients != null && !recipients.isNull()) {
            if (!recipients.isArray()) {
                throw invalid("recipients must be an array");
            }
            for (JsonNode recipient : recipients) {
                if (!recipient.isString()
                        || !NotificationModelConstants.RECIPIENTS
                                .contains(recipient.asText())) {
                    throw invalid("recipients must be within "
                            + NotificationModelConstants.RECIPIENTS);
                }
            }
        }
        for (String field : List.of("titleSource", "bodySource")) {
            String source = text(entry, field);
            if (source != null
                    && !NotificationModelConstants.SOURCES.contains(source)) {
                throw invalid(field + " must be one of "
                        + NotificationModelConstants.SOURCES);
            }
        }
        for (String field : List.of("users", "groups")) {
            JsonNode node = entry.get(field);
            if (node != null && !node.isNull() && !node.isArray()) {
                throw invalid(field + " must be an array");
            }
        }
    }

    private NotificationDefinitionEntity latestRequired(String tenant,
                                                        String key) {
        ensureSeed(tenant);
        List<NotificationDefinitionEntity> versions = repository
                .findByTenantIdAndNotificationKeyOrderByVersionDesc(
                        tenant, key);
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            throw notFound(key);
        }
        return versions.get(0);
    }

    private NotificationModel toModel(String tenant,
            NotificationDefinitionEntity definition) {
        JsonNode content;
        try {
            content = objectMapper.readTree(definition.getContentJson());
        } catch (RuntimeException e) {
            throw invalid("Stored notification content is unreadable");
        }
        return new NotificationModel(definition.getId(),
                definition.getNotificationKey(), definition.getName(),
                definition.getVersion(), content,
                references.usageCount(tenant, ModelTypes.NOTIFICATION,
                        definition.getNotificationKey()),
                definition.getUpdatedAt());
    }

    /**
     * Clean-room seed: taskCreated/custom mail to the assignee. No
     * links, so it never fires on its own; preview/test-send and an
     * explicit notification task demonstrate it.
     */
    private void ensureSeed(String tenant) {
        if (repository.existsByTenantIdAndNotificationKey(tenant,
                NotificationModelConstants.SEED_KEY)) {
            return;
        }
        ObjectNode content = objectMapper.createObjectNode();
        content.put("key", NotificationModelConstants.SEED_KEY);
        content.put("name", NotificationModelConstants.SEED_NAME);
        content.put("description", "Notify the assignee of a loan task");
        ArrayNode parameters = content.putArray("inputParameters");
        ObjectNode customer = parameters.addObject();
        customer.put("name", "customerName");
        customer.put("label", "Customer");
        customer.put("type", "string");
        customer.put("required", false);
        ArrayNode entries = content.putArray("entries");
        ObjectNode entry = entries.addObject();
        entry.put("event", "taskCreated");
        entry.putArray("deliveryMethods").add("email");
        entry.putArray("recipients").add("taskAssignee");
        entry.putArray("users");
        entry.putArray("groups");
        entry.put("title", "New loan task for ${customerName}");
        entry.put("body", "A loan task was created for ${customerName}.");
        entry.put("titleSource", "text");
        entry.put("bodySource", "text");
        ObjectNode custom = entries.addObject();
        custom.put("event", "custom");
        custom.put("customEventKey", "loanReminder");
        custom.putArray("deliveryMethods").add("email");
        custom.putArray("recipients").add("users");
        custom.putArray("users").add("olivia");
        custom.putArray("groups");
        custom.put("title", "Loan reminder ${customerName}");
        custom.put("body", "Reminder for ${customerName}.");
        custom.put("titleSource", "text");
        custom.put("bodySource", "text");
        repository.save(new NotificationDefinitionEntity(
                UUID.randomUUID().toString(), tenant,
                NotificationModelConstants.SEED_KEY,
                NotificationModelConstants.SEED_NAME, 1,
                content.toString(), Instant.now()));
    }

    static NotificationException invalid(String message) {
        return new NotificationException(
                NotificationModelConstants.ERR_INVALID, 400, message);
    }

    static NotificationException notFound(String key) {
        return new NotificationException(
                NotificationModelConstants.ERR_NOT_FOUND, 404,
                "Notification model " + key + " not found");
    }

    static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString()
                && !value.asText().isBlank()
                ? value.asText().trim() : null;
    }
}
