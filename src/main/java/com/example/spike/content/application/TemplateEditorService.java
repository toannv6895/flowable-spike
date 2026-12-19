package com.example.spike.content.application;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import com.example.spike.content.application.DocumentRenderService.Block;
import com.example.spike.content.application.TemplateService.TemplateModel;
import com.example.spike.content.application.TemplateService.Variation;
import com.example.spike.content.domain.ContentException;
import com.example.spike.content.domain.TemplateConstants;
import org.springframework.stereotype.Service;

/**
 * Template editor depth [bundle: demo docxEditor blocks/variables/
 * issues/preview + mock data; local editor model own-decision].
 * Inspect parses a stored variation or an unsaved draft into editable
 * blocks, extracts {@code ${path}} variables, reports validation
 * issues and renders a real text/PDF preview with mock values
 * (missing mock values stay visible as {@code «path»} and are listed
 * as issues instead of failing the preview). Build turns edited
 * blocks back into .docx/.txt bytes the existing deploy endpoint
 * stores as a new variation version.
 */
@Service
public class TemplateEditorService {

    private static final Pattern PLACEHOLDER = Pattern.compile(
            "\\$\\{\\s*([A-Za-z_]\\w*(?:\\.[A-Za-z_]\\w*)*)\\s*}"
                    + "|<<\\[\\s*([A-Za-z_]\\w*(?:\\.[A-Za-z_]\\w*)*)\\s*]>>");
    private static final Pattern IF_OPEN = Pattern.compile(
            "\\{\\{#if\\s+([A-Za-z_]\\w*(?:\\.[A-Za-z_]\\w*)*)}}");
    private static final Set<String> BLOCK_TYPES = Set.of(
            DocumentRenderService.BLOCK_PARAGRAPH,
            DocumentRenderService.BLOCK_HEADING1,
            DocumentRenderService.BLOCK_HEADING2,
            DocumentRenderService.BLOCK_BULLET,
            DocumentRenderService.BLOCK_TABLE);

    private final TemplateService templates;
    private final DocumentRenderService renderer;

    public TemplateEditorService(TemplateService templates,
                                 DocumentRenderService renderer) {
        this.templates = templates;
        this.renderer = renderer;
    }

