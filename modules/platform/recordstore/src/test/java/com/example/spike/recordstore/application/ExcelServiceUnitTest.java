package com.example.spike.recordstore.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.example.spike.expression.api.ExpressionSource;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.AggregateQuery;
import com.example.spike.recordstore.api.ChangeLogEntry;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.ExcelErrorCodes;
import com.example.spike.recordstore.api.ExcelExportRequest;
import com.example.spike.recordstore.api.ExcelImportPreview;
import com.example.spike.recordstore.api.ExcelImportResult;
import com.example.spike.recordstore.api.ExcelJobView;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.recordstore.infrastructure.JdbcExcelJobRepository;
import com.example.spike.recordstore.infrastructure.PoiWorkbookReader;

/**
 * Bề mặt Excel qua cổng giả đúng hợp đồng GĐ5: staff không thấy
 * cost (ẩn) và salary (sensitive), EXPORT tách khỏi READ, tải lại
 * kiểm quyền hiện tại, nhập preview→confirm idempotent, lỗi theo
 * dòng/cột, dòng tốt vào đủ.
 */
class ExcelServiceUnitTest {

    private FakeRepository repository;
    private FakeGate gate;
    private FakeStore store;
    private RecordExcelServiceImpl service;

    private final ActorContext staff = new ActorContext("tenant-a",
            "staff-1", Set.of("sales"), ActorContext.Source.API);
    private final ActorContext viewer = new ActorContext("tenant-a",
            "viewer-1", Set.of("viewer"), ActorContext.Source.API);

    @BeforeEach
    void setup() {
        repository = new FakeRepository();
        gate = new FakeGate();
        store = new FakeStore();
        service = new RecordExcelServiceImpl(repository, store, gate);
        repository.rows.add(new JdbcExcelJobRepository.ExportRow(
                UUID.randomUUID(), "active", "A1",
                Map.of("name", "Máy một", "amount", "10.50",
                        "cost", "5", "salary", "5000")));
        repository.rows.add(new JdbcExcelJobRepository.ExportRow(
                UUID.randomUUID(), "active", "A2",
                Map.of("name", "=evil", "amount", "20",
                        "cost", "6", "salary", "6000")));
    }

    @Test
    void templateExcludesHiddenSensitiveAndSystemFields() {
        byte[] template = service.template(staff, "asset", "vi",
                "create");
        List<PoiWorkbookReader.ExcelSheet> sheets = PoiWorkbookReader
                .read(template, 20, 100, 100);
        List<String> headers = sheets.get(0).rows().get(0).stream()
                .map(PoiWorkbookReader.ExcelCell::text).toList();
        assertTrue(headers.contains("Tên"));
        assertTrue(headers.contains("Số tiền"));
        assertFalse(headers.toString().contains("cost"));
        assertFalse(headers.toString().contains("salary"));
        assertFalse(headers.toString().contains("total"));
        assertFalse(headers.toString().contains("rollupSum"));
        String all = sheets.toString();
        assertFalse(all.contains("salary"),
                "nhãn trường sensitive không xuất hiện cả ở hướng dẫn");
    }

    @Test
    void exportMasksHiddenAndSensitiveColumns() {
        ExcelJobView job = service.createExportJob(staff, "asset",
                new ExcelExportRequest(List.of(), null, "vi", 100));
        assertEquals(ExcelJobView.DONE, job.status());
        assertEquals(2, job.rowCount());
        var download = service.download(staff, "asset", job.jobId());
        List<PoiWorkbookReader.ExcelSheet> sheets = PoiWorkbookReader
                .read(download.content(), 20, 100, 100);
        List<String> headers = sheets.get(0).rows().get(0).stream()
                .map(PoiWorkbookReader.ExcelCell::text).toList();
        assertFalse(headers.toString().contains("cost"));
        assertFalse(headers.toString().contains("Lương"));
        String body = sheets.get(0).rows().toString();
        assertFalse(body.contains("5000"));
        assertTrue(body.contains("'=evil"),
                "formula injection bị trung hoà");
    }

