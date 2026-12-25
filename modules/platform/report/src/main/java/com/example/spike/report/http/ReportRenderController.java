package com.example.spike.report.http;

import java.util.Map;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportRenderService;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Report designer render API under the Design surface, so RBAC
 * enforce (design:report:view for preview, design:report:export
 * for export/print) applies before this controller runs. The body
 * carries the definition + parameters only; rows are resolved
 * server-side under the caller's tenant and data permissions.
 */
@RestController
@RequestMapping("/api/design/reports")
public class ReportRenderController {

    private final ReportRenderService service;
    private final HeaderAccessService access;

    public ReportRenderController(ReportRenderService service,
                                  HeaderAccessService access) {
        this.service = service;
        this.access = access;
    }

    @PostMapping("/preview")
    public ResponseEntity<byte[]> preview(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) Map<String, Object> body) {
        return render(user, tenant, groups, body,
                JasperReportRenderer.Format.PDF, "preview", false);
    }

    @PostMapping("/print")
    public ResponseEntity<byte[]> print(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) Map<String, Object> body) {
        return render(user, tenant, groups, body,
                JasperReportRenderer.Format.PDF, "print", false);
    }

    @PostMapping("/export")
    public ResponseEntity<byte[]> export(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) Map<String, Object> body) {
        String format = body == null ? "PDF"
                : String.valueOf(body.getOrDefault("format", "PDF"))
                        .toUpperCase();
        JasperReportRenderer.Format parsed;
        try {
            parsed = JasperReportRenderer.Format.valueOf(format);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Định dạng xuất không hỗ trợ: " + format);
        }
        return render(user, tenant, groups, body, parsed, "export", true);
    }

    private ResponseEntity<byte[]> render(
            String user, String tenant, String groups, Map<String, Object> body,
            JasperReportRenderer.Format format, String action,
            boolean attachment) {
        var identity = access.identity(user, tenant, groups);
        if (identity.userId() == null || identity.userId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Cần đăng nhập để xem báo cáo");
        }
        if (body == null || !(body.get("definition") instanceof Map)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Thiếu định nghĩa báo cáo");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> definition =
                (Map<String, Object>) body.get("definition");
        @SuppressWarnings("unchecked")
        Map<String, Object> parameters =
                body.get("parameters") instanceof Map
                        ? (Map<String, Object>) body.get("parameters")
                        : Map.of();
        try {
            ReportRenderService.RenderResult result = service.render(
                    identity.effectiveTenant(), identity.userId(),
                    identity.groups(), definition, parameters,
                    format, action);
            String key = String.valueOf(
                    definition.getOrDefault("key", "bao-cao"));
            MediaType mediaType = switch (format) {
                case PDF -> MediaType.APPLICATION_PDF;
                case XLSX -> MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument"
                                + ".spreadsheetml.sheet");
                case DOCX -> MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument"
                                + ".wordprocessingml.document");
            };
            ResponseEntity.BodyBuilder response = ResponseEntity.ok()
                    .contentType(mediaType)
                    .header("X-Report-Rows",
                            String.valueOf(result.rowCount()))
                    .header(HttpHeaders.CACHE_CONTROL, "no-store");
            if (attachment) {
                response.header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(key.replaceAll("[^A-Za-z0-9._-]", "_") + "." + format.name()
                                        .toLowerCase())
                                .build().toString());
            }
            return response.body(result.bytes());
        } catch (ReportRenderService.RenderRefused e) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }
}
