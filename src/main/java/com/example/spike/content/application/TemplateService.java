package com.example.spike.content.application;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import com.example.spike.content.domain.ContentConstants;
import com.example.spike.content.domain.ContentException;
import com.example.spike.content.domain.TemplateConstants;
import com.example.spike.content.infrastructure.persistence.ContentItemEntity;
import com.example.spike.content.infrastructure.persistence.AtomicSeedInserter;
import com.example.spike.content.infrastructure.persistence.ContentItemRepository;
import com.example.spike.content.infrastructure.persistence.TemplateDefinitionEntity;
import com.example.spike.content.infrastructure.persistence.TemplateDefinitionRepository;
import com.example.spike.design.infrastructure.persistence.DesignModelEntity;
import com.example.spike.design.infrastructure.persistence.DesignModelRepository;
import com.example.spike.form.application.FormFileStorage;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * DOC-09 template model authoring, following the DOC-04 document model
 * pattern: deploying stores a new {@code template_definition} version,
 * Work/runtime reads the latest non-deleted version per key. Model
 * content mirrors the observed Enterprise shape
 * {@code {templateType, variationContentType, templateVariations}};
 * variation bytes live in the shared file storage. The editor UI is
 * inferred/own-decision (demo template-repository returned 403).
 *
 * <p>Delete is soft and blocked (409) while a BPMN/CMMN design model
 * references the key or generated content items record it, so a running
 * definition never loses its template [own-decision].
 */
@Service
public class TemplateService {

    private static final Pattern KEY_PATTERN =
            Pattern.compile(ContentConstants.MODEL_KEY_PATTERN);

    private final TemplateDefinitionRepository repository;
    private final ContentItemRepository items;
    private final DesignModelRepository designModels;
    private final FormFileStorage storage;
    private final DocumentRenderService renderer;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AtomicSeedInserter seedInserter;

    public TemplateService(TemplateDefinitionRepository repository,
                           ContentItemRepository items,
                           DesignModelRepository designModels,
                           FormFileStorage storage,
                           DocumentRenderService renderer,
                           AtomicSeedInserter seedInserter) {
        this.repository = repository;
        this.items = items;
        this.designModels = designModels;
        this.storage = storage;
        this.renderer = renderer;
        this.seedInserter = seedInserter;
    }

    /** One variation of a template (observed field names kept). */
    public record Variation(String templateFileResourceId,
                            String templateResourceType, String fileName,
                            String country, String language) {
    }

    /** One authored template model (latest version of a key). */
    public record TemplateModel(String id, String key, String name,
                                int version, String templateType,
                                String variationContentType,
                                List<Variation> variations,
                                long usageCount, Instant updatedAt) {
    }

    @Transactional
    public List<TemplateModel> listModels(String tenant) {
        ensureSeed(tenant);
        Map<String, TemplateDefinitionEntity> latest = new LinkedHashMap<>();
        for (TemplateDefinitionEntity definition
                : repository.findByTenantIdOrderByNameAsc(tenant)) {
            latest.merge(definition.getTemplateKey(), definition,
                    (a, b) -> a.getVersion() >= b.getVersion() ? a : b);
        }
        List<TemplateModel> models = new ArrayList<>();
        for (TemplateDefinitionEntity definition : latest.values()) {
            if (!definition.isDeleted()) {
                models.add(toModel(tenant, definition));
            }
        }
        return models;
    }

    @Transactional
    public TemplateModel getModel(String tenant, String key) {
        return toModel(tenant, latestRequired(tenant, key));
    }

