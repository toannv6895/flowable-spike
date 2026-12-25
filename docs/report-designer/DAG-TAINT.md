# DAG phụ thuộc, taint và ngữ nghĩa aggregate (P0, 2026-12-25)

## Mô hình

Mỗi đối tượng trong định nghĩa báo cáo là một nút DAG với ID ổn định:
`field:amount`, `param:fromDate`, `variable:grandTotal` (aggregate đã gấp),
`calculated:discount` (tính khi đọc), `group:byCustomer`,
`column:lines.amount`, `subtotal:lines.amount`, `chart:revenue`,
`crosstab:matrix1`, `element:gt`, `band:summary`, `dataset:main`.
Cạnh `A -> B` nghĩa là B phụ thuộc A; đổi tên/xoá A ảnh hưởng B
(`impactOf`, `validateRename`, `deleteBlockers` trong
`ReportDependencyGraph`).

Một DAG lái bốn cổng:

1. **Chu trình + thứ tự tính.** Biến được tham chiếu biến khai sau; compiler
   phát biến theo thứ tự topo. Chu trình bị từ chối kèm đường đi
   (`REPORT_DEPENDENCY_CYCLE: calculated:a -> calculated:b -> calculated:a`).
2. **Projection tối thiểu.** Chỉ field/parameter/variable tới được từ band,
   nhóm, sắp xếp và bộ lọc mới vào design đã biên dịch; trường khai nhưng
   không dùng (kể cả chỉ dùng bởi biến không dùng) bị loại.
3. **Taint sensitive/masked.** Taint lan qua calculated, aggregate, subtotal,
   phần trăm, chart và crosstab. Giá trị hiển thị bị taint in `***` (không
   trống, không tổng một phần để trừ ngược); nhóm/chart/crosstab/printWhen
   bị taint thì từ chối render (`REPORT_MASKED_AGGREGATE`) vì che quyết định
   cấu trúc sẽ lộ số lượng nhóm hoặc đổi ngữ nghĩa im lặng. Ở thời điểm
   thiết kế, field/parameter khai `sensitive` không được nuôi aggregate,
   subtotal, chart, crosstab, nhóm hay printWhen
   (`REPORT_TAINT_AGGREGATE/GROUP/STRUCTURAL`).
4. **Phân tích biểu thức.** `ReportExpressionAnalyzer` trích phụ thuộc, suy
   kiểu, pha đọc và chi phí cho từng AST; lỗi có vị trí
   (`$.variables.grandTotal.expression.args[0]`).

## Ngữ nghĩa aggregate

Hai dạng phải phân biệt, trộn lẫn là lỗi:

- **Aggregate trên dòng:** `SUM(price * qty)` — biểu thức theo dòng được gấp
  theo `calculation` + `resetScope` của biến. Biểu thức của biến aggregate
  không chứa hàm aggregate (`REPORT_VARIABLE_DOUBLE_AGGREGATE`) và không
  tham chiếu biến aggregate khác (`REPORT_EXPRESSION_AGGREGATE_OF_AGGREGATE`).
- **Biểu thức trên aggregate:** `salaryTotal / grandTotal`, hoặc ở chân bảng
  `DIVIDE(SUM(amount), SUM(qty))` (trung bình có trọng số). Biến tính toán
  (`calculation: NONE`) chứa hàm aggregate bị từ chối
  (`REPORT_VARIABLE_AGGREGATE_EXPRESSION`) vì không có phạm vi đặt lại.

Pha đọc (`evaluationTime`): `NOW` giá trị chạy theo dòng, `PAGE` cuối trang,
`GROUP` cuối nhóm, `REPORT` cuối báo cáo, `AUTO` suy từ band (chi tiết =
NOW, chân nhóm = GROUP, chân trang = PAGE, tổng kết = REPORT). Phần tử/cột
đọc biến aggregate khai pha muộn được biên dịch với evaluation time tương
ứng (tỷ lệ trên tổng cuối cho từng dòng chi tiết). Biến tính toán trộn giá
trị theo dòng với aggregate ở pha muộn bị từ chối (`REPORT_PHASE_MIXED`) vì
Jasper không định nghĩa giá trị đó. `incrementScope` chỉ áp dụng khi khai
tường minh; bỏ trống giữ tăng theo dòng như trước (mặc định schema `REPORT`
không được đổi tổng của báo cáo cũ im lặng).

## Giới hạn và fail-closed

- Độ sâu AST ≤ 32, ≤ 200 nút/biểu thức, chi phí ≤ 1.000/biểu thức và
  ≤ 5.000/toàn báo cáo (aggregate đắt hơn nút thường).
- Khoá lạ trên nút biểu thức (`script`, `sql`, `url`, `className`, `jrxml`)
  bị từ chối thay vì bỏ qua, để khoá lén không thành có nghĩa ở compiler sau.
  Không có loại nút cho Java/SQL/scriptlet/JRXML/URL; tham chiếu ngoài
  dataset của báo cáo không bao giờ resolve (cô lập tenant).
- `calculation`/`resetScope`/`incrementScope`/`evaluationTime` ngoài
  allowlist là lỗi validate, không còn mặc định im lặng ở compiler.
- Trường tính toán khai trong dataset (`field.expression`) được mô hình hoá
  trong DAG để phân tích ảnh hưởng nhưng bị từ chối tường minh
  (`REPORT_CALCULATED_FIELD_UNSUPPORTED`) vì resolver/compiler chưa tính nó;
  dùng biến tính toán hoặc biểu thức cột.
- Evaluator phân biệt `VALUE`/`NULL`/`MISSING`/`MASKED`: masked lan qua mọi
  toán tử kể cả `COALESCE` (fallback sẽ lộ masked có null hay không), chia
  cho 0 là `NULL` theo hợp đồng, còn masked/missing ở đường evaluate thường
  ném lỗi thay vì ô trống im lặng.

## Adopt-vs-build

Tham khảo clean-room: mô hình reset/increment/evaluation cổ điển của báo cáo
banded (JasperReports, DynamicReports) và spike DynamicReports 2026-12-25
(không adopt: tiết kiệm dưới ngưỡng 3 pw, fork một maintainer, bề mặt
SQL/expression/scriptlet phải tự cổng). Giữ JasperReports trực tiếp sau
adapter; DAG/taint/analyzer là phần lõi tự sở hữu vì không thư viện nào có
schema tenant, masking theo RBAC/ABAC hay cổng suy luận tổng bị che.
Không thêm dependency mới; parser là AST allowlist sẵn có.

## Partial / chưa làm

- Projection ở tầng design đã biên dịch; resolver vẫn đọc hàng theo
  `dataset.fields` (query projection ở RecordStore chưa nối).
- Masked set của báo cáo con chưa truyền qua `SubreportInput` (báo cáo con
  resolve masking riêng ở service); taint trong báo cáo con theo masked set
  của chính nó khi service nối.
- Đổi tên/xoá có API impact cho designer nhưng UI chưa có hộp thoại xác nhận
  liệt kê dependent; diagnostics vòng lặp/aggregate/taint đã hiện trong
  danh sách vấn đề của designer.
