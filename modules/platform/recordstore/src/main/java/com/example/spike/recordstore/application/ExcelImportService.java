package com.example.spike.recordstore.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.ExcelErrorCodes;
import com.example.spike.recordstore.api.ExcelImportPreview;
import com.example.spike.recordstore.api.ExcelImportResult;
import com.example.spike.recordstore.api.ExcelJobView;
import com.example.spike.recordstore.api.ExcelRowError;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.recordstore.domain.DataNormalizer;
import com.example.spike.recordstore.domain.FieldTypes;
import com.example.spike.recordstore.infrastructure.JdbcExcelJobRepository.ExcelJobRow;
import com.example.spike.recordstore.infrastructure.PoiWorkbookReader;
import com.example.spike.recordstore.infrastructure.PoiWorkbookReader.ExcelCell;
import com.example.spike.recordstore.infrastructure.PoiWorkbookReader.ExcelSheet;

/**
 * Nhập Excel preview→confirm (gd6-design §3.3): preview kiểm toàn
 * bộ file không ghi, confirm ghi mỗi dòng một lệnh canonical qua
 * {@link RecordStore} (cổng CREATE/UPDATE, predicate hàng, trường
 * cấm, reference, unique kiểm như API). Dòng tốt vào đủ, dòng lỗi
 * không vào, báo cáo theo dòng/cột tiếng Việt. Chạy lại cùng
 * preview không nhân đôi: clientId xác định theo preview + trang
 * + dòng + hash nội dung dòng, store replay kết quả cũ.
 *
 * <p>Chính sách lô dòng con (tuyên bố trên màn hình): cha vào
 * được thì vào, dòng con lỗi báo riêng, không xoá cha đã vào.
 */
final class ExcelImportService {

    private static final Logger LOG = LoggerFactory
            .getLogger(ExcelImportService.class);
    private static final Set<String> IGNORED_SHEETS = Set.of(
            "hướng dẫn", "guide", "thông tin", "info");
    private static final DateTimeFormatter VN_DATE =
            DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final ExcelSupport support;
    private final RecordStore store;

    ExcelImportService(ExcelSupport support, RecordStore store) {
        this.support = support;
        this.store = store;
    }

    ExcelImportPreview preview(ActorContext actor, String typeKey,
                               String mode, String fileName,
                               byte[] content) {
        ParsedImport parsed = parseAndValidate(actor, typeKey, mode,
                fileName, content, true);
        UUID previewId = UUID.randomUUID();
        Instant now = Instant.now();
        String hash = ExcelSupport.sha256(content);
        ExcelJobRow job = new ExcelJobRow(previewId, actor.tenantId(),
                typeKey, ExcelJobView.KIND_IMPORT_PREVIEW,
                ExcelJobView.DONE, actor.userId(),
                List.copyOf(actor.groups()), "vi", mode,
                parsed.columns(), null, null, fileName, hash, content,
                0, parsed.totalRows(), parsed.errorRows(), false,
                parsed.policyVersion(), null, null, now, now,
                now.plus(ExcelLimits.PREVIEW_TTL_HOURS,
                        ChronoUnit.HOURS));
        support.repository().insert(job);
        LOG.info("audit excel-import-preview tenant={} actor={}"
                        + " type={} mode={} rows={} valid={} errors={}"
                        + " policyVersion={}",
                actor.tenantId(), actor.userId(), typeKey, mode,
                parsed.totalRows(), parsed.validRows(),
                parsed.errorRows(), parsed.policyVersion());
        return new ExcelImportPreview(previewId, typeKey, mode, hash,
                parsed.columns(), parsed.totalRows(),
                parsed.validRows(), parsed.errorRows(),
                parsed.childRows(), parsed.childErrorRows(),
                capErrors(parsed.errors()),
                parsed.errors().size() > ExcelLimits.MAX_REPORTED_ERRORS,
                job.expiresAt());
    }

