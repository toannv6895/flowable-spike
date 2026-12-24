package com.example.spike.recordstore.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.ObjectProvider;

import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.ExcelExportRequest;
import com.example.spike.recordstore.api.ExcelImportPreview;
import com.example.spike.recordstore.api.ExcelImportResult;
import com.example.spike.recordstore.api.ExcelJobView;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordExcelService;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.application.RecordExcelServiceImpl;

/**
 * Excel qua cổng GĐ5 trên PostgreSQL thật: predicate hàng
 * ownerId khi xuất (hàng người khác vắng, trường ẩn/sensitive
 * vắng), nhập preview→confirm tạo bản ghi thật qua cổng ghi,
 * chạy lại không nhân đôi, thu hồi EXPORT chặn tải. Cổng giả lập
 * đúng hợp đồng lát A. Bỏ qua khi PG_TEST_URL chưa đặt.
 */
class ExcelGatePgTest {

    private static PGSimpleDataSource ds;
    private static RecordExcelService service;
    private static FakeGate gate;

    private final ActorContext staff = actor("staff-1", "sales");
    private final ActorContext other = actor("staff-2", "sales");

    private static ActorContext actor(String user, String... groups) {
        return new ActorContext("tenant-a", user, Set.of(groups),
                ActorContext.Source.API);
    }

    static final class FakeGate implements DataAccessGate {
        boolean exportAllowed = true;

        @Override
        public CompiledAccess authorize(ActorContext actor,
                                        RecordTypeDefinition definition,
                                        Operation operation) {
            if (operation == Operation.EXPORT && !exportAllowed) {
                throw new RecordStoreException(
                        ErrorCodes.ACCESS_FORBIDDEN,
                        "Không có quyền xuất");
            }
            if (!actor.groups().contains("sales")) {
                throw new RecordStoreException(
                        ErrorCodes.ACCESS_FORBIDDEN,
                        "Không có quyền trên loại");
            }
            Set<String> readable = Set.of("name", "code", "ownerId", "amount");
            return new CompiledAccess(true, operation,
                    "(r.data->>'ownerId' = ?)",
                    List.of(actor.userId()), readable, readable,
                    Set.of(), Set.of("cost", "salary"),
                    Set.of("salary"),
                    List.of(new com.example.spike.recordstore.api.DataGrant(
                            com.example.spike.recordstore.api.DataGrant.SubjectKind.GROUP,
                            "sales", definition.typeKey(),
                            Set.of(operation), null,
                            com.example.spike.recordstore.api.FieldAccess.WRITE,
                            java.util.Map.of(), Set.of())),
                    Set.of(), false,
                    "record-data", 7);
        }

        @Override
        public Set<String> readableFieldsForRow(ActorContext actor,
                RecordTypeDefinition definition,
                CompiledAccess compiled,
                java.util.Map<String, Object> data) {
            return compiled.readableFieldsUniform();
        }

        @Override
        public Set<String> writableFieldsForRow(ActorContext actor,
                RecordTypeDefinition definition,
                CompiledAccess compiled,
                java.util.Map<String, Object> data) {
            return compiled.writableFieldsUniform();
        }

        @Override
        public Set<String> readableFieldsForRow(ActorContext actor,
                CompiledAccess compiled,
                java.util.Map<String, Object> rowMap) {
            return compiled.readableFieldsUniform();
        }

        @Override
        public boolean rowMatches(ActorContext actor,
                com.example.spike.recordstore.api.DataGrant grant,
                java.util.Map<String, Object> rowMap) {
            return true;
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

    @BeforeAll
    static void setup() throws Exception {
        String url = System.getenv("PG_TEST_URL");
        assumeTrue(url != null && !url.isBlank(),
                "PG_TEST_URL not set; real-PostgreSQL test skipped");
        PGSimpleDataSource adminDs = new PGSimpleDataSource();
        adminDs.setUrl(url);
        adminDs.setUser(System.getenv().getOrDefault("PG_TEST_USER",
                "postgres"));
        adminDs.setPassword(System.getenv().getOrDefault(
                "PG_TEST_PASSWORD", ""));
        try (Connection conn = adminDs.getConnection();
                Statement st = conn.createStatement()) {
            st.execute("DROP SCHEMA IF EXISTS gd6c_test CASCADE");
            st.execute("CREATE SCHEMA gd6c_test");
            st.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm"
                    + " SCHEMA gd6c_test");
        }
        ds = new PGSimpleDataSource();
        ds.setUrl(url);
        ds.setUser(adminDs.getUser());
        ds.setPassword(adminDs.getPassword());
        ds.setCurrentSchema("gd6c_test,public");
        Path migrations = Path.of("../../../app/src/main/resources/db/"
                + "migration");
        try (Connection conn = ds.getConnection();
                Statement st = conn.createStatement()) {
            for (String file : List.of("V32__record_core.sql",
                    "V35__record_change_log_transitioned.sql",
                    "V37__data_action_definition.sql",
                    "V38__record_movement_rollup.sql",
                    "V41__record_projection.sql",
                    "V39__event_outbox.sql",
                    "V46__data_access_policy.sql",
                    "V42__external_call_journal.sql",
                    "V40__event_delivery_relay.sql",
                    "V53__record_excel_job.sql")) {
                st.execute(Files.readString(migrations.resolve(file)));
            }
        }
        seed();
        gate = new FakeGate();
        JdbcRecordStore store = new JdbcRecordStore(ds,
                new PromotionRegistry(ds),
                new ComputedFields(emptyProvider(), emptyProvider()), gate, 0);
        service = new RecordExcelServiceImpl(ds, store,
                providerOf(gate));
    }

