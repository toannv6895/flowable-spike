package com.example.spike.form.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import com.example.spike.content.domain.ContentConstants;
import com.example.spike.form.domain.AttachmentFields;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.form.domain.ScopeTypes;
import com.example.spike.form.domain.ValidationProblem;
import org.springframework.stereotype.Component;

/**
 * DOC-06 server-side attachment validation on submit. The frontend is
 * never trusted: every submitted fileId is resolved in the caller's
 * tenant against the content store, and required/min/max, extension,
 * size and content-model rules are checked against the stored file,
 * not the client-sent metadata. Problems carry the field path as
 * {@code variable} plus a specific problemId per failure kind.
 *
 * <p>Access rule (own-decision): a file may be referenced when the
 * actor uploaded it, when it already belongs to the scope the form is
 * submitted against (task/process/case), when an earlier successful
 * submission already referenced it (the pre-filled value of a task
 * form), or by the system actor. Another user's unsubmitted Personal
 * file is rejected; another tenant's file does not resolve at all.
 *
 * <p>Variable shapes: a {@code multiple} field binds an array of
 * reference objects {@code {fileId,id,name,size,contentType,value,url,
 * definitionId,definitionKey}} rebuilt from the stored file. A single
 * field keeps its legacy shape: bare fileId string stays a string,
 * metadata object stays an object (fields refreshed server-side), a
 * one-element array stays an array.
 */
@Component
public class AttachmentSubmissionValidator {

    /**
     * Who submits, and against which work scope (form scope types).
     * {@code groups} are the caller's groups when the submit path threaded
     * them; picker/datasource existence checks also resolve the actor's
     * directory groups, so an empty set is not a privilege.
     */
    public record Context(String tenantId, String actor, boolean system,
                          String scopeType, String scopeId,
                          java.util.Set<String> groups) {
        public Context {
            groups = groups == null ? java.util.Set.of()
                    : java.util.Set.copyOf(groups);
        }

        public Context(String tenantId, String actor, boolean system,
                       String scopeType, String scopeId) {
            this(tenantId, actor, system, scopeType, scopeId, java.util.Set.of());
        }
    }

    /** Normalized value (null when empty) plus referenced fileIds. */
    public record Result(JsonNode value, List<String> fileIds) {
    }

    private final AttachmentFileLookup lookup;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public AttachmentSubmissionValidator(AttachmentFileLookup lookup) {
        this.lookup = lookup;
    }

    /**
     * Validate one file field. {@code required} is the effective
     * required flag (visibility/disabled already applied by the
     * caller); {@code enforceMin} is false for disabled fields, whose
     * pre-filled value is kept without a minimum. Under
     * {@code ignoreValidation} nothing is checked and the raw value is
     * kept, but referenced ids are still collected for submit marking.
     */
    public Result validate(JsonNode component, JsonNode value, String path,
                           boolean required, boolean enforceMin,
                           boolean ignoreValidation, Context context,
                           List<ValidationProblem> problems) {
        AttachmentConfig config = AttachmentConfig.parse(component);
        List<String> submittedIds = extractIds(value, path, ignoreValidation,
                problems);
        List<String> fileIds = new ArrayList<>(new LinkedHashSet<>(submittedIds));
        if (ignoreValidation) {
            return new Result(isEmpty(value) ? null : value.deepCopy(), fileIds);
        }
        int count = fileIds.size();
        if (count == 0) {
            if (required) {
                problems.add(ValidationProblem.ofVariable(ProblemIds.REQUIRED,
                        path, "Variable " + path + " is required"));
            } else if (enforceMin && config.minFiles() > 0) {
                problems.add(ValidationProblem.ofVariable(
                        ProblemIds.ATTACHMENT_TOO_FEW, path,
                        "Variable " + path + " requires at least "
                                + config.minFiles() + " file(s)"));
            }
            return new Result(null, fileIds);
        }
        int effectiveMin = config.effectiveMinFiles(required);
        if (enforceMin && count < effectiveMin) {
            problems.add(ValidationProblem.ofVariable(
                    ProblemIds.ATTACHMENT_TOO_FEW, path,
                    "Variable " + path + " requires at least " + effectiveMin
                            + " file(s), got " + count));
        }
        if (config.maxFiles() != null && count > config.maxFiles()) {
            problems.add(ValidationProblem.ofVariable(
                    ProblemIds.ATTACHMENT_TOO_MANY, path,
                    "Variable " + path + " allows at most "
                            + config.maxFiles() + " file(s), got " + count));
        }
        Map<String, AttachmentFileLookup.AttachmentFile> resolved =
                new LinkedHashMap<>();
        for (String fileId : fileIds) {
            AttachmentFileLookup.AttachmentFile file = lookup == null ? null
                    : lookup.find(context.tenantId(), fileId).orElse(null);
            if (lookup != null && file == null) {
                problems.add(ValidationProblem.ofVariable(
                        ProblemIds.ATTACHMENT_FILE_NOT_FOUND, path,
                        "Variable " + path + " references file " + fileId
                                + " which does not exist"));
                continue;
            }
            if (file != null) {
                resolved.put(fileId, file);
                checkFile(config, file, path, context, problems);
            }
        }
        return new Result(normalize(config, value, fileIds, resolved), fileIds);
    }