    ExcelImportResult confirm(ActorContext actor, String typeKey,
                              UUID previewId, String fileHash) {
        ExcelJobRow job = support.repository()
                .find(actor.tenantId(), previewId)
                .orElseThrow(ExcelSupport::notFoundJob);
        if (!job.typeKey().equals(typeKey)
                || !ExcelJobView.KIND_IMPORT_PREVIEW.equals(job.kind())
                || (!job.actorId().equals(actor.userId())
                        && !ExcelSupport.isAdmin(actor))) {
            throw ExcelSupport.notFoundJob();
        }
        if (job.expiresAt() != null
                && job.expiresAt().isBefore(Instant.now())) {
            support.repository().clearExpiredFile(actor.tenantId(),
                    previewId);
            throw new RecordStoreException(
                    ExcelErrorCodes.PREVIEW_EXPIRED,
                    "Bản kiểm tra nhập đã hết hạn, tải file kiểm lại");
        }
        if (fileHash != null && !fileHash.isBlank()
                && !fileHash.equals(job.fileHash())) {
            throw new RecordStoreException(
                    ExcelErrorCodes.HASH_MISMATCH,
                    "File đã thay đổi sau khi kiểm tra, kiểm lại"
                            + " trước khi nhập");
        }
        if (job.fileBytes() == null
                || !ExcelSupport.sha256(job.fileBytes())
                        .equals(job.fileHash())) {
            throw new RecordStoreException(
                    ExcelErrorCodes.HASH_MISMATCH,
                    "File đã kiểm tra không còn nguyên vẹn, kiểm lại"
                            + " trước khi nhập");
        }
        String mode = job.mode() == null
                ? ExcelImportPreview.MODE_CREATE : job.mode();
        // Confirm không kiểm trùng DB ở preview nữa: dòng đã tạo
        // ở lần confirm trước phải replay idempotent, không thành
        // lỗi trùng; trùng mới phát sinh sau preview do store
        // báo theo dòng khi ghi.
        ParsedImport parsed = parseAndValidate(actor, typeKey, mode,
                job.fileName(), job.fileBytes(), false);
        ActorContext importActor = new ActorContext(actor.tenantId(),
                actor.userId(), actor.groups(),
                ActorContext.Source.IMPORT);
        List<ExcelRowError> errors = new ArrayList<>(parsed.errors());
        int created = 0;
        int updated = 0;
        int replayed = 0;
        int errorRows = parsed.errorRows();
        Map<String, UUID> parentIds = new HashMap<>();
        for (ParsedRow row : parsed.rows()) {
            if (!row.errors().isEmpty()) {
                continue;
            }
            try {
                if (ExcelImportPreview.MODE_UPDATE.equals(mode)) {
                    RecordView existing = store.findByBusinessKey(
                            importActor, typeKey, row.businessKey())
                            .orElseThrow(() -> new RecordStoreException(
                                    ErrorCodes.NOT_FOUND,
                                    "Không tìm thấy bản ghi theo khoá"
                                            + " nghiệp vụ, hoặc bản ghi"
                                            + " ngoài phạm vi của bạn"));
                    Map<String, Object> data = new LinkedHashMap<>(
                            existing.data());
                    data.putAll(row.data());
                    RecordView view = store.update(importActor,
                            new RecordCommands.UpdateRecordCommand(
                                    existing.id(),
                                    existing.rowVersion(), data));
                    updated++;
                    if (row.businessKey() != null) {
                        parentIds.put(row.businessKey(), view.id());
                    }
                } else {
                    UUID clientId = ExcelSupport.importClientId(
                            previewId, row.sheet(), row.rowNumber(),
                            rowHash(row));
                    RecordCommands.CreateOutcome outcome = store
                            .createOutcome(importActor,
                                    new RecordCommands
                                            .CreateRecordCommand(
                                                    typeKey, clientId,
                                                    null,
                                                    row.businessKey(),
                                                    row.externalId(),
                                                    row.data()));
                    if (outcome.replayed()) {
                        replayed++;
                    } else {
                        created++;
                    }
                    if (row.businessKey() != null) {
                        parentIds.put(row.businessKey(),
                                outcome.view().id());
                    }
                }
            } catch (RecordStoreException e) {
                errorRows++;
                errors.add(new ExcelRowError(row.sheet(),
                        row.rowNumber(), "", e.getMessage()));
            }
        }
        int childCreated = 0;
        int childErrorRows = parsed.childErrorRows();
        for (ParsedChildRow child : parsed.childRowsList()) {
            if (!child.errors().isEmpty()) {
                continue;
            }
            try {
                UUID parentId = parentIds.get(
                        child.parentBusinessKey());
                if (parentId == null) {
                    parentId = store.findByBusinessKey(importActor,
                            typeKey, child.parentBusinessKey())
                            .map(RecordView::id)
                            .orElseThrow(() -> new RecordStoreException(
                                    ErrorCodes.NOT_FOUND,
                                    "Không tìm thấy dòng cha theo khoá"
                                            + " nghiệp vụ, hoặc dòng cha"
                                            + " ngoài phạm vi của bạn"));
                }
                UUID clientId = ExcelSupport.importClientId(previewId,
                        child.sheet(), child.rowNumber(),
                        rowHash(child.row()));
                RecordCommands.CreateOutcome outcome = store
                        .createOutcome(importActor,
                                new RecordCommands.CreateRecordCommand(
                                        child.childTypeKey(), clientId,
                                        parentId, child.businessKey(),
                                        null, child.data()));
                if (outcome.replayed()) {
                    replayed++;
                } else {
                    childCreated++;
                }
            } catch (RecordStoreException e) {
                childErrorRows++;
                errors.add(new ExcelRowError(child.sheet(),
                        child.rowNumber(), "", e.getMessage()));
            }
        }
        ExcelJobRow confirmed = new ExcelJobRow(job.id(),
                job.tenantId(), job.typeKey(), job.kind(),
                ExcelJobView.CONFIRMED, job.actorId(),
                job.actorGroups(), job.locale(), job.mode(),
                job.columns(), job.filterJson(),
                job.filterDescription(), job.fileName(), job.fileHash(),
                job.fileBytes(), job.exportLimit(),
                parsed.totalRows(), errorRows, false,
                parsed.policyVersion(), null, job.resultJson(),
                job.createdAt(), Instant.now(), job.expiresAt());
        support.repository().update(confirmed);
        LOG.info("audit excel-import-confirm tenant={} actor={}"
                        + " type={} mode={} created={} updated={}"
                        + " replayed={} errors={} childCreated={}"
                        + " childErrors={} policyVersion={}",
                actor.tenantId(), actor.userId(), typeKey, mode,
                created, updated, replayed, errorRows, childCreated,
                childErrorRows, parsed.policyVersion());
        return new ExcelImportResult(previewId, typeKey, mode,
                parsed.totalRows(), created, updated, replayed,
                errorRows, childCreated, childErrorRows,
                capErrors(errors),
                errors.size() > ExcelLimits.MAX_REPORTED_ERRORS);
    }

