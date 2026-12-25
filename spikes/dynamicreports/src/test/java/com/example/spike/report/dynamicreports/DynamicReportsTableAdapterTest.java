package com.example.spike.report.dynamicreports;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import com.example.spike.report.dynamicreports.DynamicReportsTableAdapter.AuthorizedRows;
import com.example.spike.report.dynamicreports.DynamicReportsTableAdapter.ColumnSpec;
import com.example.spike.report.dynamicreports.DynamicReportsTableAdapter.ColumnType;
import com.example.spike.report.dynamicreports.DynamicReportsTableAdapter.CrosstabSpec;
import com.example.spike.report.dynamicreports.DynamicReportsTableAdapter.Format;
import com.example.spike.report.dynamicreports.DynamicReportsTableAdapter.GroupSpec;
import com.example.spike.report.dynamicreports.DynamicReportsTableAdapter.TableSpec;

class DynamicReportsTableAdapterTest {

    private final DynamicReportsTableAdapter adapter =
            new DynamicReportsTableAdapter();

    @Test
    void invoice200RowsGoldenPdfXlsxDocxVietnameseAndTotals()
            throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 200; i++) {
            rows.add(row("region", i <= 100 ? "Miền Bắc" : "Miền Nam",
                    "customer", "Công ty Cổ phần Nguyễn Văn " + i,
                    "invoiceDate", LocalDate.of(2026, 12, 1 + (i % 20)),
                    "amount", new BigDecimal("100500"),
                    "salary", new BigDecimal("987654321")));
        }
        TableSpec spec = invoiceSpec();
        AuthorizedRows authorized = authorized(rows,
                Set.of("region", "customer", "invoiceDate", "amount"),
                Set.of("salary"));

        byte[] pdf = adapter.render(spec, authorized, Format.PDF);
        String pdfText = pdfText(pdf);
        assertTrue(pdfText.contains("HOÁ ĐƠN BÁN HÀNG"), pdfText);
        assertTrue(pdfText.contains("Công ty Cổ phần Nguyễn Văn 1"),
                pdfText);
        assertTrue(pdfText.contains("20.100.000"), pdfText);
        assertFalse(pdfText.contains("987.654.321"), pdfText);
        assertFalse(pdfText.contains("987654321"), pdfText);

        byte[] xlsx = adapter.render(spec, authorized, Format.XLSX);
        try (Workbook workbook = workbook(xlsx)) {
            assertEquals(1, workbook.getNumberOfSheets());
            Sheet sheet = workbook.getSheetAt(0);
            assertTrue(sheet.getLastRowNum() >= 200);
            assertTrue(hasNumericCell(sheet, 20_100_000d));
            assertFalse(allCellText(sheet).contains("987654321"));
            assertEquals(0, formulaCellCount(sheet));
        }

        byte[] docx = adapter.render(spec, authorized, Format.DOCX);
        String docxText = unzipText(docx, "word/document.xml");
        assertTrue(docxText.contains("HOÁ ĐƠN BÁN HÀNG"), docxText);
        assertTrue(docxText.contains("20.100.000"), docxText);
        assertFalse(docxText.contains("987654321"), docxText);
    }

    @Test
    void debtTwoLevelGroupsAndBalanceSheetTotals() throws Exception {
        List<Map<String, Object>> rows = List.of(
                row("region", "Miền Nam", "customer", "Khách B",
                        "invoiceDate", LocalDate.of(2026, 12, 2),
                        "amount", new BigDecimal("3000000")),
                row("region", "Miền Bắc", "customer", "Khách A",
                        "invoiceDate", LocalDate.of(2026, 12, 1),
                        "amount", new BigDecimal("1000000")),
                row("region", "Miền Nam", "customer", "Khách B",
                        "invoiceDate", LocalDate.of(2026, 12, 3),
                        "amount", new BigDecimal("2000000")),
                row("region", "Miền Bắc", "customer", "Khách A",
                        "invoiceDate", LocalDate.of(2026, 12, 4),
                        "amount", new BigDecimal("4000000")));
        TableSpec spec = new TableSpec("CÔNG NỢ PHẢI THU",
                invoiceColumns(),
                List.of(new GroupSpec("region", List.of("amount")),
                        new GroupSpec("customer", List.of("amount"))),
                List.of("amount"), null);
        String text = pdfText(adapter.render(spec,
                authorized(rows, visibleInvoice(), Set.of()), Format.PDF));
        assertTrue(text.contains("CÔNG NỢ PHẢI THU"), text);
        assertTrue(text.contains("5.000.000"), text);
        assertTrue(text.contains("10.000.000"), text);

        TableSpec balance = TableSpec.table("BẢNG CÂN ĐỐI",
                List.of(new ColumnSpec("account", "Tài khoản",
                                ColumnType.STRING, 220),
                        new ColumnSpec("amount", "Số dư",
                                ColumnType.MONEY, 140)),
                List.of(), List.of("amount"));
        List<Map<String, Object>> balanceRows = List.of(
                row("account", "Tiền mặt", "amount",
                        new BigDecimal("60000000")),
                row("account", "Phải thu khách hàng", "amount",
                        new BigDecimal("40000000")),
                row("account", "Phải trả người bán", "amount",
                        new BigDecimal("-25000000")));
        String balanceText = pdfText(adapter.render(balance,
                authorized(balanceRows, Set.of("account", "amount"),
                        Set.of()), Format.PDF));
        assertTrue(balanceText.contains("BẢNG CÂN ĐỐI"), balanceText);
        assertTrue(balanceText.contains("75.000.000"), balanceText);
    }

    @Test
    void crosstabRegionByMonthGolden() throws Exception {
        TableSpec spec = TableSpec.crosstab("DOANH THU THEO THÁNG",
                List.of(new ColumnSpec("region", "Khu vực",
                                ColumnType.STRING, 140),
                        new ColumnSpec("month", "Tháng",
                                ColumnType.STRING, 100),
                        new ColumnSpec("amount", "Doanh thu",
                                ColumnType.MONEY, 140)),
                new CrosstabSpec("region", "month", "amount"));
        List<Map<String, Object>> rows = List.of(
                row("region", "Miền Bắc", "month", "Tháng 01",
                        "amount", new BigDecimal("1000000")),
                row("region", "Miền Bắc", "month", "Tháng 02",
                        "amount", new BigDecimal("2000000")),
                row("region", "Miền Nam", "month", "Tháng 01",
                        "amount", new BigDecimal("3000000")),
                row("region", "Miền Nam", "month", "Tháng 02",
                        "amount", new BigDecimal("4000000")));
        AuthorizedRows authorized = authorized(rows,
                Set.of("region", "month", "amount"), Set.of());
        String text = pdfText(adapter.render(spec, authorized,
                Format.PDF));
        assertTrue(text.contains("DOANH THU THEO THÁNG"), text);
        assertTrue(text.contains("Miền Bắc"), text);
        assertTrue(text.contains("Tháng 01"), text);
        assertTrue(text.contains("10.000.000"), text);

        try (Workbook workbook = workbook(adapter.render(spec,
                authorized, Format.XLSX))) {
            assertEquals(1, workbook.getNumberOfSheets());
            assertTrue(hasNumericCell(workbook.getSheetAt(0),
                    10_000_000d));
            assertEquals(0, formulaCellCount(workbook.getSheetAt(0)));
        }
    }

    @Test
    void maskingVisibilityAndDangerousSpecInputsFailClosed() {
        List<Map<String, Object>> rows = List.of(row(
                "customer", "Khách A", "salary",
                new BigDecimal("123456789")));
        TableSpec salary = TableSpec.table("LƯƠNG",
                List.of(new ColumnSpec("customer", "Khách hàng",
                                ColumnType.STRING, 160),
                        new ColumnSpec("salary", "Lương",
                                ColumnType.MONEY, 140)),
                List.of(), List.of("salary"));
        assertThrows(SecurityException.class, () -> adapter.render(
                salary, authorized(rows, Set.of("customer", "salary"),
                        Set.of("salary")), Format.PDF));
        assertThrows(SecurityException.class, () -> adapter.render(
                salary, authorized(rows, Set.of("customer"), Set.of()),
                Format.PDF));

        for (String key : List.of("$F{salary}", "amount;drop",
                "https://example.invalid/x", "../secret",
                "amount()")) {
            TableSpec bad = TableSpec.table("X",
                    List.of(new ColumnSpec(key, "X", ColumnType.STRING,
                            100)), List.of(), List.of());
            assertThrows(IllegalArgumentException.class,
                    () -> adapter.render(bad,
                            authorized(rows, Set.of(key), Set.of()),
                            Format.PDF), key);
        }
    }

    @Test
    void formulaInjectionIsTextInXlsxAndLiteralInPdf() throws Exception {
        TableSpec spec = TableSpec.table("KIỂM TRA CÔNG THỨC",
                List.of(new ColumnSpec("note", "Ghi chú",
                                ColumnType.STRING, 260),
                        new ColumnSpec("amount", "Số tiền",
                                ColumnType.MONEY, 140)),
                List.of(), List.of("amount"));
        List<Map<String, Object>> rows = List.of(
                row("note", "=2+2", "amount", new BigDecimal("1000")),
                row("note", " +HYPERLINK(\"https://example.invalid\")",
                        "amount", new BigDecimal("2000")),
                row("note", "@SUM(A1:A2)", "amount",
                        new BigDecimal("3000")),
                row("note", "-2+3", "amount", new BigDecimal("4000")));
        AuthorizedRows authorized = authorized(rows,
                Set.of("note", "amount"), Set.of());

        try (Workbook workbook = workbook(adapter.render(spec,
                authorized, Format.XLSX))) {
            Sheet sheet = workbook.getSheetAt(0);
            assertEquals(0, formulaCellCount(sheet));
            String text = allCellText(sheet);
            assertTrue(text.contains("'=2+2"), text);
            assertTrue(text.contains("' +HYPERLINK"), text);
            assertTrue(text.contains("'@SUM"), text);
            assertTrue(hasNumericCell(sheet, 10_000d));
        }
        String pdf = pdfText(adapter.render(spec, authorized,
                Format.PDF));
        assertTrue(pdf.contains("=2+2"), pdf);
    }

    @Test
    void tenThousandRowsXlsxAndPdfWithinSpikeBudget() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 10_000; i++) {
            rows.add(row("region", i % 2 == 0 ? "Miền Nam" : "Miền Bắc",
                    "customer", "Khách hàng số " + i,
                    "invoiceDate", LocalDate.of(2026, 12, 1),
                    "amount", new BigDecimal("1000")));
        }
        AuthorizedRows authorized = authorized(rows, visibleInvoice(),
                Set.of());

        long xlsxStart = System.nanoTime();
        byte[] xlsx = adapter.render(invoiceSpec(), authorized,
                Format.XLSX);
        long xlsxMillis = (System.nanoTime() - xlsxStart) / 1_000_000;
        try (Workbook workbook = workbook(xlsx)) {
            assertEquals(1, workbook.getNumberOfSheets());
            assertTrue(workbook.getSheetAt(0).getLastRowNum() >= 10_000);
            assertTrue(hasNumericCell(workbook.getSheetAt(0),
                    10_000_000d));
        }
        assertTrue(xlsxMillis < 30_000, "xlsxMillis=" + xlsxMillis);

        long pdfStart = System.nanoTime();
        byte[] pdf = adapter.render(invoiceSpec(), authorized,
                Format.PDF);
        long pdfMillis = (System.nanoTime() - pdfStart) / 1_000_000;
        try (PDDocument document = Loader.loadPDF(pdf)) {
            assertTrue(document.getNumberOfPages() > 100);
        }
        assertTrue(pdfMillis < 30_000, "pdfMillis=" + pdfMillis);
        System.out.printf("DynamicReports 10k xlsx=%dms pdf=%dms%n",
                xlsxMillis, pdfMillis);
    }

    @Test
    void emptyRowsRenderWithoutInventingData() throws Exception {
        byte[] pdf = adapter.render(invoiceSpec(),
                authorized(List.of(), visibleInvoice(), Set.of()),
                Format.PDF);
        String text = pdfText(pdf);
        assertTrue(text.contains("HOÁ ĐƠN BÁN HÀNG"), text);
        assertFalse(text.contains("Khách hàng số"), text);
    }

    private TableSpec invoiceSpec() {
        return TableSpec.table("HOÁ ĐƠN BÁN HÀNG", invoiceColumns(),
                List.of(new GroupSpec("region", List.of("amount"))),
                List.of("amount"));
    }

    private List<ColumnSpec> invoiceColumns() {
        return List.of(
                new ColumnSpec("region", "Khu vực", ColumnType.STRING,
                        110),
                new ColumnSpec("customer", "Khách hàng",
                        ColumnType.STRING, 220),
                new ColumnSpec("invoiceDate", "Ngày hoá đơn",
                        ColumnType.DATE, 100),
                new ColumnSpec("amount", "Số tiền", ColumnType.MONEY,
                        140));
    }

    private Set<String> visibleInvoice() {
        return Set.of("region", "customer", "invoiceDate", "amount");
    }

    private AuthorizedRows authorized(List<Map<String, Object>> rows,
                                      Set<String> visible,
                                      Set<String> masked) {
        return new AuthorizedRows(rows, visible, masked);
    }

    private Map<String, Object> row(Object... pairs) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            row.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return row;
    }

    private String pdfText(byte[] pdf) throws Exception {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document);
        }
    }

    private Workbook workbook(byte[] xlsx) throws Exception {
        return new XSSFWorkbook(new ByteArrayInputStream(xlsx));
    }

    private boolean hasNumericCell(Sheet sheet, double expected) {
        for (Row row : sheet) {
            for (Cell cell : row) {
                if (cell.getCellType() == CellType.NUMERIC
                        && Math.abs(cell.getNumericCellValue() - expected)
                        < 0.001) {
                    return true;
                }
            }
        }
        return false;
    }

    private int formulaCellCount(Sheet sheet) {
        int count = 0;
        for (Row row : sheet) {
            for (Cell cell : row) {
                if (cell.getCellType() == CellType.FORMULA) {
                    count++;
                }
            }
        }
        return count;
    }

    private String allCellText(Sheet sheet) {
        StringBuilder text = new StringBuilder();
        for (Row row : sheet) {
            for (Cell cell : row) {
                text.append(cell.toString()).append('\n');
            }
        }
        return text.toString();
    }

    private String unzipText(byte[] zip, String entryName)
            throws Exception {
        try (ZipInputStream zipIn = new ZipInputStream(
                new ByteArrayInputStream(zip))) {
            java.util.zip.ZipEntry entry;
            while ((entry = zipIn.getNextEntry()) != null) {
                if (entryName.equals(entry.getName())) {
                    return new String(zipIn.readAllBytes(),
                            StandardCharsets.UTF_8);
                }
            }
        }
        return "";
    }
}
