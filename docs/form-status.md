# Form Engine — trạng thái (branch `form`)

Ngày: 15/12/2026. Branch `form` tách từ main tại commit 4dac215 (spike amis).
Schema của mình là nguồn sự thật; amis là renderer sau lớp adapter.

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

## Partial

- Chunk form JS vẫn lớn (2,60 MB / gzip 740 KB) dù CSS đã cắt còn 1,00 MB;
  chưa thử loại Table/CRUD khỏi form chunk (page datatable dùng chung panel),
  monaco/exceljs vẫn là chunk lazy riêng.
- User picker datasource là mock; file upload chưa lưu thật.
- Condition dạng chuỗi trần không evaluate được phía server (coi như true:
  field hiện + bắt required); cần condition tree để validate đúng.
- Unknown variables khi submit bị loại; file upload vẫn chưa lưu thật nên
  biến file chỉ lưu metadata như frontend gửi.
- Chưa chạy thật trên trình duyệt trong sandbox; cần Olivia mở tab Form spike
  trên máy thật kiểm tra theme, Reject không validation, subform repeat.

## Blocked / chưa làm

- Builder kéo-thả Design (amis-editor chưa đánh giá; hiện mới builder JSON),
  `flw.*` helper trong điều kiện, page schema lưu backend như form,
  start form (gắn form vào start event), form cho case/process scope,
  UI mở form từ task thật trong Work (API task đã có, panel chưa nối).
