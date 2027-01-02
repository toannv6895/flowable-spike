# Form Engine — trạng thái (branch `form`)

Ngày: 15/12/2026. Branch `form` tách từ main tại commit 4dac215 (spike amis).
Schema của mình là nguồn sự thật; **antd + ProComponents là renderer chính
thức** sau lớp adapter (amis/mobx đã gỡ, xem mục cuối file).

## Done

- **Bundle:** bỏ import `amis` đầy đủ và `amis minimal` (minimal đăng ký lazy
  mọi renderer, bundler vẫn xử lý toàn bộ, build OOM heap mặc định).
  Thay bằng renderer chọn lọc `frontend/src/formspike/amis-selective.ts`
  (Page/Action/CRUD/Table + form inputs thật sự dùng, form renderer nằm ở amis-core).
  Kết quả: build pass ở heap Node mặc định (trước cần 4 GB), thời gian build
  ~78s → ~29-37s, `dist` 20 MB → 11 MB. Chunk FormSpikePanel vẫn 2,59 MB
  (gzip 737 KB) — amis-core/ui + renderer đã chọn; `editor.main` (monaco,
  2,5 MB) và `exceljs` (940 KB) là chunk lazy riêng do Table/CRUD kéo theo,
  chỉ tải khi dùng tính năng tương ứng.
- **Outcome semantics:** outcome `ignoreValidation` (Reject) không submit form
  amis (submit luôn validate) mà gọi ajax trực tiếp với payload
  `{outcome, ...variables}`; outcome thường set biến outcome rồi submit
  (validate đầy đủ). Payload hiển thị trên panel.
- **Bộ dịch điều kiện:** cây điều kiện `and/or/not`, so sánh eq/ne/gt/gte/lt/lte,
  `empty/notEmpty`, `in` dịch sang biểu thức amis; chuỗi trần vẫn hỗ trợ.
  Variable name được kiểm tra, string literal được escape.
  Test vitest `adapter.test.ts`: 8 test pass.
- **Custom renderer:** `flw-user-picker` đăng ký qua `registerRenderer`
  (isFormItem), datasource qua env.fetcher tới `/spike/users`
  (mock user/group có ghi rõ — chưa có API identity thật).
- **Component lõi:** thêm date, radio, checkbox, switch, file
  (UI + payload metadata, fetcher chặn receiver — chưa có backend upload),
  subform/repeat qua amis combo. Form Loan mẫu dùng đủ các component này.
- **Backend form definition:** module `com.example.spike.form` theo pattern SLA:
  bảng `form_definition` versioned tenant/key, API `/api/forms`
  (list/deploy/get/put/delete/versions/validate), permission `access-forms`,
  tenant isolation 404, validator problemId (component type/variable trùng,
  outcome primary, condition tree `op`-format + legacy `type`-format,
  visibleWhen/requiredWhen). Seed `loanApplication` v1 khớp schema frontend;
  panel tải definition từ backend, lỗi thì fallback bản hardcode và ghi rõ nguồn.
- **Backend runtime (submit/task/datasource):** bảng `form_submission`
  (tenant/formKey/definitionVersion/outcome/variables JSON/actor/taskId/
  createdAt) làm audit + `GET /api/forms/{key}/submissions`.
  `POST /api/forms/{key}/submit {outcome, variables}` →
  `{submissionId, outcome, variables, definitionVersion}`; validation phía
  server theo definition (required + requiredWhen, visibleWhen ẩn thì không
  bắt required và loại giá trị khỏi variables lưu, type number/boolean/date/
  string, subform repeat từng dòng, condition tree evaluator Java khớp
  semantics `condition.ts`); lỗi 422 `{problems:[{problemId, variable,
  description}]}`; outcome `ignoreValidation` bỏ qua required/type; tenant
  khác 404, permission `access-forms`.
  Gắn form vào task bằng `<form:reference key="..." version="..."/>`
  (xmlns:form="http://example.com/form") trên user task BPMN + human task
  CMMN, fallback `flowable:formKey`; coexist với `sla:reference` trên cùng
  task (parser lọc namespace). `GET /api/forms/tasks/{taskId}` →
  `{taskId, taskName, formKey, definition, variables, outcomes}` (không có
  form → 404 problemId `taskHasNoForm`); `POST .../tasks/{taskId}/submit`
  validate + lưu submission + complete task với variables + biến `outcome`
  trong một transaction → `{submissionId, outcome, taskCompleted:true}`.
  Datasource trong definition: `{type:"masterData", collectionKey}` |
  `{type:"serviceRegistry", serviceKey, operationKey, parameters?,
  labelField?, valueField?}` | `{type:"static", options}` (legacy `kind`
  vẫn nhận), validator problemId `invalidDatasource`;
  `GET /api/forms/datasources/master-data/{collectionKey}` và
  `POST /api/forms/datasources/service-registry` trả `{items:[{label,value}]}`
  chuẩn hóa theo labelField/valueField.
