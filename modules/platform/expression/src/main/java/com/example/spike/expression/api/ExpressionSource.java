package com.example.spike.expression.api;

/**
 * Biểu thức lưu trong định nghĩa: chuỗi nguồn mờ + hash AST +
 * phiên bản ngữ nghĩa. Định nghĩa không lưu AST đã parse; parse và
 * type-check diễn ra khi validate/publish (gd1-design.md §1).
 *
 * @param source           chuỗi biểu thức như người thiết kế viết
 * @param astHash          SHA-256 của AST chuẩn hoá, null nếu chưa parse
 * @param semanticsVersion 1 = hành vi form hiện tại, 2 = ngữ nghĩa
 *                         core generic (chưa đóng băng, cổng E2)
 * @param legacy           true nếu biểu thức chuyển từ định nghĩa cũ
 *                         và chưa type-check sạch: publish cảnh báo
 *                         liệt kê tường minh, không chặn chạy
 */
public record ExpressionSource(String source, String astHash,
                               int semanticsVersion, boolean legacy) {

    public static ExpressionSource of(String source, int semanticsVersion) {
        return new ExpressionSource(source, null, semanticsVersion, false);
    }
}
