package com.example.spike.recordstore.infrastructure;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.util.IOUtils;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import com.example.spike.recordstore.api.ExcelErrorCodes;
import com.example.spike.recordstore.api.RecordStoreException;

/**
 * Reader xlsx an toàn cho nhập (GĐ6 đội C, gd6-design §3.3): chỉ
 * đọc giá trị đã lưu, không đánh giá công thức; ô công thức bị
 * đánh dấu để tầng nhập báo lỗi theo dòng. Từ chối macro
 * ({@code vbaProject}) và liên kết ngoài ({@code externalLinks}),
 * trần zip-bomb/XXE qua cấu hình POI ({@code ZipSecureFile} qua
 * {@link IOUtils} + giới hạn entry). Trần byte/dòng/cột do
 * {@code ExcelLimits} ở tầng application truyền vào.
 */
public final class PoiWorkbookReader {

    private PoiWorkbookReader() {
    }

    /** Một ô đã đọc: giá trị thô + cờ công thức. */
    public record ExcelCell(Object value, boolean formula) {

        public boolean blank() {
            return value == null
                    || (value instanceof String text
                            && text.isBlank());
        }

        public String text() {
            return value == null ? "" : String.valueOf(value).trim();
        }
    }

    /** Một trang tính: tên + các dòng (dòng 1 = tiêu đề). */
    public record ExcelSheet(String name, List<List<ExcelCell>> rows) {
    }

    /**
     * Đọc toàn bộ trang tính trong trần. Giá trị ô: {@link String},
     * {@link BigDecimal}, {@link Boolean}, {@link LocalDateTime}
     * (ô ngày/giờ) hoặc null.
     */
    public static List<ExcelSheet> read(byte[] content, int maxSheets,
                                        int maxRowsPerSheet,
                                        int maxColumns) {
        if (content == null || content.length == 0) {
            throw invalid("File trống, không đọc được");
        }
        // Trần giải nén chống zip-bomb: tỉ lệ nén tối thiểu và kích
        // thước entry tối đa theo khuyến nghị POI.
        IOUtils.setByteArrayMaxOverride(64 * 1024 * 1024);
        ZipSecureFile.setMinInflateRatio(0.01);
        ZipSecureFile.setMaxEntrySize(64L * 1024 * 1024);
        ZipSecureFile.setMaxTextSize(10L * 1024 * 1024);
        try (OPCPackage pkg = OPCPackage.open(
                new ByteArrayInputStream(content))) {
            for (PackagePart part : pkg.getParts()) {
                String name = part.getPartName().getName()
                        .toLowerCase();
                if (name.contains("vbaproject")
                        || name.contains("macrosheet")) {
                    throw invalid("File chứa macro, không nhận nhập");
                }
                if (name.contains("externallink")) {
                    throw invalid(
                            "File chứa liên kết ngoài, không nhận nhập");
                }
            }
            try (XSSFWorkbook workbook = new XSSFWorkbook(pkg)) {
                if (workbook.getNumberOfSheets() > maxSheets) {
                    throw new RecordStoreException(
                            ExcelErrorCodes.TOO_LARGE,
                            "File có quá " + maxSheets
                                    + " trang tính");
                }
                List<ExcelSheet> sheets = new ArrayList<>();
                for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
                    Sheet sheet = workbook.getSheetAt(s);
                    sheets.add(readSheet(sheet, maxRowsPerSheet,
                            maxColumns));
                }
                return sheets;
            }
        } catch (RecordStoreException e) {
            throw e;
        } catch (Exception e) {
            throw invalid("File không phải Excel .xlsx hợp lệ");
        }
    }

    private static ExcelSheet readSheet(Sheet sheet, int maxRows,
                                        int maxColumns) {
        int lastRow = sheet.getLastRowNum();
        if (lastRow + 1 > maxRows) {
            throw new RecordStoreException(ExcelErrorCodes.TOO_LARGE,
                    "Trang " + sheet.getSheetName() + " có quá "
                            + maxRows + " dòng");
        }
        List<List<ExcelCell>> rows = new ArrayList<>();
        for (int r = 0; r <= lastRow; r++) {
            Row row = sheet.getRow(r);
            List<ExcelCell> cells = new ArrayList<>();
            int lastCell = row == null ? 0
                    : Math.max(0, row.getLastCellNum());
            if (lastCell > maxColumns) {
                throw new RecordStoreException(
                        ExcelErrorCodes.TOO_LARGE,
                        "Trang " + sheet.getSheetName() + " có quá "
                                + maxColumns + " cột");
            }
            for (int c = 0; c < lastCell; c++) {
                cells.add(readCell(row.getCell(c)));
            }
            rows.add(cells);
        }
        // Bỏ dòng trống cuối file (Excel hay để lại).
        while (!rows.isEmpty() && rows.get(rows.size() - 1).stream()
                .allMatch(ExcelCell::blank)) {
            rows.remove(rows.size() - 1);
        }
        return new ExcelSheet(sheet.getSheetName(), rows);
    }

    private static ExcelCell readCell(Cell cell) {
        if (cell == null) {
            return new ExcelCell(null, false);
        }
        boolean formula = cell.getCellType() == CellType.FORMULA;
        CellType type = formula ? cell.getCachedFormulaResultType()
                : cell.getCellType();
        Object value = switch (type) {
            case STRING -> cell.getStringCellValue();
            case BOOLEAN -> cell.getBooleanCellValue();
            case NUMERIC -> DateUtil.isCellDateFormatted(cell)
                    ? cell.getLocalDateTimeCellValue()
                    : BigDecimal.valueOf(cell.getNumericCellValue());
            case ERROR -> null;
            default -> null;
        };
        if (value instanceof LocalDateTime dateTime
                && dateTime.getYear() < 1900) {
            value = null;
        }
        return new ExcelCell(value, formula);
    }

    private static RecordStoreException invalid(String message) {
        return new RecordStoreException(ExcelErrorCodes.INVALID_FILE,
                message);
    }
}
