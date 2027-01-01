# Mono-font PDF embed — phương án trình chốt (Q8, 2027-01-01)

Trạng thái: **chờ Toàn chốt, chưa implement thay đổi nào.**

Hiện trạng: 9 family authored + tenant font; mọi family hạ xuống font
set kèm fallback DejaVu Sans + Noto Sans CJK SC + Noto Emoji;
`pdfEmbedded=true`, `Identity-H`. Subset đã chạy: PDF mẫu thật
(JasperReports 7.1.1, A4 1 trang) 16.261 byte, đúng 1 font embed
DejaVuSans (emb/sub/uni = yes theo pdffonts) — fallback không tự
nhúng khi không dùng glyph. Tiếng Việt: DejaVu Sans/Serif 57/57,
Arimo 137/137 codepoint; Mono thiếu 22/57 nên cần fallback.
License: Arimo/Noto OFL 1.1, DejaVu permissive, Arial thật không bundle.

Phương án:
- A. Giữ đa font + subset: chất lượng/Việt/CJK/emoji/tenant font tốt
  nhất; PDF thường đã nhỏ nhờ subset; jar nặng ~8,8MB font bundle.
- B. Mono-font một family + subset (vd Arimo): PDF nhỏ/dự đoán nhất,
  nhưng tiết kiệm so với A chưa đo được lớn; mất serif/mono/CJK/
  emoji/tenant font, breaking definition đã chọn font khác.
- C. Theo tenant: mặc định một family, tenant bật đa font/tenant
  font; thêm config/cache-key/test ma trận.

Khuyến nghị: giữ A ngắn hạn; chỉ chốt B/C khi số đo p95 kích thước
PDF + số font/PDF trên tenant thật chứng minh đa font là vấn đề.
Nếu chốt mono vì xác định hình học, dùng Arimo + fallback CJK/Emoji
ghi rõ là ngoại lệ ("mono + fallback").
