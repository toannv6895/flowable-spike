package com.example.spike.design.application;

import java.util.Map;

import com.example.spike.design.api.DesignException;
import com.example.spike.design.domain.ErrorCodes;
import com.example.spike.report.api.ReportDefinitionPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Fail-closed parameter-default gate for every path that saves a
 * report design model (vòng 9, PARTIAL vòng 8): the registry
 * {@code POST /api/design/models} content, app-package import
 * snapshots and snapshot deploy/rollback/template publish.
 * Before this gate a direct registry save persisted a NUMBER
 * parameter defaulting to a non-number and bumped the model
 * version, while validate/draft/render all refused the same
 * definition.
 *
 * <p>Only report definitions are judged, and only their declared
 * parameter defaults (see
 * {@link ReportDefinitionPort#parameterDefaultErrors}): other
 * model types keep their own owning-module validation, and an
 * incomplete report draft (no source, wide table) still saves.
 * A report content that is present but unreadable, not a JSON
 * object, or carried in a shape the registry would silently
 * drop ({@code definition} object / non-string {@code content})
 * refuses instead of persisting a version bump with the
 * definition lost. Errors are sanitized: stable code
 * {@code REPORT_PARAMETER_DEFAULT} for a mistyped default, a
 * human message, never the raw value.
 */
@Component
final class ReportDesignModelGuard {

    static final String PARAMETER_DEFAULT_CODE =
            "REPORT_PARAMETER_DEFAULT";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ObjectProvider<ReportDefinitionPort>
            reportDefinitions;

    ReportDesignModelGuard(
            ObjectProvider<ReportDefinitionPort>
                    reportDefinitions) {
        this.reportDefinitions = reportDefinitions;
    }

    /**
     * Registry save body: {@code content} is the definition JSON
     * string the designer sends. Absent/blank content is a
     * placeholder model (create-then-open) and stays allowed.
     */
    void requireValidRegistryBody(JsonNode body) {
        if (body == null || !body.isObject()) {
            return;
        }
        JsonNode definition = body.get("definition");
        if (definition != null && !definition.isNull()) {
            // The registry never stored this shape: validating
            // then refusing beats silently dropping the
            // definition and bumping the version.
            requireValidDefinition(definition);
            throw invalidContent();
        }
        JsonNode content = body.get("content");
        if (content == null || content.isNull()) {
            return;
        }
        if (!content.isString()) {
            requireValidDefinition(content);
            throw invalidContent();
        }
        String text = content.asString();
        if (text == null || text.isBlank()) {
            return;
        }
        JsonNode parsed;
        try {
            parsed = MAPPER.readTree(text);
        } catch (RuntimeException e) {
            throw invalidContent();
        }
        requireValidDefinition(parsed);
    }

    /** One definition object (import/deploy snapshot). */
    void requireValidDefinition(JsonNode definition) {
        if (definition == null || !definition.isObject()) {
            throw invalidContent();
        }
        ReportDefinitionPort port = reportDefinitions == null
                ? null : reportDefinitions.getIfAvailable();
        if (port == null) {
            // Fail closed: without the report module the default
            // cannot be proven to match its declared type.
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Report designer chưa sẵn sàng");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> asMap = MAPPER.convertValue(
                definition, Map.class);
        var errors = port.parameterDefaultErrors(asMap);
        if (!errors.isEmpty()) {
            throw new DesignException(PARAMETER_DEFAULT_CODE, 400,
                    errors.get(0).message());
        }
    }

    private static DesignException invalidContent() {
        return new DesignException(ErrorCodes.INVALID, 400,
                "Nội dung báo cáo không hợp lệ");
    }
}