    // ---- Kiểm file (preview + confirm dùng chung) ----

    private record ParsedRow(String sheet, int rowNumber,
                             String businessKey, String externalId,
                             Map<String, Object> data,
                             List<ExcelRowError> errors) {
    }

    private record ParsedChildRow(String sheet, int rowNumber,
                                  String childTypeKey,
                                  String parentBusinessKey,
                                  String businessKey,
                                  Map<String, Object> data,
                                  List<ExcelRowError> errors,
                                  ParsedRow row) {
    }

    private record ParsedImport(List<String> columns, int totalRows,
                                int validRows, int errorRows,
                                int childRows, int childErrorRows,
                                List<ExcelRowError> errors,
                                List<ParsedRow> rows,
                                List<ParsedChildRow> childRowsList,
                                long policyVersion) {
    }

    private ParsedImport parseAndValidate(ActorContext actor,
                                          String typeKey, String mode,
                                          String fileName,
                                          byte[] content,
                                          boolean checkExisting) {
        if (content == null || content.length == 0) {
            throw new RecordStoreException(
                    ExcelErrorCodes.INVALID_FILE,
                    "File trống, không đọc được");
        }
        if (content.length > ExcelLimits.MAX_IMPORT_BYTES) {
            throw ExcelSupport.tooLarge("File quá "
                    + (ExcelLimits.MAX_IMPORT_BYTES / (1024 * 1024))
                    + "MB, chia nhỏ file rồi nhập lại");
        }
        if (fileName != null && !fileName.isBlank()
                && !fileName.toLowerCase(Locale.ROOT)
                        .endsWith(".xlsx")) {
            throw new RecordStoreException(
                    ExcelErrorCodes.INVALID_FILE,
                    "Chỉ nhận file Excel .xlsx");
        }
        ExcelSupport.TypeContext context = support.typeContext(actor,
                typeKey);
        CompiledAccess access = support.authorize(actor,
                context.definition(),
                ExcelImportPreview.MODE_UPDATE.equals(mode)
                        ? Operation.UPDATE : Operation.CREATE);
        List<ExcelSheet> sheets = PoiWorkbookReader.read(content,
                ExcelLimits.MAX_SHEETS,
                ExcelLimits.MAX_IMPORT_ROWS + 1,
                ExcelLimits.MAX_COLUMNS);
        Map<String, FieldDef> childFields = new LinkedHashMap<>();
        for (FieldDef field : context.definition().safeFields()) {
            if (field.effectiveKind() == FieldKind.CHILD_COLLECTION
                    && field.child() != null) {
                childFields.put(field.name(), field);
            }
        }
        ExcelSheet dataSheet = null;
        List<ExcelSheet> childSheets = new ArrayList<>();
        List<ExcelRowError> errors = new ArrayList<>();
        for (ExcelSheet sheet : sheets) {
            String name = sheet.name() == null ? ""
                    : sheet.name().trim();
            if (IGNORED_SHEETS.contains(
                    name.toLowerCase(Locale.ROOT))) {
                continue;
            }
            if (childFields.containsKey(name)) {
                childSheets.add(sheet);
            } else if (dataSheet == null) {
                dataSheet = sheet;
            } else if (sheet.rows().size() > 1) {
                errors.add(new ExcelRowError(name, 1, "",
                        "Trang tính không nhận diện được, bỏ qua trang"
                                + " này"));
            }
        }
        if (dataSheet == null || dataSheet.rows().isEmpty()) {
            throw new RecordStoreException(
                    ExcelErrorCodes.INVALID_FILE,
                    "File không có trang dữ liệu");
        }
        SheetParse parent = parseSheet(actor, context, access,
                dataSheet, mode, false);
        errors.addAll(parent.errors());
        if (parent.headerErrors().isEmpty()) {
            checkUniqueDuplicates(actor, context.definition(),
                    typeKey, mode, parent, errors, checkExisting);
        }
        List<ParsedRow> rows = parent.rows();
        int errorRows = (int) rows.stream()
                .filter(row -> !row.errors().isEmpty()).count();
        if (!parent.headerErrors().isEmpty()) {
            errorRows = rows.size();
        }
        List<ParsedChildRow> childRows = new ArrayList<>();
        for (ExcelSheet childSheet : childSheets) {
            FieldDef childField = childFields.get(
                    childSheet.name().trim());
            ExcelSupport.TypeContext childContext = support
                    .typeContext(actor,
                            childField.child().childTypeKey());
            CompiledAccess childAccess;
            try {
                childAccess = support.authorize(actor,
                        childContext.definition(), Operation.CREATE);
            } catch (RecordStoreException e) {
                errors.add(new ExcelRowError(childSheet.name(), 1, "",
                        "Không có quyền nhập dòng con của trang này"));
                continue;
            }
            SheetParse parsedChild = parseSheet(actor, childContext,
                    childAccess, childSheet,
                    ExcelImportPreview.MODE_CREATE, true);
            errors.addAll(parsedChild.errors());
            if (parsedChild.headerErrors().isEmpty()) {
                checkUniqueDuplicates(actor,
                        childContext.definition(),
                        childField.child().childTypeKey(),
                        ExcelImportPreview.MODE_CREATE, parsedChild,
                        errors, checkExisting);
            }
            for (ParsedRow row : parsedChild.rows()) {
                childRows.add(new ParsedChildRow(childSheet.name(),
                        row.rowNumber(),
                        childField.child().childTypeKey(),
                        row.data().get("parentBusinessKey") == null
                                ? null
                                : String.valueOf(row.data()
                                        .remove("parentBusinessKey")),
                        row.businessKey(), row.data(), row.errors(),
                        row));
            }
        }
        int childErrorRows = (int) childRows.stream()
                .filter(row -> !row.errors().isEmpty()).count();
        int validRows = parent.headerErrors().isEmpty()
                ? rows.size() - errorRows : 0;
        return new ParsedImport(parent.columns(), rows.size(),
                validRows, errorRows, childRows.size(),
                childErrorRows, errors, rows, childRows,
                access.policyVersion());
    }

