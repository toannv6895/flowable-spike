package com.example.spike.content.application;

import java.util.Map;

import com.example.spike.content.api.ContentTemplates;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

/** Adapter for the template contract (step 6b B4). */
@Component
public class ContentTemplatesAdapter implements ContentTemplates {

    private final TemplateService templates;
    private final GenerateDocumentService generateDocument;
    private final DocumentRenderService renderer;

    public ContentTemplatesAdapter(TemplateService templates,
                                   GenerateDocumentService generateDocument,
                                   DocumentRenderService renderer) {
        this.templates = templates;
        this.generateDocument = generateDocument;
        this.renderer = renderer;
    }

    @Override
    public TemplateRef findModel(String tenant, String key) {
        TemplateService.TemplateModel model =
                templates.findModel(tenant, key);
        return model == null ? null
                : new TemplateRef(model.key(), model.templateType());
    }

    @Override
    public byte[] defaultVariationBytes(String tenant, String key) {
        TemplateService.TemplateModel model =
                templates.findModel(tenant, key);
        return templates.variationBytes(
                templates.selectVariation(model, null, null));
    }

    @Override
    public String renderText(String template,
                             Map<String, Object> variables) {
        return renderer.renderText(template, variables);
    }

    @Override
    public Map<String, Object> generate(GenerateCommand command) {
        return generateDocument.generate(
                new GenerateDocumentService.GenerateCommand(
                        command.tenant(), command.templateKey(),
                        command.outputFormat(), command.nameTemplate(),
                        command.country(), command.language(),
                        command.scopeType(), command.scopeId(),
                        command.variables()));
    }

    @Override
    public Map<String, Object> generateInlineText(
            String tenant, String template, String name,
            String scopeType, String scopeId,
            Map<String, Object> variables) {
        return generateDocument.generateInlineText(tenant, template,
                name, scopeType, scopeId, variables);
    }

    @Override
    public ObjectNode modelSnapshot(String tenant, String key) {
        return templates.modelSnapshot(tenant, key);
    }

    @Override
    public int modelVersion(String tenant, String key) {
        return templates.modelVersion(tenant, key);
    }

    @Override
    public int deployModel(String tenant, String key,
                           JsonNode content) {
        return templates.deployModel(tenant, key, content).version();
    }
}