- **Frontend runtime/builder/i18n:** outcome Approve/Reject gọi
  `POST /api/forms/{key}/submit` thật, hiển thị submissionId hoặc problems 422.
  Adapter datasource chuẩn hóa masterData/serviceRegistry → amis source gọi
  endpoint resolve của backend. Builder tối thiểu trong panel: sửa definition
  JSON, validate qua API hiển thị problems, preview amis trực tiếp, deploy lưu
  version mới; JSON sai cú pháp không crash. i18n label `{vi,en}`, toggle VI/EN,
  form Loan mẫu song ngữ. Cắt CSS amis: 2,34 MB → 1,00 MB (gzip 391 KB →
  207 KB), `dist` 11 MB → 9,5 MB.
- **Kiểm chứng:** mvn test 78/78 (FormHttpTest 12, FormRuntimeTest 7 mới:
  BPMN thật approve kết thúc process / reject rẽ nhánh rework qua gateway
  theo outcome, formKey chuẩn, CMMN human task, SR datasource), vitest 20/20,
  `npm run build` pass heap mặc định (~30s). Dev stack không bật, port sạch.

- **Work UI + start form + page backend + upload + identity + flw.* (đợt 15/12 chiều):**
  Tab Work: deploy/start process mẫu `loanApprovalSample` qua start form
  (`GET/POST /api/forms/start/{key}`), danh sách task thật `GET /api/work/tasks`
  kèm dueDate + SLA state/due/breached, mở form từ task và submit outcome
  hoàn thành task. Seed process: start form + user task form:reference +
  sla:reference, gateway Approve/Reject, deploy idempotent startup +
  `POST /api/work/sample-process/deploy`.
  Page definition versioned bảng `page_definition`, API `/api/pages`
  CRUD/validate/data, seed `slaDefinitionsPage`, datasource
  masterData/serviceRegistry/slaDefinitions/static; panel tải definition+data
  từ backend (fallback ghi rõ nguồn).
  File upload thật `POST /api/forms/files` (filesystem cấu hình
  `spike.form.files.directory`, 10MB, allowlist extension, metadata
  `form_file`), download tenant check; biến form lưu fileId/metadata.
  Identity stand-in `GET /api/identity/users|groups` từ cấu hình/seed
  (chờ OIDC), picker bỏ mock.
  `flw.isEmpty/isNotEmpty/currentUser` cả translator frontend lẫn evaluator
  server nhất quán; flw.* sai grammar bị validator chặn.
  amis-editor đánh giá không tích hợp: 6.13.0 ISC nhưng unpacked 8,68 MB,
  +122 packages, xung đột mobx4/react16 peer với React 19/mobx 7, và editor
  sửa amis schema trong khi nguồn sự thật là schema riêng (cần reverse
  adapter mất mát) — giữ builder JSON.
- **Kiểm chứng đợt này:** mvn test 92/92 (FormWorkPageTest 10 +
  FlwConditionTest 4 mới), vitest 38/38, build pass heap mặc định,
  dist 9.678.214 bytes, chunk amis 2,60 MB/gzip ~743 KB. Port sạch.