    /** Latest definition or null (runtime template-key probe). */
    @Transactional
    public TemplateModel findModel(String tenant, String key) {
        if (key == null || !KEY_PATTERN.matcher(key).matches()) {
            return null;
        }
        ensureSeed(tenant);
        List<TemplateDefinitionEntity> versions = repository
                .findByTenantIdAndTemplateKeyOrderByVersionDesc(tenant, key);
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            return null;
        }
        return toModel(tenant, versions.get(0));
    }

    /** Model JSON snapshot for app-package deploy (observed shape). */
    @Transactional
    public ObjectNode modelSnapshot(String tenant, String key) {
        TemplateModel model = getModel(tenant, key);
        ObjectNode snapshot = objectMapper.createObjectNode();
        snapshot.put("key", model.key());
        snapshot.put("name", model.name());
        snapshot.put("templateType", model.templateType());
        snapshot.put("variationContentType", model.variationContentType());
        ArrayNode variations = snapshot.putArray("templateVariations");
        for (Variation variation : model.variations()) {
            ObjectNode node = variations.addObject();
            node.put("templateFileResourceId",
                    variation.templateFileResourceId());
            node.put("templateResourceType",
                    variation.templateResourceType());
            node.put("fileName", variation.fileName());
            if (variation.country() != null) {
                node.put("country", variation.country());
            }
            if (variation.language() != null) {
                node.put("language", variation.language());
            }
        }
        return snapshot;
    }

    @Transactional
    public int modelVersion(String tenant, String key) {
        return latestRequired(tenant, key).getVersion();
    }

    /**
     * Deploy a template as a new version. Body:
     * {@code {name, templateType, variations:[{country, language,
     * fileName, contentBase64 | templateFileResourceId}]}}. A variation
     * with {@code contentBase64} stores new bytes; one with only
     * {@code templateFileResourceId} keeps the stored resource. At
     * least one variation is required; document templates take .docx,
     * text templates take .txt.
     */
    @Transactional
    public TemplateModel deployModel(String tenant, String key, JsonNode body) {
        if (key == null || !KEY_PATTERN.matcher(key).matches()) {
            throw invalid("Template key must match "
                    + ContentConstants.MODEL_KEY_PATTERN);
        }
        ensureSeed(tenant);
        String name = text(body, "name");
        if (name == null || name.isBlank()) {
            throw invalid("Template name is required");
        }
        String templateType = text(body, "templateType");
        if (templateType == null || templateType.isBlank()) {
            templateType = TemplateConstants.TYPE_DOCUMENT;
        }
        if (!TemplateConstants.TEMPLATE_TYPES.contains(templateType)) {
            throw invalid("templateType must be document or text");
        }
        JsonNode variationsNode = body == null ? null : body.get("variations");
        if (variationsNode == null && body != null) {
            // Observed model shape / app-package snapshot field name.
            variationsNode = body.get("templateVariations");
        }
        if (variationsNode == null || !variationsNode.isArray()
                || variationsNode.isEmpty()) {
            throw invalid("At least one template variation is required");
        }
        List<Variation> variations = new ArrayList<>();
        for (JsonNode node : variationsNode) {
            variations.add(deployVariation(tenant, templateType, node));
        }
        List<TemplateDefinitionEntity> versions = repository
                .findByTenantIdAndTemplateKeyOrderByVersionDesc(tenant, key);
        int nextVersion = versions.isEmpty()
                ? 1 : versions.get(0).getVersion() + 1;
        String resourceType = TemplateConstants.TYPE_DOCUMENT.equals(templateType)
                ? TemplateConstants.RESOURCE_WORD
                : TemplateConstants.RESOURCE_TEXT;
        TemplateDefinitionEntity definition = new TemplateDefinitionEntity(
                UUID.randomUUID().toString(), tenant, key, name.trim(),
                nextVersion, templateType, resourceType,
                writeVariations(variations), Instant.now());
        repository.save(definition);
        return toModel(tenant, definition);
    }

    @Transactional
    public void deleteModel(String tenant, String key) {
        ensureSeed(tenant);
        List<TemplateDefinitionEntity> versions = repository
                .findByTenantIdAndTemplateKeyOrderByVersionDesc(tenant, key);
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            throw ContentException.notFound(
                    "Template model " + key + " not found");
        }
        long usage = usageCount(tenant, key);
        if (usage > 0) {
            throw ContentException.conflict(
                    TemplateConstants.PROBLEM_TEMPLATE_IN_USE,
                    "Template " + key + " is referenced by " + usage
                            + " model(s)/document(s)");
        }
        Instant now = Instant.now();
        for (TemplateDefinitionEntity version : versions) {
            version.setDeleted(true);
            version.setUpdatedAt(now);
            repository.save(version);
        }
    }

    /**
     * Pick the variation for country/language [docs: parameters AND
     * together, default variation has neither]. Exact match wins, then
     * single-parameter matches, then the default.
     */
    public Variation selectVariation(TemplateModel model, String country,
                                     String language) {
        Variation best = null;
        int bestScore = -1;
        for (Variation variation : model.variations()) {
            int score = 0;
            if (variation.country() != null) {
                if (!variation.country().equalsIgnoreCase(
                        country == null ? "" : country)) {
                    continue;
                }
                score += 2;
            }
            if (variation.language() != null) {
                if (!variation.language().equalsIgnoreCase(
                        language == null ? "" : language)) {
                    continue;
                }
                score += 2;
            }
            if (score > bestScore) {
                bestScore = score;
                best = variation;
            }
        }
        if (best == null) {
            throw invalid("Template " + model.key()
                    + " has no variation for country=" + country
                    + " language=" + language);
        }
        return best;
    }

    /** Stored variation bytes; missing bytes are a clear 404. */
    public byte[] variationBytes(Variation variation) {
        String storageName = storageName(variation);
        try {
            InputStream in = storage.open(storageName).orElse(null);
            if (in == null) {
                throw new ContentException(ContentConstants.ERR_NOT_FOUND,
                        404, TemplateConstants.PROBLEM_TEMPLATE_NOT_FOUND,
                        "Template file " + variation.fileName()
                                + " has no stored content");
            }
            try (in) {
                return in.readAllBytes();
            }
        } catch (IOException e) {
            throw new ContentException(ContentConstants.ERR_INVALID, 500,
                    ContentConstants.PROBLEM_CONTENT_NOT_AVAILABLE,
                    "Template file cannot be read: " + e.getMessage());
        }
    }

    // --- internals ---------------------------------------------------------

    private Variation deployVariation(String tenant, String templateType,
                                      JsonNode node) {
        String fileName = text(node, "fileName");
        String country = blankToNull(text(node, "country"));
        String language = blankToNull(text(node, "language"));
        String resourceType = TemplateConstants.TYPE_DOCUMENT.equals(templateType)
                ? TemplateConstants.RESOURCE_WORD
                : TemplateConstants.RESOURCE_TEXT;
        String base64 = text(node, "contentBase64");
        String existingId = text(node, "templateFileResourceId");
        if (base64 != null && !base64.isBlank()) {
            byte[] bytes;
            try {
                bytes = Base64.getDecoder().decode(base64);
            } catch (IllegalArgumentException e) {
                throw invalid("contentBase64 is not valid base64");
            }
            if (bytes.length == 0) {
                throw invalid("Template file is empty");
            }
            if (bytes.length > TemplateConstants.MAX_TEMPLATE_BYTES) {
                throw new ContentException(ContentConstants.ERR_INVALID, 413,
                        ContentConstants.PROBLEM_FILE_TOO_LARGE,
                        "Template file exceeds the maximum size");
            }
            if (fileName == null || fileName.isBlank()) {
                fileName = TemplateConstants.TYPE_DOCUMENT.equals(templateType)
                        ? "template.docx" : "template.txt";
            }
            validateTemplateBytes(templateType, fileName, bytes);
            String resourceId = UUID.randomUUID().toString();
            Variation variation = new Variation(resourceId, resourceType,
                    fileName.trim(), country, language);
            try {
                storage.put(storageName(variation),
                        new ByteArrayInputStream(bytes), bytes.length,
                        TemplateConstants.TYPE_DOCUMENT.equals(templateType)
                                ? TemplateConstants.MIME_DOCX
                                : TemplateConstants.MIME_TEXT);
            } catch (IOException e) {
                throw new ContentException(ContentConstants.ERR_INVALID, 500,
                        ContentConstants.PROBLEM_CONTENT_NOT_AVAILABLE,
                        "Template file cannot be stored: " + e.getMessage());
            }
            return variation;
        }
        if (existingId != null && !existingId.isBlank()) {
            Variation kept = new Variation(existingId.trim(), resourceType,
                    fileName == null || fileName.isBlank()
                            ? "template" : fileName.trim(),
                    country, language);
            variationBytes(kept);
            return kept;
        }
        throw invalid("Each variation needs contentBase64 or "
                + "templateFileResourceId");
    }

    private void validateTemplateBytes(String templateType, String fileName,
                                       byte[] bytes) {
        String lower = fileName.toLowerCase();
        if (TemplateConstants.TYPE_DOCUMENT.equals(templateType)) {
            if (!lower.endsWith("." + TemplateConstants.EXT_DOCX)) {
                throw invalid("Document template file must be .docx");
            }
            // Parse now so a broken template fails at deploy, not runtime.
            renderer.docxText(bytes);
        } else if (!lower.endsWith("." + TemplateConstants.EXT_TEXT)) {
            throw invalid("Text template file must be .txt");
        }
    }

    private long usageCount(String tenant, String key) {
        long usage = 0;
        for (DesignModelEntity model
                : designModels.findByTenantIdOrderByModelTypeAscModelKeyAscVersionDesc(
                        tenant)) {
            String content = model.getContent();
            if (content != null && content.contains(key)) {
                usage++;
                break;
            }
        }
        for (ContentItemEntity item : items
                .findByTenantIdAndOriginOrderByCreatedAtDescIdDesc(
                        tenant, TemplateConstants.ORIGIN_GENERATED)) {
            String metadata = item.getMetadataJson();
            if (metadata != null && metadata.contains(
                    "\"templateKey\":\"" + key + "\"")) {
                usage++;
                break;
            }
        }
        return usage;
    }

    private TemplateDefinitionEntity latestRequired(String tenant, String key) {
        ensureSeed(tenant);
        List<TemplateDefinitionEntity> versions = repository
                .findByTenantIdAndTemplateKeyOrderByVersionDesc(tenant, key);
        if (versions.isEmpty() || versions.get(0).isDeleted()) {
            throw new ContentException(ContentConstants.ERR_NOT_FOUND, 404,
                    TemplateConstants.PROBLEM_TEMPLATE_NOT_FOUND,
                    "Template model " + key + " not found");
        }
        return versions.get(0);
    }

    private TemplateModel toModel(String tenant,
                                  TemplateDefinitionEntity definition) {
        return new TemplateModel(definition.getId(),
                definition.getTemplateKey(), definition.getName(),
                definition.getVersion(), definition.getTemplateType(),
                definition.getVariationContentType(),
                readVariations(definition.getVariationsJson()),
                usageCount(tenant, definition.getTemplateKey()),
                definition.getUpdatedAt());
    }

    private String writeVariations(List<Variation> variations) {
        ArrayNode array = objectMapper.createArrayNode();
        for (Variation variation : variations) {
            ObjectNode node = array.addObject();
            node.put("templateFileResourceId",
                    variation.templateFileResourceId());
            node.put("templateResourceType",
                    variation.templateResourceType());
            node.put("fileName", variation.fileName());
            if (variation.country() != null) {
                node.put("country", variation.country());
            }
            if (variation.language() != null) {
                node.put("language", variation.language());
            }
        }
        return array.toString();
    }

    private List<Variation> readVariations(String json) {
        List<Variation> variations = new ArrayList<>();
        try {
            JsonNode array = objectMapper.readTree(json);
            for (JsonNode node : array) {
                variations.add(new Variation(
                        text(node, "templateFileResourceId"),
                        text(node, "templateResourceType"),
                        text(node, "fileName"),
                        blankToNull(text(node, "country")),
                        blankToNull(text(node, "language"))));
            }
        } catch (RuntimeException e) {
            throw invalid("Stored template variations are unreadable");
        }
        return variations;
    }

    private String storageName(Variation variation) {
        String extension = TemplateConstants.RESOURCE_WORD.equals(
                variation.templateResourceType())
                ? TemplateConstants.EXT_DOCX : TemplateConstants.EXT_TEXT;
        return "template-" + variation.templateFileResourceId()
                + "." + extension;
    }

    /**
     * Clean-room seed equivalent to the demo acceptanceLetter: authored
     * here, no demo file copied. Seeded once per tenant; deleting it
     * sticks (soft delete row remains).
     */
    // W4-DOC-1 (wave4): same defect class as the document seed - a JVM
    // lock held while the caller's transaction holds a pooled
    // connection starves the pool under concurrent first use. Seed
    // atomically in the caller's transaction instead; a race loser
    // removes its orphaned variation bytes.
    private void ensureSeed(String tenant) {
        if (repository.existsByTenantIdAndTemplateKey(
                tenant, TemplateConstants.SEED_KEY)) {
            return;
        }
        byte[] docx = renderer.buildDocx(List.of(
                "Acceptance letter",
                "",
                "Dear ${customerName},",
                "",
                "Your application ${applicationId} has been accepted.",
                "Approved amount: ${amount}.",
                "{{#if note}}",
                "Note: ${note}",
                "{{/if}}",
                "",
                "Regards,",
                "${senderName}"));
        String resourceId = UUID.randomUUID().toString();
        Variation variation = new Variation(resourceId,
                TemplateConstants.RESOURCE_WORD,
                TemplateConstants.SEED_FILE_NAME, null, null);
        try {
            storage.put(storageName(variation),
                    new ByteArrayInputStream(docx), docx.length,
                    TemplateConstants.MIME_DOCX);
        } catch (IOException e) {
            throw new ContentException(ContentConstants.ERR_INVALID, 500,
                    ContentConstants.PROBLEM_CONTENT_NOT_AVAILABLE,
                    "Seed template cannot be stored: " + e.getMessage());
        }
        boolean inserted = seedInserter.insertTemplateDefinitionIfAbsent(
                tenant, TemplateConstants.SEED_KEY,
                TemplateConstants.SEED_NAME,
                TemplateConstants.TYPE_DOCUMENT,
                TemplateConstants.RESOURCE_WORD,
                writeVariations(List.of(variation)), Instant.now());
        if (!inserted) {
            try {
                storage.delete(storageName(variation));
            } catch (IOException ignored) {
                // Orphaned seed bytes are harmless; the winner's row and
                // bytes are the visible seed.
            }
        }
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString()) {
            throw invalid(field + " must be a string");
        }
        return value.asString();
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private ContentException invalid(String message) {
        return ContentException.invalid(
                TemplateConstants.PROBLEM_TEMPLATE_INVALID, message);
    }
}
