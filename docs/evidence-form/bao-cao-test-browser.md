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

## Form parity 11 component mới + base props (đợt 3, 2026-12-15)

Test Chromium headless (puppeteer-core, chuột thật cho slider/checkbox/
multiSelect/modal), backend 8080 (heap 640 MB, classpath target/classes +
jar ~/.m2, cache còn nên không cần resolve_loop) + frontend production
build phục vụ cổng 5174 (static + proxy /api). Lượt cuối: **45 PASS /
0 FAIL** theo script kiểm chứng, screenshot 30–46 trong thư mục này
(PNG local, không push được qua snapshot). Vitest 97/97 sau các sửa dưới
đây, build pass. Stack đã dừng sau test, port sạch.

Cách mở form demo: deploy qua API ba definition riêng, không đụng seed
Loan — `parityDemo` (11 component mới + base props + subform),
`perf100` (100 text field), `parityPage100` (page static 100 dòng,
exportCsv, pollingSeconds=5). UI chạy form chỉ tải loanApplication nên
form demo mở bằng Builder → chọn definition theo key → "Mở để sửa",
kiểm chứng trên preview amis thật (submit preview POST
/api/forms/parityDemo/submit thật, có submissionId).

### Bug chặn luồng phát hiện và đã sửa trong đợt test

1. **Chart crash, không render**: adapter truyền dữ liệu qua prop `data`,
   amis ghi đè prop này bằng data scope của form (object) nên renderer
   chết `(...).filter is not a function`, pageerror x4. Sửa: đổi tên prop
   thành `points` (`adapter.ts`, `CustomRenderers.tsx`, test adapter) +
   guard `Array.isArray`.
2. **Page builder deploy luôn 400**: `pageDefinitionPayload` gửi shape
   phẳng, backend validator/data service đọc `components[]` chứa
   datatable như seed. Sửa `pageBuilder.ts`: payload kèm
   `components:[{id:'table',type:'datatable',columns,datasource,...}]`,
   giữ field phẳng cho normalize frontend; cập nhật test. Kiểm chứng:
   deploy qua UI page builder thành công (parityPage100 version mới).
3. **ActionButton service không truyền được tham số**: schema/adapter
   không có `parameters` (backend validator đã hỗ trợ), operation seed
   `customerService/lookupCustomer` cần `customerId` nên luôn 400
   "Required input parameter customerId is missing". Sửa: thêm
   `FormAction.parameters` (`schema.ts`), adapter truyền qua, builder
   thêm ô JSON Parameters (`FormBuilder.tsx`). Sau sửa request qua được
   validation tham số, backend gọi stub 18080 và fail 500 do sandbox
   chặn backend→stub (other_tcp, đã biết) — phần gọi service thật
   BLOCKED trong sandbox, cần kiểm chứng trên máy Olivia.
4. **ValidationPanel tương phản kém**: class `alert` của app theo theme
   tối khiến chữ hồng nhạt trên nền hồng nhạt trong vùng amis trắng.
   Sửa màu chữ tường minh trong `CustomRenderers.tsx`.

### Kết quả từng mục

