# Application template mẫu: Nhân sự / Quản lý hồ sơ / Phê duyệt / Kho

Ngày: 2026-12-25. Nhánh `app-template-hr-case-warehouse-20261225`, nền `main`
`aff10cad`. Bốn gói cài được vào tenant tươi bằng cơ chế record-template hiện
có, mỗi gói có workspace/app riêng, Trang mẫu (menu), Biểu mẫu, báo cáo tổng
hợp, mẫu in, hộp thư duyệt, phân quyền hàng/trường và dữ liệu mẫu tiếng Việt.

| Gói | Workspace/app | Loại | Hành động | Trang/Biểu mẫu |
|---|---|---:|---:|---:|
| `hr-operations` | `hrOps` / `hrOpsApp` | 15 | 12 | 11 / 3 |
| `case-management` | `caseOps` / `caseOpsApp` | 10 | 11 | 9 / 2 |
| `approval-process` | `approval` / `approvalApp` | 5 | 7 | 6 / 1 |
| `warehouse-operations` | `warehouseOps` / `warehouseOpsApp` | 16 | 12 | 11 / 3 |

## Nguyên tắc dựng

- Application chỉ là menu/menu con: mỗi Trang mẫu là một mục menu trong app;
  chi tiết là placeholder `scopeDetail` (master-detail với dòng chứng từ)
  custom được trong Page designer. Không tạo trang "Nguồn dữ liệu", không
  tạo element thừa.
- Trường trên Trang/Biểu mẫu dùng nguồn hiện có: `recordBinding` /
  `valueSource recordField`, lookup theo bản ghi, select tĩnh (custom).
  Nguồn Case/Task hệ thống, Data Object, Dictionary, Service Registry thuộc
  lớp Page/Application designer và registry nguồn dữ liệu; hợp đồng gói
  template hiện tại chỉ cho `valueSource recordField` (contract test chặn
  kind khác), nên gói không khai cấu hình chết cho các nguồn đó. Việc chờ
  duyệt đi qua approval binding (hộp thư duyệt hệ thống) và quyền bề mặt
  `work:task:*` / `work:case:*`.
- Core giữ business-blind: toàn bộ nghiệp vụ nằm trong JSON của gói
  (loại/trường/chuyển trạng thái/hành động khai báo/grant/báo cáo/mẫu in/
  trang/biểu mẫu/dữ liệu mẫu). Không sửa code lõi, không thêm primitive.
- Tồn kho, số dư phép, ứng lương, số lần mở lại là movement chỉ-ghi-thêm;
  tổng chứng từ/kỳ lương là rollup từ dòng con; huỷ chứng từ đảo movement.

## Tham khảo open-source và adopt/build

Tham khảo trước khi tự tạo (hành vi/docs công khai, clean-room, không copy
code/UI/text):

- Odoo HR/Inventory (Community LGPL; OCA stock-logistics AGPL-3): hồ sơ nhân
  viên là trung tâm, định mức min/max trên tồn dự báo, reservation, removal
  FEFO/FIFO theo hạn lô, sổ biến động tồn, định giá Standard/FIFO/bình quân.
  Adopt khái niệm; không adopt code (khác stack/license, bundle lớn, kiến
  trúc monolith Python không thay thế được lõi Java hiện có).
- Flowable OSS (Apache-2.0) BPMN/CMMN/DMN và SLA reaction/completion,
  business calendar, escalation step; Camunda DMN quyết tuyến duyệt theo
  ngưỡng. Adopt qua engine/nền hiện có; gói chưa đóng gói model
  BPMN/CMMN/DMN vì installer hiện tại chỉ publish page/form (xem Giới hạn).
- Nghiệp vụ nhân sự Việt Nam qua trang công khai MISA AMIS HRM, Base HRM,
  1Office HRM: vòng đời định biên → tuyển dụng → hồ sơ/hợp đồng → ca/chấm
  công/đơn từ → lương/BHXH/thuế. Chỉ lấy cấu trúc nghiệp vụ generic.

Build còn lại: JSON bốn gói + contract test. Lý do tự tạo: không có gói mẫu
sẵn khớp hợp đồng record-template nội bộ; phần cơ học khó (cài đặt, movement,
rollup, grant, approval, publish trang) đã adopt từ nền.

## Nội dung từng gói

### Nhân sự (`hr-operations`)

Menu: Tổng quan nhân sự, Hồ sơ nhân sự, Hợp đồng, Tuyển dụng, Chấm công,
Đơn từ, Kỳ lương, Phiếu lương, Bảo hiểm, Thuế thu nhập, Bút toán lương.