    private record SheetParse(List<String> columns,
                              List<ParsedRow> rows,
                              List<ExcelRowError> errors,
                              List<ExcelRowError> headerErrors,
                              Map<String, String> fieldHeaders) {
    }

    private record ColumnMapping(int index, String header,
                                 FieldDef field, String systemKey) {
    }

    private SheetParse parseSheet(ActorContext actor,
                                  ExcelSupport.TypeContext context,
                                  CompiledAccess access,
                                  ExcelSheet sheet, String mode,
                                  boolean childSheet) {
        List<ExcelRowError> errors = new ArrayList<>();
        List<ExcelRowError> headerErrors = new ArrayList<>();
        List<ExcelCell> header = sheet.rows().get(0);
        List<ColumnMapping> mappings = new ArrayList<>();
        Set<String> seenFields = new HashSet<>();
        List<String> columns = new ArrayList<>();
        for (int i = 0; i < header.size(); i++) {
            String text = header.get(i).text();
            if (text.isBlank()) {
                continue;
            }
            columns.add(text);
            ColumnMapping mapping = resolveColumn(context, access,
                    sheet.name(), text, i, childSheet, headerErrors);
            if (mapping == null) {
                continue;
            }
            String key = mapping.field() != null
                    ? mapping.field().name() : mapping.systemKey();
            if (!seenFields.add(key)) {
                headerErrors.add(new ExcelRowError(sheet.name(), 1,
                        text, "Cột bị trùng trong file"));
                continue;
            }
            mappings.add(mapping);
        }
        // Trường bắt buộc ghi được mà thiếu cột và không có mặc định:
        // mọi dòng đều lỗi, báo ở tiêu đề thay vì từng dòng.
        for (FieldDef field : support.writableFields(context, access)) {
            if (field.required() && !field.hasDefault()
                    && ExcelImportPreview.MODE_CREATE.equals(mode)
                    && !seenFields.contains(field.name())) {
                headerErrors.add(new ExcelRowError(sheet.name(), 1,
                        ExcelSupport.label(field, "vi"),
                        "Thiếu cột bắt buộc trong file"));
            }
        }
        // Trường bắt buộc ngoài quyền ghi: không nêu tên trường ẩn.
        for (FieldDef field : context.definition().safeFields()) {
            if (field.required() && !field.systemMaintained()
                    && !field.hasDefault()
                    && field.effectiveKind() != FieldKind.CHILD_COLLECTION
                    && field.effectiveKind() != FieldKind.RELATION
                    && !support.isWritable(context, access, field)
                    && ExcelImportPreview.MODE_CREATE.equals(mode)) {
                headerErrors.add(new ExcelRowError(sheet.name(), 1, "",
                        "Loại bản ghi có trường bắt buộc ngoài quyền"
                                + " ghi của bạn, không nhập được"));
                break;
            }
        }
        if (ExcelImportPreview.MODE_UPDATE.equals(mode)
                && !seenFields.contains("businessKey")) {
            headerErrors.add(new ExcelRowError(sheet.name(), 1,
                    "businessKey",
                    "Chế độ cập nhật cần cột khoá nghiệp vụ"));
        }
        if (childSheet && !seenFields.contains("parentBusinessKey")) {
            headerErrors.add(new ExcelRowError(sheet.name(), 1,
                    "parentBusinessKey",
                    "Trang dòng con cần cột khoá nghiệp vụ của cha"));
        }
        errors.addAll(headerErrors);
        List<ParsedRow> rows = new ArrayList<>();
        Set<String> seenBusinessKeys = new HashSet<>();
        for (int r = 1; r < sheet.rows().size(); r++) {
            List<ExcelCell> cells = sheet.rows().get(r);
            if (cells.stream().allMatch(ExcelCell::blank)) {
                continue;
            }
            int rowNumber = r + 1;
            List<ExcelRowError> rowErrors = new ArrayList<>();
            Map<String, Object> data = new LinkedHashMap<>();
            String businessKey = null;
            String externalId = null;
            for (ColumnMapping mapping : mappings) {
                ExcelCell cell = mapping.index() < cells.size()
                        ? cells.get(mapping.index())
                        : new ExcelCell(null, false);
                if (cell.formula()) {
                    rowErrors.add(new ExcelRowError(sheet.name(),
                            rowNumber, mapping.header(),
                            "Ô chứa công thức, chỉ nhận giá trị"));
                    continue;
                }
                if (mapping.systemKey() != null) {
                    String value = cell.blank() ? null : cell.text();
                    switch (mapping.systemKey()) {
                        case "businessKey" -> businessKey = value;
                        case "externalId" -> externalId = value;
                        case "parentBusinessKey" -> {
                            if (value == null) {
                                rowErrors.add(new ExcelRowError(
                                        sheet.name(), rowNumber,
                                        mapping.header(),
                                        "Thiếu khoá nghiệp vụ của cha"));
                            } else {
                                data.put("parentBusinessKey", value);
                            }
                        }
                        default -> {
                            // Cột hệ thống bỏ qua khi nhập lại file xuất.
                        }
                    }
                    continue;
                }
                FieldDef field = mapping.field();
                try {
                    Object value = coerce(actor, field, cell);
                    if (value == null) {
                        if (field.required() && !field.hasDefault()
                                && ExcelImportPreview.MODE_CREATE
                                        .equals(mode)) {
                            rowErrors.add(new ExcelRowError(sheet.name(),
                                    rowNumber, mapping.header(),
                                    "Thiếu giá trị bắt buộc"));
                        }
                    } else {
                        data.put(field.name(), value);
                    }
                } catch (RecordStoreException e) {
                    rowErrors.add(new ExcelRowError(sheet.name(),
                            rowNumber, mapping.header(),
                            e.getMessage()));
                }
            }
            if (ExcelImportPreview.MODE_UPDATE.equals(mode)
                    && (businessKey == null || businessKey.isBlank())) {
                rowErrors.add(new ExcelRowError(sheet.name(), rowNumber,
                        "businessKey",
                        "Thiếu khoá nghiệp vụ để cập nhật"));
            }
            if (businessKey != null && !businessKey.isBlank()
                    && !seenBusinessKeys.add(businessKey)) {
                rowErrors.add(new ExcelRowError(sheet.name(), rowNumber,
                        "businessKey",
                        "Khoá nghiệp vụ bị trùng trong file"));
            }
            errors.addAll(rowErrors);
            rows.add(new ParsedRow(sheet.name(), rowNumber,
                    blankToNull(businessKey), blankToNull(externalId),
                    data, rowErrors));
        }
        Map<String, String> fieldHeaders = new LinkedHashMap<>();
        for (ColumnMapping mapping : mappings) {
            fieldHeaders.put(mapping.field() != null
                    ? mapping.field().name() : mapping.systemKey(),
                    mapping.header());
        }
        return new SheetParse(columns, rows, errors, headerErrors,
                fieldHeaders);
    }