    private void checkFile(AttachmentConfig config,
                           AttachmentFileLookup.AttachmentFile file,
                           String path, Context context,
                           List<ValidationProblem> problems) {
        if (!accessible(file, context)) {
            problems.add(ValidationProblem.ofVariable(
                    ProblemIds.ATTACHMENT_FILE_NOT_ACCESSIBLE, path,
                    "Variable " + path + " references file " + file.fileId()
                            + " which the submitter cannot use"));
        }
        if (!config.validExtensions().isEmpty()) {
            String extension = AttachmentConfig.extensionOf(file.name());
            if (extension == null
                    || !extensionAllowed(config.validExtensions(), extension)) {
                problems.add(ValidationProblem.ofVariable(
                        ProblemIds.ATTACHMENT_EXTENSION_NOT_ALLOWED, path,
                        "Variable " + path + " file " + file.name()
                                + " extension is not allowed (valid: "
                                + String.join(", ", config.validExtensions())
                                + ")"));
            }
        }
        if (config.maxSize() != null && file.size() > config.maxSize()) {
            problems.add(ValidationProblem.ofVariable(
                    ProblemIds.ATTACHMENT_FILE_TOO_LARGE, path,
                    "Variable " + path + " file " + file.name() + " is "
                            + file.size() + " bytes, over the "
                            + config.maxSize() + " byte limit"));
        }
        if (config.requireContentModel() && file.definitionId() == null) {
            problems.add(ValidationProblem.ofVariable(
                    ProblemIds.ATTACHMENT_CONTENT_MODEL_REQUIRED, path,
                    "Variable " + path + " file " + file.name()
                            + " requires a content type"));
        }
        if (!config.allowedContentModels().isEmpty()
                && file.definitionId() != null
                && (file.definitionKey() == null
                        || !config.allowedContentModels()
                                .contains(file.definitionKey()))) {
            problems.add(ValidationProblem.ofVariable(
                    ProblemIds.ATTACHMENT_CONTENT_MODEL_NOT_ALLOWED, path,
                    "Variable " + path + " file " + file.name()
                            + " content type " + file.definitionKey()
                            + " is not allowed (allowed: "
                            + String.join(", ", config.allowedContentModels())
                            + ")"));
        }
    }

    private boolean accessible(AttachmentFileLookup.AttachmentFile file,
                               Context context) {
        if (context.system()) {
            return true;
        }
        String actor = context.actor();
        if (actor != null && actor.equals(file.createdBy())) {
            return true;
        }
        if (file.submittedAt() != null) {
            return true;
        }
        if (actor != null && ContentConstants.SCOPE_USER.equals(file.scopeType())
                && actor.equals(file.scopeId())) {
            return true;
        }
        return scopeMatches(file, context);
    }

    /** Form scope (task/process/case) against the file's content scope. */
    private boolean scopeMatches(AttachmentFileLookup.AttachmentFile file,
                                 Context context) {
        if (context.scopeType() == null || context.scopeId() == null) {
            return false;
        }
        return switch (context.scopeType()) {
            case ScopeTypes.TASK -> context.scopeId().equals(file.taskId())
                    || (ContentConstants.SCOPE_TASK.equals(file.scopeType())
                            && context.scopeId().equals(file.scopeId()));
            case ScopeTypes.PROCESS ->
                    context.scopeId().equals(file.processInstanceId())
                            || (ContentConstants.SCOPE_BPMN
                                    .equals(file.scopeType())
                                    && context.scopeId().equals(file.scopeId()));
            case ScopeTypes.CASE -> ContentConstants.SCOPE_CMMN
                    .equals(file.scopeType())
                    && context.scopeId().equals(file.scopeId());
            default -> false;
        };
    }