    @Test
    void exportRejectsHiddenColumnAndHiddenFilter() {
        RecordStoreException column = assertThrows(
                RecordStoreException.class,
                () -> service.createExportJob(staff, "asset",
                        new ExcelExportRequest(List.of("cost"), null,
                                "vi", 100)));
        assertEquals(ExcelErrorCodes.COLUMN_NOT_ALLOWED,
                column.errorCode());
        assertThrows(RecordStoreException.class,
                () -> service.createExportJob(staff, "asset",
                        new ExcelExportRequest(List.of(),
                                new RecordQuery.FilterNode.Comparison(
                                        "salary",
                                        RecordQuery.FilterOp.GT, "1"),
                                "vi", 100)));
        // Có READ không tự có EXPORT.
        assertThrows(RecordStoreException.class,
                () -> service.createExportJob(viewer, "asset",
                        new ExcelExportRequest(List.of(), null, "vi",
                                100)));
    }

    @Test
    void downloadRechecksPermissionAndPolicyVersion() {
        ExcelJobView job = service.createExportJob(staff, "asset",
                new ExcelExportRequest(List.of(), null, "vi", 100));
        // Thu hồi EXPORT sau khi job xong: link chết.
        gate.exportAllowed = false;
        assertThrows(RecordStoreException.class,
                () -> service.download(staff, "asset", job.jobId()));
        gate.exportAllowed = true;
        // Policy đổi version + dữ liệu đổi: tải sinh lại file mới.
        gate.policyVersion = 8;
        repository.rows.add(new JdbcExcelJobRepository.ExportRow(
                UUID.randomUUID(), "active", "A3",
                Map.of("name", "Máy ba", "amount", "30")));
        var download = service.download(staff, "asset", job.jobId());
        assertEquals(3, download.rows());
        assertEquals(8, download.policyVersion());
        // Actor khác không tải được job của staff.
        assertThrows(RecordStoreException.class,
                () -> service.download(viewer, "asset", job.jobId()));
    }

    @Test
    void importPreviewReportsRowErrorsAndConfirmIsIdempotent()
            throws Exception {
        byte[] file = importFile(new String[][] {
                {"businessKey", "Tên", "Số tiền", "Ngày"},
                {"B1", "Máy một", "1.234,50", "2026-12-24"},
                {"B2", "", "abc", "2026-12-24"},
                {"B3", "Máy ba", "30", "24/12/2026"},
                {"B1", "Trùng khoá", "40", "2026-12-24"},
        });
        ExcelImportPreview preview = service.previewImport(staff,
                "asset", "create", "nhap.xlsx", file);
        assertEquals(4, preview.totalRows());
        assertEquals(2, preview.validRows());
        assertEquals(2, preview.errorRows());
        assertTrue(preview.errors().stream()
                .anyMatch(e -> e.rowNumber() == 3
                        && e.column().equals("Số tiền")));
        assertEquals(0, store.records.size(),
                "preview không ghi gì");

        ExcelImportResult result = service.confirmImport(staff,
                "asset", preview.previewId(), preview.fileHash());
        assertEquals(2, result.createdRows());
        assertEquals(2, result.errorRows());
        assertEquals(2, store.records.size());
        assertEquals("1234.50",
                store.byBusinessKey("B1").data().get("amount"));

        ExcelImportResult again = service.confirmImport(staff,
                "asset", preview.previewId(), preview.fileHash());
        assertEquals(0, again.createdRows());
        assertEquals(2, again.replayedRows());
        assertEquals(2, store.records.size(),
                "chạy lại cùng preview không nhân đôi");

        assertThrows(RecordStoreException.class,
                () -> service.confirmImport(staff, "asset",
                        preview.previewId(), "deadbeef"));
    }

