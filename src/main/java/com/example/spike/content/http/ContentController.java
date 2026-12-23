package com.example.spike.content.http;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import com.example.spike.content.api.ContentCallerFactory;
import com.example.spike.content.api.ApiPaths;
import com.example.spike.content.application.ContentDefinitionService;
import com.example.spike.content.application.ContentSearchService;
import com.example.spike.content.application.ContentService;
import com.example.spike.content.application.RenditionService;
import com.example.spike.content.application.TemplateEditorService;
import com.example.spike.content.application.TemplateService;
import com.example.spike.modeling.application.ModelingAccessControl;
import com.example.spike.content.api.ContentCaller;
import com.example.spike.content.api.ContentConstants;
import com.example.spike.content.api.ContentException;
import com.example.spike.kernel.http.ApiHeaders;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Documents/content API. Local {@code /api} prefix is own-decision; the
 * remaining paths and field names follow the observed Enterprise
 * contract (documents research 2026-12-18, section 12) and the frontend
 * contract for this batch — do not rename fields.
 */
@RestController
public class ContentController {

    private final ContentService service;
    private final ContentDefinitionService definitions;
    private final TemplateService templates;
    private final TemplateEditorService templateEditor;
    private final RenditionService renditions;
    private final ContentSearchService search;
    private final ContentCallerFactory callers;
    private final ModelingAccessControl designAccess;

    public ContentController(ContentService service,
                             ContentDefinitionService definitions,
                             TemplateService templates,
                             RenditionService renditions,
                             ContentSearchService search,
                             ContentCallerFactory callers,
                             ModelingAccessControl designAccess,
                             TemplateEditorService templateEditor) {
        this.service = service;
        this.definitions = definitions;
        this.templates = templates;
        this.templateEditor = templateEditor;
        this.renditions = renditions;
        this.search = search;
        this.callers = callers;
        this.designAccess = designAccess;
    }

    @GetMapping(ApiPaths.FOLDER_ITEMS)
    public Map<String, Object> top(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return service.top(caller(user, tenant, groups));
    }

    @GetMapping(ApiPaths.FOLDER_ITEM)
    public Map<String, Object> folder(
            @PathVariable String folderId,
            @RequestParam(required = false) Boolean showFolders,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String order,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return service.folder(caller(user, tenant, groups), folderId,
                showFolders == null || showFolders, sort, order);
    }

    @GetMapping(ApiPaths.SCOPE_FOLDER)
    public Map<String, Object> scopeFolder(
            @PathVariable String scopeType,
            @PathVariable String scopeId,
            @RequestParam(required = false) Boolean showFolders,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String order,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return service.scopeFolder(caller(user, tenant, groups), scopeType, scopeId,
                showFolders == null || showFolders, sort, order);
    }

    @PostMapping(value = ApiPaths.FOLDER_ITEMS,
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, Object>> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String name,
            @RequestParam(required = false) String parentFolderId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups)
            throws IOException {
        String effectiveName = name == null || name.isBlank()
                ? file.getOriginalFilename() : name;
        Map<String, Object> item = service.upload(caller(user, tenant, groups),
                parentFolderId, effectiveName, file.getBytes());
        return ResponseEntity.status(HttpStatus.CREATED).body(item);
    }

