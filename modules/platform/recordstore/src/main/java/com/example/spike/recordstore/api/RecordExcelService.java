package com.example.spike.recordstore.api;

import java.io.OutputStream;
import java.time.Instant;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

/**
 * Cửa công khai Excel của recordstore (GĐ6 đội C, gd6-design
 * §3.3/§5.2). Mọi bề mặt đi qua cổng phân quyền GĐ5
 * {@link DataAccessGate}: xuất cần thao tác {@code EXPORT}, mẫu
 * nhập cần {@code CREATE}/{@code UPDATE}, nhập ghi từng dòng qua
 * cổng ghi của {@link RecordStore} như API thường. Trường
 * ẩn/sensitive vắng ở mọi cột/nhãn/lỗi, kể cả admin ở đường xuất.
 *
 * <p>Đội B (báo cáo) chỉ phụ thuộc {@link #writeWorkbook} để xuất
 * kết quả đã qua cổng của lần chạy báo cáo — không POI trực tiếp,
 * không writer thứ hai.
 */
public interface RecordExcelService {

    /** Kiểu ô Excel của một cột xuất. */
    enum ExcelCellKind { TEXT, NUMBER, DATE, DATETIME, BOOLEAN }

    /** Một cột xuất: khoá trường, nhãn hiển thị, kiểu ô. */
    record ExcelColumn(String key, String label, ExcelCellKind kind) {
    }

    /**
     * Trang thông tin kèm file xuất để đối soát: ai xuất, khi nào,
     * bộ lọc dạng đọc được, số dòng, policy version. Không chứa
     * giá trị dữ liệu hay tên trường ẩn.
     */
    record ExcelWorkbookInfo(String title, String sheetName,
                             String generatedBy, Instant generatedAt,
                             String filterDescription,
                             Integer rowCount, Long policyVersion,
                             String locale) {
    }

    /** File tải xuống sau khi kiểm lại quyền hiện tại. */
    record ExcelDownload(byte[] content, String fileName, int rows,
                         boolean truncated, long policyVersion) {
    }

    /**
     * Ghi workbook xlsx streaming (SXSSF): số thập phân là ô số,
     * ngày là ô ngày, ô chuỗi mở đầu {@code = + - @} tab/CR được
     * trung hoà chống formula injection. {@code rows} là iterator
     * để không giữ toàn bộ dữ liệu/workbook trong bộ nhớ.
     */
    void writeWorkbook(OutputStream out, List<ExcelColumn> columns,
                       Iterator<List<Object>> rows,
                       ExcelWorkbookInfo info);

    /**
     * Mẫu nhập sinh từ định nghĩa + quyền ghi của actor: cột chỉ
     * trường ghi được, không computed/movement/rollup/ẩn/sensitive;
     * kèm trang hướng dẫn và trang dòng con nếu loại có tập con.
     * Cần CREATE (mode create) hoặc UPDATE (mode update).
     */
    byte[] template(ActorContext actor, String typeKey, String locale,
                    String mode);

    /** Tạo job xuất qua cổng EXPORT; trả trạng thái job. */
    ExcelJobView createExportJob(ActorContext actor, String typeKey,
                                 ExcelExportRequest request);

    /** Trạng thái job; chỉ actor tạo job hoặc admin tenant. */
    ExcelJobView job(ActorContext actor, String typeKey, UUID jobId);

    /**
     * Tải file xuất: kiểm lại quyền EXPORT + cột + predicate hiện
     * tại; thu hồi quyền sau khi job xong thì bị chặn, chính sách
     * đổi version thì file sinh lại theo predicate hiện tại.
     */
    ExcelDownload download(ActorContext actor, String typeKey,
                           UUID jobId);

    /**
     * Kiểm toàn bộ file nhập, không ghi: lỗi theo dòng/cột, số
     * dòng sẽ vào, trả previewId + hash file.
     */
    ExcelImportPreview previewImport(ActorContext actor, String typeKey,
                                     String mode, String fileName,
                                     byte[] content);

    /**
     * Ghi theo lô từ preview: mỗi dòng một lệnh canonical qua cổng
     * ghi; chạy lại cùng preview không nhân đôi.
     */
    ExcelImportResult confirmImport(ActorContext actor, String typeKey,
                                    UUID previewId, String fileHash);
}
