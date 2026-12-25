# Validator, expression và dataset contract

## Nguyên tắc

- Schema là nguồn sự thật; JRXML chỉ là đầu ra biên dịch.
- Template không chứa SQL, URL, credential, class name hoặc code tự do.
- Mọi tham chiếu field, parameter, variable, group và style phải tồn tại.
- Lỗi validate trả theo đường dẫn JSON, mã lỗi ổn định và thông điệp tiếng Việt; không lộ dữ liệu tenant khác.

## Kiểm tra cấu trúc

1. `schemaVersion` đúng phiên bản được hỗ trợ.
2. Key của report, field, parameter, variable, group, band, element và style không trùng trong phạm vi của chúng.
3. Group tối đa 2 cấp; field group tồn tại trong dataset và thứ tự sort bắt đầu bằng các field group theo đúng thứ tự.
4. Band `GROUP_HEADER`/`GROUP_FOOTER` bắt buộc có `groupKey` hợp lệ; band khác không được khai `groupKey`.
5. Có đúng một band `DETAIL`; mỗi loại band không lặp ngoài `GROUP_HEADER`/`GROUP_FOOTER` theo group.
6. Element nằm trong chiều rộng in được của trang sau margin; tọa độ và kích thước không âm, chiều rộng/chiều cao lớn hơn 0.
7. Tổng chiều rộng cột bảng không vượt chiều rộng element bảng.
8. Style, format và locale thuộc allowlist của hệ thống.

## Expression AST

- Kind: `LITERAL`, `PARAMETER`, `FIELD`, `VARIABLE`, `FUNCTION`, `BINARY`, `CONDITIONAL`.
- `ref` của parameter/field/variable phải tồn tại; literal chỉ nhận string, number, boolean hoặc null.
- Function và operator thuộc allowlist trong schema; kiểm tra số lượng và kiểu đối số.
- `DIVIDE` phải có chính sách chia cho 0 rõ ràng ở runtime, mặc định trả null và ghi cảnh báo dữ liệu.
- Aggregate function chỉ dùng trong variable hoặc footer có scope rõ; không lồng aggregate trong aggregate.
- Expression không được gọi network, file, reflection, class loading hoặc hàm hệ thống ngoài allowlist.
- Độ sâu AST tối đa 32, tổng node tối đa 500 cho một report.

## Variable và aggregate

- `calculation`, `resetScope`, `incrementScope`, `evaluationTime` phải nhất quán.
- Scope `GROUP` bắt buộc có `resetGroup` hoặc `incrementGroup` hợp lệ.
- Variable chỉ tham chiếu field/parameter và variable đã khai báo trước để tránh vòng lặp.
- Tổng trang dùng `resetScope=PAGE`; tổng group dùng `resetScope=GROUP`; tổng báo cáo dùng `resetScope=REPORT`.

## Dataset contract

- Nguồn chỉ là `RECORD_TYPE`, `GRID_VIEW`, `SAVED_QUERY` hoặc `DATA_OBJECT` đã đăng ký trong catalog.
- Server resolve nguồn theo tenant và kiểm tra RBAC/ABAC trước khi đọc dữ liệu.
- Field nhạy cảm bị loại khỏi dataset nếu người chạy không có quyền; không chỉ che ở giao diện.
- Parameter được bind theo kiểu, không nối chuỗi vào truy vấn.
- `maxRows` bị chặn bởi hạn mức tenant và loại báo cáo; vượt hạn mức chuyển job nền hoặc trả lỗi rõ ràng, không cắt dữ liệu im lặng.
- Sort/group/aggregate thực thi phía server hoặc engine với dữ liệu đã phân quyền.
- Audit ghi report key/version, parameter đã mask, số dòng, định dạng xuất, thời gian và kết quả.

## Cổng spike Jasper

Ba mẫu bắt buộc: hoá đơn 200 dòng, công nợ group/subtotal 2 cấp, balance sheet/expense. Kiểm tra font tiếng Việt, header lặp, hàng cao động, tổng trang, preview khớp PDF, XLSX/DOCX, 1k/10k/100k dòng, field masking, tenant isolation và golden PDF.

## DAG, taint và pha đọc (P0 2026-12-25)

Xem DAG-TAINT.md cùng thư mục: đồ thị phụ thuộc theo ID ổn định, phát hiện
chu trình kèm đường đi, thứ tự topo cho biến, projection tối thiểu,
taint sensitive/masked qua calculated/aggregate/subtotal/phần trăm/chart/
crosstab (hiển thị in ***, cấu trúc bị taint thì từ chối), phân biệt
aggregate trên dòng với biểu thức trên aggregate, pha đọc
NOW/PAGE/GROUP/REPORT/AUTO và ngân sách độ sâu/nút/chi phí biểu thức.
