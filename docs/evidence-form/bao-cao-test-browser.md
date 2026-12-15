# Báo cáo test browser thật — Form Engine (2026-12-15)

Test bằng Chromium headless (puppeteer) trong VM, backend Spring Boot cổng
8080 + frontend bản production build phục vụ cổng 5174 (proxy `/api`).
Kết quả lượt cuối: **23 PASS / 0 FAIL**, 22 screenshot trong thư mục này.
Stack đã dừng sau test, port sạch.

Lưu ý: screenshot PNG không push được qua snapshot GitHub (không hỗ trợ
binary) nên chỉ báo cáo này lên branch `form`; PNG nằm local tại
`docs/evidence-form/` trên máy chạy test.

## Bug chặn luồng phát hiện và đã sửa trong đợt test

Trước khi sửa, form gần như không dùng được trên browser thật dù
mvn/vitest xanh. Bốn bug:

1. **React 19 + amis**: `findDOMNode is not a function` (React 19 bỏ
   findDOMNode, amis/mobx-react 6 vẫn dùng) — form trắng ở production,
   input gõ không ăn ở dev. Sửa: hạ `react`/`react-dom`/`react-is`
   xuống 18.3.1, `@types/react(-dom)` 18.x.
2. **MobX hai phiên bản**: frontend cài mobx 7 + mobx-react-lite 5 trong
   khi amis cần mobx ^4.5 — lỗi "multiple MobX" và store chết. Sửa:
   `mobx@4.15.7` + `mobx-react-lite@2.2.2` (cần `--legacy-peer-deps`
   khi cài vì peer React).
3. **Outcome Approve không phát request**: action `submit`/`setValue`
   trong onEvent không có `componentId`, amis không tìm thấy form.
   Sửa adapter: form có `id`/`name` `flw-form-<key>`, action target
   đúng id đó. Sau sửa Approve submit thật, nhận submissionId.
4. **User picker rỗng options + page definition fallback**:
   amis bọc lại envelope fetcher cho custom renderer nên options lệch
   một lớp (UserPicker nay nhận cả `data.data.options` lẫn
   `data.options`); seed page backend lồng columns trong
   `components[datatable]` mà normalize chưa đọc (nay đọc được, nguồn
   hiện "backend /api/pages/slaDefinitionsPage").

Sau sửa: `npm run build` pass, vitest 77/77, mvn test 108/108
(chạy trong vòng khôi phục dependency đầu đợt).

## Kết quả từng bước (lượt cuối)

| # | Bước | Kết quả | Screenshot |
|---|------|---------|------------|
| 1 | Mở app, trang chủ render | PASS | 01-home.png |
| 2 | Form Loan render từ backend definition v1 | PASS | 02-form-loan-render.png |
| 3 | Collateral ẩn khi chưa nhập amount | PASS | 02 |
| 4 | Collateral hiện khi amount=150000 | PASS | 03-collateral-hien-khi-amount-lon.png |
| 5 | Select Loan type có option master data (Sản xuất) | PASS | 04-loan-type-select-master-data.png |
| 6 | User picker chọn được user (9 options user+group) | PASS | 05-user-picker.png |
| 7 | Upload file trong form | PASS | 06-upload-file.png |
| 8 | Approve submit thành công, có submissionId | PASS | 07-approve-submit.png |
| 9 | Reject form trống bỏ qua validation | PASS | 08-reject-bo-qua-validation.png |
| 10 | Toggle EN render lại form | PASS | 09-toggle-en.png |
| 11 | Toggle VI render lại form | PASS | 10-toggle-vi.png |
| 12 | Page datatable dữ liệu SLA definitions | PASS | 11-page-datatable.png |
| 13 | Builder palette/canvas/preview render | PASS | 12-builder-palette-canvas-preview.png |
| 14 | Kéo richText từ palette vào canvas (property panel hiện richText) | PASS | 13-builder-sau-keo-tha-richtext.png |
| 15 | Page builder render | PASS | 14-page-builder.png |
| 16 | Work deploy + mở start form | PASS | 15-work-start-form.png |
| 17 | Start form submit tạo process instance | PASS | 16-work-start-submit.png |
| 18 | Task list có due date + SLA ACTIVE completion | PASS | 17-work-task-list-sla.png |
| 19 | Mở form từ task | PASS | 18-work-task-form.png |
| 20 | Submit Approve hoàn thành task | PASS | 19-work-task-approve.png |
| 21 | Start case mẫu | PASS | 20-work-case-mau.png |
| 22 | Mở form scope process/case | PASS | 21-work-form-scope.png |
| 23 | File đã upload trong danh sách, có download/xoá | PASS | 22-file-list-sau-upload.png |

Kéo-thả builder thực hiện bằng HTML5 DragEvent tổng hợp
(dragstart/dragover/drop dùng chung DataTransfer) — component vào canvas
thật và property panel mở đúng; chưa mô phỏng chuột kéo vật lý.

## Lỗi console / network còn lại

- 1 pageerror mobx-state-tree: `Cannot modify 'ErrorDetail[]@/errorData
  [dead]'` khi form remount (fallback → backend schema). Không chặn
  luồng trong lượt test, nhưng nên xử lý khi làm sạch remount.
- Không có request `/api` nào fail ở lượt cuối.

## Vấn đề giao diện ghi nhận (chưa sửa)

- amis chưa localize: placeholder select/date và nút upload/tìm kiếm
  hiện tiếng Trung （请选择， 文件上传， 搜索， 新增）.
- Label "Approver" của user picker không hiển thị (custom renderer
  không render label), chỉ thấy select "Chọn user/group".