- **Builder kéo-thả + form case/process scope (đợt 15/12):** builder tự xây
  HTML5 drag-drop trên schema riêng (không amis-editor, không thêm dependency):
  palette 14 type gồm display heading/label/divider mới, kéo chèn đúng vị trí,
  sắp xếp lại, nhân bản/xoá, panel thuộc tính (variable, label/placeholder
  vi/en, required, visibleWhen/requiredWhen đơn giản — condition phức tạp cũ
  giữ nguyên nếu không sửa, datasource static/masterData/serviceRegistry),
  outcome sửa được, canvas danh sách + preview amis thật cập nhật trực tiếp,
  mở definition có sẵn/tạo mới/validate/deploy version mới, JSON nâng cao
  đồng bộ hai chiều. Logic thuần `builder.ts` + vitest.
  Form scope: `form:reference` trên `<process>` BPMN và `<case>` CMMN
  (casePlanModel fallback), `GET/POST /api/forms/process-instances/{id}[/submit]`
  và `case-instances/{id}[/submit]` validate server, submission kèm
  scope_type/scope_id, ghi variables+outcome về scope, không complete task,
  tenant khác/không form 404 problemId rõ. Seed `loanProcessOverview` gắn
  process mẫu, case mẫu `loanCaseSample` + `loanCaseOverview` + human task;
  `GET /api/work/process-instances|case-instances`,
  `POST /api/work/sample-case/start`; Work UI mở form scope từ instance.
- **Kiểm chứng đợt này:** mvn test 100/100 (FormScopeTest 8 mới), vitest
  56/56 (+14 builder, +4 work scope), build pass heap mặc định, dist
  9.678.214 → 9.712.167 bytes, chunk amis 2,61 MB/gzip ~744 KB. Port sạch.
  Chưa chạy browser thật: kéo-thả/preview/submit scope cần test tay.

- **Phần còn lại (đợt 15/12, sau 57c5035):** builder kéo-thả component con
  trong subform/panel/tabs (logic đệ quy builder.ts, chặn container trong
  subform, sửa thuộc tính con); preview giữ dữ liệu nhập thử khi sửa
  label/required/điều kiện, reset khi đổi variable/type/mở definition khác.
  Page builder kéo-thả: palette cột, sắp xếp cột, label vi/en/sortable,
  filter, datasource masterData/serviceRegistry/slaDefinitions/static
  (static gửi `options` theo contract backend), preview datatable amis,
  validate/deploy qua /api/pages.
  Submit scope ghi `outcome_<formKey>` (sanitize), không đè biến `outcome`
  chung; task/start outcome giữ nguyên cho gateway; response thêm
  `outcomeVariable`.
  Inbox `?mine=true` lọc assignee/candidate user/group theo identity,
  response thêm candidateUsers/Groups, `POST /api/work/tasks/{id}/claim`
  (candidate mới claim được, không candidate ai trong tenant cũng claim,
  đã có assignee khác 409, tự claim lại idempotent); seed rework đổi sang
  candidateGroups=approvers, identity mặc định UI groups
  `access-forms,approvers`.
  Identity users/groups gắn tenant, chỉ trả tenant hiện tại (seed tenant
  other để chứng minh không lộ), vẫn stand-in chờ OIDC.
  File `GET /api/forms/files` list + `DELETE /api/forms/files/{id}` xoá
  bytes+metadata, tenant check; UI list/download/xoá.
  Component parity mới: richText (custom contentEditable, toolbar cơ bản,
  paste plain-text), signature (custom canvas, data URL PNG), image,
  badge (amis tag), progress, panel, tabs — validator + submission
  validator đệ quy panel/tabs, biến con phẳng, display không vào payload.
- **Kiểm chứng đợt này:** mvn test 108/108 (+7 FormBackendBatchTest, +1
  sanitize outcome; chạy qua resolve_loop round cuối, surefire reports
  trong target — cache /root/.m2 bị xoá sau restart nên không chạy lại
  lệnh trần đối chứng), vitest 77/77, build pass heap mặc định ~32s,
  dist 9.712.167 -> 9.780.941 bytes, chunk amis 2.660.069 bytes/gzip
  ~756 KB. Port sạch, dev stack không bật. Chưa chạy browser thật.

## Partial

- Chunk form JS vẫn lớn (2,60 MB / gzip 740 KB) dù CSS đã cắt còn 1,00 MB;
  chưa thử loại Table/CRUD khỏi form chunk (page datatable dùng chung panel),
  monaco/exceljs vẫn là chunk lazy riêng.
- Identity là stand-in cấu hình/seed theo tenant, chưa OIDC (tenant từ header chỉ là scoping picker, không phải security boundary).
- Condition dạng chuỗi trần không evaluate được phía server (coi như true:
  field hiện + bắt required); cần condition tree để validate đúng.
