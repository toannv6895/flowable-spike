# ADR: Preview, dataset, parameter, ACL và audit cho Báo cáo

Trạng thái: áp dụng từ lát `report-policy-20261225` (backend).
Own-decision trên nền hành vi đã có; chưa có demo Enterprise để
đối chiếu các điểm này.

## Bối cảnh

Preview trước đây resolve dữ liệu thật chỉ với quyền xem
(`design:report:view` + READ nguồn), trần tới 10.000 dòng: xem
trước PDF là một đường xuất dữ liệu không qua cổng EXPORT.
Parameter chỉ vào renderer, chưa lọc dataset. Audit chỉ có
SUCCESS/FAILURE, không gắn version/hash. Định nghĩa gửi inline
từ client, khối `permissions` trong định nghĩa không tin được.
Dataset ngoài RECORD_TYPE bị từ chối chung chung.

## Quyết định

1. **Preview fail-closed.** Dữ liệu thật chỉ rời hệ thống qua
   dataset resolver server với grant EXPORT tường minh trên
   nguồn — kể cả preview. Có EXPORT: preview dữ liệu thật, trần
   `min(maxRows, 500)` dòng, vượt trần từ chối tường minh, không
   cắt lặng. Không EXPORT: preview render dòng mẫu tổng hợp
   (20 dòng theo kiểu trường, trường sensitive trống), không
   truy vấn dataset chút nào — không rò dữ liệu, không oracle
   tồn tại. Header `X-Report-Mode: real|sample` cho client biết.
   Print/export luôn cần EXPORT như trước.
2. **Parameter lọc dataset.** Parameter khai `filter:{field,op}`
   (field phải là trường dataset đã khai, op trong allowlist
   EQ/NE/LT/LTE/GT/GTE/CONTAINS/STARTS_WITH) thì giá trị đã ép
   kiểu thành comparison trong truy vấn server, AND với
   predicate tenant/RBAC/ABAC của tầng dữ liệu. Chỉ parameter đã
   khai mới được gửi; tên hệ thống Jasper (`REPORT_*`, `FILTER`,
   `SORT_FIELDS`…) và tên danh tính (`tenantId`, `userId`,
   `groups`…) không khai/gửi được. Enum phải thuộc options,
   required phải có giá trị hoặc default, RECORD_REF phải là
   UUID. Lọc/sắp xếp trên trường bị che (sensitive/taint/ẩn)
   bị từ chối: đó là oracle dò dữ liệu dù đầu ra đã che.
3. **Sensitive từ server.** Trường sensitive/taint suy từ định
   nghĩa loại bản ghi phía server (kể cả computed suy diễn từ
   trường sensitive); trường khai trong báo cáo nhưng vắng trong
   schema server của người gọi (ẩn, sensitive bị lọc, không tồn
   tại) cũng bị che. Computed đọc trường vắng mặt hoặc đọc qua
   `$target/$input` bị che fail-closed. Cờ `sensitive` client
   khai chỉ che thêm, không mở được gì. Nới lỏng cho phép xuất
   trường sensitive khi có quyền trường đồng nhất + EXPORT là
   quyết định riêng, chưa làm.
4. **Version hoá + content hash.** Bảng
   `report_designer_definition` (V66): draft/published/retired,
   một draft + một published cho mỗi (tenant, key), publish
   đóng băng, sửa là version mới. `version`/`status`/
   `contentHash` do server đóng dấu; hash SHA-256 trên JSON
   canonical (khoá sắp xếp, số chuẩn hoá), loại trừ chính
   `contentHash`. Render theo `reportKey` nạp bản published từ
   server và kiểm hash trước khi dùng; key của tenant khác từ
   chối giống hệt key không tồn tại. Định nghĩa inline luôn là
   draft trong audit dù client khai published.