    /**
     * Kiểm trùng giá trị duy nhất ở preview (finding CRM
     * 2026-12-24: preview báo hợp lệ, confirm mới lỗi trùng mã):
     * trùng trong file luôn kiểm, trùng với bản ghi đã có chỉ
     * kiểm ở preview ({@code checkExisting}) — confirm dựa vào
     * store khi ghi để giữ replay idempotent. Chỉ xét dòng chưa
     * lỗi khác: dòng lỗi không vào nên không chiếm giá trị.
     * Lỗi nêu cột/dòng, không echo giá trị (có thể sensitive).
     */
    private void checkUniqueDuplicates(ActorContext actor,
            RecordTypeDefinition definition, String typeKey,
            String mode, SheetParse sheet,
            List<ExcelRowError> errors, boolean checkExisting) {
        boolean update = ExcelImportPreview.MODE_UPDATE.equals(mode);
        record Target(String key, String header, FieldDef field,
                      java.util.function.Function<ParsedRow, Object>
                              value) {
        }
        List<Target> targets = new ArrayList<>();
        for (FieldDef field : definition.safeFields()) {
            if (field.unique()
                    && field.effectiveKind() == FieldKind.SCALAR
                    && sheet.fieldHeaders()
                            .containsKey(field.name())) {
                targets.add(new Target(field.name(),
                        sheet.fieldHeaders().get(field.name()), field,
                        row -> row.data().get(field.name())));
            }
        }
        if (!update) {
            // Cập nhật khớp theo businessKey nên đã tồn tại là
            // đúng; externalId không đổi ở chế độ cập nhật.
            targets.add(new Target("businessKey", "businessKey",
                    null, ParsedRow::businessKey));
            targets.add(new Target("externalId", "externalId",
                    null, ParsedRow::externalId));
        }
        List<String> excludeBusinessKeys = update
                ? sheet.rows().stream()
                        .map(ParsedRow::businessKey)
                        .filter(k -> k != null && !k.isBlank())
                        .toList()
                : List.of();
        for (Target target : targets) {
            Map<Object, Integer> seen = new HashMap<>();
            for (ParsedRow row : sheet.rows()) {
                if (!row.errors().isEmpty()) {
                    continue;
                }
                Object value = target.value().apply(row);
                if (value == null || (value instanceof String text
                        && text.isBlank())) {
                    continue;
                }
                Integer first = seen.putIfAbsent(
                        uniqueKey(target.field(), value),
                        row.rowNumber());
                if (first != null) {
                    addRowError(row, errors, target.header(),
                            "Giá trị duy nhất bị trùng trong file"
                                    + " (đã có ở dòng " + first
                                    + ")");
                }
            }
            if (!checkExisting) {
                continue;
            }
            List<ParsedRow> candidates = sheet.rows().stream()
                    .filter(row -> row.errors().isEmpty())
                    .filter(row -> {
                        Object value = target.value().apply(row);
                        return value != null
                                && !(value instanceof String text
                                        && text.isBlank());
                    })
                    .toList();
            if (candidates.isEmpty()) {
                continue;
            }
            Set<Object> existing = store.existingUniqueValues(
                    actor, typeKey, target.key(),
                    candidates.stream()
                            .map(row -> target.value().apply(row))
                            .distinct().toList(),
                    excludeBusinessKeys);
            if (existing.isEmpty()) {
                continue;
            }
            Set<Object> existingKeys = new HashSet<>();
            for (Object value : existing) {
                existingKeys.add(
                        uniqueKey(target.field(), value));
            }
            for (ParsedRow row : candidates) {
                if (existingKeys.contains(uniqueKey(target.field(),
                        target.value().apply(row)))) {
                    addRowError(row, errors, target.header(),
                            "businessKey".equals(target.key())
                                    ? "Khoá nghiệp vụ đã tồn tại,"
                                            + " trùng bản ghi đã có"
                                    : "Giá trị duy nhất đã tồn tại,"
                                            + " trùng bản ghi đã có");
                }
            }
        }
    }

