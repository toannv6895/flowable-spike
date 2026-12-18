package com.example.spike.form.application;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import com.example.spike.form.domain.AttachmentFields;
import com.example.spike.form.domain.ComponentTypes;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.form.domain.ValidationProblem;

/**
 * Deploy-time shape validation of the DOC-06 attachment config on
 * {@code file} components and the gallery query on
 * {@code documentGallery}, shared by the Form and Page definition
 * validators. Every field is optional; absence means the defaults on
 * {@link AttachmentFields}. Problems use problemId
 * {@code invalidAttachment}.
 */
public final class AttachmentSchemaValidator {

    private AttachmentSchemaValidator() {
    }

    /** Validate whichever of the two component kinds this is. */
    public static void validate(JsonNode component, String type,
                                List<ValidationProblem> problems) {
        problems.addAll(problems(component, type));
    }

    /** Problems for one component (empty for other component kinds). */
    public static List<ValidationProblem> problems(JsonNode component,
                                                   String type) {
        List<ValidationProblem> problems = new java.util.ArrayList<>();
        if (ComponentTypes.FILE.equals(type)) {
            validateFile(component, problems);
        } else if (ComponentTypes.DOCUMENT_GALLERY.equals(type)) {
            validateGallery(component, problems);
        }
        return problems;
    }

    private static void validateFile(JsonNode component,
                                     List<ValidationProblem> problems) {
        for (String field : List.of(AttachmentFields.MULTIPLE,
                AttachmentFields.AUTOUPLOAD,
                AttachmentFields.HAS_CONTENT_MODEL,
                AttachmentFields.REQUIRE_CONTENT_MODEL)) {
            JsonNode node = component.get(field);
            if (node != null && !node.isNull() && !node.isBoolean()) {
                problems.add(problem(field + " must be a boolean"));
            }
        }
        Integer minFiles = count(component, AttachmentFields.MIN_FILES, problems);
        Integer maxFiles = count(component, AttachmentFields.MAX_FILES, problems);
        if (maxFiles != null && maxFiles == 0) {
            problems.add(problem("maxFiles must be at least 1"));
        }
        if (minFiles != null && maxFiles != null && minFiles > maxFiles) {
            problems.add(problem("minFiles must not exceed maxFiles"));
        }
        boolean multiple = component.path(AttachmentFields.MULTIPLE)
                .asBoolean(false);
        if (!multiple && maxFiles != null && maxFiles > 1) {
            problems.add(problem(
                    "maxFiles above 1 requires multiple=true"));
        }
        if (!multiple && minFiles != null && minFiles > 1) {
            problems.add(problem(
                    "minFiles above 1 requires multiple=true"));
        }
        JsonNode maxSize = component.get(AttachmentFields.MAX_SIZE);
        if (maxSize != null && !maxSize.isNull()
                && (!maxSize.isNumber() || maxSize.asLong() <= 0)) {
            problems.add(problem("maxSize must be a positive byte count"));
        }
        JsonNode accept = component.get(AttachmentFields.ACCEPT);
        if (accept != null && !accept.isNull() && !accept.isString()) {
            problems.add(problem("accept must be a string"));
        }
        validateExtensions(component, problems);
        validatePreviewType(component, problems);
        JsonNode allowDelete = component.get(AttachmentFields.ALLOW_DELETE);
        if (allowDelete != null && !allowDelete.isNull()
                && !allowDelete.isBoolean()
                && !(allowDelete.isString() && AttachmentFields.DELETE_POLICIES
                        .contains(allowDelete.asString()))) {
            problems.add(problem(
                    "allowDelete must be one of newOnly, all, none"));
        }
        validateStringArray(component, AttachmentFields.ALLOWED_CONTENT_MODELS,
                "allowedContentModels must be an array of document"
                        + " definition keys", problems);
    }

