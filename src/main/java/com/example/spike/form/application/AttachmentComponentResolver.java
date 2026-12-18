package com.example.spike.form.application;

import java.util.List;

import tools.jackson.databind.JsonNode;
import com.example.spike.form.domain.ComponentTypes;
import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.domain.FormException;
import com.example.spike.form.domain.FormFields;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.page.application.PageDefinitionService;
import org.springframework.stereotype.Component;

/**
 * Resolves the {@code file} component a form-file upload/delete belongs
 * to, from the stored form (or page) definition in the caller's
 * tenant. This is how the server learns the field's attachment config
 * (validExtensions/maxSize/allowedContentModels/allowDelete) without
 * trusting client-sent policy values: the client only names
 * {@code formKey} + {@code componentId}.
 */
@Component
public class AttachmentComponentResolver {

    private static final List<String> CHILD_FIELDS = List.of(
            FormFields.COMPONENTS, FormFields.DETAIL_COMPONENTS);
    private static final List<String> GROUP_FIELDS = List.of(
            FormFields.TABS, FormFields.STEPS, FormFields.SECTIONS);

    private final FormDefinitionService formDefinitions;
    private final PageDefinitionService pageDefinitions;

    public AttachmentComponentResolver(FormDefinitionService formDefinitions,
                                       PageDefinitionService pageDefinitions) {
        this.formDefinitions = formDefinitions;
        this.pageDefinitions = pageDefinitions;
    }

    /**
     * The file component, or null when no context was given. A partial
     * context (only one of formKey/componentId) or an unknown component
     * is a 400 {@code invalidComponentRef}; an unknown form/page key is
     * the definition services' 404.
     */
    public JsonNode resolve(String tenantId, String formKey,
                            String componentId) {
        boolean hasForm = formKey != null && !formKey.isBlank();
        boolean hasComponent = componentId != null && !componentId.isBlank();
        if (!hasForm && !hasComponent) {
            return null;
        }
        if (!hasForm || !hasComponent) {
            throw new FormException(ErrorCodes.DEFINITION_INVALID, 400,
                    ProblemIds.INVALID_COMPONENT_REF,
                    "formKey and componentId must be given together");
        }
        JsonNode definition;
        try {
            definition = formDefinitions.getRequired(tenantId, formKey, null);
        } catch (FormException formNotFound) {
            try {
                definition = pageDefinitions.getRequired(tenantId, formKey, null);
            } catch (RuntimeException pageNotFound) {
                throw formNotFound;
            }
        }
        JsonNode component = find(definition.get(FormFields.COMPONENTS),
                componentId);
        if (component == null
                || !ComponentTypes.FILE.equals(
                        component.path(FormFields.TYPE).asString())) {
            throw new FormException(ErrorCodes.DEFINITION_INVALID, 400,
                    ProblemIds.INVALID_COMPONENT_REF,
                    "Component " + componentId + " is not a file field of "
                            + formKey);
        }
        return component;
    }

    private JsonNode find(JsonNode components, String componentId) {
        if (components == null || !components.isArray()) {
            return null;
        }
        for (JsonNode component : components) {
            if (component == null || !component.isObject()) {
                continue;
            }
            if (componentId.equals(component.path(FormFields.ID).asString())) {
                return component;
            }
            for (String field : CHILD_FIELDS) {
                JsonNode found = find(component.get(field), componentId);
                if (found != null) {
                    return found;
                }
            }
            for (String field : GROUP_FIELDS) {
                JsonNode groups = component.get(field);
                if (groups != null && groups.isArray()) {
                    for (JsonNode group : groups) {
                        JsonNode found = group == null ? null
                                : find(group.get(FormFields.COMPONENTS),
                                        componentId);
                        if (found != null) {
                            return found;
                        }
                    }
                }
            }
        }
        return null;
    }
}