- Unknown variables khi submit bị loại; lỗi DB sau ghi bytes upload có thể để file mồ côi (delete dọn được metadata mồ côi).
- Chưa chạy thật trên trình duyệt trong sandbox; cần Olivia mở tab Form spike
  trên máy thật kiểm tra theme, Reject không validation, subform repeat,
  kéo-thả builder nested/page, preview giữ dữ liệu, claim, file list/xoá,
  richText/signature/panel/tabs. Rich text mức cơ bản (execCommand, không
  bảng/ảnh); HTML lưu trữ cần sanitize khi hiển thị nơi khác. Page preview
  data lấy từ bản đã deploy: đổi datasource cần deploy mới thấy data mới.
  Claim/mine mới test BPMN task, chưa test candidate CMMN riêng.

## Blocked / chưa làm

- (Không còn mục blocked trong danh sách partial cũ; các giới hạn còn lại
  nằm ở mục Partial phía trên.)

## Test browser thật 2026-12-15

Chạy Chromium headless (puppeteer) với backend 8080 + frontend production
build: **23 PASS / 0 FAIL**, 22 screenshot + báo cáo tại
`docs/evidence-form/bao-cao-test-browser.md` (PNG chỉ local, snapshot
GitHub không hỗ trợ binary). Phát hiện và sửa 4 bug chặn luồng mà
mvn/vitest không thấy: React 19 bỏ `findDOMNode` làm form trắng (hạ
React 18.3.1), MobX hai phiên bản 7 vs 4 (chốt mobx 4.15.7 +
mobx-react-lite 2.2.2), outcome submit thiếu `componentId` nên bấm
Approve không phát request, user picker lệch envelope options và page
seed lồng columns trong components[]. Còn ghi nhận: amis chưa localize
(placeholder/nút tiếng Trung), label Approver không hiện, tương phản
theme tối thấp ở một số heading, 1 pageerror mobx-state-tree khi form
remount. Cần kiểm tra lại `npm run dev` trên máy thật sau sửa dependency.

- **Layout 12 cột + fix giao diện (đợt 15/12, sau ae92b727):** schema
  `span` 1–12/`offset` 0–11 trên component (mặc định 12/0, definition cũ
  render như cũ); adapter đóng hàng amis grid (md=span, offset margin-left
  %, visibleOn lên cột), panel/tabs đệ quy, subform con className
  `flw-col-*`; validator `invalidLayout`; seed Loan span 6 theo cặp.
  Builder canvas theo span + kéo cạnh phải resize kèm badge số cột, panel
  span/offset + chia nhanh Cả hàng/1/2/1/3/1/4. Localize amis en-US +
  dictionary vi-VN (~170 khóa), fallback en thay zh, toggle VI/EN đồng bộ;
  custom renderer đổi `registerFormItem` nên label Approver hiện; sửa
  tương phản heading card theme tối + label amis bỏ uppercase.
- **Kiểm chứng đợt này:** vitest 83/83 (+6 layout), mvn test 109/109
  (+1 validateLayoutSpanOffset), build pass, dist 9.556.159 bytes,
  browser thật 14 PASS / 0 FAIL, screenshot 23–29 tại
  `docs/evidence-form/` (PNG local). Stack đã dừng, port sạch.

- **Parity component + test bổ sung (đợt 15/12, sau 9bc1f85):** 11 type mới
  wizard/accordion/modal/slider/password/checkboxGroup/multiSelect/alert/
  actionButton/chart/validationPanel (tổng 32 type); base props enabledWhen/
  disabled/tooltip/description/labelPosition/tabIndex/ignored; datasource
  dataObject; page exportCsv/polling/cell badge-link; seed Loan label vi đầy
  đủ. Wizard/chart tự xây nhẹ (amis wizard tách FormStore làm rỗng biến,
  amis chart kéo echarts ~1MB); actionButton script chỉ gán literal an toàn,
  service gọi SR operation kèm parameters. Condition chuỗi trần ngoài flw.*
  bị chặn ở deploy (`rawConditionNotSupported`, xem form-backend-notes.md);
  richText sanitize server chống XSS; ignored loại khỏi payload, disabled
  không bắt required nhưng giữ giá trị. Accessibility: aria-label outcome,
  aria-invalid field lỗi, focus field lỗi đầu.
