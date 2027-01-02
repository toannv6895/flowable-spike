# Editor phụ còn mỏng — template / query / action / explorer

Ngày: 2026-12-19. Phạm vi theo
`so-sanh-ui-demo-vs-local-2026-12-18.md` mục 4 (độ sâu editor phụ).
Head đầu batch: main `6a81832` / infra `bfe2296` (xác minh từ
snapshot-sync, không đè). Không redeploy AWS.

Provenance: tính năng demo theo `[bundle]` trong doc so sánh
(template docxEditor blocks/variables/issues/preview + mock data;
Query filter/aggregation builder; Action scope/mapped/confirmation/
permissions/channels/icon; Design app overview 7 tab + model
explorer). Mô hình block/condition, endpoint inspect/build, cột
starred/locked/updated_by và cách suy trạng thái deploy/invalid là
`[own-decision]`. Không probe demo thêm trong batch này; không ghi/
hiển thị cookie.

## Đã làm

### 1. Template docxEditor
- Backend `TemplateEditorService` +
  `POST /api/platform-api/template-models/{key}/editor/inspect|build`
  (inspect: Design read; build: Design write; tenant khác 404 khi
  inspect variation đã lưu).
- Inspect variation đã lưu hoặc draft chưa lưu → blocks
  (paragraph/heading1/heading2/bullet/table, đúng thứ tự tài liệu,
  bảng sửa từng ô), variables `${path}`/`<<[path]>>`/`{{#if}}`,
  issues (EMPTY_TEMPLATE, UNCLOSED_PLACEHOLDER, UNBALANCED_IF,
  MISSING_MOCK_VALUE, TABLE_BLOCK, PREVIEW_FAILED), preview text +
  PDF thật (POI/PDFBox) với mock values; biến thiếu mock hiện
  `«path»` và nằm trong issues thay vì fail preview.
- Build blocks → .docx/.txt bytes; frontend "Áp dụng blocks" ghi vào
  variation rồi lưu qua deploy endpoint cũ (version mới).
- Frontend tab Variations/Blocks/Xem trước: sửa block theo hàng,
  đổi loại, lên/xuống/xóa/thêm, panel biến (bấm chèn `${var}` vào
  block đang focus + ô mock), panel issues, preview text + iframe
  PDF (blob URL) + tải PDF. Country/language là picker
  (preset + tag tự do) thay ô text trống.

### 2. Query filter/aggregation builder
- Frontend tab Builder/Aggregation/Tham số/Template JSON: điều kiện
  trực quan (field picker + tag tự do, operator
  eq/neq/contains/in/gt/gte/lt/lte/exists/notExists, giá trị hoặc
  tham số khai báo, phủ định, Tất cả/Bất kỳ), sort theo hàng
  field+tăng/giảm thay text tự do. Builder state round-trip trong
  `content.builder`; `templateFilter` sinh lại từ builder (điều
  kiện tham số có guard `<#if param?has_content>`), template JSON
  thuần parse ngược thành điều kiện, template Freemarker tùy chỉnh
  giữ ở tab JSON (nút chuyển sang builder khi muốn).
- Aggregation builder: terms/count/sum/avg/min/max/dateHistogram
  (day/week/month), validate ở deploy (tên trùng/loại sai → 400).
- Backend `QueryAggregationService` tính aggregation trên hàng đã
  khớp + đã lọc quyền, trước paging; response thêm
  `aggregations:{name:[{key,docCount,value?}]}`. Bool evaluator
  thêm clause `range` (số hoặc ISO date). Chạy thử có ô giá trị
  tham số, bảng kết quả + bucket bar.

### 3. Action editor picker
- Tab Chung/Mapped types/Config. Picker đầy đủ: form (danh sách
  form thật), scope, channel, icon, signal/case key (definition
  thật + tag), mappedTypes (definition thật + tag),
  mappedSubTypes, mappedStates, mappedSubStates, permissionGroups,
  identity link types — không còn ô text trống/CSV.
- Config sửa theo hàng khóa/giá trị (suy boolean/number/string),
  labels VI/EN (tên + xác nhận), confirmationMessage, description.
  Backend validate `labels` chỉ vi/en string. Work confirm dialog
  dùng labels theo locale → confirmationMessage.

### 4. Model explorer + app overview
- Flyway V12: `design_model.starred/locked_by/updated_by`.
  `POST /api/design/models/{key}/star|lock` (Design write; khóa của
  người khác → 409, chỉ chủ khóa/admin mở được; tenant khác 404,
  work user 403). Save model ghi `updatedBy`, giữ star/lock qua
  version mới.
- List model thêm `starred/lockedBy/updatedBy/deployedVersion/
  invalid/main/status`: status deployed/modified suy từ manifest
  package mới nhất của app, invalid khi content inline XML/JSON
  không parse được, main = model thuộc package mới nhất (chưa có
  package thì mọi model hợp lệ là main) `[own-decision]`.
- Frontend app screen: overview 7 tab Tất cả/Chính/Đã sao/Đã sửa/
  Tôi sửa gần nhất/Đã khóa/Không hợp lệ kèm count, bảng explorer
  (tên+key/loại/trạng thái/version/người sửa/cập nhật), sort
  cập nhật/tên/loại/version, tìm + lọc type sẵn có, sao/khóa icon
  button, bấm tên mở editor.

Locale: ~99 key `editorDepth.*` đủ VI/EN. UI icon/button ít chữ,
không UUID thô, không banner thường trực.

## Verify
- Backend `EditorDepthApiTest` 4 test: template build→deploy→
  inspect blocks/variables/issues/preview PDF (đọc lại text),
  draft unbalanced-if, tenant 404, work-user 403; query builder
  round-trip + aggregation math + range deploy + aggregation sai
  400 + tenant 404; action picker fields round-trip + labels sai
  400; explorer star/lock/409/status invalid/list + tenant 404 +
  403.
- Vitest: queryBuilder round-trip, overviewFilter 7 tab, i18n;
  toàn bộ suite xanh (số ở báo cáo evidence).
- Browser Chromium thật: `docs/evidence-editor-depth/` 12 ảnh +
  `bao-cao-test-browser.md`, pageerror 0, mobile 390 overflow 0,
  tenant 404/403 trong script.

## Partial / chưa làm
- Template: block model là paragraph/heading/bullet/table; định
  dạng run-level (bold/màu/font từng đoạn), ảnh, header/footer,
  cột không round-trip khi build lại từ blocks (upload .docx gốc
  vẫn giữ nguyên nếu không áp dụng blocks). Chưa có variations/
  parameters sâu kiểu demo ngoài country/language picker.
- Query: builder một cấp điều kiện (chưa lồng nhóm AND/OR), field
  catalog tĩnh + tag tự do (chưa lấy từ index mapping), aggregation
  tính in-app trên hàng đã khớp (chưa external engine).
- Action: mappedSubTypes/permissionGroups preset + tag (chưa có
  catalog subType/group từ backend), resultIntent/operation params
  của demo chưa có field tương ứng.
- Explorer: cột cố định (demo cấu hình cột + saved views chưa
  làm), invalid chỉ kiểm content inline, main suy từ package
  manifest, lock là khóa mềm ở registry (editor chưa chặn sửa khi
  model bị khóa bởi người khác).