    /**
     * Body: {@code {templateType, fileName?, contentBase64? |
     * templateFileResourceId?, mockVariables?}}. Without bytes or a
     * resource id the model's first variation is inspected (404 when
     * the model does not exist in the caller's tenant).
     */
    public Map<String, Object> inspect(String tenant, String key,
                                       JsonNode body) {
        String templateType = templateType(body);
        byte[] bytes = sourceBytes(tenant, key, body);
        List<Block> blocks = TemplateConstants.TYPE_DOCUMENT
                .equals(templateType)
                ? renderer.extractBlocks(bytes)
                : textBlocks(new String(bytes, StandardCharsets.UTF_8));
        Map<String, Object> mock = mockVariables(body);
        Map<String, List<Integer>> variableBlocks = new LinkedHashMap<>();
        List<Map<String, Object>> issues = new ArrayList<>();
        int ifDepth = 0;
        for (int i = 0; i < blocks.size(); i++) {
            for (String text : blockTexts(blocks.get(i))) {
                Matcher matcher = PLACEHOLDER.matcher(text);
                while (matcher.find()) {
                    String path = matcher.group(1) != null
                            ? matcher.group(1) : matcher.group(2);
                    variableBlocks.computeIfAbsent(path,
                            k -> new ArrayList<>());
                    if (!variableBlocks.get(path).contains(i)) {
                        variableBlocks.get(path).add(i);
                    }
                }
                if (text.contains("${")
                        && !PLACEHOLDER.matcher(text).find()) {
                    issues.add(issue("error", "UNCLOSED_PLACEHOLDER", i,
                            "Unclosed placeholder in block " + (i + 1)));
                }
                Matcher ifOpen = IF_OPEN.matcher(text.trim());
                if (ifOpen.matches()) {
                    ifDepth++;
                    variableBlocks.computeIfAbsent(ifOpen.group(1),
                            k -> new ArrayList<>());
                } else if ("{{/if}}".equals(text.trim())) {
                    ifDepth--;
                    if (ifDepth < 0) {
                        issues.add(issue("error", "UNBALANCED_IF", i,
                                "{{/if}} without {{#if}} in block "
                                        + (i + 1)));
                        ifDepth = 0;
                    }
                }
            }
            if (DocumentRenderService.BLOCK_TABLE
                    .equals(blocks.get(i).type())) {
                issues.add(issue("info", "TABLE_BLOCK", i,
                        "Table block " + (i + 1)
                                + " is edited cell by cell"));
            }
        }
        if (ifDepth > 0) {
            issues.add(issue("error", "UNBALANCED_IF", null,
                    "{{#if}} without closing {{/if}}"));
        }
        boolean anyText = blocks.stream().anyMatch(block ->
                blockTexts(block).stream().anyMatch(t -> !t.isBlank()));
        if (!anyText) {
            issues.add(issue("error", "EMPTY_TEMPLATE", null,
                    "Template has no content"));
        }
        List<Map<String, Object>> variables = new ArrayList<>();
        Map<String, Object> renderVars = expand(mock);
        for (Map.Entry<String, List<Integer>> entry
                : variableBlocks.entrySet()) {
            boolean hasMock = resolve(entry.getKey(), renderVars) != null
                    || mock.containsKey(entry.getKey());
            variables.add(Map.of(
                    "name", entry.getKey(),
                    "blocks", entry.getValue(),
                    "hasMockValue", hasMock));
            if (!hasMock) {
                issues.add(issue("warning", "MISSING_MOCK_VALUE", null,
                        "No mock value for " + entry.getKey()));
                putPath(renderVars, entry.getKey(),
                        "«" + entry.getKey() + "»");
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("templateType", templateType);
        result.put("blocks", blocks.stream().map(block -> {
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("type", block.type());
            node.put("text", block.text());
            if (block.rows() != null) {
                node.put("rows", block.rows());
            }
            return node;
        }).toList());
        result.put("variables", variables);
        result.put("issues", issues);
        // Real preview: render the (possibly unsaved) bytes with mock
        // values; a render failure becomes an issue, not a 500.
        try {
            if (TemplateConstants.TYPE_DOCUMENT.equals(templateType)) {
                byte[] rendered = renderer.renderDocx(bytes, renderVars);
                result.put("previewText", renderer.docxText(rendered));
                result.put("previewPdfBase64", Base64.getEncoder()
                        .encodeToString(renderer.docxToPdf(rendered)));
            } else {
                String rendered = renderer.renderText(
                        new String(bytes, StandardCharsets.UTF_8),
                        renderVars);
                result.put("previewText", rendered);
                result.put("previewPdfBase64", Base64.getEncoder()
                        .encodeToString(renderer.textToPdf(
                                List.of(rendered.split("\n", -1)))));
            }
        } catch (ContentException e) {
            issues.add(issue("error", "PREVIEW_FAILED", null,
                    e.getMessage()));
            result.put("previewText", "");
            result.put("previewPdfBase64", null);
        }
        return result;
    }

    /** Body: {@code {templateType, fileName?, blocks:[{type,text,rows?}]}}. */
    public Map<String, Object> build(JsonNode body) {
        String templateType = templateType(body);
        JsonNode blocksNode = body == null ? null : body.get("blocks");
        if (blocksNode == null || !blocksNode.isArray()
                || blocksNode.isEmpty()) {
            throw invalid("blocks must be a non-empty array");
        }
        List<Block> blocks = new ArrayList<>();
        for (JsonNode node : blocksNode) {
            String type = text(node, "type");
            if (type == null || !BLOCK_TYPES.contains(type)) {
                throw invalid("Unknown block type '" + type + "'");
            }
            List<List<String>> rows = null;
            JsonNode rowsNode = node.get("rows");
            if (rowsNode != null && rowsNode.isArray()) {
                rows = new ArrayList<>();
                for (JsonNode row : rowsNode) {
                    List<String> cells = new ArrayList<>();
                    if (row.isArray()) {
                        row.forEach(cell -> cells.add(
                                cell.isString() ? cell.asString() : ""));
                    }
                    rows.add(cells);
                }
            }
            String blockText = text(node, "text");
            blocks.add(new Block(type,
                    blockText == null ? "" : blockText, rows));
        }
        boolean anyText = blocks.stream().anyMatch(block ->
                blockTexts(block).stream().anyMatch(t -> !t.isBlank()));
        if (!anyText) {
            throw invalid("Template blocks have no content");
        }
        byte[] bytes;
        String fileName = text(body, "fileName");
        if (TemplateConstants.TYPE_DOCUMENT.equals(templateType)) {
            bytes = renderer.buildDocxBlocks(blocks);
            if (fileName == null || !fileName.endsWith(".docx")) {
                fileName = "template.docx";
            }
        } else {
            List<String> lines = new ArrayList<>();
            for (Block block : blocks) {
                if (DocumentRenderService.BLOCK_TABLE
                        .equals(block.type())) {
                    for (List<String> row : block.rows() == null
                            ? List.<List<String>>of() : block.rows()) {
                        lines.add(String.join(" | ", row));
                    }
                } else {
                    lines.add(block.text());
                }
            }
            bytes = String.join("\n", lines)
                    .getBytes(StandardCharsets.UTF_8);
            if (fileName == null || !fileName.endsWith(".txt")) {
                fileName = "template.txt";
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("fileName", fileName);
        result.put("contentBase64",
                Base64.getEncoder().encodeToString(bytes));
        return result;
    }

    // --- internals ---------------------------------------------------------

    private byte[] sourceBytes(String tenant, String key, JsonNode body) {
        String base64 = text(body, "contentBase64");
        if (base64 != null && !base64.isBlank()) {
            try {
                byte[] bytes = Base64.getDecoder().decode(base64);
                if (bytes.length == 0
                        || bytes.length
                        > TemplateConstants.MAX_TEMPLATE_BYTES) {
                    throw invalid("Template draft is empty or too large");
                }
                return bytes;
            } catch (IllegalArgumentException e) {
                throw invalid("contentBase64 is not valid base64");
            }
        }
        TemplateModel model = templates.getModel(tenant, key);
        String resourceId = text(body, "templateFileResourceId");
        Variation variation = model.variations().stream()
                .filter(v -> resourceId == null
                        || resourceId.equals(v.templateFileResourceId()))
                .findFirst()
                .orElseThrow(() -> new ContentException(
                        "NOT_FOUND", 404,
                        TemplateConstants.PROBLEM_TEMPLATE_NOT_FOUND,
                        "Template variation not found"));
        return templates.variationBytes(variation);
    }

    private List<Block> textBlocks(String content) {
        List<Block> blocks = new ArrayList<>();
        for (String line : content.split("\n", -1)) {
            blocks.add(new Block(
                    DocumentRenderService.BLOCK_PARAGRAPH, line, null));
        }
        return blocks;
    }

    private List<String> blockTexts(Block block) {
        List<String> texts = new ArrayList<>();
        if (block.rows() != null) {
            block.rows().forEach(row -> texts.addAll(row));
        } else if (block.text() != null) {
            texts.add(block.text());
        }
        return texts;
    }

    private Map<String, Object> mockVariables(JsonNode body) {
        Map<String, Object> mock = new LinkedHashMap<>();
        JsonNode node = body == null ? null : body.get("mockVariables");
        if (node != null && node.isObject()) {
            node.properties().forEach(entry -> mock.put(entry.getKey(),
                    jsonValue(entry.getValue())));
        }
        return mock;
    }

    private Object jsonValue(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isString()) {
            return node.asString();
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        if (node.isIntegralNumber()) {
            return node.asLong();
        }
        if (node.isNumber()) {
            return node.asDouble();
        }
        if (node.isObject()) {
            Map<String, Object> map = new LinkedHashMap<>();
            node.properties().forEach(entry -> map.put(entry.getKey(),
                    jsonValue(entry.getValue())));
            return map;
        }
        return node.toString();
    }

    /** Flat dotted mock keys become nested maps for the renderer. */
    @SuppressWarnings("unchecked")
    private Map<String, Object> expand(Map<String, Object> mock) {
        Map<String, Object> out = new LinkedHashMap<>();
        mock.forEach((name, value) -> {
            if (value instanceof Map) {
                out.put(name, value);
            } else {
                putPath(out, name, value);
            }
        });
        return out;
    }

    @SuppressWarnings("unchecked")
    private void putPath(Map<String, Object> root, String path,
                         Object value) {
        String[] parts = path.split("\\.");
        Map<String, Object> current = root;
        for (int i = 0; i < parts.length - 1; i++) {
            Object next = current.get(parts[i]);
            if (!(next instanceof Map)) {
                next = new LinkedHashMap<String, Object>();
                current.put(parts[i], next);
            }
            current = (Map<String, Object>) next;
        }
        current.put(parts[parts.length - 1], value);
    }

    private Object resolve(String path, Map<String, Object> variables) {
        Object current = variables;
        for (String part : path.split("\\.")) {
            if (!(current instanceof Map<?, ?> map)) {
                return null;
            }
            current = map.get(part);
            if (current == null) {
                return null;
            }
        }
        return current;
    }

    private Map<String, Object> issue(String severity, String code,
                                      Integer blockIndex, String message) {
        Map<String, Object> issue = new LinkedHashMap<>();
        issue.put("severity", severity);
        issue.put("code", code);
        issue.put("blockIndex", blockIndex);
        issue.put("message", message);
        return issue;
    }

    private String templateType(JsonNode body) {
        String type = text(body, "templateType");
        if (type == null || type.isBlank()) {
            return TemplateConstants.TYPE_DOCUMENT;
        }
        if (!TemplateConstants.TEMPLATE_TYPES.contains(type)) {
            throw invalid("templateType must be document or text");
        }
        return type;
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    private ContentException invalid(String message) {
        return ContentException.invalid(
                TemplateConstants.PROBLEM_TEMPLATE_INVALID, message);
    }
}
