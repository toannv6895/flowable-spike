package com.example.spike.recordstore.http;

import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.PrintTemplateDefinition;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.application.RecordPrintService;

/**
 * API mẫu in một bản ghi (gd6-design §3.4): định nghĩa version
 * hoá + render dữ liệu đã qua cổng READ theo hàng tại thời điểm
 * in. PDF phía server không thuộc v1 — frontend dựng trang in.
 */
@RestController
@RequestMapping(ReportApiPaths.PRINT_BASE)
public class RecordPrintController {

    private final ObjectProvider<RecordPrintService> services;
    private final ActorFactory actors;

    public RecordPrintController(
            ObjectProvider<RecordPrintService> services,
            ActorFactory actors) {
        this.services = services;
        this.actors = actors;
    }

    @GetMapping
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

    @PostMapping
    public ResponseEntity<?> create(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody PrintTemplateDefinition draft) {
        return handle(user, tenant, groups, HttpStatus.CREATED,
                (service, actor) -> service.saveDraft(actor, draft));
    }

    @GetMapping(ReportApiPaths.PRINT_TEMPLATE)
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

    @PutMapping(ReportApiPaths.PRINT_TEMPLATE)
    public ResponseEntity<?> update(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String key,
            @RequestBody PrintTemplateDefinition draft) {
        return handle(user, tenant, groups, (service, actor) -> {
            if (draft == null || !key.equals(draft.templateKey())) {
                throw new RecordStoreException(
                        ErrorCodes.VALIDATION_FAILED,
                        "Mã mẫu in trong nội dung phải khớp đường dẫn");
            }
            return service.saveDraft(actor, draft);
        });
    }

    @PostMapping(ReportApiPaths.PRINT_VALIDATE)
    public ResponseEntity<?> validate(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String key) {
        return handle(user, tenant, groups, (service, actor) -> {
            var issues = service.validate(actor, key);
            return Map.of("publishable", issues.isEmpty(),
                    "issues", issues);
        });
    }

    @PostMapping(ReportApiPaths.PRINT_PUBLISH)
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

    @GetMapping(ReportApiPaths.PRINT_RENDER)
    public ResponseEntity<?> render(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String key,
            @PathVariable String typeKey,
            @PathVariable UUID id) {
        return handle(user, tenant, groups,
                (service, actor) -> service.render(actor, key, typeKey,
                        id));
    }

    private interface Call {
        Object run(RecordPrintService service, ActorContext actor);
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
            RecordPrintService service = services.getIfAvailable();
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