    private static void validateGallery(JsonNode component,
                                        List<ValidationProblem> problems) {
        validatePreviewType(component, problems);
        JsonNode openDocument = component.get(AttachmentFields.OPEN_DOCUMENT);
        if (openDocument != null && !openDocument.isNull()
                && !openDocument.isBoolean()) {
            problems.add(problem("openDocument must be a boolean"));
        }
        JsonNode query = component.get(AttachmentFields.CONTENT_QUERY);
        if (query == null || query.isNull()) {
            return;
        }
        if (!query.isObject()) {
            problems.add(problem("contentQuery must be an object"));
            return;
        }
        String scopeType = text(query, AttachmentFields.QUERY_SCOPE_TYPE);
        if (scopeType != null && !Set.of("task", "cmmn", "bpmn", "user")
                .contains(scopeType)) {
            problems.add(problem(
                    "contentQuery.scopeType must be one of task, cmmn, bpmn, user"));
        }
        for (String field : List.of(AttachmentFields.QUERY_SCOPE_ID,
                AttachmentFields.QUERY_NAME_LIKE,
                AttachmentFields.QUERY_MIME_TYPE)) {
            JsonNode node = query.get(field);
            if (node != null && !node.isNull()
                    && (!node.isString() || node.asString().isBlank())) {
                problems.add(problem(
                        "contentQuery." + field + " must be a non-blank string"));
            }
        }
        validateStringArray(query, AttachmentFields.QUERY_DEFINITION_KEYS,
                "contentQuery.definitionKeys must be an array of document"
                        + " definition keys", problems);
    }

    private static Integer count(JsonNode component, String field,
                                 List<ValidationProblem> problems) {
        JsonNode node = component.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isIntegralNumber() || node.asLong() < 0
                || node.asLong() > AttachmentFields.MAX_FILES_CEILING) {
            problems.add(problem(field + " must be an integer between 0 and "
                    + AttachmentFields.MAX_FILES_CEILING));
            return null;
        }
        return (int) node.asLong();
    }

    private static void validateExtensions(JsonNode component,
                                           List<ValidationProblem> problems) {
        JsonNode node = component.get(AttachmentFields.VALID_EXTENSIONS);
        if (node == null || node.isNull()) {
            return;
        }
        if (!node.isArray()) {
            problems.add(problem(
                    "validExtensions must be an array of extensions"));
            return;
        }
        Set<String> seen = new HashSet<>();
        for (JsonNode entry : node) {
            String extension = entry != null && entry.isString()
                    ? AttachmentConfig.normalizeExtension(entry.asString())
                    : null;
            if (extension == null) {
                problems.add(problem(
                        "validExtensions entries must be extensions like"
                                + " \"pdf\" or \".pdf\""));
                return;
            }
            if (!seen.add(extension)) {
                problems.add(problem(
                        "validExtensions contains duplicate " + extension));
                return;
            }
        }
    }

    private static void validatePreviewType(JsonNode component,
                                            List<ValidationProblem> problems) {
        JsonNode node = component.get(AttachmentFields.PREVIEW_TYPE);
        if (node != null && !node.isNull()
                && !(node.isString() && AttachmentFields.PREVIEW_TYPES
                        .contains(node.asString()))) {
            problems.add(problem("previewType must be one of "
                    + "none, icon, thumbnail, list, gallery"));
        }
    }

    private static void validateStringArray(JsonNode owner, String field,
                                            String message,
                                            List<ValidationProblem> problems) {
        JsonNode node = owner.get(field);
        if (node == null || node.isNull()) {
            return;
        }
        if (!node.isArray()) {
            problems.add(problem(message));
            return;
        }
        for (JsonNode entry : node) {
            if (entry == null || !entry.isString()
                    || entry.asString().isBlank()) {
                problems.add(problem(message));
                return;
            }
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isString() && !value.asString().isBlank()
                ? value.asString() : null;
    }

    private static ValidationProblem problem(String description) {
        return ValidationProblem.of(ProblemIds.INVALID_ATTACHMENT, description);
    }
}
