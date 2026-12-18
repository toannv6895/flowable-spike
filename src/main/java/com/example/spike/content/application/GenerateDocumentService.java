package com.example.spike.content.application;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.content.domain.ContentCaller;
import com.example.spike.content.domain.ContentException;
import com.example.spike.content.domain.TemplateConstants;
import com.example.spike.content.infrastructure.persistence.ContentItemEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * DOC-09 Generate Document runtime: renders a template model with the
 * execution variables and stores the result as a content item in the
 * scope folder (root-instance/folder-path config applies through
 * {@link ContentService#createGeneratedFile}). The output variable
 * holds a reference map {@code {id, name, mimeType, scopeType,
 * scopeId, templateKey}} so a gallery/form can resolve it [docs:
 * output variable keeps the content item reference].
 */
@Service
public class GenerateDocumentService {

    /** What a generate step asks for; scope may be null (Personal). */
    public record GenerateCommand(String tenant, String templateKey,
                                  String outputFormat, String documentName,
                                  String country, String language,
                                  String scopeType, String scopeId,
                                  Map<String, Object> variables) {
    }

    private final TemplateService templates;
    private final DocumentRenderService renderer;
    private final ContentService content;

    public GenerateDocumentService(TemplateService templates,
                                   DocumentRenderService renderer,
                                   ContentService content) {
        this.templates = templates;
        this.renderer = renderer;
        this.content = content;
    }

    @Transactional
    public Map<String, Object> generate(GenerateCommand command) {
        TemplateService.TemplateModel model = templates.findModel(
                command.tenant(), command.templateKey());
        if (model == null) {
            throw new ContentException(
                    com.example.spike.content.domain.ContentConstants
                            .ERR_NOT_FOUND,
                    404, TemplateConstants.PROBLEM_TEMPLATE_NOT_FOUND,
                    "Template " + command.templateKey() + " not found");
        }
        String format = command.outputFormat() == null
                || command.outputFormat().isBlank()
                ? defaultFormat(model) : command.outputFormat().trim();
        if (!TemplateConstants.OUTPUT_FORMATS.contains(format)) {
            throw ContentException.invalid(
                    TemplateConstants.PROBLEM_TEMPLATE_INVALID,
                    "Output format must be word, pdf or text");
        }
        TemplateService.Variation variation = templates.selectVariation(
                model, command.country(), command.language());
        byte[] templateBytes = templates.variationBytes(variation);
        Map<String, Object> variables = command.variables() == null
                ? Map.of() : command.variables();

        byte[] bytes;
        String mimeType;
        String extension;
        if (TemplateConstants.TYPE_TEXT.equals(model.templateType())) {
            if (TemplateConstants.FORMAT_WORD.equals(format)) {
                throw ContentException.invalid(
                        TemplateConstants.PROBLEM_TEMPLATE_INVALID,
                        "Text template cannot produce word output");
            }
            String rendered = renderer.renderText(
                    new String(templateBytes, StandardCharsets.UTF_8),
                    variables);
            if (TemplateConstants.FORMAT_PDF.equals(format)) {
                bytes = renderer.textToPdf(
                        List.of(rendered.split("\n", -1)));
                mimeType = com.example.spike.content.domain
                        .ContentConstants.MIME_PDF;
                extension = TemplateConstants.EXT_PDF;
            } else {
                bytes = renderer.textBytes(rendered);
                mimeType = TemplateConstants.MIME_TEXT;
                extension = TemplateConstants.EXT_TEXT;
            }
        } else {
            byte[] docx = renderer.renderDocx(templateBytes, variables);
            switch (format) {
                case TemplateConstants.FORMAT_PDF -> {
                    bytes = renderer.docxToPdf(docx);
                    mimeType = com.example.spike.content.domain
                            .ContentConstants.MIME_PDF;
                    extension = TemplateConstants.EXT_PDF;
                }
                case TemplateConstants.FORMAT_TEXT -> {
                    bytes = renderer.textBytes(renderer.docxText(docx));
                    mimeType = TemplateConstants.MIME_TEXT;
                    extension = TemplateConstants.EXT_TEXT;
                }
                default -> {
                    bytes = docx;
                    mimeType = TemplateConstants.MIME_DOCX;
                    extension = TemplateConstants.EXT_DOCX;
                }
            }
        }

        String name = documentName(command.documentName(), model, extension,
                variables);
        String metadataJson = "{\"templateKey\":\"" + model.key()
                + "\",\"templateVersion\":" + model.version() + "}";
        ContentCaller caller = new ContentCaller(command.tenant(), null,
                Set.of(), true);
        ContentItemEntity item = content.createGeneratedFile(caller,
                command.scopeType(), command.scopeId(), name, mimeType,
                extension, bytes, metadataJson);

        Map<String, Object> reference = new LinkedHashMap<>();
        reference.put("id", item.getId());
        reference.put("name", item.getName());
        reference.put("mimeType", item.getMimeType());
        reference.put("size", item.getSize());
        reference.put("scopeType", item.getScopeType());
        reference.put("scopeId", item.getScopeId());
        reference.put("templateKey", model.key());
        return reference;
    }

    /**
     * Legacy inline text template (pre-DOC-09 documentTemplate prop):
     * still rendered, but now stored as a real content item instead of
     * only a text variable.
     */
    @Transactional
    public Map<String, Object> generateInlineText(String tenant,
                                                  String templateText,
                                                  String documentName,
                                                  String scopeType,
                                                  String scopeId,
                                                  Map<String, Object> vars) {
        String rendered = renderer.renderText(templateText, vars);
        String name = documentName == null || documentName.isBlank()
                ? "generated-document.txt" : documentName;
        if (!name.toLowerCase().endsWith("." + TemplateConstants.EXT_TEXT)) {
            name = name + "." + TemplateConstants.EXT_TEXT;
        }
        ContentCaller caller = new ContentCaller(tenant, null, Set.of(), true);
        ContentItemEntity item = content.createGeneratedFile(caller, scopeType,
                scopeId, name, TemplateConstants.MIME_TEXT,
                TemplateConstants.EXT_TEXT, renderer.textBytes(rendered),
                "{\"templateKey\":\"inline\"}");
        Map<String, Object> reference = new LinkedHashMap<>();
        reference.put("id", item.getId());
        reference.put("name", item.getName());
        reference.put("mimeType", item.getMimeType());
        reference.put("size", item.getSize());
        reference.put("scopeType", item.getScopeType());
        reference.put("scopeId", item.getScopeId());
        reference.put("templateKey", "inline");
        reference.put("text", rendered);
        return reference;
    }

    private String defaultFormat(TemplateService.TemplateModel model) {
        return TemplateConstants.TYPE_TEXT.equals(model.templateType())
                ? TemplateConstants.FORMAT_TEXT
                : TemplateConstants.FORMAT_WORD;
    }

    private String documentName(String configured,
                                TemplateService.TemplateModel model,
                                String extension,
                                Map<String, Object> variables) {
        String name = configured;
        if (name != null && name.contains("${")) {
            name = renderer.renderText(name, variables);
        }
        if (name == null || name.isBlank()) {
            name = model.name();
        }
        name = name.trim();
        String suffix = "." + extension;
        if (!name.toLowerCase().endsWith(suffix)) {
            int dot = name.lastIndexOf('.');
            if (dot > 0) {
                name = name.substring(0, dot);
            }
            name = name + suffix;
        }
        return name;
    }
}