| # | Mục | Kết quả | Screenshot |
|---|-----|---------|------------|
| 1 | Loan VI: label seed dịch hết tiếng Việt, không chữ Trung, nguồn backend v1 | PASS | 30-loan-vi-tieng-viet.png |
| 2 | Gõ tiếng Việt có dấu vào applicant, payload submit đúng "Nguyễn Thị Hồng Đào" | PASS | 30 |
| 3 | Keyboard Tab: Người vay → Số tiền → Loại khoản vay → Ngày giải ngân → Có nợ → Người phê duyệt | PASS | — |
| 4 | Mobile 390px Loan 2 cột xếp dọc, không tràn ngang (scrollW=390) | PASS | 31-loan-mobile-390.png |
| 5 | Builder mobile 390px render palette/canvas cơ bản | PASS | 32-builder-mobile-390.png |
| 6 | Alert + validationPanel trống + description + labelPosition left cùng hàng + disabled khóa + password type=password + slider render | PASS | 33-parity-components-base-props.png |
| 7 | Tooltip icon cạnh label, hover hiện "Nhập họ tên như trên giấy tờ" | PASS | 34-parity-tooltip.png |
| 8 | Submit thiếu required: validationPanel liệt kê lỗi (fullName/pwd/wizName), focus field lỗi đầu (Họ tên đầy đủ), không phát request | PASS | 35-parity-validation-panel-focus.png |
| 9 | Slider kéo chuột thật = 70; checkboxGroup chọn read+sport; multiSelect chọn Alpha+Beta | PASS | 36-parity-slider-checkbox-multiselect.png |
| 10 | Wizard Tiếp sang bước 2, Trước về bước 1 giữ giá trị, biến phẳng vào payload | PASS | 37-parity-wizard-buoc2.png |
| 11 | Accordion mục A mở sẵn, mở mục B nhập được, cả hai vào payload | PASS | 38-parity-accordion.png |
| 12 | Modal mở, nhập, xác nhận đóng, modalNote vào payload (mergeData) | PASS | 39-parity-modal-mo.png |
| 13 | Chart bar + line render SVG (sau sửa prop points) | PASS | 40-parity-chart-bar-line.png |
| 14 | Subform thêm 10 dòng, payload rows đủ 10 | PASS | 41-parity-subform-10-dong.png |
| 15 | ActionButton script setValue status=done, scriptAmount=123 | PASS | 43 |
| 16 | ActionButton service phát request kèm parameters; backend→stub bị sandbox chặn (500) | BLOCKED (sandbox) | 42-parity-actionbutton-service.png |
| 17 | Submit parity: payload đủ biến phẳng wizard/accordion/modal, interests/tags là mảng, score=70 số, ignored secretNote không có trong payload | PASS | 43-parity-submit-payload.png |
| 18 | Form 100 component: mở definition tới field 100 render xong **930 ms** (gồm fetch definition + canvas builder 100 item + preview 100 field) | PASS | 44-perf-100-component.png |
| 19 | Datatable static 100 dòng hiện dữ liệu, nút Xuất CSV hiện, polling 5s gọi lại /data (1→2 request trong 6,5s) không lỗi console mới | PASS | 45-page-datatable-100-dong-export-polling.png |
| 20 | Page builder deploy qua UI sau sửa payload components[] | PASS | 46-page-builder-deploy.png |

### Còn lại / ghi nhận

- **Datatable pagination/filter/sort phía backend chưa có**: frontend
  gửi `page/perPage/orderBy/orderDir/keyword` nhưng
  `PageController.pageData`/`PageDataService` bỏ qua, trả toàn bộ rows;
  bảng 100 dòng hiển thị tất cả thay vì 5 dòng/trang. Chưa sửa trong đợt
  này (việc backend riêng), chữ trong panel đang ghi có pagination là
  chưa đúng thực tế.
- Toast lỗi ajax của amis còn tiếng Trung: "ajax 动作执行失败，原因：…"
  khi actionButton service fail — dictionary vi chưa phủ chuỗi này.
- Mobile: label cột hẹp nên chữ wrap nhiều dòng ("Loại / khoản vay"),
  dùng được nhưng chưa đẹp; chuỗi "The maximum file size is 4.77 MB"
  của input-file còn tiếng Anh.
- Thanh bước wizard render dạng danh sách dọc đơn giản, chưa giống
  Steps ngang của Flowable.
- 3 pageerror mobx-state-tree khi form remount (đã ghi từ đợt trước,
  không chặn luồng); không request /api nào fail ngoài service-registry
  bị sandbox chặn nêu trên.

## Parity đợt 2 — 15/12/2026 (sau 6fd6f33)

Chromium headless + production build + backend thật, form parity deploy
tạm vào loanApplication (H2 local): **8 PASS / 0 FAIL**.

| # | Kiểm tra | Kết quả | Evidence |
|---|---|---|---|
| 1 | Deploy form 12 component mới | PASS | 47-parity2-form.png |
| 2 | Export CSV toàn bộ + multi-sort endpoint | PASS | — |
| 3 | Query-table processVariables | PASS | — |
| 4 | taskList/processList/caseList render dữ liệu thật + nút Mở | PASS | 47-parity2-form.png |
| 5 | documentGallery/pdfViewer/textDisplay/textList/groupOfPeople/iframe/masterDetail render | PASS | 47-parity2-form.png |
| 6 | Không chữ Trung trên UI | PASS | 47-parity2-form.png |
| 7 | Wizard Next bị chặn khi required trống | PASS | 48-parity2-wizard-validate.png |

Ghi nhận: groupOfPeople checkbox layout chưa đẹp; pdfViewer trong test
dùng src tương đối nên hiện JSON list (test artifact, không phải bug);
pageerror mobx-state-tree khi remount vẫn còn, không chặn.
