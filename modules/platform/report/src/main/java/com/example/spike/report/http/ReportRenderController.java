package com.example.spike.report.http;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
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
import org.springframework.web.server.ResponseStatusException;

import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportDatasetResolver;
import com.example.spike.report.application.ReportJrxmlService;
import com.example.spike.report.application.ReportRenderService;
import com.example.spike.web.api.HeaderAccessService;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * API render Bao cao tren prefix rieng /api/report-templates
 * (khong dung /api/reports cua search-reports). RBAC interceptor
 * map tung endpoint: preview=report:report:view,
 * preview/sample+validate=report:report:update (OR
 * design:model:update), print/export=report:report:export,
 * datasets=view, pageless/rows=view (dong that theo trang
 * cursor, dataset READ theo grant o resolver; thieu READ thi
 * 403 de frontend fallback mau co nhan; tai file/print/preview
 * PDF van export). Rows client
 * chi o preview/sample; print/export
 * tu choi sample mode. Body co the gui reportKey thay definition
 * de render ban published nap tu server (kiem hash); preview
 * khong EXPORT tra mau tong hop kem X-Report-Mode: sample. Gioi han: body 2MB, definition 256KB,
 * output 20MB (renderer), Cache-Control no-store moi phan hoi.
 */
@RestController
@RequestMapping("/api/report-templates")
public class ReportRenderController {

    static final int MAX_BODY_BYTES = 2 * 1024 * 1024;
    static final int MAX_DEFINITION_BYTES = 256 * 1024;

