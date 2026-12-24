# Thẩm quyền element biểu mẫu P1 (own-decision, 2026-12-24)

Nguyên tắc: dữ liệu form tự khai không phải sự thật quy trình. Server
chỉ tin actor đã xác thực, bản đã lưu cùng scope và dữ liệu dòng nộp
lên để tính lại; phần còn lại ghi nhãn rõ dưới đây.

## chatThread
- Tin mới: `authorId` phải đúng actor đã xác thực, mạo bị từ chối;
  `authorName` đóng dấu lại từ participants đã khai (không tin client).
- Có bản đã lưu cùng scope (lần nộp gần nhất cùng tenant/form/scope):
  append-only — tiền tố đã lưu phải giữ nguyên id/authorId/text/at/
  mentions, bản ghi lại lấy nguyên văn bản đã lưu; sửa/xoá/đảo bị từ chối.
- Không actor (system) hoặc không bản đã lưu: không kiểm được lịch
  sử, giá trị là dữ liệu form tự khai.

## approvalChecklist
- Bước có `assignee`: chỉ actor đó hoặc thành viên nhóm đó mới tích
  được (khi có actor). Server đóng dấu `checkedBy`/`checkedAt`,
  ghi đè giá trị client gửi.
- Bước đã tích ở bản đã lưu cùng scope và không đổi trạng thái/ghi
  chú: giữ nguyên dấu người tích, người nộp sau không bị ép lại.
- Không actor: dữ liệu form tự khai, không phải phê duyệt thật.

## importWizard
- Giá trị nộp kèm `rows` (dữ liệu dòng theo tên cột, trần maxRows,
  ô ≤2000 ký tự, tổng ≤2.000.000 ký tự). Server tính lại
  totalRows/validRows/errorRows/status từ rows + mapping + trường
  bắt buộc; counts/status client khai bị bỏ qua. Thiếu rows bị từ chối.

## Display type dữ liệu tĩnh (own-decision)
activityTimeline, auditDiff, notificationCenter, miniChart, orgChart
hiển thị dữ liệu tĩnh trong cấu hình (hoặc biến tham chiếu nếu khai),
chỉ hiển thị, không vào payload và không phải dữ liệu thật của hệ
thống (lịch sử/kiểm toán/hộp thư/số đo/cơ cấu thật). Nhãn này có
trong schema, ComponentTypes và property panel.

## codeEditor markdown / barcode
- Markdown sanitize khi lưu phía server (và khi rời ô nhập phía
  client): khử HTML thô, thẻ nguy hiểm kèm nội dung, scheme link
  javascript/data/vbscript; giữ cú pháp markdown và khối code fence.
- Barcode pattern: tối đa 200 ký tự, cấm lượng hoá lồng nhau và
  backreference lúc deploy/nộp, kèm trần bước khớp chống ReDoS.
