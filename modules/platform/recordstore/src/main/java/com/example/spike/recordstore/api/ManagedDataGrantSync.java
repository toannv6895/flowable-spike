package com.example.spike.recordstore.api;

import java.util.List;
import java.util.Map;

/**
 * Cổng đồng bộ grant managed từ cấu hình ngoài (ví dụ rowAccess của
 * Workspace App) vào chính sách dữ liệu published của tenant.
 *
 * <p>Mỗi nguồn managed (ví dụ {@code workspace-app:<appKey>:
 * <pageKey>}) sở hữu đúng các grant mang {@link DataGrant#source()}
 * bằng nguồn đó: đồng bộ thay toàn bộ grant của các nguồn được nêu
 * bằng tập mong muốn (rỗng = gỡ), giữ nguyên mọi grant khác, và
 * publish một version mới đóng băng hash khi nội dung thật sự đổi.
 * Không đổi thì không tạo version mới (idempotent).
 *
 * <p>Chỉ actor quản trị dữ liệu (như quản trị chính sách) mới đồng
 * bộ được; thiếu quyền, draft chính sách đang soạn dở xung đột, hay
 * grant không publish được đều là lỗi rõ — caller không được lưu
 * cấu hình nguồn như thể đã đồng bộ.
 */
public interface ManagedDataGrantSync {

    /** Kết quả đồng bộ: version published sau đồng bộ + có đổi không. */
    record Result(int publishedVersion, boolean changed,
                  String contentHash) {
    }

    /**
     * Thay grant managed của từng nguồn trong {@code desiredBySource}
     * (khoá là nguồn, giá trị là tập grant mong muốn của nguồn đó;
     * grant trong tập phải mang đúng {@code source} bằng khoá).
     */
    Result syncManagedGrants(ActorContext actor,
                             Map<String, List<DataGrant>> desiredBySource);
}
