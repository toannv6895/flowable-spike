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