    private static <T> ObjectProvider<T> emptyProvider() {
        return providerOf(null);
    }

    private static <T> ObjectProvider<T> providerOf(T value) {
        return new ObjectProvider<>() {
            @Override
            public T getObject(Object... args) {
                return value;
            }

            @Override
            public T getObject() {
                return value;
            }

            @Override
            public T getIfAvailable() {
                return value;
            }

            @Override
            public T getIfUnique() {
                return value;
            }

            @Override
            public Iterator<T> iterator() {
                return value == null ? List.<T>of().iterator()
                        : List.of(value).iterator();
            }
        };
    }

    private static void seed() throws Exception {
        String assetDef = """
                {"fields":[
                  {"name":"name","typeRef":"text","kind":"SCALAR",
                   "required":true,"projectable":true,
                   "labels":{"vi":"Tên","en":"Name"}},
                  {"name":"code","typeRef":"text","kind":"SCALAR",
                   "unique":true,"projectable":true,
                   "labels":{"vi":"Mã"}},
                  {"name":"ownerId","typeRef":"text","kind":"SCALAR",
                   "projectable":true},
                  {"name":"amount","typeRef":"decimal","kind":"SCALAR",
                   "projectable":true,
                   "labels":{"vi":"Số tiền"}},
                  {"name":"cost","typeRef":"decimal","kind":"SCALAR",
                   "projectable":true},
                  {"name":"salary","typeRef":"decimal","kind":"SCALAR",
                   "sensitive":true,
                   "labels":{"vi":"Lương"}}],
                 "initialStatus":"active",
                 "labels":{"vi":"Tài sản"}}""";
        try (Connection conn = ds.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO record_definition (id, tenant_id,"
                            + " type_key, version, status,"
                            + " definition_json, allowed_groups,"
                            + " created_at, created_by) VALUES"
                            + " (?, 'tenant-a', 'asset', 1,"
                            + " 'published', ?::jsonb,"
                            + " '[\"sales\"]'::jsonb, now(), 'test')")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setString(2, assetDef);
                ps.executeUpdate();
            }
            instance(conn, "A1", "{\"name\":\"Máy một\",\"code\":\"KH-001\","
                    + "\"ownerId\":\"staff-1\",\"amount\":\"10\","
                    + "\"cost\":\"5\",\"salary\":\"5000\"}");
            instance(conn, "A2", "{\"name\":\"Máy hai\",\"code\":\"KH-002\","
                    + "\"ownerId\":\"staff-2\",\"amount\":\"20\","
                    + "\"cost\":\"6\",\"salary\":\"6000\"}");
        }
    }