    @Test
    void importRejectsHiddenColumnAndFormulaCell() throws Exception {
        byte[] hiddenColumn = importFile(new String[][] {
                {"Tên", "cost"},
                {"Máy một", "5"},
        });
        ExcelImportPreview preview = service.previewImport(staff,
                "asset", "create", "nhap.xlsx", hiddenColumn);
        assertEquals(0, preview.validRows());
        assertTrue(preview.errors().stream()
                .anyMatch(e -> e.message()
                        .contains("không thuộc quyền ghi")));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            var sheet = workbook.createSheet("Dữ liệu");
            sheet.createRow(0).createCell(0).setCellValue("Tên");
            sheet.createRow(1).createCell(0).setCellFormula("1+1");
            workbook.write(out);
        }
        ExcelImportPreview formula = service.previewImport(staff,
                "asset", "create", "nhap.xlsx", out.toByteArray());
        assertEquals(1, formula.errorRows());
        assertTrue(formula.errors().stream()
                .anyMatch(e -> e.message().contains("công thức")));
    }

    @Test
    void importUpdateModeMatchesBusinessKey() throws Exception {
        store.seed("asset", "B1",
                Map.of("name", "Cũ", "amount", "1"));
        byte[] file = importFile(new String[][] {
                {"businessKey", "Số tiền"},
                {"B1", "99"},
                {"KHONG-CO", "1"},
        });
        ExcelImportPreview preview = service.previewImport(staff,
                "asset", "update", "cap-nhat.xlsx", file);
        assertEquals(2, preview.validRows());
        ExcelImportResult result = service.confirmImport(staff,
                "asset", preview.previewId(), preview.fileHash());
        assertEquals(1, result.updatedRows());
        assertEquals(1, result.errorRows());
        assertEquals("99",
                store.byBusinessKey("B1").data().get("amount"));
        assertEquals("Cũ", store.byBusinessKey("B1").data().get("name"),
                "cập nhật giữ trường không có trong file");
    }

    @Test
    void importPreviewDetectsUniqueDuplicatesInFileAndDb()
            throws Exception {
        // Finding CRM: preview từng báo hợp lệ, confirm mới lỗi
        // trùng mã unique với DB và trùng trong file.
        store.seed("asset", "B0",
                Map.of("name", "Cũ", "code", "KH-001"));
        byte[] file = importFile(new String[][] {
                {"businessKey", "Mã", "Tên"},
                {"B0", "KH-009", "Trùng khoá DB"},
                {"B1", "KH-001", "Trùng mã DB"},
                {"B2", "KH-002", "Mới"},
                {"B3", "KH-002", "Trùng mã trong file"},
                {"B4", "KH-003", "Mới hai"},
        });
        ExcelImportPreview preview = service.previewImport(staff,
                "asset", "create", "nhap.xlsx", file);
        assertEquals(5, preview.totalRows());
        assertEquals(2, preview.validRows());
        assertEquals(3, preview.errorRows());
        assertTrue(preview.errors().stream()
                .anyMatch(e -> e.rowNumber() == 2
                        && e.message().contains("đã tồn tại")));
        assertTrue(preview.errors().stream()
                .anyMatch(e -> e.rowNumber() == 3
                        && e.column().equals("Mã")
                        && e.message().contains("đã tồn tại")));
        assertTrue(preview.errors().stream()
                .anyMatch(e -> e.rowNumber() == 5
                        && e.message().contains("trùng trong file")));
        ExcelImportResult result = service.confirmImport(staff,
                "asset", preview.previewId(), preview.fileHash());
        assertEquals(2, result.createdRows());
        assertEquals(3, result.errorRows(),
                "confirm khớp preview, không lỗi trùng bất ngờ");
    }

    @Test
    void importUpdatePreviewUniqueSelfOkOtherRecordBlocked()
            throws Exception {
        store.seed("asset", "B1",
                Map.of("name", "Một", "code", "KH-001"));
        store.seed("asset", "B2",
                Map.of("name", "Hai", "code", "KH-002"));
        byte[] file = importFile(new String[][] {
                {"businessKey", "Mã", "Số tiền"},
                {"B1", "KH-001", "99"},
                {"B2", "KH-001", "88"},
        });
        ExcelImportPreview preview = service.previewImport(staff,
                "asset", "update", "cap-nhat.xlsx", file);
        assertEquals(1, preview.validRows(),
                "giữ mã của chính bản ghi là hợp lệ");
        assertEquals(1, preview.errorRows());
        assertTrue(preview.errors().stream()
                .anyMatch(e -> e.rowNumber() == 3
                        && (e.message().contains("đã tồn tại")
                                || e.message()
                                        .contains("trùng"))));
    }

    @Test
    void importLimitsEnforced() {
        byte[] big = new byte[ExcelLimits.MAX_IMPORT_BYTES + 1];
        RecordStoreException e = assertThrows(
                RecordStoreException.class,
                () -> service.previewImport(staff, "asset", "create",
                        "lon.xlsx", big));
        assertEquals(ExcelErrorCodes.TOO_LARGE, e.errorCode());
        assertThrows(RecordStoreException.class,
                () -> service.previewImport(staff, "asset", "create",
                        "cu.xls", new byte[] {1, 2, 3}));
    }

    private byte[] importFile(String[][] rows) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            var sheet = workbook.createSheet("Dữ liệu");
            for (int r = 0; r < rows.length; r++) {
                var row = sheet.createRow(r);
                for (int c = 0; c < rows[r].length; c++) {
                    row.createCell(c).setCellValue(rows[r][c]);
                }
            }
            workbook.write(out);
        }
        return out.toByteArray();
    }

    static RecordTypeDefinition assetDefinition() {
        List<FieldDef> fields = List.of(
                field("name", "text", true, false,
                        Map.of("vi", "Tên", "en", "Name")),
                new FieldDef("code", "text", FieldKind.SCALAR,
                        false, true, false, false, false, null, null,
                        null, null, null, null, null, null,
                        Map.of("vi", "Mã", "en", "Code"), null, true,
                        false, null, null),
                field("amount", "decimal", false, false,
                        Map.of("vi", "Số tiền", "en", "Amount")),
                field("dueDate", "date", false, false,
                        Map.of("vi", "Ngày", "en", "Due date")),
                field("cost", "decimal", false, false,
                        Map.of("vi", "Chi phí")),
                field("salary", "decimal", false, true,
                        Map.of("vi", "Lương")),
                new FieldDef("total", "decimal", FieldKind.SCALAR,
                        false, false, false, false, true, null,
                        ExpressionSource.of("$amount * 2", 2), null,
                        null, null, null, null, null,
                        Map.of("vi", "Tổng"), null, true, false, null, null),
                new FieldDef("rollupSum", "decimal", FieldKind.SCALAR,
                        false, false, false, false, true, null, null,
                        null, null, null, null, null, null,
                        Map.of("vi", "Tổng con"), null, true, false,
                        null, new FieldDef.RollupDef("childCollection",
                                "assetLine", null, "lines", null,
                                "sum", "amount", null, 2)));
        return new RecordTypeDefinition("tenant-a", "asset", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                fields, List.of("sales"), "active", "hash",
                Map.of("vi", "Tài sản", "en", "Asset"));
    }

    private static FieldDef field(String name, String typeRef,
                                  boolean required, boolean sensitive,
                                  Map<String, String> labels) {
        return new FieldDef(name, typeRef, FieldKind.SCALAR, required,
                false, false, false, false, null, null, null, null,
                null, null, null, null, labels, null, true, sensitive, null, null);
    }

    static final class FakeRepository extends JdbcExcelJobRepository {
        final Map<UUID, ExcelJobRow> jobs = new LinkedHashMap<>();
        final List<ExportRow> rows = new ArrayList<>();

        FakeRepository() {
            super(null);
        }

        @Override
        public void insert(ExcelJobRow job) {
            jobs.put(job.id(), job);
        }

        @Override
        public Optional<ExcelJobRow> find(String tenantId, UUID id) {
            ExcelJobRow job = jobs.get(id);
            return job != null && job.tenantId().equals(tenantId)
                    ? Optional.of(job) : Optional.empty();
        }

        @Override
        public void update(ExcelJobRow job) {
            jobs.put(job.id(), job);
        }

        @Override
        public void clearExpiredFile(String tenantId, UUID id) {
            jobs.computeIfPresent(id, (key, job) -> new ExcelJobRow(
                    job.id(), job.tenantId(), job.typeKey(), job.kind(),
                    job.status(), job.actorId(), job.actorGroups(),
                    job.locale(), job.mode(), job.columns(),
                    job.filterJson(), job.filterDescription(),
                    job.fileName(), job.fileHash(), null,
                    job.exportLimit(), job.rowCount(), job.errorCount(),
                    job.truncated(), job.policyVersion(),
                    job.errorMessage(), job.resultJson(),
                    job.createdAt(), job.finishedAt(),
                    job.expiresAt()));
        }

        @Override
        public Optional<RecordTypeDefinition> definition(
                String tenantId, String typeKey) {
            return "asset".equals(typeKey)
                    ? Optional.of(assetDefinition()) : Optional.empty();
        }

        @Override
        public Map<String, RecordTypeDefinition> definitions(
                String tenantId) {
            return Map.of("asset", assetDefinition());
        }

        @Override
        public <T> T withExportRows(String tenantId, String typeKey,
                                    String predicateSql,
                                    List<Object> predicateParams,
                                    String filterSql,
                                    List<Object> filterParams,
                                    int cap,
                                    Function<ExportScan, T> consumer) {
            // Quét giả: predicate/lọc đã kiểm ở tầng biên dịch;
            // ở đây chỉ áp trần dòng như SQL LIMIT cap+1.
            List<ExportRow> capped = rows.stream()
                    .limit((long) cap + 1).toList();
            return consumer.apply(new ExportScan(capped, cap));
        }
    }

    static final class FakeGate implements DataAccessGate {
        boolean exportAllowed = true;
        int policyVersion = 7;

        @Override
        public CompiledAccess authorize(ActorContext actor,
                                        RecordTypeDefinition definition,
                                        Operation operation) {
            boolean sales = actor.groups().contains("sales");
            if (!sales || (operation == Operation.EXPORT
                    && !exportAllowed)) {
                throw new RecordStoreException(
                        ErrorCodes.ACCESS_FORBIDDEN,
                        "Không có quyền " + operation);
            }
            Set<String> readable = Set.of("name", "code", "amount", "dueDate",
                    "total", "rollupSum");
            Set<String> writable = Set.of("name", "code", "amount", "dueDate");
            return new CompiledAccess(true, operation, "TRUE",
                    List.of(), readable, writable, Set.of(),
                    Set.of("cost", "salary"), Set.of("salary"),
                    List.of(), Set.of(), false, "record-data",
                    policyVersion);
        }

        @Override
        public void assertFieldQueryable(CompiledAccess access,
                                         String field) {
            if (SYSTEM_QUERYABLE_FIELDS.contains(field)) {
                return;
            }
            if (!access.readableFieldsUniform().contains(field)) {
                throw new RecordStoreException(
                        ErrorCodes.FIELD_NOT_QUERYABLE,
                        "Trường không truy vấn được: " + field);
            }
        }
    }

    static final class FakeStore implements RecordStore {
        final Map<UUID, RecordView> records = new LinkedHashMap<>();
        final Map<UUID, RecordView> byClientId = new LinkedHashMap<>();

        void seed(String typeKey, String businessKey,
                  Map<String, Object> data) {
            RecordView view = view(UUID.randomUUID(), typeKey,
                    businessKey, data, 1);
            records.put(view.id(), view);
        }

        RecordView byBusinessKey(String businessKey) {
            return records.values().stream()
                    .filter(v -> businessKey.equals(v.businessKey()))
                    .findFirst().orElseThrow();
        }

        private RecordView view(UUID id, String typeKey,
                                String businessKey,
                                Map<String, Object> data,
                                long rowVersion) {
            return new RecordView(id, "tenant-a", typeKey, 1, null,
                    null, businessKey, null, "active",
                    new LinkedHashMap<>(data), rowVersion,
                    Instant.now(), "staff-1", Instant.now(), "staff-1",
                    null);
        }

        @Override
        public RecordCommands.CreateOutcome createOutcome(
                ActorContext actor,
                RecordCommands.CreateRecordCommand command) {
            if (command.clientId() != null
                    && byClientId.containsKey(command.clientId())) {
                return new RecordCommands.CreateOutcome(
                        byClientId.get(command.clientId()), true);
            }
            // Store thật chặn unique/businessKey khi ghi; fake
            // phải giống để confirm khớp preview.
            for (RecordView existing : records.values()) {
                if (!existing.typeKey().equals(command.typeKey())) {
                    continue;
                }
                boolean dupKey = command.businessKey() != null
                        && command.businessKey()
                                .equals(existing.businessKey());
                Object code = command.data().get("code");
                boolean dupCode = code != null
                        && code.equals(existing.data().get("code"));
                if (dupKey || dupCode) {
                    throw new RecordStoreException(
                            ErrorCodes.UNIQUE_VIOLATION,
                            "Giá trị duy nhất đã tồn tại");
                }
            }
            RecordView view = view(
                    command.clientId() == null ? UUID.randomUUID()
                            : command.clientId(),
                    command.typeKey(), command.businessKey(),
                    command.data(), 1);
            records.put(view.id(), view);
            if (command.clientId() != null) {
                byClientId.put(command.clientId(), view);
            }
            return new RecordCommands.CreateOutcome(view, false);
        }

        @Override
        public java.util.Set<Object> existingUniqueValues(
                ActorContext actor, String typeKey, String fieldName,
                java.util.Collection<?> values,
                java.util.Collection<String> excludeBusinessKeys) {
            java.util.Set<Object> found = new java.util.HashSet<>();
            for (RecordView view : records.values()) {
                if (!view.typeKey().equals(typeKey)
                        || (excludeBusinessKeys != null
                                && excludeBusinessKeys.contains(
                                        view.businessKey()))) {
                    continue;
                }
                Object existing = switch (fieldName) {
                    case "businessKey" -> view.businessKey();
                    case "externalId" -> view.externalId();
                    default -> view.data().get(fieldName);
                };
                if (existing != null && values.contains(existing)) {
                    found.add(existing);
                }
            }
            return found;
        }

        @Override
        public Optional<RecordView> findByBusinessKey(
                ActorContext actor, String typeKey,
                String businessKey) {
            return records.values().stream()
                    .filter(v -> v.typeKey().equals(typeKey)
                            && businessKey != null
                            && businessKey.equals(v.businessKey()))
                    .findFirst();
        }

        @Override
        public RecordView update(ActorContext actor,
                                 RecordCommands.UpdateRecordCommand cmd) {
            RecordView existing = records.get(cmd.id());
            RecordView view = view(existing.id(), existing.typeKey(),
                    existing.businessKey(), cmd.data(),
                    existing.rowVersion() + 1);
            records.put(view.id(), view);
            return view;
        }

        @Override
        public Optional<RecordTypeDefinition> definition(
                ActorContext actor, String typeKey) {
            return Optional.of(assetDefinition());
        }

        @Override
        public RecordView create(ActorContext actor,
                                 RecordCommands.CreateRecordCommand c) {
            return createOutcome(actor, c).view();
        }

        @Override
        public RecordView delete(ActorContext actor,
                                 RecordCommands.DeleteRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RecordView restore(ActorContext actor,
                                  RecordCommands.RestoreRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RecordView transition(ActorContext actor,
                RecordCommands.TransitionRecordCommand c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<RecordView> get(ActorContext actor,
                                        String typeKey, UUID id) {
            return Optional.ofNullable(records.get(id));
        }

        @Override
        public Optional<RecordView> getForUpdate(ActorContext actor,
                                                 String typeKey,
                                                 UUID id) {
            return get(actor, typeKey, id);
        }

        @Override
        public RecordPage query(ActorContext actor, String typeKey,
                                RecordQuery query) {
            throw new UnsupportedOperationException();
        }

        @Override
        public AggregateQuery.AggregateResult aggregate(
                ActorContext actor, String typeKey,
                AggregateQuery query) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RecordPage children(ActorContext actor, UUID parentId,
                                   String childField,
                                   RecordQuery query) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<UUID> relations(ActorContext actor, UUID fromId,
                                    String relationKey) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void replaceRelations(ActorContext actor, UUID fromId,
                                     String relationKey,
                                     List<UUID> toIds) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ChangeLogEntry> history(ActorContext actor,
                                            UUID recordId, int limit) {
            throw new UnsupportedOperationException();
        }
    }
}