- Định biên/vị trí (dải lương nhạy cảm), ứng viên qua vòng, trúng tuyển tạo
  hồ sơ nhân viên (không nhập lại), hợp đồng kích hoạt có SoD.
- Đơn phép trừ số dư, đơn ứng lương ghi nợ ứng với trần 50% lương cơ bản,
  huỷ hoàn số dư; duyệt đơn qua hộp thư duyệt theo đơn vị.
- Bảng công khoá kỳ; kỳ lương rollup phiếu lương (thu nhập, bảo hiểm NLĐ,
  thuế, thực lĩnh), tính → duyệt (SoD) → ghi sổ sinh bút toán lương mẫu
  sang kế toán → khoá kỳ.
- Khai báo bảo hiểm tăng/giảm/điều chỉnh với tỷ lệ là tham số trên bản ghi
  (mặc định mẫu 10,5% NLĐ / 21,5% doanh nghiệp, kiểm chứng văn bản gốc
  trước khi dùng thật); khấu trừ thuế theo kỳ, người phụ thuộc.
- Quyền: nhân viên chỉ hồ sơ/phiếu lương của mình; quản lý theo đơn vị và
  bị ẩn lương; HR/payroll thấy lương; kế toán thấy tổng kỳ và bút toán,
  ẩn lương cá nhân; kiểm toán đọc và bị ẩn trường nhạy cảm.

### Quản lý hồ sơ (`case-management`)

Menu: Tổng quan hồ sơ, Tiếp nhận, Hồ sơ đang xử lý, Việc con, Chính sách
SLA, Định tuyến, Escalation, Đánh giá hài lòng, Kiến thức.

- Tiếp nhận đa kênh dạng trường dữ liệu, phân loại ưu tiên = ảnh hưởng ×
  mức khẩn (điểm và nhãn tính tự động), định tuyến theo nhóm/người xử lý,
  quy tắc định tuyến và chính sách SLA phản hồi/xử lý là bản ghi cấu hình.
- Vòng đời Mới → Đã phân loại → Đang xử lý ⇄ Chờ người yêu cầu (tạm dừng
  SLA) / Chờ bên thứ ba → Đã giải quyết → Đã đóng (bắt buộc mã nguyên
  nhân) → Mở lại (đếm số lần). Escalation tạo bản ghi và đánh dấu nguy cơ
  SLA. Việc con khảo sát/phê duyệt chi phí/nhà cung cấp.
- Ghi chú nội bộ tách trường, ẩn với người yêu cầu và kiểm toán. CSAT thấp
  (≤2) khi xem xét tự tạo escalation cấp trưởng nhóm. Bài kiến thức liên
  kết hồ sơ. Liên kết quy trình ghi mã quy trình/biểu mẫu/báo cáo.

### Phê duyệt (`approval-process`)

Menu: Tổng quan phê duyệt, Chờ duyệt, Đề xuất của tôi, Chính sách duyệt,
Uỷ quyền, Rà soát song song.

- Cấp duyệt tính theo số tiền/rủi ro (quản lý → tài chính → giám đốc),
  bảng chính sách duyệt là bản ghi cấu hình, bước duyệt sinh theo cấp,
  trả lại bổ sung giữ lý do, không tự duyệt (SoD), uỷ quyền có thời hạn và
  hạn mức, gán người duyệt thay chặn người đề xuất, rà soát song song
  tài chính/kỹ thuật/pháp lý, hộp thư duyệt cho cấp quản lý.
- Đề xuất ghi loại/mã chứng từ nguồn và mã quy trình/biểu mẫu để dùng chung
  cho nhân sự/hồ sơ/kho/ERP.

### Kho (`warehouse-operations`)

Menu: Tổng quan kho, Tồn và lô hạn, Lô và hạn dùng, Nhập kho, Xuất kho,
Chuyển kho, Kiểm kê, Giữ chỗ, Định mức đặt hàng, Danh mục hàng, Danh mục kho.

- Nhập/xuất/chuyển/kiểm kê là chứng từ có dòng, duyệt ghi sổ bằng movement
  (tồn theo kho/lô và tồn hàng), huỷ đảo movement, không xuất âm, kiểm kê
  điều chỉnh theo chênh lệch thực tế − sổ sách, SoD người lập/người duyệt.
- Lô/hạn dùng, dòng xuất đánh dấu gợi ý FEFO (lô gần hạn nhất trong dữ liệu
  mẫu), giữ chỗ trừ tồn khả dụng và giải phóng đảo movement, định mức
  min/max với cảnh báo dưới định mức và số lượng đề xuất, định mức nguyên
  vật liệu gồm hao hụt, giá trị tồn theo giá vốn bình quân khai trên bản
  ghi tồn.