5. **Per-report ACL ở server.** Bảng `report_designer_acl`
   (V66), entry user/group × view/print/export/design/publish ×
   allow/deny. Có ACL thì hành động phải được allow tường minh;
   deny thắng mọi allow kể cả admin; admin được phép khi không
   có deny. Chưa có ACL thì quyền phẳng RBAC + cổng EXPORT
   quyết định (báo cáo cũ không gãy). Khối `permissions` trong
   định nghĩa chỉ là metadata designer, không dùng để enforce.
   Thay ACL chỉ admin tenant. Khi policy store vắng mặt (profile
   không phải postgres) ACL không enforce được và audit ghi
   `acl=unavailable`; production chạy postgres nên store luôn có.
6. **Dataset ngoài RECORD_TYPE từ chối tường minh.** GRID_VIEW
   chưa có registry server; SAVED_QUERY execution đang
   allowlist cho module page và trả dữ liệu trang chưa che
   trường, không có ngữ nghĩa EXPORT; DATA_OBJECT không có
   metadata trường sensitive hay grant EXPORT, đường đọc hiện
   tại quét toàn bộ theo ngữ cảnh ThreadLocal. Cả ba từ chối
   DENIED kèm lý do thay vì nối nửa vời. Muốn nối phải qua cùng
   resolver contract: tenant/RBAC/ABAC, che trường, trần dòng,
   EXPORT gate, audit như RECORD_TYPE.
7. **Audit gắn danh tính định nghĩa.** Mọi preview/print/export
   ghi outcome SUCCESS/DENIED/INVALID/ERROR vào audit hash-chain
   chung, detail gồm format, số dòng thật, thời gian, version,
   status, mode, content hash, parameter đã mask (sensitive là
   `***`, còn lại fingerprint SHA-256 rút gọn — không bao giờ
   giá trị thô) và quyết định ACL. Render dữ liệu thật mà ghi
   audit thất bại thì từ chối, không trả byte chưa kiểm toán.
8. **Formula injection.** XLSX: ô bắt đầu (sau space/tab/CR/LF,
   control, NBSP, BOM hoặc zero-width) bằng `= + - @ | %` hoặc
   biến thể full-width bị trung hoà bằng dấu `'` theo OWASP,
   trừ số thuần viết dạng chữ; áp cho dữ liệu dòng, parameter
   và cả print text tĩnh/biểu thức. Số/ngày thật vẫn ghi
   numeric/date cell để Excel SUM được (2026-12-25).

## Adopt-vs-build

- JasperReports (LGPL-3.0) đã adopt qua adapter từ trước; danh
  sách parameter hệ thống lấy theo `JRParameter` của chính thư
  viện, không tự chế engine.
- Formula injection theo hướng dẫn OWASP CSV Injection; không
  thêm thư viện cho một hàm trung hoà nhỏ có test.
- Mô hình quyền dataset + row-level filter tham khảo Apache
  Superset (Apache-2.0, dataset permission + RLS theo role)
  nhưng không adopt mã (Python/SQL clause): ở đây filter là AST
  có kiểu của recordstore, không chèn chuỗi SQL.
- Canonical hash tự xây trên cây map đã parse (subset xác định,
  có test); thư viện RFC 8785/JCS chưa cần vì hash chưa phải
  kiểm chứng chéo hệ thống. Khi cần, đổi sang RFC 8785 và
  version hoá tiền tố hash.
- ACL/version store dùng JDBC thuần + Flyway như các module
  platform hiện có (record report V54, RBAC V58), không thêm
  framework.

## Hệ quả / còn mở

- Designer không có EXPORT trên nguồn sẽ thấy dữ liệu mẫu khi
  preview: đúng ý đồ, UI nên hiện nhãn mẫu theo
  `X-Report-Mode` (lát frontend).
- HTTP cho save-draft/publish/ACL chưa nối: cần route RBAC
  riêng (publish/ACL không được rơi vào quyền view/export hiện
  tại của `/api/design/reports/*`). Service + store + test đã
  sẵn làm contract cho lát đó.
- Job export lớn, cache compile theo hash, dataset
  GRID_VIEW/SAVED_QUERY/DATA_OBJECT thật: chưa làm, từ chối
  tường minh thay vì im lặng.
