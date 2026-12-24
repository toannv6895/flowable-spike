package com.example.spike.recordstore.infrastructure;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.Iterator;
import java.util.List;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import com.example.spike.recordstore.api.RecordExcelService.ExcelCellKind;
import com.example.spike.recordstore.api.RecordExcelService.ExcelColumn;
import com.example.spike.recordstore.api.RecordExcelService.ExcelWorkbookInfo;

/**
 * Writer xlsx duy nhất của recordstore (GĐ6 đội C): xuất dữ liệu
 * streaming bằng SXSSF (cửa sổ hàng giới hạn, không giữ workbook
 * DOM — gd6-design R2), mẫu nhập nhỏ bằng XSSF. Số thập phân ghi
 * ô số khi biểu diễn double còn chính xác (≤15 chữ số có nghĩa),
 * dài hơn thì ghi chuỗi thập phân nguyên vẹn thay vì làm tròn
 * lặng. Ô chuỗi mở đầu {@code = + - @} tab/CR được tiền tố dấu
 * nháy đơn chống formula injection, kể cả khi file được mở/lưu
 * lại bằng công cụ khác.
 */
public final class PoiWorkbookWriter {

    /** Cửa sổ hàng SXSSF giữ trong bộ nhớ khi xuất lớn. */
    static final int STREAM_WINDOW_ROWS = 100;
    /** Trần ký tự một ô của định dạng xlsx. */
    static final int MAX_CELL_CHARS = 32_767;

    private PoiWorkbookWriter() {
    }

    /** Một trang mẫu nhập: tên trang, tiêu đề cột, dòng hướng dẫn. */
    public record TemplateSheet(String name, List<String> headers,
                                List<List<String>> guideRows) {
    }

    public static void writeWorkbook(OutputStream out,
                                     List<ExcelColumn> columns,
                                     Iterator<List<Object>> rows,
                                     ExcelWorkbookInfo info) {
        SXSSFWorkbook workbook = new SXSSFWorkbook(STREAM_WINDOW_ROWS);
        try {
            workbook.setCompressTempFiles(true);
            String sheetName = sheetName(info == null ? null
                    : info.sheetName(), "Dữ liệu");
            Sheet sheet = workbook.createSheet(sheetName);
            CellStyle headerStyle = headerStyle(workbook);
            CellStyle dateStyle = dateStyle(workbook, "yyyy-mm-dd");
            CellStyle dateTimeStyle = dateStyle(workbook,
                    "yyyy-mm-dd hh:mm:ss");
            Row header = sheet.createRow(0);
            for (int i = 0; i < columns.size(); i++) {
                Cell cell = header.createCell(i);
                cell.setCellValue(neutralize(columns.get(i).label()));
                cell.setCellStyle(headerStyle);
                sheet.setColumnWidth(i, columnWidth(columns.get(i)));
            }
            sheet.createFreezePane(0, 1);
            if (!columns.isEmpty()) {
                sheet.setAutoFilter(new CellRangeAddress(0, 0, 0,
                        columns.size() - 1));
            }
            int rowIndex = 1;
            while (rows != null && rows.hasNext()) {
                List<Object> values = rows.next();
                Row row = sheet.createRow(rowIndex++);
                for (int i = 0; i < columns.size(); i++) {
                    Object value = values == null || i >= values.size()
                            ? null : values.get(i);
                    writeCell(row.createCell(i), columns.get(i).kind(),
                            value, dateStyle, dateTimeStyle);
                }
            }
            writeInfoSheet(workbook, info, rowIndex - 1);
            workbook.write(out);
            out.flush();
        } catch (IOException e) {
            throw new IllegalStateException(
                    "Không ghi được file Excel", e);
        } finally {
            try {
                workbook.close();
            } catch (IOException ignored) {
                // Đóng workbook streaming: file tạm tự dọn ở dispose.
            }
            workbook.dispose();
        }
    }