- Liên kết ERP bằng mã hàng/mã kho/đơn hàng/chứng từ nguồn; cài chung với
  gói ERP không xung đột prefix. Quyền theo chi nhánh; bán hàng xem tồn khả
  dụng và giữ chỗ, ẩn giá vốn; kế toán/kiểm toán đọc, kiểm toán ẩn giá vốn.

## Liên kết chéo

| Liên kết | Cơ chế trong gói |
|---|---|
| Tuyển dụng → Hồ sơ | Hành động trúng tuyển tạo `hr_employee` từ ứng viên |
| Chấm công/đơn từ → Lương | Bảng công khoá, phiếu lương ghi ngày công/tăng ca/phụ cấp; đơn phép/ứng cập nhật số dư |
| Lương → Kế toán | Duyệt kỳ lương, ghi sổ tạo `hr_payroll_posting` tổng thực lĩnh |
| Lương → Bảo hiểm/thuế | Khai báo bảo hiểm và khấu trừ thuế theo nhân viên/kỳ, cùng số liệu phiếu lương mẫu |
| Kho → ERP | Mã hàng/kho ERP, đơn hàng, chứng từ nguồn trên phiếu nhập/xuất/giữ chỗ |
| Hồ sơ → Quy trình/biểu mẫu/báo cáo | `caseops_process_link` ghi mã quy trình/biểu mẫu/báo cáo |
| Phê duyệt dùng chung | Đề xuất ghi loại/mã chứng từ nguồn (nhân sự/hồ sơ/kho/ERP) |

## Giới hạn đã biết (không trình diễn như đã có)

1. Installer hiện tại chỉ đóng gói page/form; chưa đóng gói model
   BPMN/CMMN/DMN, Report designer, Data Object/Dictionary/Service Registry,
   SLA engine, persona/placeholder động, dependency giữa gói hay nâng cấp
   version. Các nhánh placeholder/persona/datasource/typed-contract chưa
   merge vào nền `aff10cad`; `layout_json` còn `varchar(2000)`.
2. Nhân sự: chưa nộp cổng bảo hiểm/thuế, chưa máy chấm công/GPS, chưa chi
   lương ngân hàng, chưa truy lĩnh sau khoá kỳ; tỷ lệ/tham số là dữ liệu
   mẫu cần kiểm chứng văn bản gốc và cấu hình theo kỳ hiệu lực.
3. Hồ sơ: chưa intake email/chat thật, chống trùng/gộp hồ sơ, đồng hồ SLA
   tự động theo lịch làm việc hay thông báo escalation; trạng thái SLA là
   trường dữ liệu do hành động cập nhật.
4. Phê duyệt: chưa model BPMN/DMN đóng gói, chưa timeout tự chuyển cấp;
   cấp duyệt là biểu thức, chính sách là bản ghi cấu hình.
5. Kho: FEFO là gợi ý/dữ liệu mẫu, chưa picker tự chọn lô; giá vốn bình
   quân khai trên bản ghi tồn, chưa định giá FIFO/bình quân tự động theo
   biến động; chưa wave picking, quét mã thiết bị, route nhiều bước.
6. Cài lại cùng gói với nội dung khác bị conflict chặn (không ghi đè tuỳ
   biến); gỡ gói không xoá dữ liệu nghiệp vụ đã phát sinh.

## Nghiệm thu

Kết quả 2026-12-25 trên PostgreSQL 17, tenant tươi: bốn gói + ERP cài
`INSTALLED`, cài lại `ALREADY_INSTALLED`; script nghiệm thu 62/62 PASS
(số liệu chuỗi, persona/quyền/mask, row predicate). Screenshot Chromium
desktop 1440×900, pageerror 0.

- Contract test: `TemplateDefinitionsContractTest` cho bốn gói (loại/hành
  động/trang/biểu mẫu/báo cáo/mẫu in/tham chiếu nội gói).
- Cài tenant tươi trên PostgreSQL, cài lại idempotent, số liệu chuỗi:
  cấp phép → duyệt đơn phép → số dư; kỳ lương rollup → duyệt → bút toán;
  phân loại hồ sơ → xử lý → đóng → mở lại; đề xuất lớn qua ba cấp duyệt;
  nhập kho → giữ chỗ → xuất FEFO → kiểm kê, tồn khả dụng khớp movement.
- Quyền theo persona bằng header identity của nền: ẩn lương, row predicate
  đơn vị/chi nhánh, ghi chú nội bộ, giá vốn.
- Screenshot Chromium desktop các app sau khi cài dữ liệu mẫu.