    private final ReportRenderService service;
    private final ReportJrxmlService jrxmlService =
            new ReportJrxmlService();
    private final HeaderAccessService access;
    private final ObjectMapper objectMapper = new ObjectMapper();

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
            @RequestBody(required = false) byte[] rawBody) {
        return render(user, tenant, groups, rawBody,
                JasperReportRenderer.Format.PDF, "preview", false);
    }

    @PostMapping("/preview/sample")
    public ResponseEntity<byte[]> previewSample(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) byte[] rawBody) {
        return render(user, tenant, groups, rawBody,
                JasperReportRenderer.Format.PDF, "preview.sample",
                false);
    }

    @PostMapping("/print")
    public ResponseEntity<byte[]> print(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) byte[] rawBody) {
        return render(user, tenant, groups, rawBody,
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
            @RequestBody(required = false) byte[] rawBody) {
        JsonNode body = parseBody(rawBody);
        String format = body.path("format").asText("PDF")
                .toUpperCase();
        JasperReportRenderer.Format parsed;
        try {
            parsed = JasperReportRenderer.Format.valueOf(format);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Định dạng xuất không hỗ trợ");
        }
        return render(user, tenant, groups, body, parsed, "export",
                true);
    }

    private static String lossesJson(
            java.util.List<String> losses) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < losses.size(); i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append('"').append(losses.get(i)
                    .replace("\\", "\\\\")
                    .replace("\"", "\\\"")
                    .replace("\n", "\\n")
                    .replace("\r", "\\r")).append('"');
        }
        return json.append(']').toString();
    }

    /**
     * Designer JRXML file. The file embeds the canonical
     * definition + dataset schema, so it is gated exactly like
     * /export (QASEC-01): RBAC report:report:export route plus
     * dataset EXPORT, per-report ACL and tenant checks in
     * ReportRenderService. No modeling-write exemption.
     * reportKey alone exports the published stored definition.
     */
    @PostMapping("/jrxml/export")
    public ResponseEntity<byte[]> exportJrxml(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) byte[] rawBody) {
        var identity = identity(user, tenant, groups);
        JsonNode body = parseBody(rawBody);
        BodyBinding binding = bindKeys(body);
        ReportRenderService.JrxmlExport result = binding.storedKey()
                ? service.exportJrxmlStored(
                        identity.effectiveTenant(),
                        identity.userId(), identity.groups(),
                        binding.reportKey())
                : service.exportJrxml(identity.effectiveTenant(),
                        identity.userId(), identity.groups(),
                        binding.definition(), binding.reportKey());
        String fileName = sanitizeFileName(result.reportKey())
                + ".jrxml";
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(
                        "application/xml;charset=UTF-8"))
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(fileName).build().toString())
                .header("X-Report-Table-Engine", result.engine())
                .header("X-Report-Hash", result.contentHash())
                // Robert-3 F2: export losses must reach the
                // caller, never dropped at the HTTP boundary.
                // Base64 UTF-8 JSON array (header-safe VI text).
                .header("X-Report-Jrxml-Losses-Count",
                        String.valueOf(result.losses().size()))
                .header("X-Report-Jrxml-Losses",
                        java.util.Base64.getEncoder().encodeToString(
                                lossesJson(result.losses())
                                        .getBytes(java.nio.charset
                                                .StandardCharsets
                                                .UTF_8)))
                .body(result.jrxml().getBytes(
                        java.nio.charset.StandardCharsets.UTF_8));
    }

    /**
     * Admin JRXML import preview: inventory/loss/findings plus the
     * embedded canonical definition when present. Foreign JRXML is
     * never compiled or filled here.
     */
    @PostMapping("/jrxml/import")
    public ResponseEntity<Map<String, Object>> importJrxml(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) byte[] rawBody) {
        var identity = identity(user, tenant, groups);
        boolean admin = identity.groups() != null
                && identity.groups().contains("admin");
        if (!admin) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Chỉ quản trị viên mới nhập JRXML");
        }
        JsonNode body = parseBody(rawBody);
        String jrxml = body.path("jrxml").isTextual()
                ? body.path("jrxml").asText() : null;
        ReportJrxmlService.ImportResult result;
        try {
            result = jrxmlService.importJrxml(jrxml);
        } catch (ReportJrxmlService.JrxmlRefused refused) {
            service.auditJrxml(identity.effectiveTenant(),
                    identity.userId(), "report", "jrxml.import",
                    null, null, 0, "INVALID");
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    refused.getMessage());
        }
        // Definition entering the system: audit before it is
        // returned, fail closed when the audit write fails.
        Object importedKey = result.definition() == null ? null
                : result.definition().get("key");
        if (!service.auditJrxml(identity.effectiveTenant(),
                identity.userId(),
                importedKey == null ? "report"
                        : String.valueOf(importedKey),
                "jrxml.import",
                String.valueOf(result.inventory()
                        .get("contentHash")),
                String.valueOf(result.inventory().get("engine")),
                result.findings().size(),
                result.findings().isEmpty()
                        && result.definition() != null
                        ? "SUCCESS" : "DENIED")) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Không ghi được nhật ký kiểm toán");
        }
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("definition", result.definition());
        payload.put("inventory", result.inventory());
        payload.put("losses", result.losses());
        payload.put("findings", result.findings());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(payload);
    }

    @PostMapping("/validate")
    public ResponseEntity<Map<String, Object>> validate(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) byte[] rawBody) {
        var identity = identity(user, tenant, groups);
        JsonNode body = parseBody(rawBody);
        Map<String, Object> definition = definition(body);
        var errors = service.validate(identity.effectiveTenant(),
                identity.userId(), definition);
        var warnings = service.validateWarnings(definition);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Map.of("valid", errors.isEmpty(),
                        "errors", errors.stream().map(error -> Map.of(
                                "code", error.code(),
                                "path", error.path(),
                                "message", error.message()))
                                .toList(),
                        "warnings", warnings.stream()
                                .map(warning -> Map.of(
                                        "code", warning.code(),
                                        "path", warning.path(),
                                        "message",
                                        warning.message()))
                                .toList()));
    }

    /**
     * Mot trang Pageless du lieu that (cursor keyset, khong tai
     * toan tap). Body: definition hoac reportKey, parameters,
     * cursor, pageSize (kep 200 o resolver), search, filters
     * [{field,op,value}], sort {field,direction}, includeTotals.
     * Rows/sample client bi tu choi: duong nay chi du lieu that.
     * Gia tri so tra dang chuoi thap phan de khong mat do chinh
     * xac, ngay/gio ISO, truong bi che null + maskedFields.
     */
    @PostMapping("/pageless/rows")
    public ResponseEntity<Map<String, Object>> pagelessRows(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) byte[] rawBody) {
        var identity = identity(user, tenant, groups);
        JsonNode body = parseBody(rawBody);
        if (body.has("rows") || body.path("sample").asBoolean(false)
                || "sample".equalsIgnoreCase(
                        body.path("mode").asText(""))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Trang cuộn dài chỉ nhận dữ liệu thật từ máy chủ");
        }
        BodyBinding binding = bindKeys(body);
        boolean storedKey = binding.storedKey();
        Map<String, Object> definition = binding.definition();
        String reportKey = binding.reportKey();
        if (body.has("parameters")
                && !body.path("parameters").isObject()
                && !body.path("parameters").isNull()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Tham số báo cáo không hợp lệ");
        }
        Map<String, Object> parameters =
                body.path("parameters").isObject()
                        ? objectMapper.convertValue(
                                body.path("parameters"),
                                new TypeReference<
                                        Map<String, Object>>() { })
                        : Map.of();
        ReportDatasetResolver.PageRequest request =
                pageRequest(body);
        Map<String, ReportRenderService.TableQuery> tableQueries =
                tableQueries(body);
        ReportRenderService.PagelessResult result = storedKey
                ? service.pagelessStored(
                        identity.effectiveTenant(),
                        identity.userId(), identity.groups(),
                        reportKey, parameters, request, tableQueries)
                : service.pagelessRows(
                        identity.effectiveTenant(),
                        identity.userId(), identity.groups(),
                        definition, parameters, request, reportKey,
                        tableQueries);
        var page = result.page();
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("mode", page.mode());
        payload.put("rows", page.rows().stream()
                .map(ReportRenderController::jsonRow).toList());
        payload.put("nextCursor", page.nextCursor());
        payload.put("totalCount", page.totalCount());
        payload.put("maskedFields", page.maskedFields());
        payload.put("fieldKeys", page.fieldKeys());
        payload.put("totals", jsonRow(page.totals()));
        payload.put("totalsTruncated", page.totalsTruncated());
        payload.put("mergeGroups", page.mergeGroups());
        // PARITY28-B own-dataset table feeds, keyed by element.
        Map<String, Object> tableRows = new java.util.LinkedHashMap<>();
        result.tableRows().forEach((key, tablePage) -> {
            Map<String, Object> entry =
                    new java.util.LinkedHashMap<>();
            entry.put("rows", tablePage.rows().stream()
                    .map(ReportRenderController::jsonRow).toList());
            entry.put("totalCount", tablePage.totalCount());
            entry.put("maskedFields", tablePage.maskedFields());
            entry.put("fieldKeys", tablePage.fieldKeys());
            entry.put("totals", jsonRow(tablePage.totals()));
            entry.put("truncated", tablePage.truncated());
            entry.put("mode", tablePage.mode());
            tableRows.put(key, entry);
        });
        payload.put("tableRows", tableRows);
        payload.put("version", result.version());
        payload.put("contentHash", result.contentHash());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("X-Report-Mode", page.mode())
                .header("X-Report-Total",
                        String.valueOf(page.totalCount()))
                .body(payload);
    }

    /** T2 per-table runtime queries {elementKey: {search,
     * sort:{field,direction}}}; capped like the report-level
     * search so one request cannot fan out unbounded. */
    private Map<String, ReportRenderService.TableQuery>
            tableQueries(JsonNode body) {
        JsonNode node = body.path("tableQueries");
        if (node.isMissingNode() || node.isNull()) {
            return Map.of();
        }
        if (!node.isObject() || node.size() > 16) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Bộ lọc theo bảng không hợp lệ");
        }
        Map<String, ReportRenderService.TableQuery> out =
                new java.util.LinkedHashMap<>();
        node.properties().forEach(entry -> {
            JsonNode query = entry.getValue();
            if (entry.getKey().length() > 128
                    || !query.isObject()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Bộ lọc theo bảng không hợp lệ");
            }
            String search = query.path("search").isTextual()
                    ? query.path("search").asText() : null;
            if (search != null && search.length() > 200) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Bộ lọc theo bảng quá dài");
            }
            String sortField = query.path("sort").path("field")
                    .isTextual()
                    ? query.path("sort").path("field").asText()
                    : null;
            String sortDirection = query.path("sort")
                    .path("direction").isTextual()
                    ? query.path("sort").path("direction")
                            .asText()
                    : null;
            out.put(entry.getKey(),
                    new ReportRenderService.TableQuery(search,
                            sortField, sortDirection));
        });
        return out;
    }

    private ReportDatasetResolver.PageRequest pageRequest(
            JsonNode body) {
        String cursor = body.path("cursor").isTextual()
                ? body.path("cursor").asText() : null;
        if (cursor != null && cursor.length() > 4_096) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Cursor phân trang không hợp lệ");
        }
        int pageSize = body.path("pageSize").isNumber()
                ? body.path("pageSize").asInt() : 100;
        String search = body.path("search").isTextual()
                ? body.path("search").asText() : null;
        List<ReportDatasetResolver.RuntimeFilter> filters =
                new java.util.ArrayList<>();
        if (body.has("filters") && !body.path("filters").isNull()) {
            if (!body.path("filters").isArray()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Bộ lọc không hợp lệ");
            }
            for (JsonNode item : body.path("filters")) {
                if (!item.isObject()
                        || !item.path("field").isTextual()
                        || !item.path("op").isTextual()) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "Bộ lọc không hợp lệ");
                }
                Object value = item.has("value")
                        ? objectMapper.convertValue(
                                item.path("value"), Object.class)
                        : null;
                filters.add(new ReportDatasetResolver
                        .RuntimeFilter(
                                item.path("field").asText(),
                                item.path("op").asText(), value));
            }
        }
        String sortField = body.path("sort").path("field")
                .isTextual()
                ? body.path("sort").path("field").asText() : null;
        String sortDirection = body.path("sort").path("direction")
                .isTextual()
                ? body.path("sort").path("direction").asText()
                : null;
        boolean includeTotals = body.path("includeTotals")
                .asBoolean(false);
        return new ReportDatasetResolver.PageRequest(cursor,
                pageSize, search, filters, sortField, sortDirection,
                includeTotals);
    }

    /** Gia tri dong/tong ve JSON an toan, so giu nguyen thap phan. */
    private static Map<String, Object> jsonRow(
            Map<String, Object> row) {
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        row.forEach((key, value) -> out.put(key, switch (value) {
            case null -> null;
            case java.math.BigDecimal decimal ->
                    decimal.toPlainString();
            case java.time.LocalDate date -> date.toString();
            case java.time.LocalDateTime dateTime ->
                    dateTime.toString();
            case java.time.Instant instant -> instant.toString();
            case String text -> text;
            case Boolean bool -> bool;
            case Number number -> number;
            default -> String.valueOf(value);
        }));
        return out;
    }

    @GetMapping("/datasets/{sourceKey}")
    public ResponseEntity<Map<String, Object>> dataset(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @PathVariable String sourceKey,
            @RequestParam(defaultValue = "RECORD_TYPE")
            String sourceType) {
        var identity = identity(user, tenant, groups);
        ReportDatasetResolver.Catalog catalog = service.catalog(
                identity.effectiveTenant(), identity.userId(),
                identity.groups(), sourceType, sourceKey);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(catalogBody(catalog));
    }

    /** R2 F34-1/2 integrator: sortable must reach the designer;
     *  dropping it made the wizard default-sort a non-indexed
     *  code field and Pageless/PDF hard-fail on the merged stack. */
    static Map<String, Object> catalogBody(
            ReportDatasetResolver.Catalog catalog) {
        return Map.of(
                "sourceType", catalog.sourceType(),
                "sourceKey", catalog.sourceKey(),
                "fields", catalog.fields().stream()
                        .map(ReportRenderController::catalogFieldBody)
                        .toList(),
                "details", catalog.details().stream()
                        .map(detail -> Map.of(
                                "childField", detail.childField(),
                                "label", detail.label(),
                                "childTypeKey", detail.childTypeKey(),
                                "fields", detail.fields().stream()
                                        .map(ReportRenderController
                                                ::catalogFieldBody)
                                        .toList()))
                        .toList());
    }

    private static Map<String, Object> catalogFieldBody(
            ReportDatasetResolver.CatalogField field) {
        return Map.of(
                "key", field.key(),
                "label", field.label(),
                "type", field.type(),
                "sensitive", field.sensitive(),
                "masked", field.masked(),
                "sortable", field.sortable());
    }

    private ResponseEntity<byte[]> render(
            String user, String tenant, String groups, byte[] rawBody,
            JasperReportRenderer.Format format, String action,
            boolean attachment) {
        return render(user, tenant, groups, parseBody(rawBody),
                format, action, attachment);
    }

    private ResponseEntity<byte[]> render(
            String user, String tenant, String groups, JsonNode body,
            JasperReportRenderer.Format format, String action,
            boolean attachment) {
        var identity = identity(user, tenant, groups);
        BodyBinding binding = bindKeys(body);
        boolean storedKey = binding.storedKey();
        Map<String, Object> definition = binding.definition();
        String reportKey = binding.reportKey();
        if (body.has("parameters")
                && !body.path("parameters").isObject()
                && !body.path("parameters").isNull()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Tham số báo cáo không hợp lệ");
        }
        Map<String, Object> parameters =
                body.path("parameters").isObject()
                        ? objectMapper.convertValue(
                                body.path("parameters"),
                                new TypeReference<
                                        Map<String, Object>>() { })
                        : Map.of();
        boolean sampleAction = "preview.sample".equals(action);
        if (storedKey && sampleAction) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Xem trước nháp cần định nghĩa báo cáo");
        }
        boolean sample = sampleAction
                || body.path("sample").asBoolean(false)
                || "sample".equalsIgnoreCase(
                        body.path("mode").asText(""))
                || body.has("rows");
        List<Map<String, Object>> sampleRows = null;
        if (body.has("rows")) {
            if (!body.path("rows").isArray()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Dữ liệu mẫu phải là danh sách dòng");
            }
            try {
                sampleRows = objectMapper.convertValue(
                        body.path("rows"),
                        new TypeReference<
                                List<Map<String, Object>>>() { });
            } catch (RuntimeException e) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Dữ liệu mẫu phải là danh sách dòng");
            }
        } else if (sampleAction) {
            sampleRows = List.of();
        }
        ReportRenderService.RenderResult result = storedKey
                ? service.renderStored(
                        identity.effectiveTenant(),
                        identity.userId(), identity.groups(),
                        reportKey, parameters, format, action)
                : service.render(
                        identity.effectiveTenant(),
                        identity.userId(), identity.groups(),
                        definition, parameters, format, action,
                        sample, sampleRows, reportKey);
        String fileName = sanitizeFileName(storedKey ? reportKey
                : String.valueOf(definition.getOrDefault("key",
                        "bao-cao")))
                + "." + format.extension();
        MediaType mediaType = switch (format) {
            case PDF -> MediaType.APPLICATION_PDF;
            case XLSX -> MediaType.parseMediaType(
                    "application/vnd.openxmlformats-officedocument"
                            + ".spreadsheetml.sheet");
            case DOCX -> MediaType.parseMediaType(
                    "application/vnd.openxmlformats-officedocument"
                            + ".wordprocessingml.document");
            case HTML -> MediaType.parseMediaType(
                    "text/html;charset=UTF-8");
            case CSV -> MediaType.parseMediaType(
                    "text/csv;charset=UTF-8");
            case PNG -> MediaType.IMAGE_PNG;
            case RTF -> MediaType.parseMediaType(
                    "application/rtf");
            case TEXT -> MediaType.parseMediaType(
                    "text/plain;charset=UTF-8");
            case ODT -> MediaType.parseMediaType(
                    "application/vnd.oasis.opendocument.text");
            case PPTX -> MediaType.parseMediaType(
                    "application/vnd.openxmlformats-officedocument"
                            + ".presentationml.presentation");
        };
        ResponseEntity.BodyBuilder response = ResponseEntity.ok()
                .contentType(mediaType)
                .cacheControl(CacheControl.noStore())
                .header("X-Report-Rows",
                        String.valueOf(result.rowCount()))
                .header("X-Report-Total",
                        String.valueOf(result.totalCount()))
                .header("X-Report-Truncated",
                        String.valueOf(result.truncated()))
                .header("X-Report-Sample",
                        String.valueOf(result.sample()))
                .header("X-Report-Mode", result.mode())
                .header("X-Report-Version",
                        String.valueOf(result.version()))
                .header("X-Report-Hash", result.contentHash());
        if (attachment) {
            response.header(HttpHeaders.CONTENT_DISPOSITION,
                    ContentDisposition.attachment()
                            .filename(fileName).build().toString());
        } else if ("print".equals(action) || result.sample()) {
            response.header(HttpHeaders.CONTENT_DISPOSITION,
                    ContentDisposition.inline()
                            .filename(fileName).build().toString());
        }
        return response.body(result.bytes());
    }

    private HeaderAccessService.Identity identity(
            String user, String tenant, String groups) {
        var identity = access.identity(user, tenant, groups);
        if (identity.userId() == null
                || identity.userId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Cần đăng nhập để xem báo cáo");
        }
        return identity;
    }

    private JsonNode parseBody(byte[] rawBody) {
        if (rawBody == null || rawBody.length == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Thiếu nội dung yêu cầu");
        }
        if (rawBody.length > MAX_BODY_BYTES) {
            throw new ResponseStatusException(
                    HttpStatus.CONTENT_TOO_LARGE,
                    "Nội dung yêu cầu vượt giới hạn 2MB");
        }
        try {
            JsonNode body = objectMapper.readTree(rawBody);
            if (body == null || !body.isObject()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Nội dung yêu cầu không hợp lệ");
            }
            return body;
        } catch (ResponseStatusException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Nội dung yêu cầu không hợp lệ");
        }
    }

    private Map<String, Object> definition(JsonNode body) {
        JsonNode definition = body.path("definition");
        if (!definition.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Thiếu định nghĩa báo cáo");
        }
        try {
            byte[] bytes = objectMapper.writeValueAsBytes(definition);
            if (bytes.length > MAX_DEFINITION_BYTES) {
                throw new ResponseStatusException(
                        HttpStatus.CONTENT_TOO_LARGE,
                        "Định nghĩa báo cáo vượt giới hạn 256KB");
            }
        } catch (ResponseStatusException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Định nghĩa báo cáo không hợp lệ");
        }
        return objectMapper.convertValue(definition,
                new TypeReference<Map<String, Object>>() { });
    }

    private record BodyBinding(String reportKey,
            Map<String, Object> definition, boolean storedKey) {
    }

    /**
     * The canonical key of a render body is the server-side reportKey;
     * reportKey alone means the published definition, and pairing it with an
     * inline definition that names another key has no honest meaning.
     */
    private BodyBinding bindKeys(JsonNode body) {
        boolean hasDefinition = body.path("definition").isObject();
        boolean hasReportKey = body.path("reportKey").isTextual()
                && !body.path("reportKey").asText().isBlank();
        boolean storedKey = !hasDefinition && hasReportKey;
        String reportKey = hasReportKey
                ? body.path("reportKey").asText().trim() : null;
        if (reportKey != null && reportKey.length() > 128) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "reportKey quá dài");
        }
        Map<String, Object> definition = storedKey ? null
                : definition(body);
        if (hasReportKey && definition != null) {
            Object innerKey = definition.get("key");
            String claimed = innerKey == null ? null
                    : String.valueOf(innerKey).trim();
            if (claimed != null && !claimed.isEmpty()
                    && !claimed.equals(reportKey)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "reportKey không khớp khoá định nghĩa");
            }
        }
        return new BodyBinding(reportKey, definition, storedKey);
    }

    /** Ten file an toan: chi chu/so/._-, khong path traversal. */
    static String sanitizeFileName(String key) {
        String cleaned = key == null ? ""
                : key.replaceAll("[^A-Za-z0-9._-]", "-")
                        .replaceAll("^[.-]+", "")
                        .replaceAll("[.-]+$", "");
        if (cleaned.isBlank()) {
            cleaned = "bao-cao";
        }
        return cleaned.length() > 80
                ? cleaned.substring(0, 80) : cleaned;
    }

    @ExceptionHandler(ReportRenderService.RenderRefused.class)
    public ResponseEntity<Map<String, String>> refused(
            ReportRenderService.RenderRefused refused) {
        return ResponseEntity.status(refused.status())
                .cacheControl(CacheControl.noStore())
                .body(Map.of("errorCode", "REPORT_REFUSED",
                        "message", refused.getMessage()));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> status(
            ResponseStatusException exception) {
        String message = exception.getReason() == null
                ? "Yêu cầu không hợp lệ" : exception.getReason();
        return ResponseEntity.status(exception.getStatusCode())
                .cacheControl(CacheControl.noStore())
                .body(Map.of("errorCode", "REPORT_REFUSED",
                        "message", message));
    }
}
