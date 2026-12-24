package com.example.spike.recordstore.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import com.example.spike.recordstore.api.ExcelErrorCodes;
import com.example.spike.recordstore.api.RecordExcelService.ExcelCellKind;
import com.example.spike.recordstore.api.RecordExcelService.ExcelColumn;
import com.example.spike.recordstore.api.RecordExcelService.ExcelWorkbookInfo;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.infrastructure.PoiWorkbookReader.ExcelSheet;

/**
 * Writer/reader xlsx: kiểu ô số/ngày, trung hoà formula
 * injection, ô công thức bị đánh dấu khi đọc, trần dòng/cột,
 * file không phải xlsx bị chối (gd6-design §3.3/§8.2).
 */
class PoiWorkbookTest {

    private byte[] writeSample() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PoiWorkbookWriter.writeWorkbook(out,
                List.of(new ExcelColumn("name", "Tên",
                                ExcelCellKind.TEXT),
                        new ExcelColumn("amount", "Số tiền",
                                ExcelCellKind.NUMBER),
                        new ExcelColumn("due", "Ngày",
                                ExcelCellKind.DATE),
                        new ExcelColumn("note", "Ghi chú",
                                ExcelCellKind.TEXT)),
                List.of(List.<Object>of("=2+5", "1234.50",
                                "2026-12-24", "@SUM(A1:A9)"),
                        List.<Object>of("Thường", "9999999999999999.01",
                                LocalDate.of(2026, 1, 2), "-cmd"),
                        List.<Object>of("+plus", "0.1", "2026-01-03",
                                "\t=evil"))
                        .iterator(),
                new ExcelWorkbookInfo("Tài sản", "Dữ liệu", "staff-1",
                        Instant.parse("2026-12-24T00:00:00Z"), "",
                        3, 7L, "vi"));
        return out.toByteArray();
    }

    @Test
    void writerTypesCellsAndNeutralizesFormulaInjection()
            throws Exception {
        byte[] content = writeSample();
        try (XSSFWorkbook workbook = new XSSFWorkbook(
                new ByteArrayInputStream(content))) {
            var sheet = workbook.getSheetAt(0);
            // Chuỗi mở đầu = + - @ tab đều thành văn bản có tiền tố.
            assertEquals("'=2+5",
                    sheet.getRow(1).getCell(0).getStringCellValue());
            assertEquals("'@SUM(A1:A9)",
                    sheet.getRow(1).getCell(3).getStringCellValue());
            assertEquals("'-cmd",
                    sheet.getRow(2).getCell(3).getStringCellValue());
            assertEquals("'+plus",
                    sheet.getRow(3).getCell(0).getStringCellValue());
            assertTrue(sheet.getRow(3).getCell(3)
                    .getStringCellValue().startsWith("'"));
            for (int r = 1; r <= 3; r++) {
                for (int c = 0; c < 4; c++) {
                    assertFalse(sheet.getRow(r).getCell(c)
                                    .getCellType() == CellType.FORMULA,
                            "không ô nào là công thức");
                }
            }
            // Số thập phân là ô số, ngày là ô ngày.
            assertEquals(CellType.NUMERIC,
                    sheet.getRow(1).getCell(1).getCellType());
            assertEquals(1234.50,
                    sheet.getRow(1).getCell(1).getNumericCellValue(),
                    0.0001);
            assertEquals(CellType.NUMERIC,
                    sheet.getRow(1).getCell(2).getCellType());
            // Quá 15 chữ số có nghĩa: giữ chuỗi chính xác, không tròn.
            assertEquals("9999999999999999.01",
                    sheet.getRow(2).getCell(1).getStringCellValue());
            // Trang thông tin đối soát.
            var info = workbook.getSheet("Thông tin");
            assertTrue(info != null);
            assertEquals("staff-1",
                    info.getRow(1).getCell(1).getStringCellValue());
        }
    }

    @Test
    void readerRoundTripsAndFlagsFormulaCells() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            var sheet = workbook.createSheet("Dữ liệu");
            sheet.createRow(0).createCell(0).setCellValue("name");
            sheet.getRow(0).createCell(1).setCellValue("amount");
            var row = sheet.createRow(1);
            row.createCell(0).setCellValue("Máy một");
            row.createCell(1).setCellFormula("1+2");
            workbook.write(out);
        }
        List<ExcelSheet> sheets = PoiWorkbookReader.read(
                out.toByteArray(), 20, 100, 100);
        assertEquals(1, sheets.size());
        assertEquals("Máy một",
                sheets.get(0).rows().get(1).get(0).text());
        assertTrue(sheets.get(0).rows().get(1).get(1).formula(),
                "ô công thức phải bị đánh dấu để báo lỗi dòng");
    }

    @Test
    void readerRejectsNonXlsxAndLimits() {
        RecordStoreException invalid = assertThrows(
                RecordStoreException.class,
                () -> PoiWorkbookReader.read(
                        "not a zip".getBytes(), 20, 100, 100));
        assertEquals(ExcelErrorCodes.INVALID_FILE, invalid.errorCode());

        byte[] content = writeSample();
        RecordStoreException tooManyRows = assertThrows(
                RecordStoreException.class,
                () -> PoiWorkbookReader.read(content, 20, 2, 100));
        assertEquals(ExcelErrorCodes.TOO_LARGE,
                tooManyRows.errorCode());
        RecordStoreException tooManyColumns = assertThrows(
                RecordStoreException.class,
                () -> PoiWorkbookReader.read(content, 20, 100, 2));
        assertEquals(ExcelErrorCodes.TOO_LARGE,
                tooManyColumns.errorCode());
    }

    @Test
    void writerStreamsFiftyThousandRows() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        java.util.Iterator<List<Object>> rows =
                new java.util.Iterator<>() {
                    private int index;

                    @Override
                    public boolean hasNext() {
                        return index < 50_000;
                    }

                    @Override
                    public List<Object> next() {
                        index++;
                        return List.of("Dòng " + index,
                                new BigDecimal("123.45"),
                                "2026-12-24", "ghi chú");
                    }
                };
        long started = System.nanoTime();
        PoiWorkbookWriter.writeWorkbook(out,
                List.of(new ExcelColumn("name", "Tên",
                                ExcelCellKind.TEXT),
                        new ExcelColumn("amount", "Số tiền",
                                ExcelCellKind.NUMBER),
                        new ExcelColumn("due", "Ngày",
                                ExcelCellKind.DATE),
                        new ExcelColumn("note", "Ghi chú",
                                ExcelCellKind.TEXT)),
                rows, new ExcelWorkbookInfo("Lớn", "Dữ liệu",
                        "staff-1", Instant.now(), "", 50_000, 1L,
                        "vi"));
        long millis = (System.nanoTime() - started) / 1_000_000;
        assertTrue(out.size() > 100_000);
        assertTrue(millis < 60_000,
                "xuất 50.000 dòng phải dưới 60 giây, đo " + millis);
        System.out.println("SXSSF 50k rows: " + millis + " ms, "
                + out.size() + " bytes");
    }
}
