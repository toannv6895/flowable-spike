# Form backend notes (parity batch)

Ghi chú backend cho đợt Form parity (component/base props/datasource mới).
File riêng để tránh xung đột với `docs/archive/form-status.md` mà frontend đang sửa
song song; nội dung dưới đây nên được gộp vào mục Partial của form-status
khi hai phía merge.

## Quyết định: condition chuỗi trần bị chặn ở deploy

- Condition dạng chuỗi trần ngoài grammar `flw.*` được hỗ trợ
  (`flw.isEmpty(...)`, `flw.isNotEmpty(...)`, `flw.currentUser == '...'`,
  kết hợp `&&`/`||`/`!`/ngoặc) bị validator **chặn ngay ở validate/deploy**
  với problemId `rawConditionNotSupported`, thay vì được coi là `true`
  (fail-open) lúc submit như trước. Áp dụng cho mọi vị trí condition:
  `condition`, `visibleWhen`, `requiredWhen`, `enabledWhen` (kể cả lồng
  trong `and`/`or`/`not`, trên step/section/tab) và condition của outcome.
- Chuỗi `flw.*` hợp lệ vẫn được chấp nhận và server evaluate thật lúc
  submit (giữ nguyên tính năng helper đã có).
- Definition đã deploy trước đây chứa chuỗi trần: nội dung đã lưu không bị
  sửa, submit vẫn fail-open như cũ (không re-validate lúc submit), nhưng
  deploy lại cùng nội dung sẽ bị chặn. Seed backend hiện tại không dùng
  chuỗi trần (đã kiểm tra toàn bộ `src/main/java`).
- Hệ quả cho frontend: builder/adapter không nên sinh condition chuỗi trần
  ngoài `flw.*`; dùng condition tree.

## Semantics đã chốt phía server

- `ignored: true`: component không vào payload lưu trữ (variables), không
  bắt required; container `ignored` loại cả subtree. Áp dụng cả khi outcome
  `ignoreValidation`.
- `disabled: true` hoặc `enabledWhen` = false: **không bắt required**,
  nhưng giá trị gửi lên vẫn được giữ (sau type-check). Container disabled
  tắt required cho toàn bộ component con. (Nếu frontend muốn disabled =
  loại khỏi payload thì dùng `ignored`.)
- Display mới (`alert`, `actionButton`, `chart`, `validationPanel`) không
  vào payload; biến trùng tên trong payload bị loại như unknown variable.
  Unknown variables nói chung vẫn bị loại khỏi variables lưu.
- `wizard` (`steps`), `accordion` (`sections`), `modal` (`components` +
  `triggerLabel`): biến component con phẳng ở cấp form như panel/tabs.
  Step/section/tab hỗ trợ `visibleWhen` (ẩn cả nhóm) và `enabledWhen`
  (tắt required trong nhóm).
- `slider`: biến number trong `[min, max]` (mặc định 0..100), ngoài khoảng
  -> problemId `outOfRange`; `step` chỉ validate > 0 ở definition, không
  ép căn step lúc submit.
- `password`: biến string. `checkboxGroup`/`multiSelect`: biến mảng phần
  tử scalar (string/number/boolean), datasource như select.
- `richText`: HTML được sanitize phía server ở **mọi** submit (kể cả
  outcome `ignoreValidation`) trước khi lưu. Allowlist tag:
  `b, strong, i, em, u, p, ul, ol, li, br, a`; attribute duy nhất còn lại
  là `a[href]` với URL `http://`/`https://` (href `javascript:`/tương đối
  bị bỏ, giữ text). `script`/`style` bị loại cùng nội dung, mọi `on*`
  handler và attribute khác bị loại, tag lạ bị strip nhưng giữ text.
  Partial còn lại: richText lồng trong subform tham chiếu bằng `formKey`
  (không có `components` inline) được giữ nguyên như cũ, chưa sanitize.
- Datasource `dataObject`: `{type:"dataObject", definitionKey, labelField?,
  valueField?}`; resolve qua
  `GET /api/forms/datasources/data-object/{definitionKey}?labelField=&valueField=`
  trả `{items:[{label, value}]}` từ instance của tenant (tối đa 200 item
  đầu, thứ tự id tăng dần; definition service-backed đi qua operation
  search của nó). Mapping mặc định: label <- `label|name|title`, value <-
  `value|id|key`, fallback externalId/id. Definition không tồn tại/khác
  tenant -> 404 `FORM_DATASOURCE_NOT_FOUND`; `allowedGroups` của definition
  loại caller -> 403. Cần quyền `access-forms` như các datasource khác.
- Page: `cellType: "badge"|"link"` trên column (cả `field` lẫn `name`),
  column link bắt buộc `linkTemplate` non-blank; `exportCsv` boolean,
  `pollingSeconds` number >= 0 — validator chấp nhận ở cả cấp PageSchema
  (top-level, kể cả `columns` top-level) lẫn trên component datatable.
  ProblemId: `invalidColumns` / `invalidPageOption`. Backend chỉ validate,
  việc render badge/link, export CSV và polling là phía frontend.
- `name` của form/page definition chấp nhận LocalizedText `{vi, en}` bên
  cạnh chuỗi trần.
- Seed `loanApplication` (và 2 seed overview) đã có label/placeholder/
  outcome vi+en đầy đủ, khớp `loanForm` trong frontend `schema.ts`
  (kể cả badge/progress/image). Lưu ý: seed chỉ tạo khi chưa có definition
  trong DB; DB cũ vẫn giữ bản seed tiếng Anh cho tới khi deploy version mới.

## ProblemId mới

`rawConditionNotSupported`, `invalidComponentProps` (base props),
`invalidSlider`, `invalidAction`, `invalidChart`, `outOfRange` (submit),
`invalidPageOption` (page). Các lỗi cấu trúc còn lại dùng problemId sẵn có
(`invalidComponent`, `invalidComponents`, `invalidDatasource`, ...).

## CMMN claim

Work API claim (`POST /api/work/tasks/{taskId}/claim`) đã hỗ trợ CMMN human
task candidate group sẵn (không cần sửa code): candidate claim được,
non-candidate 403 `taskNotCandidate`, đã có người claim 409
`taskAlreadyClaimed`. Đã có test khẳng định trong `FormParityTest`.