- Theme tối: một số heading/text trong card gần như đen trên nền tối,
  tương phản thấp (vd "Form Engine (amis)", "Page datatable", bảng
  instance). Form amis nền trắng tương phản tốt.
- Subform Guarantors hiện ký hiệu `<空>` (amis zh) khi trống.

## Môi trường test

- Chromium headless qua puppeteer cài ở `/tmp/e2e` (không vào repo).
- Backend chạy từ `target/classes` + jar trong `~/.m2` sau khi khôi
  phục dependency bằng `resolve_loop.py`; heap giới hạn 640 MB.
- Frontend test trên bản production build; bản dev (vite + StrictMode)
  trước khi sửa React/MobX có biểu hiện nặng hơn (store chết, panel
  kẹt fallback) — cần Olivia kiểm tra lại `npm run dev` trên máy thật
  sau các sửa dependency này.

## Layout 12 cột + fix giao diện (đợt 2, 2026-12-15)

Test Chromium headless (puppeteer), backend 8080 + frontend production
build cổng 5174: **14 PASS / 0 FAIL**, screenshot 23–29 trong thư mục này
(PNG local, không push được qua snapshot). Stack đã dừng, port sạch.
Kiểm chứng kèm: vitest 83/83, mvn test 109/109, build pass heap mặc định.

Thay đổi:

- **Layout lưới 12 cột:** schema thêm `span` (1–12, mặc định 12) và
  `offset` (0–11) trực tiếp trên component — thiết kế ít phá vỡ nhất,
  definition cũ không layout render như cũ. Adapter đóng các component
  span < 12 liên tiếp thành hàng amis `grid` (columns md=span, tràn 12
  xuống hàng, offset dịch margin-left theo % vì grid amis không có
  offset class, visibleOn gắn lên cột). Panel/tabs con đóng hàng đệ quy;
  subform con qua className `flw-col-*` + CSS (combo bỏ qua
  columnClassName ở mode normal — đã kiểm chứng DOM). Validator backend
  problemId `invalidLayout` cho span/offset sai khoảng, sai kiểu hoặc
  span+offset > 12. Seed Loan (backend + fallback frontend) span 6 theo
  cặp: applicant|amount, loanType|disbursementDate, channel|hasDebt,
  approver|document, guarantor name|amount.
- **Builder:** canvas flex-wrap, item rộng theo span kèm badge `6/12`;
  kéo cạnh phải resize span (badge `7/12 cột` khi kéo, chuột thật qua
  puppeteer: 6 → 7), panel thuộc tính span/offset + nút chia nhanh
  Cả hàng/1/2/1/3/1/4, thả kéo-thả chia chéo để đúng khi xếp ngang.
  Preview amis phản ánh cột mới (md4 sau chia 1/3).
- **Localize amis:** nạp en-US sẵn của amis-ui, dictionary vi-VN tự bổ
  sung (~170 khóa: placeholder, upload, CRUD/pagination, combo, validation),
  locale dự phòng en-US thay zh-CN, toggle VI/EN truyền locale khi render.
  Kiểm chứng: không còn ký tự Trung trên UI chính ở cả VI lẫn EN
  (placeholder "Vui lòng chọn"/"Chọn ngày", nút "Tải tệp lên"/"Thêm mới"/
  "Tìm kiếm", `<Trống>` thay `<空>`).
- **Label Approver:** nguyên nhân custom renderer đăng ký bằng
  `registerRenderer` (isFormItem không bọc label); đổi sang
  `registerFormItem` cho userPicker/richText/signature — label
  Approver/Người phê duyệt hiển thị ở cả hai locale.
- **Tương phản theme tối:** typography amis đặt màu heading tối đè heading
  card trên nền tối; khôi phục màu chữ app cho heading trong card ngoài
  vùng amis, label form amis bỏ uppercase của app, chữ builder item sáng
  lại. Heading "Form Engine (amis)" đo được rgb(232,236,246).

| # | Bước | Kết quả | Screenshot |
|---|------|---------|------------|
| 1 | Form Loan layout 2 cột (2 cặp field cùng hàng) | PASS | 23-layout-2-cot-locale-vi.png |
| 2 | Locale VI không chữ Trung, placeholder/nút tiếng Việt | PASS | 23 |
| 3 | Label Approver hiển thị (VI + EN) | PASS | 23, 24-locale-en-approver-label.png |
| 4 | Subform Guarantors con 2 cột sau Thêm mới | PASS | 23 |
| 5 | Heading card theme tối tương phản rõ | PASS | 23 |
| 6 | Locale EN không chữ Trung | PASS | 24 |
| 7 | Canvas builder item theo span + badge 6/12 | PASS | 25-builder-canvas-layout.png |
| 8 | Kéo cạnh phải resize 6 → 7, badge khi kéo | PASS | 26-builder-resize-dang-keo.png, 27-builder-sau-resize.png |
| 9 | Panel span/offset + chia nhanh 1/3 → span 4 | PASS | 27 |
| 10 | Preview amis cột md4 | PASS | 28-builder-preview-layout.png |
| 11 | Page datatable CRUD locale VI không chữ Trung | PASS | 29-page-datatable-locale-vi.png |

Còn lại: 1 pageerror mobx-state-tree khi form remount (đã ghi từ đợt
trước, không chặn luồng); vài chuỗi amis ngoài dictionary vi lùi về
tiếng Anh (không còn tiếng Trung); label seed backend Loan vẫn tiếng Anh
(Applicant/Approver…) nên toggle VI chỉ đổi chuỗi amis + nhãn song ngữ
của definition, không dịch label seed.