- **Kiểm chứng đợt này:** mvn 118/118 (+9 FormParityTest gồm XSS, raw
  condition, unknown variables, claim candidate CMMN, dataObject datasource),
  vitest 97/97, build pass (form chunk gzip +14KB), browser thật 45 PASS /
  0 FAIL / 1 BLOCKED (actionButton service backend->stub bị sandbox chặn),
  screenshot 30-46: wizard/modal mergeData/accordion, slider/checkboxGroup/
  multiSelect, chart, validationPanel+focus, mobile 390px, tiếng Việt có
  dấu, Tab order, form 100 component render 930ms, subform 10 dòng,
  datatable 100 dòng export/polling. Sửa 4 bug browser phát hiện: chart prop
  data bị amis ghi đè, page builder deploy thiếu components[datatable],
  actionButton service thiếu parameters, validationPanel tương phản.
- **Partial còn lại:** multi-sort datatable (amis chỉ 1 orderBy), wizard
  chưa validate từng bước, tabIndex form item amis không hỗ trợ, export CSV
  chỉ trang hiện tại, richText lồng subform theo formKey chưa sanitize,
  dataObject datasource tối đa 200 item, toast lỗi amis còn tiếng Trung,
  pageerror mobx-state-tree khi remount (không chặn).

## Quyết định chuyển antd + ProComponents (15/12/2026, branch spike-antd)

Olivia quyết chuyển Form Engine từ amis sang antd + ProComponents sau
spike so sánh SurveyJS/antd. Đã migrate hoàn toàn trên branch
`spike-antd`: renderer antd phủ 45 type (44 palette + hidden), ProTable
cho page/list/query, builder/Work preview antd, gỡ amis/mobx, React 19.
Chi tiết + số đo: `docs/antd-migration.md`. Kiểm chứng: vitest 55/55,
mvn 133/133, build dist 2,16 MB, browser thật 11 + 12 PASS / 0 FAIL,
evidence `docs/evidence-antd/10–17`. Partial: ProComponents beta cho
antd 6, chưa chạy lại toàn bộ bộ browser amis, actionButton service
thật BLOCKED trong sandbox.

## Bản antd thành branch `form` chính (15/12/2026)

Olivia duyệt đưa bản antd thành branch `form` chính. Source từ branch
`spike-antd` commit 697f169 đã đồng bộ sang bản chính và push lên branch
`form`; từ nay phát triển Form Engine trên `form` với renderer
antd + ProComponents (React 19), amis/mobx đã gỡ khỏi code và
`package.json`. Branch `spike-antd` và `spike-surveyjs` giữ làm tham
khảo lịch sử spike, không phát triển tiếp.

Lưu ý: snapshot push qua GitHub connector không xóa file, nên 11 file
amis-only đã xóa local (AmisFormView.tsx, CustomRenderers.tsx,
UserPicker.tsx, adapter.ts, adapter.test.ts, amis-locale.ts,
amis-selective.ts, amis-theme.scss, condition.ts, formParity.test.ts,
amis-subpaths.d.ts) vẫn còn trên branch `form` phía GitHub cho tới khi
xóa tay qua GitHub UI; code local/build không còn dùng chúng.

## Component parity đợt 2 — 59 type (15/12/2026, branch form)

Đối chiếu danh sách ~60 component Flowable (deep dive §1.5) với 45 type
trước đợt: thiếu button/link/list/person/createInstanceButton/
userEventListenerButton/expressionButton/serviceButton/dataObjectSelect/
dataObjectTable/serviceModelSelect/serviceModelTable/attachmentList/
imageGallery. Đã triển khai đủ 14 type này (tổng **59 type** gồm hidden,
palette 58): schema + validator backend + antd renderer + builder
palette/property + submission semantics + i18n vi/en. Bind string:
person/dataObjectSelect/serviceModelSelect; 11 type còn lại display-only.
API mới: `POST /api/forms/actions/create-instance` (start process/case
theo tenant) và `POST /api/forms/actions/user-event` (trigger user event
listener CMMN thật qua `triggerPlanItemInstance`, lỗi 400/404/409 rõ).
Expression/script button chỉ gán literal an toàn, không eval.