    /**
     * Mẫu nhập: trang dữ liệu chỉ có dòng tiêu đề, trang hướng dẫn
     * liệt kê cột/kiểu/bắt buộc, trang dòng con nếu có. Không ghi
     * dữ liệu mẫu chứa giá trị thật.
     */
    public static void writeTemplate(OutputStream out,
                                     List<TemplateSheet> sheets,
                                     List<List<String>> guideRows,
                                     String locale) {
        boolean en = "en".equals(locale);
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            CellStyle headerStyle = headerStyle(workbook);
            for (TemplateSheet templateSheet : sheets) {
                Sheet sheet = workbook.createSheet(
                        sheetName(templateSheet.name(), "Dữ liệu"));
                Row header = sheet.createRow(0);
                for (int i = 0; i < templateSheet.headers().size(); i++) {
                    Cell cell = header.createCell(i);
                    cell.setCellValue(neutralize(
                            templateSheet.headers().get(i)));
                    cell.setCellStyle(headerStyle);
                    sheet.setColumnWidth(i, 22 * 256);
                }
                sheet.createFreezePane(0, 1);
            }
            Sheet guide = workbook.createSheet(en ? "Guide" : "Hướng dẫn");
            int rowIndex = 0;
            for (List<String> guideRow : guideRows) {
                Row row = guide.createRow(rowIndex++);
                for (int i = 0; i < guideRow.size(); i++) {
                    Cell cell = row.createCell(i);
                    cell.setCellValue(neutralize(guideRow.get(i)));
                    if (rowIndex == 1) {
                        cell.setCellStyle(headerStyle);
                    }
                }
            }
            guide.setColumnWidth(0, 28 * 256);
            guide.setColumnWidth(1, 28 * 256);
            guide.setColumnWidth(2, 18 * 256);
            guide.setColumnWidth(3, 14 * 256);
            guide.setColumnWidth(4, 60 * 256);
            workbook.write(out);
            out.flush();
        } catch (IOException e) {
            throw new IllegalStateException(
                    "Không ghi được mẫu Excel", e);
        }
    }

    private static void writeInfoSheet(SXSSFWorkbook workbook,
                                       ExcelWorkbookInfo info,
                                       int dataRows) {
        boolean en = info != null && "en".equals(info.locale());
        Sheet sheet = workbook.createSheet(en ? "Info" : "Thông tin");
        sheet.setColumnWidth(0, 24 * 256);
        sheet.setColumnWidth(1, 72 * 256);
        int row = 0;
        row = infoRow(sheet, row, en ? "Title" : "Tiêu đề",
                info == null ? "" : info.title());
        row = infoRow(sheet, row, en ? "Exported by" : "Người xuất",
                info == null ? "" : info.generatedBy());
        row = infoRow(sheet, row, en ? "Exported at" : "Thời điểm xuất",
                info == null || info.generatedAt() == null ? ""
                        : info.generatedAt().toString());
        row = infoRow(sheet, row, en ? "Filter" : "Bộ lọc",
                info == null ? "" : info.filterDescription());
        row = infoRow(sheet, row, en ? "Rows" : "Số dòng",
                String.valueOf(info != null && info.rowCount() != null
                        ? info.rowCount() : dataRows));
        infoRow(sheet, row, en ? "Policy version"
                        : "Phiên bản chính sách quyền",
                info == null || info.policyVersion() == null ? ""
                        : String.valueOf(info.policyVersion()));
    }

    private static int infoRow(Sheet sheet, int index, String label,
                               String value) {
        Row row = sheet.createRow(index);
        row.createCell(0).setCellValue(neutralize(label));
        row.createCell(1).setCellValue(neutralize(
                value == null ? "" : value));
        return index + 1;
    }

    private static void writeCell(Cell cell, ExcelCellKind kind,
                                  Object value, CellStyle dateStyle,
                                  CellStyle dateTimeStyle) {
        if (value == null) {
            return;
        }
        ExcelCellKind effective = kind == null ? ExcelCellKind.TEXT : kind;
        switch (effective) {
            case NUMBER -> {
                BigDecimal number = toBigDecimal(value);
                if (number == null) {
                    cell.setCellValue(neutralize(String.valueOf(value)));
                } else if (number.precision() <= 15) {
                    cell.setCellValue(number.doubleValue());
                } else {
                    // Quá 15 chữ số có nghĩa: double sẽ làm tròn lặng,
                    // giữ chuỗi thập phân chính xác.
                    cell.setCellValue(number.toPlainString());
                }
            }
            case BOOLEAN -> {
                if (value instanceof Boolean bool) {
                    cell.setCellValue(bool);
                } else {
                    cell.setCellValue(neutralize(String.valueOf(value)));
                }
            }
            case DATE -> {
                LocalDate date = toLocalDate(value);
                if (date == null) {
                    cell.setCellValue(neutralize(String.valueOf(value)));
                } else {
                    cell.setCellValue(Date.from(date.atStartOfDay(
                            ZoneId.systemDefault()).toInstant()));
                    cell.setCellStyle(dateStyle);
                }
            }
            case DATETIME -> {
                Instant instant = toInstant(value);
                if (instant == null) {
                    cell.setCellValue(neutralize(String.valueOf(value)));
                } else {
                    cell.setCellValue(Date.from(instant));
                    cell.setCellStyle(dateTimeStyle);
                }
            }
            case TEXT -> cell.setCellValue(
                    neutralize(String.valueOf(value)));
        }
    }

    private static BigDecimal toBigDecimal(Object value) {
        try {
            if (value instanceof BigDecimal decimal) {
                return decimal;
            }
            if (value instanceof Number number) {
                return new BigDecimal(number.toString());
            }
            return new BigDecimal(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static LocalDate toLocalDate(Object value) {
        try {
            if (value instanceof LocalDate date) {
                return date;
            }
            if (value instanceof LocalDateTime dateTime) {
                return dateTime.toLocalDate();
            }
            if (value instanceof Instant instant) {
                return instant.atZone(ZoneId.systemDefault())
                        .toLocalDate();
            }
            String text = String.valueOf(value).trim();
            return LocalDate.parse(text.length() > 10
                    ? text.substring(0, 10) : text);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Instant toInstant(Object value) {
        try {
            if (value instanceof Instant instant) {
                return instant;
            }
            if (value instanceof LocalDateTime dateTime) {
                return dateTime.atZone(ZoneId.systemDefault())
                        .toInstant();
            }
            if (value instanceof LocalDate date) {
                return date.atStartOfDay(ZoneId.systemDefault())
                        .toInstant();
            }
            return Instant.parse(String.valueOf(value).trim());
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Trung hoà formula injection: ô chuỗi mở đầu {@code = + - @}
     * tab/CR (kể cả sau khoảng trắng đầu) được tiền tố dấu nháy đơn
     * để mọi công cụ bảng tính đọc là văn bản. Cắt ở trần ô xlsx.
     */
    public static String neutralize(String value) {
        if (value == null) {
            return "";
        }
        String text = value.length() > MAX_CELL_CHARS
                ? value.substring(0, MAX_CELL_CHARS) : value;
        String trimmed = text.stripLeading();
        if (!trimmed.isEmpty()
                && "=+-@\t\r".indexOf(trimmed.charAt(0)) >= 0) {
            return "'" + text;
        }
        return text;
    }

    private static CellStyle headerStyle(
            org.apache.poi.ss.usermodel.Workbook workbook) {
        CellStyle style = workbook.createCellStyle();
        Font font = workbook.createFont();
        font.setBold(true);
        style.setFont(font);
        return style;
    }

    private static CellStyle dateStyle(
            org.apache.poi.ss.usermodel.Workbook workbook,
            String pattern) {
        CellStyle style = workbook.createCellStyle();
        style.setDataFormat(workbook.createDataFormat()
                .getFormat(pattern));
        return style;
    }

    private static int columnWidth(ExcelColumn column) {
        int labelLength = column.label() == null ? 12
                : column.label().length();
        int width = Math.max(14, Math.min(42, labelLength + 6));
        return width * 256;
    }

    /** Tên trang xlsx: tối đa 31 ký tự, bỏ ký tự cấm. */
    static String sheetName(String name, String fallback) {
        String cleaned = name == null ? ""
                : name.replaceAll("[\\\\/?*\\[\\]:]", " ").trim();
        if (cleaned.isBlank()) {
            cleaned = fallback;
        }
        return cleaned.length() > 31 ? cleaned.substring(0, 31)
                : cleaned;
    }
}
