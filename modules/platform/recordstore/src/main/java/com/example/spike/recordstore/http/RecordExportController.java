package com.example.spike.recordstore.http;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.application.JdbcProjectionService;

/**
 * Xuất CSV một loại bản ghi qua cổng {@code EXPORT} (GĐ5 lát C,
 * thiết kế §3). Logic phân quyền/mặt nạ/trần dòng nằm ở
 * {@link JdbcProjectionService#exportCsv}; controller chỉ dựng
 * actor từ danh tính đã xác thực và gắn header tải file + cờ
 * bị cắt trần để giao diện nói thật. Vắng bean chiếu/cổng =
 * 503/403 đóng, không xuất vòng qua quyền loại cũ.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class RecordExportController {

    private final ObjectProvider<JdbcProjectionService> projection;
    private final ActorFactory actors;
    private final ObjectProvider<AuditTrail> audit;

    public RecordExportController(
            ObjectProvider<JdbcProjectionService> projection,
            ActorFactory actors,
            ObjectProvider<AuditTrail> audit) {
        this.projection = projection;
        this.actors = actors;
        this.audit = audit;
    }

    @GetMapping(ApiPaths.EXPORT)
    public ResponseEntity<byte[]> export(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String typeKey,
            @RequestParam(required = false) Integer limit) {
        ActorContext actor = actors.actor(user, tenant, groups);
        JdbcProjectionService service = projection.getIfAvailable();
        if (service == null) {
            throw new RecordHttpException("RECORD_STORE_UNAVAILABLE",
                    503, "Xuất dữ liệu chưa sẵn sàng");
        }
        JdbcProjectionService.ExportResult result;
        try {
            result = service.exportCsv(actor, typeKey,
                    limit == null ? 0 : limit);
        } catch (RuntimeException e) {
            recordExport(actor, typeKey, AuditDefaults.FAILURE,
                    "error=" + e.getClass().getSimpleName());
            throw e;
        }
        recordExport(actor, typeKey, AuditDefaults.SUCCESS,
                "rows=" + result.rows() + " truncated="
                        + result.truncated() + " policyVersion="
                        + result.policyVersion());
        String safeType = typeKey.replaceAll("[^A-Za-z0-9_.-]", "_");
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv",
                        StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + safeType
                                + "-export.csv\"")
                .header("X-Export-Rows",
                        String.valueOf(result.rows()))
                .header("X-Export-Truncated",
                        String.valueOf(result.truncated()))
                .header("X-Policy-Version",
                        String.valueOf(result.policyVersion()))
                .body(result.csv().getBytes(StandardCharsets.UTF_8));
    }

    /** Unified audit: export is sensitive data leaving the system. */
    private void recordExport(ActorContext actor, String typeKey,
                              String outcome, String detail) {
        AuditTrail trail = audit == null ? null : audit.getIfAvailable();
        if (trail == null) {
            return;
        }
        trail.record(AuditTrail.AuditEvent.user(actor.tenantId(),
                AuditDefaults.EXPORT, "record.export", actor.userId(),
                "recordType", typeKey, outcome, detail)
                .withContext(AuditTrail.Context.of("recordstore",
                        "record/export").withSensitive(true)));
    }

    @ExceptionHandler(RecordHttpException.class)
    public ResponseEntity<Map<String, String>> handleHttp(
            RecordHttpException e) {
        return ResponseEntity.status(e.status()).body(Map.of(
                "errorCode", e.errorCode(),
                "message", e.getMessage() == null ? ""
                        : e.getMessage()));
    }

    @ExceptionHandler(RecordStoreException.class)
    public ResponseEntity<Map<String, String>> handleStore(
            RecordStoreException e) {
        HttpStatus status = switch (e.errorCode()) {
            case "RECORD_NOT_FOUND" -> HttpStatus.NOT_FOUND;
            case "RECORD_FORBIDDEN" -> HttpStatus.FORBIDDEN;
            default -> HttpStatus.BAD_REQUEST;
        };
        return ResponseEntity.status(status).body(Map.of(
                "errorCode", e.errorCode(),
                "message", e.getMessage() == null ? ""
                        : e.getMessage()));
    }
}