| Nhóm Flowable | Trạng thái |
|---|---|
| Input lõi (text/number/date/select/radio/checkbox/switch/password/slider/file/richText/signature) | Có |
| Container (subform/panel/tabs/wizard/accordion/modal/masterDetail) | Có |
| Display (heading/label/divider/image/badge/progress/alert/textDisplay/textList/blankSpace/iframe/chart/validationPanel) | Có |
| Action (actionButton/button/link/expressionButton/serviceButton/createInstanceButton/userEventListenerButton) | Có (service thật BLOCKED trong sandbox) |
| Data (task/process/case list, queryTable, dataObjectSelect/Table, serviceModelSelect/Table, documentGallery, pdfViewer, attachmentList, imageGallery, list) | Có |
| People (userPicker/groupOfPeople/person) | Có (identity stand-in chờ OIDC) |
| Connector riêng (ABBYY Manual Review...), Engage/AI agent component | Out-of-scope theo scope đã chốt, không làm giả |

Kiểm chứng: mvn **142/142** (+9 FormActionComponentsTest: registry 59,
validate/submit 14 type, create-instance process/case + tenant,
user-event thật), vitest **61/61**, build pass, browser thật Chromium:
builder palette đủ 14 type mới + form Loan render, 0 pageerror, screenshot
`docs/evidence-antd/18–19` (PNG local); API live: deploy form parityDemo
đủ component mới + submit giữ bind/drop display junk + create-instance
process thật PASS. Partial: serviceButton/serviceModel gọi SR thật cần
máy Olivia (sandbox chặn backend→stub); expression chỉ gán literal;
person nhãn phụ thuộc identity options; ProComponents beta antd 6.

## Redesign form editor UX (15/12/2026, sau 818b312)

Chỉ UX builder, schema/backend giữ nguyên. Form builder + page builder:

- **Canvas WYSIWYG:** mỗi component có mock control gần thật (input/select/
  checkbox/button/bảng/progress…), click chọn outline + toolbar nổi
  (↑/↓ di chuyển, span nhanh Cả hàng/1/2/1/3/1/4, nhân bản, xoá), nhấp đúp
  sửa label inline (Enter/blur lưu, Esc huỷ), canvas flex-wrap đúng lưới
  12 cột, vạch thả xanh rõ, ghost kéo có nhãn component.
- **Palette:** 6 nhóm theo mục đích (Nhập liệu 12, Lựa chọn 8, Hiển thị 14,
  Container 7, Dữ liệu 10, Hành động 7 = 58 type), icon + tên vi/en + type,
  tìm kiếm không dấu (vd "chu ky" → signature), palette sticky cuộn riêng.
- **Panel thuộc tính 4 tab:** Cơ bản / Datasource / Điều kiện / Nâng cao
  (tooltip/mô tả/labelPosition/tabIndex/disabled/ignored ẩn ở Nâng cao);
  component không datasource có hướng dẫn ở tab Datasource.
- **Undo/redo + phím tắt:** nút Hoàn tác/Làm lại, Ctrl+Z/Y (gõ liên tục
  <700ms gộp một bước, tối đa 50), Ctrl+D nhân bản, Delete xoá — cả form
  lẫn page builder; không cướp phím khi đang gõ trong input.
- **Breadcrumb** Form › container › component, bấm chọn lại tổ tiên.
- **Preview thiết bị/locale trong editor:** Desktop/Tablet 768/Mobile 390
  (khung căn giữa), toggle VI/EN riêng cho preview — cả form lẫn page.
- **Trạng thái rỗng** thân thiện hướng dẫn kéo component/cột đầu tiên.
- Giữ nguyên: kéo-thả nested, resize span cạnh phải, JSON tab, validate/
  deploy, page builder (thêm tìm cột + undo/preview cùng pattern).

Kiểm chứng: vitest **65/65** (+4 test palette groups/search/moveSibling/
breadcrumb), tsc sạch, build pass, browser Chromium + backend thật
**15 PASS / 0 FAIL** (nhóm palette, tìm không dấu, thêm component, toolbar
nổi, breadcrumb, Ctrl+Z/Y, inline label, 4 tab thuộc tính, kéo-thả palette
vào canvas, preview mobile 390px, preview EN, empty state, 0 pageerror),
screenshot `docs/evidence-antd/20–24` (PNG local). Không đụng backend nên
không chạy lại mvn. Stack đã dừng, port sạch.

## Lưới nét đứt canh cột/hàng (15/12/2026)

- Toggle **▦ Lưới** ở canvas head cả form builder lẫn page builder, mặc định
  bật khi sửa; preview không có lưới.
