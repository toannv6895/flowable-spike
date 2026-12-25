package com.example.spike.recordstore.http;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordTemplateSummary;
import com.example.spike.recordstore.api.TemplateErrorCodes;
import com.example.spike.recordstore.api.TemplateInstallPreview;
import com.example.spike.recordstore.api.TemplateInstallResult;
import com.example.spike.recordstore.application.RecordTemplateService;
import com.example.spike.recordstore.application.TemplateInstallExecutor;

/**
 * API template generic (gd6-design.md §3.5): danh sách gói, xem
 * trước diff, cài một thao tác, lịch sử cài. Danh tính qua
 * {@link ActorFactory} như mọi bề mặt recordstore (F-G5-01);
 * quyền admin/designer kiểm ở service.
 */
@RestController
@RequestMapping(TemplateApiPaths.BASE)
public class RecordTemplateController {

    private final RecordTemplateService service;
    private final ActorFactory actors;

    public RecordTemplateController(RecordTemplateService service,
                                    ActorFactory actors) {
        this.service = service;
        this.actors = actors;
    }

    /** Tuỳ chọn cài: hậu tố nhân bản mã + có dữ liệu mẫu hay không. */
    public record InstallRequest(String cloneSuffix,
                                 Boolean includeSample,
                                 Boolean includeDependencies,
                                 String previewToken) {

        public InstallRequest(String cloneSuffix,
                              Boolean includeSample,
                              Boolean includeDependencies) {
            this(cloneSuffix, includeSample, includeDependencies,
                    null);
        }
        TemplateInstallExecutor.InstallOptions options() {
            return new TemplateInstallExecutor.InstallOptions(
                    cloneSuffix, includeSample == null || includeSample,
                    includeDependencies == null
                            || includeDependencies);
        }
    }

    @GetMapping
    public List<RecordTemplateSummary> list(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.list(actors.actor(user, tenant, groups));
    }

    @PostMapping(TemplateApiPaths.PREVIEW)
    public TemplateInstallPreview preview(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) InstallRequest request) {
        ActorContext actor = actors.actor(user, tenant, groups);
        return service.preview(actor, key,
                request == null
                        ? new TemplateInstallExecutor.InstallOptions(
                                null, true)
                        : request.options());
    }

    @PostMapping(TemplateApiPaths.INSTALL)
    public TemplateInstallResult install(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) InstallRequest request) {
        ActorContext actor = actors.actor(user, tenant, groups);
        return service.install(actor, key,
                request == null
                        ? new TemplateInstallExecutor.InstallOptions(
                                null, true)
                        : request.options(),
                request == null ? null : request.previewToken());
    }

    @PostMapping(TemplateApiPaths.ROLLBACK)
    public TemplateInstallResult rollback(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) InstallRequest request) {
        ActorContext actor = actors.actor(user, tenant, groups);
        return service.rollback(actor, key,
                request == null
                        ? new TemplateInstallExecutor.InstallOptions(
                                null, true)
                        : request.options());
    }

    @PostMapping(TemplateApiPaths.ROLLBACK_PREVIEW)
    public TemplateInstallPreview rollbackPreview(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) InstallRequest request) {
        ActorContext actor = actors.actor(user, tenant, groups);
        return service.rollbackPreview(actor, key,
                request == null
                        ? new TemplateInstallExecutor.InstallOptions(
                                null, true)
                        : request.options());
    }

    @GetMapping(TemplateApiPaths.INSTALLS)
    public List<TemplateInstallResult> installs(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.installs(actors.actor(user, tenant, groups));
    }

    @ExceptionHandler(RecordStoreException.class)
    public ResponseEntity<Map<String, String>> handle(
            RecordStoreException e) {
        HttpStatus status = switch (e.errorCode()) {
            case TemplateErrorCodes.NOT_FOUND -> HttpStatus.NOT_FOUND;
            case TemplateErrorCodes.FORBIDDEN -> HttpStatus.FORBIDDEN;
            case TemplateErrorCodes.CONFLICT -> HttpStatus.CONFLICT;
            case TemplateErrorCodes.UNAVAILABLE ->
                    HttpStatus.SERVICE_UNAVAILABLE;
            default -> HttpStatus.BAD_REQUEST;
        };
        return ResponseEntity.status(status).body(Map.of(
                "errorCode", e.errorCode(),
                "message", e.getMessage() == null ? ""
                        : e.getMessage()));
    }

    @ExceptionHandler(RecordHttpException.class)
    public ResponseEntity<Map<String, String>> handleHttp(
            RecordHttpException e) {
        return ResponseEntity.status(e.status()).body(Map.of(
                "errorCode", e.errorCode(),
                "message", e.getMessage() == null ? ""
                        : e.getMessage()));
    }
}