    private static void addRowError(ParsedRow row,
            List<ExcelRowError> errors, String column,
            String message) {
        ExcelRowError error = new ExcelRowError(row.sheet(),
                row.rowNumber(), column, message);
        row.errors().add(error);
        errors.add(error);
    }

    /** Khoá so trùng: số bỏ scale thừa như numeric DB. */
    private static Object uniqueKey(FieldDef field, Object value) {
        if (field != null && FieldTypes.storageKind(field)
                == FieldTypes.StorageKind.NUMERIC) {
            try {
                return new BigDecimal(String.valueOf(value).trim())
                        .stripTrailingZeros();
            } catch (NumberFormatException ignored) {
                // Giá trị đã qua coerce; rơi xuống so chuỗi.
            }
        }
        return value instanceof String text ? text.trim()
                : String.valueOf(value);
    }

    private ColumnMapping resolveColumn(
            ExcelSupport.TypeContext context, CompiledAccess access,
            String sheetName, String header, int index,
            boolean childSheet, List<ExcelRowError> headerErrors) {
        if (ExcelSupport.SYSTEM_IMPORT_COLUMNS.contains(header)
                || (childSheet && header.equals("parentBusinessKey"))) {
            return new ColumnMapping(index, header, null, header);
        }
        if (ExcelSupport.IGNORED_IMPORT_COLUMNS.contains(header)) {
            return new ColumnMapping(index, header, null,
                    "ignored:" + header);
        }
        FieldDef field = context.definition().field(header);
        if (field == null) {
            field = fieldByLabel(context.definition(), header);
        }
        if (field == null) {
            headerErrors.add(new ExcelRowError(sheetName, 1, header,
                    "Cột không có trong định nghĩa loại bản ghi"));
            return null;
        }
        if (!support.isWritable(context, access, field)) {
            headerErrors.add(new ExcelRowError(sheetName, 1, header,
                    "Cột không thuộc quyền ghi của bạn"));
            return null;
        }
        return new ColumnMapping(index, header, field, null);
    }