- Overlay 12 cột nét đứt dọc + đường ngang theo hàng, nhãn số cột 1–12 mờ ở
  đỉnh canvas (container lồng nhau có lưới cột không nhãn),
  `pointer-events: none` nên không cản click/kéo-thả. Màu suy từ
  `--border`/`--accent` nên theme sáng/tối đều rõ, không chói; item nền bán
  trong suốt nhẹ khi lưới bật để thấy cột phía sau.
- Kéo resize/kéo thả component: dải cột đích highlight + nhãn
  "cột a–b · span n/12 · offset m" ở đáy canvas, thả ra hết highlight;
  resize bám lưới theo cột như trước.
- Component đang chọn: khung span rõ + badge `span n/12` (kèm offset) và tay
  nắm resize **hai cạnh** — cạnh trái đổi offset+span giữ mép phải, cạnh phải
  đổi span.

Kiểm chứng: vitest **65/65**, build pass, browser Chromium + backend thật
**8 PASS / 0 FAIL** (lưới mặc định 12 cột/nhãn/nét đứt/pointer-events,
badge+tay nắm hai cạnh, kéo resize thật 12→10 cột highlight đúng dải,
toggle tắt, preview không lưới, page builder có lưới+toggle, 0 pageerror),
screenshot `docs/evidence-antd/25–28` (PNG local). Stack đã dừng, port sạch.

## 4 điểm UX editor từ ảnh mẫu (15/12/2026)

- **Tree panel:** tab Palette | Cây cấu trúc bên trái; cây component lồng
  container/section (tabs/wizard/accordion/masterDetail detail), click chọn
  đồng bộ canvas + tự sang Field Settings, expand/collapse, tìm kiếm không
  dấu giữ tổ tiên, kéo node thả lên node khác = chèn trước, thả lên
  container = đưa vào trong.
- **Top bar editor (sticky):** tên form + key + badge version/chưa deploy +
  trạng thái Đã lưu/Chưa lưu, undo/redo, Desktop/Tablet/Mobile, VI/EN,
  Validate, Deploy/Publish nổi bật, ✕ Đóng về Chạy form.
- **Field/Form Settings:** panel phải tách hai tab; chọn component tự chuyển
  Field Settings, bấm root form trong cây về Form Settings (key, tên vi/en,
  ngôn ngữ mặc định preview, Outcomes, mở/tạo definition). Schema chưa có
  defaultLocale/dialog size riêng — ghi rõ trong UI, locale chỉ áp preview.
- **Canvas tờ giấy:** nền xám đậm, form là card giấy căn giữa có bóng,
  chiều rộng theo thiết bị (Desktop 100% / Tablet 768 / Mobile 390), lưới
  nét đứt giữ nguyên trên giấy.

Kiểm chứng: vitest **65/65**, tsc sạch, build pass, browser Chromium
headless-shell + backend thật **12 PASS / 0 FAIL** (top bar, giấy+lưới,
Form Settings, tree node/root, click cây đồng bộ + Field Settings, tìm
kiếm cây, toggle expand/collapse, giấy Mobile 390, Chưa lưu khi sửa, undo
top bar, đóng editor, 0 pageerror), screenshot `docs/evidence-antd/29–33`
(PNG local). Không đụng backend. Stack đã dừng, port sạch.

## Cập nhật 17/12/2026 — Page trong Work qua Workspace App

- Page mount vào Work qua Workspace App (menu/hash route/quyền theo
  app+page/favorite/homepage); page data mở cho runtime viewer không
  cần `access-forms`. Page Builder vẫn 8 block hiển thị, chưa hợp
  nhất Form engine. Chi tiết: `docs/archive/workspace-app-status.md`.


## Cập nhật 17/12/2026 — hợp nhất Page/Form

Page dùng chung schema/editor/renderer với Form (palette Form 59/Page 61 từ 2026-12-21, gồm work-action ở cả hai [own-decision placement],
`modelType:"page"`, `$temp` runtime); chi tiết
`docs/page-form-unify-status.md`. Sửa bug FieldControl không forward
value/onChange của Form.Item (onValuesChange/payload/visibleWhen).

Validation regex/custom + event/action cấu hình (confirm, permission
groups, response mapping, chuỗi actions, onChange, default/computed
biểu thức an toàn) đã triển khai 17/12/2026; chi tiết
`docs/archive/validation-event-status.md`.