    private boolean extensionAllowed(Set<String> allowed, String extension) {
        if (allowed.contains(extension)) {
            return true;
        }
        // jpg and jpeg are the same format under two suffixes.
        return ("jpg".equals(extension) && allowed.contains("jpeg"))
                || ("jpeg".equals(extension) && allowed.contains("jpg"));
    }

    /**
     * FileIds from any legacy shape: bare string, reference object
     * ({@code fileId}, else {@code id}, else string {@code value}), or
     * an array of those. Malformed elements are an invalidType problem
     * (skipped under ignoreValidation).
     */
    private List<String> extractIds(JsonNode value, String path,
                                    boolean ignoreValidation,
                                    List<ValidationProblem> problems) {
        List<String> ids = new ArrayList<>();
        if (isEmpty(value)) {
            return ids;
        }
        List<JsonNode> elements = new ArrayList<>();
        if (value.isArray()) {
            value.forEach(elements::add);
        } else {
            elements.add(value);
        }
        for (JsonNode element : elements) {
            String id = elementId(element);
            if (id == null) {
                if (!ignoreValidation) {
                    problems.add(ValidationProblem.ofVariable(
                            ProblemIds.INVALID_TYPE, path,
                            "Variable " + path
                                    + " must be a file reference or an array"
                                    + " of file references"));
                }
            } else {
                ids.add(id);
            }
        }
        return ids;
    }

    private String elementId(JsonNode element) {
        if (element == null || element.isNull()) {
            return null;
        }
        if (element.isString()) {
            return element.asString().isBlank() ? null
                    : element.asString().trim();
        }
        if (element.isObject()) {
            for (String field : List.of(AttachmentFields.REF_FILE_ID,
                    AttachmentFields.REF_ID, AttachmentFields.REF_VALUE)) {
                JsonNode node = element.get(field);
                if (node != null && node.isString()
                        && !node.asString().isBlank()) {
                    return node.asString().trim();
                }
            }
        }
        return null;
    }

    private JsonNode normalize(AttachmentConfig config, JsonNode value,
                               List<String> fileIds,
                               Map<String, AttachmentFileLookup.AttachmentFile>
                                       resolved) {
        if (config.multiple() || value.isArray()) {
            ArrayNode array = objectMapper.createArrayNode();
            for (String fileId : fileIds) {
                array.add(reference(fileId, resolved.get(fileId)));
            }
            return array;
        }
        if (value.isString()) {
            return value.deepCopy();
        }
        return reference(fileIds.get(0), resolved.get(fileIds.get(0)));
    }

    private ObjectNode reference(String submittedId,
                                 AttachmentFileLookup.AttachmentFile file) {
        ObjectNode ref = objectMapper.createObjectNode();
        String fileId = file == null ? submittedId : file.fileId();
        ref.put(AttachmentFields.REF_FILE_ID, fileId);
        ref.put(AttachmentFields.REF_ID, fileId);
        if (file != null) {
            ref.put(AttachmentFields.REF_NAME, file.name());
            ref.put(AttachmentFields.REF_SIZE, file.size());
            ref.put(AttachmentFields.REF_CONTENT_TYPE, file.mimeType());
            if (file.definitionId() != null) {
                ref.put(AttachmentFields.REF_DEFINITION_ID,
                        file.definitionId());
            }
            if (file.definitionKey() != null) {
                ref.put(AttachmentFields.REF_DEFINITION_KEY,
                        file.definitionKey());
            }
        }
        ref.put(AttachmentFields.REF_VALUE, fileId);
        ref.put(AttachmentFields.REF_URL, downloadUrl(fileId, file));
        return ref;
    }

    private String downloadUrl(String fileId,
                               AttachmentFileLookup.AttachmentFile file) {
        if (file != null
                && !ContentConstants.ORIGIN_FORM.equals(file.origin())) {
            return "/api/content-api/content-service/content-items/"
                    + fileId + "/data/latest";
        }
        return "/api/forms/files/" + fileId;
    }

    private boolean isEmpty(JsonNode value) {
        return value == null || value.isNull()
                || (value.isString() && value.asString().isBlank())
                || (value.isArray() && value.isEmpty());
    }
}