    @PostMapping(value = ApiPaths.FOLDER_ITEMS,
            consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> createFolder(
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        Map<String, Object> folder = service.createFolder(
                caller(user, tenant, groups), text(body, "name"),
                text(body, "parentFolderId"));
        return ResponseEntity.status(HttpStatus.CREATED).body(folder);
    }

    @GetMapping(ApiPaths.CONTENT_ITEM)
    public Map<String, Object> item(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return service.item(caller(user, tenant, groups), id);
    }

    @PutMapping(ApiPaths.CONTENT_ITEM)
    public Map<String, Object> update(
            @PathVariable String id,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return service.update(caller(user, tenant, groups), id, body);
    }

    @PostMapping(ApiPaths.CONTENT_ITEM_COPY)
    public Map<String, Object> copy(
            @PathVariable String id,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return service.copy(caller(user, tenant, groups), id,
                text(body, "parentFolderId"));
    }

    @DeleteMapping(ApiPaths.CONTENT_ITEM)
    public ResponseEntity<Void> delete(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        service.delete(caller(user, tenant, groups), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping(ApiPaths.CONTENT_ITEM_DATA)
    public ResponseEntity<byte[]> data(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return download(service.download(caller(user, tenant, groups), id, false));
    }

    @GetMapping(ApiPaths.CONTENT_ITEM_DATA_LATEST)
    public ResponseEntity<byte[]> dataLatest(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return download(service.download(caller(user, tenant, groups), id, true));
    }

    @GetMapping(ApiPaths.FOLDER_DATA)
    public ResponseEntity<byte[]> folderData(
            @PathVariable String folderId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        ContentService.ZipDownload zip =
                service.zip(caller(user, tenant, groups), folderId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(ContentConstants.MIME_ZIP))
                .contentLength(zip.bytes().length)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition
                        .attachment()
                        .filename(zip.name(), StandardCharsets.UTF_8)
                        .build().toString())
                .body(zip.bytes());
    }

    @PostMapping(value = ApiPaths.NEW_VERSION,
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, Object>> newVersion(
            @PathVariable String id,
            @RequestParam("fileContent") MultipartFile fileContent,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups)
            throws IOException {
        Map<String, Object> item = service.newVersion(
                caller(user, tenant, groups), id,
                fileContent.getOriginalFilename(), fileContent.getBytes());
        return ResponseEntity.status(HttpStatus.CREATED).body(item);
    }

    @GetMapping(ApiPaths.VERSIONS)
    public List<Map<String, Object>> versions(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return service.versions(caller(user, tenant, groups), id);
    }

    @PostMapping(ApiPaths.REVERT)
    public ResponseEntity<Map<String, Object>> revert(
            @PathVariable String id,
            @PathVariable String targetId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        Map<String, Object> item = service.revert(caller(user, tenant, groups),
                id, targetId);
        return ResponseEntity.status(HttpStatus.CREATED).body(item);
    }

    @PostMapping(ApiPaths.SAVE_METADATA)
    public Map<String, Object> saveMetadata(
            @PathVariable String id,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return service.saveMetadata(caller(user, tenant, groups), id, body);
    }

    @GetMapping(ApiPaths.CONTENT_ITEM_METADATA)
    public Map<String, Object> metadata(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return service.metadata(caller(user, tenant, groups), id);
    }

    // --- DOC-08 rendition / DOC-10 search --------------------------------

    /** Lazy thumbnail PNG (image resize / PDF first page / docx,text). */
    @GetMapping(ApiPaths.THUMBNAIL)
    public ResponseEntity<byte[]> thumbnail(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        RenditionService.RenditionFile file =
                renditions.thumbnail(caller(user, tenant, groups), id);
        return download(new ContentService.DownloadedFile(file.name(),
                file.mimeType(), file.bytes().length, file.bytes()));
    }

    /** Lazy PDF rendition (docx/text; 404 for a PDF original, observed). */
    @GetMapping(ApiPaths.PDF_RENDITION)
    public ResponseEntity<byte[]> pdfRendition(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        RenditionService.RenditionFile file =
                renditions.pdf(caller(user, tenant, groups), id);
        return download(new ContentService.DownloadedFile(file.name(),
                file.mimeType(), file.bytes().length, file.bytes()));
    }

    /** DOC-10 query: latest files the caller may view, paged + sorted. */
    @PostMapping(value = ApiPaths.QUERY_CONTENT_ITEMS,
            consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> queryContentItems(
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return search.query(caller(user, tenant, groups), body);
    }

    @GetMapping(ApiPaths.DOCUMENT_DEFINITIONS)
    public Map<String, Object> documentDefinitions(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return service.definitions(caller(user, tenant, groups));
    }

    @GetMapping(ApiPaths.SCOPED_DOCUMENT_DEFINITIONS)
    public Map<String, Object> scopedDocumentDefinitions(
            @PathVariable String kind,
            @PathVariable String scopeId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return service.scopedDefinitions(caller(user, tenant, groups), kind, scopeId);
    }

    // --- DOC-04 document model authoring (Design permission) -------------

    @GetMapping(ApiPaths.DOCUMENT_MODELS)
    public Map<String, Object> documentModels(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        String tenantId = designRead(user, tenant, groups);
        return Map.of("items", definitions.listModels(tenantId).stream()
                .map(ContentController::modelView).toList());
    }

    @GetMapping(ApiPaths.DOCUMENT_MODEL)
    public Map<String, Object> documentModel(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return modelView(definitions.getModel(designRead(user, tenant, groups), key));
    }

    @PutMapping(ApiPaths.DOCUMENT_MODEL)
    public Map<String, Object> deployDocumentModel(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return modelView(definitions.deployModel(
                designWrite(user, tenant, groups), key, body));
    }

    @DeleteMapping(ApiPaths.DOCUMENT_MODEL)
    public ResponseEntity<Void> deleteDocumentModel(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        definitions.deleteModel(designWrite(user, tenant, groups), key);
        return ResponseEntity.noContent().build();
    }

    // --- DOC-09 template model authoring (Design permission) -------------

    @GetMapping(ApiPaths.TEMPLATE_MODELS)
    public Map<String, Object> templateModels(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        String tenantId = designRead(user, tenant, groups);
        return Map.of("items", templates.listModels(tenantId).stream()
                .map(ContentController::templateView).toList());
    }

    @GetMapping(ApiPaths.TEMPLATE_MODEL)
    public Map<String, Object> templateModel(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return templateView(templates.getModel(
                designRead(user, tenant, groups), key));
    }

    @PutMapping(ApiPaths.TEMPLATE_MODEL)
    public Map<String, Object> deployTemplateModel(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return templateView(templates.deployModel(
                designWrite(user, tenant, groups), key, body));
    }

    @DeleteMapping(ApiPaths.TEMPLATE_MODEL)
    public ResponseEntity<Void> deleteTemplateModel(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        templates.deleteModel(designWrite(user, tenant, groups), key);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(ApiPaths.TEMPLATE_EDITOR_INSPECT)
    public Map<String, Object> inspectTemplate(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        return templateEditor.inspect(
                designRead(user, tenant, groups), key, body);
    }

    @PostMapping(ApiPaths.TEMPLATE_EDITOR_BUILD)
    public Map<String, Object> buildTemplate(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        designWrite(user, tenant, groups);
        return templateEditor.build(body);
    }

    private static Map<String, Object> templateView(
            TemplateService.TemplateModel model) {
        Map<String, Object> view = new java.util.LinkedHashMap<>();
        view.put("id", model.id());
        view.put("key", model.key());
        view.put("name", model.name());
        view.put("version", model.version());
        view.put("templateType", model.templateType());
        view.put("variationContentType", model.variationContentType());
        view.put("variations", model.variations().stream().map(variation -> {
            Map<String, Object> node = new java.util.LinkedHashMap<>();
            node.put("templateFileResourceId",
                    variation.templateFileResourceId());
            node.put("templateResourceType",
                    variation.templateResourceType());
            node.put("fileName", variation.fileName());
            node.put("country", variation.country());
            node.put("language", variation.language());
            return node;
        }).toList());
        view.put("usageCount", model.usageCount());
        view.put("updatedAt", String.valueOf(model.updatedAt()));
        return view;
    }

    private String designRead(String user, String tenant, String groups) {
        var identity = designAccess.identity(user, tenant, groups);
        designAccess.requireRead(identity);
        return identity.effectiveTenant();
    }

    private String designWrite(String user, String tenant, String groups) {
        var identity = designAccess.identity(user, tenant, groups);
        designAccess.requireWrite(identity);
        return identity.effectiveTenant();
    }

    private static Map<String, Object> modelView(
            ContentDefinitionService.DocumentModel model) {
        Map<String, Object> view = new java.util.LinkedHashMap<>();
        view.put("id", model.id());
        view.put("key", model.key());
        view.put("name", model.name());
        view.put("version", model.version());
        Map<String, Object> forms = new java.util.LinkedHashMap<>();
        if (model.createFormKey() != null) {
            forms.put("create", Map.of("key", model.createFormKey()));
        }
        if (model.editFormKey() != null) {
            forms.put("edit", Map.of("key", model.editFormKey()));
        }
        view.put("forms", forms);
        view.put("createFormKey", model.createFormKey());
        view.put("editFormKey", model.editFormKey());
        view.put("usageCount", model.usageCount());
        view.put("updatedAt", String.valueOf(model.updatedAt()));
        return view;
    }

    private ResponseEntity<byte[]> download(ContentService.DownloadedFile file) {
        MediaType contentType = MediaType.APPLICATION_OCTET_STREAM;
        try {
            if (file.mimeType() != null) {
                contentType = MediaType.parseMediaType(file.mimeType());
            }
        } catch (RuntimeException ignored) {
            // Stored mime came from detection; fall back to octet-stream.
        }
        return ResponseEntity.ok()
                .contentType(contentType)
                .contentLength(file.bytes().length)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition
                        .inline()
                        .filename(file.name(), StandardCharsets.UTF_8)
                        .build().toString())
                .body(file.bytes());
    }

    private ContentCaller caller(String user, String tenant, String groups) {
        return callers.caller(user, tenant, groups);
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString()) {
            throw ContentException.invalid(ContentConstants.ERR_INVALID,
                    field + " must be a string");
        }
        return value.asString();
    }
}