    private FieldDef fieldByLabel(RecordTypeDefinition definition,
                                  String header) {
        FieldDef found = null;
        for (FieldDef field : definition.safeFields()) {
            for (String label : field.safeLabels().values()) {
                if (header.equals(label)) {
                    if (found != null && found != field) {
                        return null;
                    }
                    found = field;
                }
            }
        }
        return found;
    }

    /** Ép kiểu một ô theo trường; lỗi nêu trường, không nêu giá trị ẩn. */
    private Object coerce(ActorContext actor, FieldDef field,
                          ExcelCell cell) {
        if (cell.blank()) {
            return null;
        }
        Object raw = cell.value();
        Object value = switch (FieldTypes.storageKind(field)) {
            case NUMERIC -> numericText(field, raw);
            case BOOLEAN -> booleanValue(field, raw);
            case DATE -> dateText(field, raw);
            case TIMESTAMP -> timestampText(field, raw);
            case TEXT, OTHER -> textValue(field, raw);
        };
        if (field.effectiveKind() == FieldKind.REFERENCE
                && value instanceof String text) {
            value = resolveReference(actor, field, text);
        }
        Object normalized = DataNormalizer.normalizeValue(field, value);
        checkConstraints(field, normalized);
        return normalized;
    }

    private String numericText(FieldDef field, Object raw) {
        if (raw instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        String text = String.valueOf(raw).trim().replace(" ", "");
        // Số dạng Việt: 1.234,56 hoặc 1234,56; dạng quốc tế giữ nguyên.
        if (text.contains(",") && text.contains(".")) {
            text = text.replace(".", "").replace(",", ".");
        } else if (text.contains(",")) {
            text = text.replace(",", ".");
        }
        try {
            return new BigDecimal(text).toPlainString();
        } catch (NumberFormatException e) {
            throw validation(field, "cần giá trị số");
        }
    }

    private Boolean booleanValue(FieldDef field, Object raw) {
        if (raw instanceof Boolean bool) {
            return bool;
        }
        String text = String.valueOf(raw).trim()
                .toLowerCase(Locale.ROOT);
        return switch (text) {
            case "true", "1", "yes", "có", "đúng" -> Boolean.TRUE;
            case "false", "0", "no", "không", "sai" -> Boolean.FALSE;
            default -> throw validation(field,
                    "cần đúng/sai (true/false)");
        };
    }

    private String dateText(FieldDef field, Object raw) {
        if (raw instanceof LocalDateTime dateTime) {
            return dateTime.toLocalDate().toString();
        }
        String text = String.valueOf(raw).trim();
        try {
            return LocalDate.parse(text).toString();
        } catch (RuntimeException e) {
            try {
                return LocalDate.parse(text, VN_DATE).toString();
            } catch (RuntimeException e2) {
                throw validation(field,
                        "cần ngày yyyy-mm-dd hoặc dd/mm/yyyy");
            }
        }
    }

    private String timestampText(FieldDef field, Object raw) {
        if (raw instanceof LocalDateTime dateTime) {
            return dateTime.atZone(ZoneId.systemDefault())
                    .toOffsetDateTime().toString();
        }
        String text = String.valueOf(raw).trim();
        try {
            return OffsetDateTime.parse(text).toString();
        } catch (RuntimeException e) {
            try {
                return Instant.parse(text).toString();
            } catch (RuntimeException e2) {
                try {
                    return LocalDateTime.parse(text)
                            .atZone(ZoneId.systemDefault())
                            .toOffsetDateTime().toString();
                } catch (RuntimeException e3) {
                    throw validation(field,
                            "cần ngày giờ ISO có múi giờ");
                }
            }
        }
    }

    private String textValue(FieldDef field, Object raw) {
        if (raw instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        if (raw instanceof LocalDateTime dateTime) {
            return dateTime.toLocalDate().toString();
        }
        return String.valueOf(raw).trim();
    }

    /**
     * Tham chiếu nhận mã bản ghi đích hoặc khoá nghiệp vụ của đích
     * trong phạm vi actor; không tìm thấy = lỗi dòng, không lộ tồn
     * tại ngoài phạm vi.
     */
    private String resolveReference(ActorContext actor, FieldDef field,
                                    String text) {
        String trimmed = text.trim();
        try {
            return UUID.fromString(trimmed).toString();
        } catch (IllegalArgumentException ignored) {
            // Không phải UUID: tra theo khoá nghiệp vụ bên dưới.
        }
        if (field.reference() == null
                || field.reference().targetTypeKey() == null) {
            throw validation(field, "cần mã bản ghi đích");
        }
        return store.findByBusinessKey(actor,
                        field.reference().targetTypeKey(), trimmed)
                .map(view -> view.id().toString())
                .orElseThrow(() -> validation(field,
                        "không tìm thấy bản ghi đích theo khoá"
                                + " nghiệp vụ, hoặc đích ngoài phạm vi"
                                + " của bạn"));
    }

    private void checkConstraints(FieldDef field, Object value) {
        if (value == null) {
            return;
        }
        if (field.pattern() != null && value instanceof String text
                && !Pattern.compile(field.pattern()).matcher(text)
                        .matches()) {
            throw validation(field, "không khớp mẫu quy định");
        }
        if (FieldTypes.storageKind(field)
                == FieldTypes.StorageKind.NUMERIC) {
            BigDecimal number = new BigDecimal(String.valueOf(value));
            if (field.minValue() != null && number.compareTo(
                    new BigDecimal(field.minValue())) < 0) {
                throw validation(field, "phải lớn hơn hoặc bằng "
                        + field.minValue());
            }
            if (field.maxValue() != null && number.compareTo(
                    new BigDecimal(field.maxValue())) > 0) {
                throw validation(field, "phải nhỏ hơn hoặc bằng "
                        + field.maxValue());
            }
        }
    }

    private static RecordStoreException validation(FieldDef field,
                                                   String detail) {
        return new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                "Trường " + field.name() + ": " + detail);
    }

    private static String rowHash(ParsedRow row) {
        StringBuilder seed = new StringBuilder();
        seed.append(row.businessKey()).append('|')
                .append(row.externalId());
        row.data().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> seed.append('|').append(entry.getKey())
                        .append('=').append(entry.getValue()));
        return ExcelSupport.sha256(seed.toString()
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static List<ExcelRowError> capErrors(
            List<ExcelRowError> errors) {
        return errors.size() <= ExcelLimits.MAX_REPORTED_ERRORS
                ? List.copyOf(errors)
                : List.copyOf(errors.subList(0,
                        ExcelLimits.MAX_REPORTED_ERRORS));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