    private static void instance(Connection conn, String businessKey,
                                 String data) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO record_instance (id, tenant_id, type_key,"
                        + " type_version, status, business_key, data,"
                        + " row_version, source, created_at,"
                        + " created_by, updated_at, updated_by) VALUES"
                        + " (?, 'tenant-a', 'asset', 1, 'active', ?,"
                        + " ?::jsonb, 1, 'api', now(), 'test', now(),"
                        + " 'test')")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setString(2, businessKey);
            ps.setString(3, data);
            ps.executeUpdate();
        }
    }

    @Test
    void exportAppliesRowPredicateAndMasksFields() {
        ExcelJobView job = service.createExportJob(staff, "asset",
                new ExcelExportRequest(List.of(), null, "vi", 100));
        assertEquals(ExcelJobView.DONE, job.status());
        assertTrue(job.rowCount() >= 1,
                "chỉ hàng của staff-1 qua predicate");
        var download = service.download(staff, "asset", job.jobId());
        List<PoiWorkbookReader.ExcelSheet> sheets = PoiWorkbookReader
                .read(download.content(), 20, 100, 100);
        String body = sheets.get(0).rows().toString();
        assertTrue(body.contains("Máy một"));
        assertFalse(body.contains("Máy hai"));
        assertFalse(body.contains("5000"));
        assertFalse(body.contains("Lương"));
        // Người khác không tải được job; thu hồi EXPORT chặn tải.
        assertThrows(RecordStoreException.class,
                () -> service.download(other, "asset", job.jobId()));
        gate.exportAllowed = false;
        try {
            assertThrows(RecordStoreException.class,
                    () -> service.download(staff, "asset",
                            job.jobId()));
        } finally {
            gate.exportAllowed = true;
        }
    }

    @Test
    void importCreatesRealRecordsIdempotently() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            var sheet = workbook.createSheet("Dữ liệu");
            String[][] rows = {
                    {"businessKey", "Tên", "ownerId", "Số tiền"},
                    {"B1", "Máy nhập một", "staff-1", "42.50"},
                    {"B2", "", "staff-1", "1"},
            };
            for (int r = 0; r < rows.length; r++) {
                var row = sheet.createRow(r);
                for (int c = 0; c < rows[r].length; c++) {
                    row.createCell(c).setCellValue(rows[r][c]);
                }
            }
            workbook.write(out);
        }
        ExcelImportPreview preview = service.previewImport(staff,
                "asset", "create", "nhap.xlsx", out.toByteArray());
        assertEquals(2, preview.totalRows());
        assertEquals(1, preview.validRows());
        ExcelImportResult result = service.confirmImport(staff,
                "asset", preview.previewId(), preview.fileHash());
        assertEquals(1, result.createdRows(),
                "errors=" + result.errors());
        assertEquals(1, result.errorRows());
        ExcelImportResult again = service.confirmImport(staff,
                "asset", preview.previewId(), preview.fileHash());
        assertEquals(0, again.createdRows());
        assertEquals(1, again.replayedRows());
        try (Connection conn = ds.getConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "SELECT count(*) FROM record_instance"
                                + " WHERE tenant_id = 'tenant-a'"
                                + " AND business_key = 'B1'")) {
            var rs = ps.executeQuery();
            assertTrue(rs.next());
            assertEquals(1, rs.getInt(1),
                    "chạy lại không nhân đôi bản ghi thật");
        }
    }

    @Test
    void importPreviewDetectsUniqueInFileAndDb()
            throws Exception {
        // KH-002 thuộc staff-2, ngoài predicate của staff-1:
        // unique áp theo tenant nên preview vẫn phải báo trùng
        // như confirm sẽ lỗi (finding CRM 2026-12-24).
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            var sheet = workbook.createSheet("Dữ liệu");
            String[][] rows = {
                    {"businessKey", "Mã", "Tên", "ownerId"},
                    {"C1", "KH-002", "Trùng DB ngoài phạm vi",
                            "staff-1"},
                    {"C2", "KH-003", "Mới", "staff-1"},
                    {"C3", "KH-003", "Trùng trong file", "staff-1"},
                    {"A1", "KH-009", "Trùng khoá DB", "staff-1"},
            };
            for (int r = 0; r < rows.length; r++) {
                var row = sheet.createRow(r);
                for (int c = 0; c < rows[r].length; c++) {
                    row.createCell(c).setCellValue(rows[r][c]);
                }
            }
            workbook.write(out);
        }
        ExcelImportPreview preview = service.previewImport(staff,
                "asset", "create", "nhap.xlsx", out.toByteArray());
        assertEquals(4, preview.totalRows());
        assertEquals(1, preview.validRows(),
                "errors=" + preview.errors());
        assertEquals(3, preview.errorRows());
        assertTrue(preview.errors().stream()
                .anyMatch(e -> e.rowNumber() == 2
                        && e.message().contains("đã tồn tại")));
        assertTrue(preview.errors().stream()
                .anyMatch(e -> e.rowNumber() == 4
                        && e.message().contains("trùng trong file")));
        ExcelImportResult result = service.confirmImport(staff,
                "asset", preview.previewId(), preview.fileHash());
        assertEquals(1, result.createdRows(),
                "errors=" + result.errors());
        assertEquals(3, result.errorRows(),
                "confirm khớp preview");
    }
}
