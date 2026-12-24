package com.example.spike.recordstore.infrastructure;

/**
 * Đường HTTP tới chỉ mục chiếu ngoài (cùng mẫu QuickwitTransport của
 * audit): adapter dựng đường dẫn/thân, transport chỉ chuyển byte,
 * test thay bằng giả lập. Đường dẫn tương đối để địa chỉ nội bộ
 * không rò ra ngoài.
 */
public interface ProjectionIndexTransport {

    record Response(int status, String body) {
        public boolean is2xx() {
            return status >= 200 && status < 300;
        }
    }

    Response send(String method, String path, String body,
                  String contentType, int timeoutMs) throws Exception;
}
