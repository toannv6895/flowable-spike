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
- **Kiểm chứng:** mvn test 66/66 (7 FormHttpTest mới), vitest 8/8,
  `npm run build` pass heap mặc định. Dev stack không bật, port sạch.

## Partial

- Chunk form vẫn lớn (2,59 MB / gzip 737 KB) + CSS amis 2,34 MB (gzip 391 KB);
  chưa cắt CSS/iconfont, chưa thử loại Table/CRUD khỏi form chunk
  (page datatable dùng chung panel).
- User picker datasource là mock; file upload chưa lưu thật.
- Backend mới là definition management: chưa runtime render/submit API,
  chưa gắn form vào BPMN/CMMN task, chưa audit.
- Chưa chạy thật trên trình duyệt trong sandbox; cần Olivia mở tab Form spike
  trên máy thật kiểm tra theme, Reject không validation, subform repeat.

## Blocked / chưa làm

- Builder Design (amis-editor chưa đánh giá), i18n nhãn form,
  datasource Service Registry/query chuẩn hóa, `flw.*` helper trong điều kiện,
  page schema lưu backend như form.
