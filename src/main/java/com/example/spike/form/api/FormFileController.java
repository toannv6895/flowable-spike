package com.example.spike.form.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.form.application.FormAccessControl;
import com.example.spike.form.application.FormFileService;
import com.example.spike.serviceregistry.api.ApiHeaders;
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
 *       -&gt; {fileId, name, size, contentType}; the fileId is what the form
 *       variable keeps on submit. Oversize / disallowed type -&gt; problemId
 *       {@code fileTooLarge} / {@code fileTypeNotAllowed}.</li>
 *   <li>GET /api/forms/files -&gt; {items:[{fileId, name, size, contentType,
 *       actor, tenantId, createdAt}]}, the caller's tenant only, newest
 *       first.</li>
 *   <li>GET /api/forms/files/{fileId} -&gt; file bytes as attachment;
 *       another tenant's file -&gt; 404 problemId {@code fileNotFound}.</li>
 *   <li>DELETE /api/forms/files/{fileId} -&gt; 204, deletes bytes +
 *       metadata; another tenant's or unknown file -&gt; 404
 *       {@code fileNotFound}; same-tenant non-creator -&gt; 403
 *       {@code fileDeleteForbidden} (creator-or-system delete).</li>
 * </ul>
 * Same identity/permission/tenant semantics as the rest of the Form API.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class FormFileController {

    private final FormFileService fileService;
    private final FormAccessControl accessControl;

    public FormFileController(FormFileService fileService, FormAccessControl accessControl) {
        this.fileService = fileService;
        this.accessControl = accessControl;
    }

    @PostMapping(ApiPaths.FILES)
    public Map<String, Object> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String taskId,
            @RequestParam(required = false) String caseInstanceId,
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
                identity.userId(), identity.isSystem(), scopeType, scopeId);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("fileId", stored.fileId());
        view.put("name", stored.name());
        view.put("size", stored.size());
        view.put("contentType", stored.contentType());
        return view;
    }

    @GetMapping(ApiPaths.FILES)
    public Map<String, Object> list(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return fileService.list(identity.effectiveTenant());
    }

    @DeleteMapping(ApiPaths.FILE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @PathVariable String fileId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        fileService.delete(identity.effectiveTenant(), fileId,
                identity.userId(), identity.isSystem());
    }

    @GetMapping(ApiPaths.FILE)
    public ResponseEntity<Resource> download(
            @PathVariable String fileId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        var file = fileService.download(identity.effectiveTenant(), fileId);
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

    private FormAccessControl.Identity requireAccess(String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessForms(identity);
        return identity;
    }
}
