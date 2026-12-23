package com.example.spike.form.http;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.web.api.HeaderAccessService;
import com.example.spike.form.api.ApiPaths;
import com.example.spike.form.application.FormFileService;
import com.example.spike.kernel.http.ApiHeaders;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Form file upload/download (contract with the frontend):
 * <ul>
 *   <li>POST /api/forms/files (multipart, field {@code file})
 *       -&gt; {fileId, name, size, contentType, definitionId, definitionKey,
 *       metadataProperties, scopeType, scopeId}; the fileId is what the
 *       form variable keeps on submit. Oversize / disallowed type -&gt;
 *       problemId {@code fileTooLarge} / {@code fileTypeNotAllowed}.
 *       DOC-06 optional params: {@code taskId}/{@code caseInstanceId}
 *       (scope folder instead of Personal), {@code definitionId} or
 *       {@code definitionKey} + {@code metadataProperties} (JSON object
 *       string) to attach a content type at upload, and
 *       {@code formKey}+{@code componentId} naming the file field whose
 *       validExtensions/maxSize/allowedContentModels are enforced.</li>
 *   <li>GET /api/forms/gallery?scopeType&amp;scopeId&amp;definitionKeys
 *       (comma-separated)&amp;nameLike&amp;mimeType&amp;maxRows -&gt;
 *       {items:[content item views]} for the Document Gallery field,
 *       view-permission filtered, newest first.</li>
 *   <li>GET /api/forms/files -&gt; {items:[{fileId, name, size, contentType,
 *       actor, tenantId, createdAt}]}, the caller's own files only
 *       (system: whole tenant), newest first.</li>
 *   <li>GET /api/forms/files/{fileId} -&gt; file bytes as attachment for
 *       the creator, system, or a user related to the file's work
 *       scope; anyone else (incl. another tenant) -&gt; 404 problemId
 *       {@code fileNotFound}.</li>
 *   <li>DELETE /api/forms/files/{fileId} -&gt; 204, deletes bytes +
 *       metadata; another tenant's or unknown file -&gt; 404
 *       {@code fileNotFound}; same-tenant non-creator -&gt; 403
 *       {@code fileDeleteForbidden} (creator-or-system delete). DOC-06:
 *       optional {@code formKey}+{@code componentId} selects the field
 *       whose allowDelete policy (newOnly/all/none) is enforced;
 *       without a field context the default newOnly applies (a file a
 *       successful submission already referenced cannot be deleted).</li>
 * </ul>
 * Same identity/permission/tenant semantics as the rest of the Form API.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class FormFileController {

    private final FormFileService fileService;
    private final HeaderAccessService accessControl;

    public FormFileController(FormFileService fileService, HeaderAccessService accessControl) {
        this.fileService = fileService;
        this.accessControl = accessControl;
    }

    @PostMapping(ApiPaths.FILES)
    public Map<String, Object> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String taskId,
            @RequestParam(required = false) String caseInstanceId,
            @RequestParam(required = false) String definitionId,
            @RequestParam(required = false) String definitionKey,
            @RequestParam(required = false) String metadataProperties,
            @RequestParam(required = false) String formKey,
            @RequestParam(required = false) String componentId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        String scopeType = taskId != null && !taskId.isBlank() ? "task"
                : caseInstanceId != null && !caseInstanceId.isBlank()
                        ? "cmmn" : null;
        String scopeId = scopeType == null ? null
                : "task".equals(scopeType) ? taskId : caseInstanceId;
        var stored = fileService.store(identity.effectiveTenant(), file,
                identity.userId(), identity.isSystem(),
                new FormFileService.UploadOptions(scopeType, scopeId,
                        definitionId, definitionKey, metadataProperties,
                        formKey, componentId));
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("fileId", stored.fileId());
        view.put("name", stored.name());
        view.put("size", stored.size());
        view.put("contentType", stored.contentType());
        view.put("definitionId", stored.definitionId());
        view.put("definitionKey", stored.definitionKey());
        view.put("metadataProperties", stored.metadataProperties());
        view.put("scopeType", stored.scopeType());
        view.put("scopeId", stored.scopeId());
        return view;
    }

    @GetMapping(ApiPaths.GALLERY)
    public Map<String, Object> gallery(
            @RequestParam(required = false) String scopeType,
            @RequestParam(required = false) String scopeId,
            @RequestParam(required = false) String definitionKeys,
            @RequestParam(required = false) String nameLike,
            @RequestParam(required = false) String mimeType,
            @RequestParam(required = false) Integer maxRows,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        List<String> keys = definitionKeys == null
                || definitionKeys.isBlank() ? List.of()
                : Arrays.stream(definitionKeys.split(","))
                        .map(String::trim)
                        .filter(key -> !key.isEmpty())
                        .toList();
        return fileService.gallery(identity.effectiveTenant(),
                identity.userId(), identity.isSystem(), identity.groups(),
                blankToNull(scopeType), blankToNull(scopeId), keys,
                blankToNull(nameLike), blankToNull(mimeType),
                maxRows == null ? 50 : maxRows);
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @GetMapping(ApiPaths.FILES)
    public Map<String, Object> list(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return fileService.list(identity.effectiveTenant(),
                identity.userId(), identity.isSystem());
    }

    @DeleteMapping(ApiPaths.FILE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @PathVariable String fileId,
            @RequestParam(required = false) String formKey,
            @RequestParam(required = false) String componentId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        fileService.delete(identity.effectiveTenant(), fileId,
                identity.userId(), identity.isSystem(), formKey, componentId);
    }

    @GetMapping(ApiPaths.FILE)
    public ResponseEntity<Resource> download(
            @PathVariable String fileId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        var file = fileService.download(identity.effectiveTenant(), fileId,
                identity.userId(), identity.isSystem(), identity.groups());
        MediaType contentType = MediaType.APPLICATION_OCTET_STREAM;
        try {
            if (file.contentType() != null) {
                contentType = MediaType.parseMediaType(file.contentType());
            }
        } catch (RuntimeException ignored) {
            // Stored content type came from the client; fall back to octet-stream.
        }
        return ResponseEntity.ok()
                .contentType(contentType)
                .contentLength(file.size())
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.name()).build().toString())
                .body(new InputStreamResource(file.content()));
    }

    private HeaderAccessService.Identity requireAccess(String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessForms(identity);
        return identity;
    }
}
