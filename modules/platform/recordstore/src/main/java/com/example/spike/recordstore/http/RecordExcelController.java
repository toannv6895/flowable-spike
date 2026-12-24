package com.example.spike.recordstore.http;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.ExcelErrorCodes;
import com.example.spike.recordstore.api.ExcelExportRequest;
import com.example.spike.recordstore.api.ExcelImportPreview;
import com.example.spike.recordstore.api.ExcelImportResult;
import com.example.spike.recordstore.api.ExcelJobView;
import com.example.spike.recordstore.api.RecordExcelService;
import com.example.spike.recordstore.api.RecordStoreException;
import tools.jackson.databind.JsonNode;

/**
 * API Excel {@code /api/records/{typeKey}/excel/**} (GĐ6 đội C,
 * gd6-design §3.3). Actor dựng qua {@link ActorFactory} như mọi
 * bề mặt bản ghi; vắng bean Excel (profile không postgres) = 503
 * đóng, không đường vòng qua cổng phân quyền GĐ5.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class RecordExcelController {

    private static final MediaType XLSX = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument"
                    + ".spreadsheetml.sheet");

    private final ObjectProvider<RecordExcelService> excel;
    private final ActorFactory actors;

    public RecordExcelController(
            ObjectProvider<RecordExcelService> excel,
            ActorFactory actors) {
        this.excel = excel;
        this.actors = actors;
    }

    public record ExportRequest(List<String> columns, JsonNode filter,
                                String locale, Integer limit) {
    }

    public record ConfirmRequest(String fileHash) {
    }

    @GetMapping(ApiPaths.EXCEL_TEMPLATE)
    public ResponseEntity<byte[]> template(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String typeKey,
            @RequestParam(required = false) String locale,
            @RequestParam(required = false) String mode) {
        ActorContext actor = actors.actor(user, tenant, groups);
        byte[] content = service().template(actor, typeKey, locale,
                mode);
        return ResponseEntity.ok().contentType(XLSX)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + safe(typeKey)
                                + "-template.xlsx\"")
                .body(content);
    }

    @PostMapping(ApiPaths.EXCEL_EXPORT)
    public ResponseEntity<ExcelJobView> export(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String typeKey,
            @RequestBody(required = false) ExportRequest request) {
        ActorContext actor = actors.actor(user, tenant, groups);
        ExportRequest effective = request == null
                ? new ExportRequest(null, null, null, null) : request;
        ExcelJobView job = service().createExportJob(actor, typeKey,
                new ExcelExportRequest(effective.columns(),
                        FilterJsonParser.parse(effective.filter()),
                        effective.locale(), effective.limit()));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(job);
    }

    @GetMapping(ApiPaths.EXCEL_JOB)
    public ExcelJobView job(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String typeKey,
            @PathVariable UUID jobId) {
        ActorContext actor = actors.actor(user, tenant, groups);
        return service().job(actor, typeKey, jobId);
    }

    @GetMapping(ApiPaths.EXCEL_JOB_DOWNLOAD)
    public ResponseEntity<byte[]> download(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String typeKey,
            @PathVariable UUID jobId) {
        ActorContext actor = actors.actor(user, tenant, groups);
        RecordExcelService.ExcelDownload download = service()
                .download(actor, typeKey, jobId);
        return ResponseEntity.ok().contentType(XLSX)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\""
                                + download.fileName() + "\"")
                .header("X-Export-Rows",
                        String.valueOf(download.rows()))
                .header("X-Export-Truncated",
                        String.valueOf(download.truncated()))
                .header("X-Policy-Version",
                        String.valueOf(download.policyVersion()))
                .body(download.content());
    }

    @PostMapping(ApiPaths.EXCEL_IMPORT_PREVIEW)
    public ExcelImportPreview preview(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String typeKey,
            @RequestParam(required = false) String mode,
            @RequestParam("file") MultipartFile file)
            throws java.io.IOException {
        ActorContext actor = actors.actor(user, tenant, groups);
        return service().previewImport(actor, typeKey, mode,
                file.getOriginalFilename(), file.getBytes());
    }

    @PostMapping(ApiPaths.EXCEL_IMPORT_CONFIRM)
    public ExcelImportResult confirm(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String typeKey,
            @PathVariable UUID previewId,
            @RequestBody(required = false) ConfirmRequest request) {
        ActorContext actor = actors.actor(user, tenant, groups);
        return service().confirmImport(actor, typeKey, previewId,
                request == null ? null : request.fileHash());
    }

    private RecordExcelService service() {
        RecordExcelService service = excel.getIfAvailable();
        if (service == null) {
            throw new RecordHttpException("RECORD_STORE_UNAVAILABLE",
                    503, "Excel chưa sẵn sàng");
        }
        return service;
    }

    private static String safe(String typeKey) {
        return typeKey.replaceAll("[^A-Za-z0-9_.-]", "_");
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
            case ErrorCodes.NOT_FOUND, ExcelErrorCodes.JOB_NOT_FOUND ->
                    HttpStatus.NOT_FOUND;
            case "RECORD_FORBIDDEN", ErrorCodes.ACCESS_FORBIDDEN,
                    ErrorCodes.FIELD_ACCESS_DENIED,
                    ExcelErrorCodes.COLUMN_NOT_ALLOWED ->
                    HttpStatus.FORBIDDEN;
            case ExcelErrorCodes.TOO_LARGE ->
                    HttpStatus.PAYLOAD_TOO_LARGE;
            case ExcelErrorCodes.PREVIEW_EXPIRED,
                    ExcelErrorCodes.HASH_MISMATCH,
                    ExcelErrorCodes.JOB_NOT_READY,
                    ErrorCodes.VERSION_CONFLICT -> HttpStatus.CONFLICT;
            default -> HttpStatus.BAD_REQUEST;
        };
        return ResponseEntity.status(status).body(Map.of(
                "errorCode", e.errorCode(),
                "message", e.getMessage() == null ? ""
                        : e.getMessage()));
    }
}
