package com.example.spike.recordstore.http;

import java.nio.charset.StandardCharsets;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.ReportDefinition;
import com.example.spike.recordstore.api.ReportRunRequest;
import com.example.spike.recordstore.application.RecordReportService;

/**
 * API báo cáo khai báo (gd6-design §3.4): định nghĩa version hoá,
 * chạy bằng quyền người xem qua cổng AGGREGATE, xuất kết quả đã
 * qua cổng. Actor dựng qua {@link ActorFactory} như GĐ5; vắng
 * bean postgres = 503 đóng, không chạy vòng quyền.
 */
@RestController
@RequestMapping(ReportApiPaths.REPORTS_BASE)
public class RecordReportController {

    private final ObjectProvider<RecordReportService> services;
    private final ActorFactory actors;

    public RecordReportController(
            ObjectProvider<RecordReportService> services,
            ActorFactory actors) {
        this.services = services;
        this.actors = actors;
    }

    @GetMapping(ReportApiPaths.REPORT_DEFINITIONS)
    public ResponseEntity<?> list(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return handle(user, tenant, groups,
                (service, actor) -> service.list(actor));
    }

    @PostMapping(ReportApiPaths.REPORT_DEFINITIONS)
    public ResponseEntity<?> create(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody ReportDefinition draft) {
        return handle(user, tenant, groups, HttpStatus.CREATED,
                (service, actor) -> service.saveDraft(actor, draft));
    }

    @GetMapping(ReportApiPaths.REPORT_DEFINITION)
    public ResponseEntity<?> get(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String key) {
        return handle(user, tenant, groups,
                (service, actor) -> service.get(actor, key));
    }

    @PutMapping(ReportApiPaths.REPORT_DEFINITION)
    public ResponseEntity<?> update(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String key,
            @RequestBody ReportDefinition draft) {
        return handle(user, tenant, groups, (service, actor) -> {
            if (draft == null || !key.equals(draft.reportKey())) {
                throw new RecordStoreException(
                        ErrorCodes.VALIDATION_FAILED,
                        "Mã báo cáo trong nội dung phải khớp đường dẫn");
            }
            return service.saveDraft(actor, draft);
        });
    }

    @PostMapping(ReportApiPaths.REPORT_VALIDATE)
    public ResponseEntity<?> validate(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String key) {
        return handle(user, tenant, groups,
                (service, actor) -> service.validate(actor, key));
    }

    @PostMapping(ReportApiPaths.REPORT_PUBLISH)
    public ResponseEntity<?> publish(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String key) {
        return handle(user, tenant, groups,
                (service, actor) -> service.publish(actor, key));
    }

    @GetMapping(ReportApiPaths.REPORT_VERSIONS)
    public ResponseEntity<?> versions(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String key) {
        return handle(user, tenant, groups,
                (service, actor) -> service.versions(actor, key));
    }

    @PostMapping(ReportApiPaths.REPORT_RUN)
    public ResponseEntity<?> run(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String key,
            @RequestBody(required = false) ReportRunRequest request) {
        return handle(user, tenant, groups,
                (service, actor) -> service.run(actor, key, request));
    }

    @PostMapping(ReportApiPaths.REPORT_EXPORT)
    public ResponseEntity<?> export(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String key,
            @RequestParam(required = false) String locale,
            @RequestBody(required = false) ReportRunRequest request) {
        try {
            ActorContext actor = actors.actor(user, tenant, groups);
            RecordReportService service = services.getIfAvailable();
            if (service == null) {
                return RecordReportHttpErrors.unavailable();
            }
            byte[] csv = service.exportCsv(actor, key, request,
                    locale == null && request != null
                            ? request.locale() : locale);
            String safeKey = key.replaceAll("[^A-Za-z0-9_.-]", "_");
            return ResponseEntity.ok()
                    .contentType(new MediaType("text", "csv",
                            StandardCharsets.UTF_8))
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=\"" + safeKey
                                    + "-report.csv\"")
                    .body(csv);
        } catch (RuntimeException e) {
            return RecordReportHttpErrors.of(e);
        }
    }

    private interface Call {
        Object run(RecordReportService service, ActorContext actor);
    }

    private ResponseEntity<?> handle(String user, String tenant,
                                     String groups, Call call) {
        return handle(user, tenant, groups, HttpStatus.OK, call);
    }

    private ResponseEntity<?> handle(String user, String tenant,
                                     String groups, HttpStatus status,
                                     Call call) {
        try {
            ActorContext actor = actors.actor(user, tenant, groups);
            RecordReportService service = services.getIfAvailable();
            if (service == null) {
                return RecordReportHttpErrors.unavailable();
            }
            return ResponseEntity.status(status)
                    .body(call.run(service, actor));
        } catch (RuntimeException e) {
            return RecordReportHttpErrors.of(e);
        }
    }
}
