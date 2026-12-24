# Tích hợp define: core generic vào Design (Biểu mẫu / Trang mẫu / BPMN / CMMN / DMN)

Trạng thái: kế hoạch kiến trúc + template nghiệm thu (lát C),
2026-12-24; integrator đã merge C + A + B và nối loader publish
Biểu mẫu/Trang mẫu của gói khi cài template (§7, còn PARTIAL field
giàu). Nền code: `main` `8e2c3c93`. Nhãn nguồn: **[observed]** =
đọc từ code hiện tại; **[own-decision]** = quyết định của kế hoạch
này; **[pending A/B]** = phần lát A/B chưa nối. Phần nào đã chạy
ghi rõ ở §7, phần còn lại không tuyên bố đã chạy.

## 0. Hướng chốt

1. Core generic (loại bản ghi, hành động khai báo, phân quyền dữ liệu,
   biến động/số dư, Excel, báo cáo, mẫu in, lịch sử) là **năng lực**
   phía server. Trải nghiệm define chính là **Design**: Biểu mẫu
   (Form), Trang mẫu (Page), BPMN, CMMN, DMN. [own-decision]
2. **Ưu tiên bổ sung/cập nhật field cho element hiện có** thay vì đẻ
   element mới: binding loại bản ghi/hành động/Excel/báo cáo/mẫu in,
   regex, event, nguồn cập nhật giá trị. Tên tắt `recordTable`,
   `recordDetail`, `recordAction`, `recordExcel`, `recordReport`,
   `recordPrint`, `recordBalance`, `recordHistory` trong các lát
   trước ánh xạ sang element hiện có + field mới (bảng §3.1); chỉ
   phần không có element tương đương mới xét element mới, và phải
   nêu lý do riêng. [own-decision]
3. **Loại bản ghi là một model trong Design**, mở được từ element
   (panel thuộc tính của element có nút mở model loại bản ghi /
   hành động / báo cáo / mẫu in tương ứng). Element chỉ *tham chiếu*
   định nghĩa bằng key; định nghĩa sống, version hoá và publish
   trong Design như model khác. [own-decision]
4. Phần không thể thiết lập bằng field của element phải **liệt kê và
   phân tích lý do** (§6), không tự dựng builder riêng thay thế
   trải nghiệm Design. Builder bản ghi hiện có
   (`frontend/src/components/recordbuilder/*`, `recordhome/*`)
   [observed] là bề mặt tạm: đích đến là editor của model trong
   Design, không phải một nơi define song song thứ hai.
   [own-decision]

## 1. Luồng define cũ [observed]

### 1.1 Design shell và model

- Design quản workspace/app/model; 24 model type
  (`frontend/src/api/design.ts`): `form`, `page`, `service`,
  `dataDictionary`, `dataObject`, `masterData`, `sla`, `bpmn`,
  `cmmn`, `dmn`, `event`, `channel`, `document`, `template`,
  `action`, `query`, `security`, `sequence`, `dashboardComponent`,
  `notification`, `decisionService`, `user`, `businessApi`, `test`.
  Nhóm tạo mới (`DesignShell.tsx`): Mô hình (bpmn/cmmn/dmn/sla),
  Biểu mẫu (form/page/dashboardComponent), Dữ liệu
  (dataDictionary/dataObject/masterData/document/template), Tích
  hợp (service/event/channel/businessApi/decisionService), Khác
  (security/sequence/user/test).
- Chưa có model type cho loại bản ghi / hành động bản ghi / báo cáo
  bản ghi / mẫu in bản ghi / chính sách dữ liệu. Các định nghĩa đó
  hiện define qua API riêng (`/api/records/definitions`,
  `/api/record-actions/definitions`,
  `/api/records/data-access-policies`, `/api/record-reports/*`,
  `/api/record-print-templates/*`) và panel riêng ngoài Design
  (utility `records` trong DesignShell). Đây là khoảng trống chính
  kế hoạch này đóng.
- Định nghĩa thật nằm ở module sở hữu; Design giữ metadata +
  content + trạng thái deploy (`deployedVersion`, `invalid`,
  `status`). Mẫu này giữ nguyên cho model bản ghi mới (§2).

### 1.2 Biểu mẫu / Trang mẫu

- Một schema hợp nhất `FormSchema` (`frontend/src/formspike/schema.ts`):
  `key`, `name` song ngữ, `components[]`, `outcomes[]`,
  `modelType: form|page`, `schemaVersion`, `expressionSemanticsVersion`
  (1 cũ / 2 decimal chính xác + null lan truyền; form mới mang 2).
  Trang mẫu là `FormSchema` với `modelType='page'`, outcomes rỗng;
  page cũ dạng `PageSchema` (datasource + columns + blocks) được
  normalize sang cây component.
- Palette (`frontend/src/formspike/builder.ts`): Form 59 type,
  Page 61 type (thêm page-only `datatable`/`kpi`/`scopeDetail`, bỏ
  `userEventListenerButton`). Sáu nhóm: Nhập liệu, Lựa chọn, Hiển
  thị, Khung chứa, Dữ liệu, Hành động. Element dữ liệu hiện có:
  `taskList`, `processList`, `caseList`, `queryTable`,
  `dataObjectTable`, `serviceModelTable`, `masterDetail`,
  `documentGallery`, `pdfViewer`, `attachmentList`, `imageGallery`,
  `datatable`, `kpi`, `scopeDetail`; element hành động: `button`,
  `link`, `actionButton`, `createInstanceButton`,
  `userEventListenerButton`, `expressionButton`, `serviceButton`,
  `work-action` (khai `actionKey`).
- Component là object phẳng: `id`, `type`, `label` song ngữ,
  `variable` (binding biến; display-only không vào payload submit),
  `span`/`offset` lưới 12 cột, `visibleWhen`/`requiredWhen`/
  `enabledWhen` (cây điều kiện hoặc chuỗi), `validations[]`
  (`pattern` regex, `min/max`, độ dài, `email`, `url`, `custom`),
  `defaultValue`, `computed` (biểu thức an toàn, read-only),
  `datasource` (`static`/`masterData`/`serviceRegistry`/`dataObject`),
  `pageDatasource` (datatable/kpi/chart/list trên page, resolve qua
  `GET /api/pages/{key}/data`), `columns[]` (`PageColumn`: name,
  label, sortable, filterable, cellType, format, badgeColors,
  valueLabels…), `actions[]`/`onChange[]` (`FormAction`: `script`,
  `assign`, `service`, `event`, `createInstance`, `navigation`,
  `reload`), `confirm`, `permissionGroups` (chỉ ẩn nút phía client),
  `style` an toàn (không CSS tuỳ ý).
- Backend validator (`modules/platform/form`, `ComponentTypes` +
  `FormDefinitionValidator`) là cổng fail-closed: type ngoài
  `ComponentTypes.VALUES` bị reject `INVALID_COMPONENT_TYPE`;
  `datatable`/`kpi`/`scopeDetail` là page-only phía frontend.
  Hệ quả: **schema hiện tại chưa nhận field binding bản ghi** —
  thêm field mới phải đi cùng validator + renderer (lát A/B), và
  template mẫu ở §7 ghi rõ `pending-runtime` cho tới lúc đó.
  [observed + pending A/B]

### 1.3 BPMN / CMMN / DMN

- BPMN/CMMN diagram JSON mang props tham chiếu: `formKey` (user
  task / human task), `serviceKey` + `operationKey` (service task),
  `decisionKey` (business rule / decision task, compile sang
  service task `type=dmn`), `channelKey`/`eventKey`. Chưa có props
  nào trỏ loại bản ghi/hành động bản ghi (grep `recordTypeKey` trong
  bpmn/cmmn/dmn = 0). [observed]
- DMN: bảng quyết định + DRD, `hitPolicy`, input/output là biến
  quy trình/hồ sơ; DMN không tự đọc dữ liệu ngoài — giá trị vào do
  bước trước cấp. [observed]
- Luật tầng (`docs/architect-rules.md`): `bpmn`/`cmmn`/`dmn` ở core,
  không biết platform, không web/JPA/boot; cạnh core-nội bộ chỉ
  allowlist đóng băng. Mọi nối core → bản ghi phải qua port ở
  `engineshared` do platform cài đặt, hoặc qua Service Registry —
  không thêm cạnh core → `recordstore`. [observed]

### 1.4 Core generic hiện có [observed]

- Module platform: `recordmodel` (định nghĩa loại/trường, vòng đời
  draft/publish đóng băng, validator), `recordstore` (instance
  JSONB + promotion, CRUD version/xoá mềm, query/aggregate đẩy DB,
  change log/history, executor hành động khai báo một giao dịch +
  execution record + idempotency, movement/balance, Excel
  nhập/xuất, báo cáo, mẫu in, template gói), `expression` (AST +
  evaluator phía server, hợp đồng ngữ nghĩa với browser).
- API runtime đã có: `/api/records/{typeKey}/instances|query|aggregate|export`,
  `.../instances/{id}/history|children|relations|transitions/{name}|movements|balances`,
  `/api/records/{typeKey}/excel/{template,export,jobs,import/preview,import/confirm}`,
  `/api/record-actions/{actionKey}/execute|dry-run|available`,
  `/api/record-reports/{key}/run|export`,
  `/api/record-print-templates/{key}/render/...`,
  `/api/record-templates` (list/preview/install/installs).
- Gói template đóng sẵn `record-templates/{mini-management,leave-request}`
  gồm `template.json` (manifest), `types.json`, `actions.json`,
  `grants.json`, `reports.json`, `print-templates.json`,
  `sample.json`. Loader (`TemplatePackageLoader`) chỉ đọc đúng 7
  file này; file khác trong thư mục gói bị bỏ qua khi nạp — cài
  template hiện tại không publish Biểu mẫu/Trang mẫu. Cài chỉ admin
  tenant; preview chỉ admin/designer; claim chống đua theo
  (tenant, gói, version, hậu tố nhân bản); trùng mã không ghi đè.
- Phân quyền dữ liệu (GĐ5): grant theo group/loại với operations
  `READ/CREATE/UPDATE/DELETE/TRANSITION/EXPORT/AGGREGATE`, row
  predicate theo thuộc tính chủ thể, field default/override
  (`WRITE/READ/HIDDEN`), danh sách action được phép; hành động còn
  `callerGroups` + SoD (`notCreator`…). Trường `sensitive` +
  `projectable=false` không chiếu ra ngoài.

## 2. Model bản ghi trong Design [own-decision, pending A/B]

Thêm model type vào Design, cùng vòng đời metadata/deploy như model
khác, định nghĩa thật vẫn ở module sở hữu:

| Model type (đề xuất) | Nhóm tạo | Định nghĩa thật ở | Mở từ element nào |
|---|---|---|---|
| `recordType` (Loại bản ghi) | Dữ liệu | `recordmodel` | mọi element có `recordBinding.typeKey` |
| `recordAction` (Hành động bản ghi) | Dữ liệu hoặc Tích hợp | `recordstore` (executor) | `actionButton`/`work-action`/`button` có `actionKey` bản ghi; BPMN/CMMN service task |
| `recordReport` (Báo cáo bản ghi) | Dữ liệu | `recordstore` | `datatable`/`kpi`/`chart` có `reportKey` |
| `recordPrint` (Mẫu in bản ghi) | Dữ liệu | `recordstore` | `button`/`actionButton` có `printTemplateKey` |
| `dataAccessPolicy` (Chính sách dữ liệu) | Khác (cạnh `security`) | `recordstore` | không mở từ element (§6) |

Quy tắc:

- Panel thuộc tính của element: chọn key bằng picker (danh sách lấy
  từ API định nghĩa đã publish của tenant), kèm nút **Mở model**
  nhảy tới model tương ứng trong Design (giữ workspace/app hiện
  tại; model chưa thuộc app thì mở ở chế độ xem/sửa định nghĩa,
  không tự gắn vào app). Picker + nút mở là hành vi builder,
  **không lưu vào schema** ngoài key đã chọn.
- Tạo mới từ element: picker có "Tạo loại bản ghi…" tạo model
  `recordType` draft trong cùng workspace/app rồi mở editor của nó;
  element nhận key ngay, nhưng publish Biểu mẫu/Trang mẫu bị chặn
  tới khi định nghĩa đích đã publish (§4.3).
- Không nhân bản định nghĩa vào schema element: element không chứa
  fields/lifecycle/steps/measures; chỉ key + cấu hình trình bày
  (cột hiển thị, mode, biến chọn dòng…). Đổi định nghĩa loại bản
  ghi không sửa schema Biểu mẫu/Trang mẫu, trừ khi cột/trường được
  tham chiếu biến mất — validator publish bắt trường hợp đó (§4.3).
- Editor của các model này là bề mặt define duy nhất cho phần §6;
  panel builder bản ghi hiện có hoặc trở thành editor đó trong
  Design, hoặc bị gỡ khi editor trong Design đủ — không duy trì hai
  nơi define song song.

## 3. Element catalog: field bổ sung cho element hiện có

### 3.1 Ánh xạ tên tắt → element hiện có + field mới

| Tên tắt (lát trước) | Element hiện có | Field bổ sung | Ghi chú |
|---|---|---|---|
| `recordTable` | `datatable` (Page); `dataObjectTable`/`queryTable` (Form) | `recordBinding{typeKey, columns, selectionVariable, searchFields, pageSize, selectable, showTotal}` | `columns` dùng lại `PageColumn` |
| `recordDetail` | `scopeDetail` (Page); `panel` + input field (Form); `masterDetail` khi đi cùng bảng | `recordBinding{typeKey, recordIdVariable, mode, fields}`; input con dùng `valueSource` (§3.3) | Form sửa qua field thật, không qua widget đóng hộp |
| `recordAction` | `actionButton` / `work-action` / `button` | `actionKey` (đã có ở `work-action`) + `recordBinding{typeKey, recordIdVariable, inputs}` | inputs khai như field nhập của nút (§3.4) |
| `recordExcel` | `datatable` (nút trên bảng) hoặc `button` | `excelMode: export\|import\|both` + `recordBinding.typeKey` | job/preview/confirm là runtime, không phải field |
| `recordReport` | `kpi` / `chart` / `datatable` | `reportKey` (+ `recordBinding.typeKey` để kiểm chéo) | measures nằm trong model báo cáo (§6) |
| `recordPrint` | `button` / `actionButton` | `printTemplateKey` + `recordBinding{typeKey, recordIdVariable}` | layout mẫu in nằm trong model mẫu in (§6) |
| `recordBalance` | `kpi` / `textDisplay` / input `number` read-only | `recordBinding{typeKey, recordIdVariable, field}` + `valueSource` | `field` phải là trường movement |
| `recordHistory` | `list` / `textList` | `recordBinding{typeKey, recordIdVariable, limit}` | nguồn là change log/history API |

Không element mới nào trong bảng trên là bắt buộc. Nếu lát A/B thấy
một ô không dựng được bằng element hiện có (ví dụ lịch sử cần dòng
thời gian giàu hơn `list`), element mới phải qua cùng cổng: nêu ô
nào, vì sao element hiện có + field không đủ, và vẫn dùng chung
`recordBinding` — không đẻ họ props riêng. [own-decision]

### 3.2 `recordBinding` — hợp đồng chung [own-decision, pending A/B]

```jsonc
"recordBinding": {
  "typeKey": "document",            // bắt buộc, key loại bản ghi đã publish
  "recordIdVariable": "selectedDocumentId", // biến giữ id bản ghi đích
  "selectionVariable": "selectedDocumentId",// bảng ghi id dòng đang chọn
  "mode": "view",                   // detail: view|edit|create
  "columns": [ /* PageColumn như hiện có */ ],
  "fields": [{ "name": "code", "readOnly": true }],
  "field": "onHand",                // balance: trường movement
  "searchFields": ["code", "region"],
  "pageSize": 20, "selectable": "single", "showTotal": true,
  "limit": 50                       // history
}
```

- Mọi field con đều tuỳ chọn trừ `typeKey`; validator theo element
  (§4.3) quyết field nào bắt buộc/cấm cho từng type — field thừa
  ngoài allowlist của element bị reject, không bỏ qua lặng.
- `recordIdVariable`/`selectionVariable` là tên biến form/page
  (cùng grammar biến hiện có), không phải id thật: nối bảng → chi
  tiết/hành động/in/lịch sử bằng cùng một biến. Trong Biểu mẫu gắn
  task, biến thường là biến quy trình/hồ sơ mang id bản ghi.
- Binding không mang dữ liệu, không mang quyền: runtime luôn gọi
  API bản ghi với danh tính người dùng hiện tại (§5).

### 3.3 Nguồn cập nhật giá trị (`valueSource`) [own-decision, pending A/B]

Input/display field hiện có `defaultValue` (khởi tạo) và `computed`
(biểu thức). Bổ sung nguồn sống từ bản ghi:

```jsonc
"valueSource": {
  "kind": "recordField",        // recordField | expression | datasource
  "typeKey": "document",
  "field": "totalAmount",
  "recordIdVariable": "selectedDocumentId",
  "refreshOn": ["recordSaved", "actionDone", "rowSelect"]
}
```

- `recordField`: giá trị đọc từ bản ghi đích; field mặc định
  read-only (ghi ngược chỉ qua `recordDetail mode=edit` hoặc hành
  động, không ghi lặng khi submit form — tránh hai nguồn ghi).
- `expression`: như `computed` hiện có, ghi tường minh để một field
  chỉ có một nguồn; có `valueSource` thì cấm đồng thời `computed`.
- Cập nhật khi: biến `recordIdVariable` đổi, event trong
  `refreshOn` xảy ra (§3.5), hoặc `reload` action trỏ tới component.
  Không polling mặc định; `pollingSeconds` hiện có của datatable
  giữ nguyên ý nghĩa nếu người thiết kế bật.

### 3.4 Regex và validation [observed một phần, own-decision phần còn lại]

- Đã có: `validations[]` với `pattern` (regex không cờ) +
  `message` song ngữ trên input component. Giữ nguyên hợp đồng.
- Bổ sung: (a) input có `valueSource.recordField` hoặc nằm trong
  `recordDetail mode=edit` **kế thừa** ràng buộc của trường bản ghi
  (required, pattern, min/max, độ dài) làm mặc định hiển thị;
  người thiết kế chỉ siết thêm được, không nới lỏng dưới mức định
  nghĩa loại — server vẫn kiểm theo định nghĩa khi ghi. (b) Ô tìm
  kiếm/lọc của `recordTable` và input của `recordAction` nhận
  `validations[]` cùng shape. (c) Regex kiểm ở cả builder (biên
  dịch được, trần độ dài) và server khi publish; regex không biên
  dịch được là lỗi publish, không phải lỗi runtime.

### 3.5 Event [observed một phần, own-decision phần còn lại]

- Đã có: `actions[]` khi bấm nút, `onChange[]` khi input đổi, với
  `FormAction.kind` gồm `script/assign/service/event/createInstance/navigation/reload`.
- Bổ sung `events` trên element dữ liệu/hành động, giá trị là mảng
  `FormAction` cùng shape, cộng kind mới `recordAction`
  (chạy hành động bản ghi theo `actionKey` + `recordBinding`):
  - `onRowSelect` (bảng): chạy sau khi `selectionVariable` cập nhật.
  - `onRecordSaved` (chi tiết edit/create): sau khi ghi thành công.
  - `onActionDone` / `onActionFailed` (nút hành động): sau execute;
    mẫu chuẩn là `reload` bảng + chi tiết.
  - `onValueChange` là tên gọi thống nhất của `onChange` hiện có
    cho input có `valueSource`; không đổi shape cũ.
- Event không phải nơi chứa logic nghiệp vụ: chuỗi action dừng khi
  lỗi (như hiện có), không vòng lặp, không script tuỳ ý ngoài biểu
  thức an toàn hiện có. Logic nhiều bước thuộc hành động khai báo
  (§6) hoặc BPMN/CMMN.

### 3.6 BPMN / CMMN / DMN [own-decision, pending B]

- BPMN service task / CMMN service task: bổ sung props
  `recordActionKey` + `recordIdVariable` (biến quy trình/hồ sơ giữ
  id bản ghi) + `recordInputs` (map tên input → biểu thức biến).
  Compiler ở core chỉ sinh delegate expression tới port
  `engineshared`; platform cài đặt port gọi executor hành động bản
  ghi với danh tính hệ thống/quy trình đã khai, idempotency key suy
  từ (instance, activity, lần thử) để retry không chạy hai lần.
  Không thêm cạnh core → `recordstore`.
- User task / human task: `formKey` trỏ Biểu mẫu có element binding
  bản ghi như §3.1–3.5; biến id bản ghi đi qua biến quy trình/hồ
  sơ. Không props bản ghi riêng trên user task.
- DMN: giữ thuần — input là biến; muốn quyết định theo dữ liệu bản
  ghi thì bước trước (service task bản ghi đọc/truy vấn, hoặc
  `recordReport` aggregate) cấp biến vào. Không binding DMN →
  bản ghi trực tiếp, tránh quyết định phụ thuộc dữ liệu sống không
  đóng băng trong audit quyết định.
- CMMN plan item mở Biểu mẫu/Trang mẫu như trên; case file item
  không thay thế loại bản ghi.

## 4. Hợp đồng schema/props và validator

### 4.1 Vị trí sở hữu (architect rules)

- Schema Biểu mẫu/Trang mẫu: `frontend/src/formspike/schema.ts` là
  nguồn sự thật phía client; validator server ở `platform/form`
  (`ComponentTypes`, `FormDefinitionValidator`,
  `ComponentContractValidator`). Field mới vào cả hai nơi cùng một
  lát, kèm test differential schema cũ không đổi kết quả.
- **Không tạo cạnh vòng `form ↔ recordstore`.** Validator của
  `form` chỉ kiểm *hình dạng* binding (key đúng grammar, field con
  trong allowlist, biến hợp lệ, regex biên dịch được). Kiểm *tồn
  tại* của `typeKey`/`actionKey`/`reportKey`/`printTemplateKey` và
  trường/cột tham chiếu thuộc bước publish do bề mặt Design/app
  package điều phối (surface được biết xuống platform), hoặc
  runtime fail-closed khi mở màn hình. Lý do: cài template muốn
  publish Biểu mẫu/Trang mẫu (recordstore → form) trong khi
  validator form muốn đọc định nghĩa bản ghi (form → recordstore)
  là vòng; luật tầng cấm vòng, và platform→platform cũng phải
  acyclic. [own-decision theo architect-rules §1–§2]
- Runtime element gọi thẳng API bản ghi hiện có (§1.4) bằng client
  record đã có (`frontend/src/api/record*.ts`), không endpoint
  riêng cho element, không dữ liệu qua page-data resolver trừ khi
  lát B chứng minh cần (khi đó resolver là adapter đọc, vẫn qua
  cổng phân quyền bản ghi).
- Không module mới cho việc này; không tên túi; hợp đồng qua `api`
  phẳng của module sở hữu nếu cần port mới (port BPMN/CMMN ở
  `engineshared.api`, platform cài đặt).

### 4.2 Tương thích

- Schema cũ không có field mới: render/validate như cũ, không
  migrate. `schemaVersion` chỉ tăng khi lát A/B chốt shape cuối;
  template mẫu mang `contractVersion: 1` ở file gói (§7) để
  integrator biết shape đang chờ.
- Prop lạ trên element cũ vẫn theo luật hiện hành của validator;
  riêng trong `recordBinding`/`valueSource`/`events`, key lạ bị
  reject (allowlist) để lỗi gõ không thành cấu hình chết lặng.
- Nhãn song ngữ `{vi, en}` như mọi label hiện có; thuật ngữ:
  Biểu mẫu, Trang mẫu, Hồ sơ, Tổng quan; "loại bản ghi", "hành
  động", "báo cáo", "mẫu in" là nhãn model/element.

### 4.3 Validator publish (đề xuất cho lát A/B) [own-decision]

1. Hình dạng: type element nhận binding phải thuộc bảng §3.1;
   `typeKey`/`actionKey`/`reportKey`/`printTemplateKey` đúng
   grammar key; `mode`/`excelMode`/`selectable` trong enum;
   `pageSize`/`limit` trong trần; biến chọn/đích là identifier và
   không trùng biến binding ghi của input khác.
2. Tham chiếu (bước publish, §4.1): định nghĩa đích tồn tại và đã
   publish trong tenant; cột/trường/`field` tồn tại trong loại;
   `field` của balance là trường movement; `actionKey` thuộc loại
   `typeKey` khai kèm và inputs khớp định nghĩa hành động;
   `reportKey` có `sourceTypeKey` khớp; mẫu in thuộc loại khớp.
3. Regex biên dịch được; validation siết thêm không nới dưới định
   nghĩa trường (§3.4).
4. Thiếu bất kỳ điều nào: publish bị chặn với lỗi nêu element id +
   key thiếu; không publish một phần, không tự bỏ element.

## 5. Phân quyền và audit

- **Element không cấp quyền.** `permissionGroups` hiện có chỉ ẩn
  nút phía client. Mọi đọc/ghi/xuất/tổng hợp/chạy hành động đi qua
  cổng dữ liệu phía server: grant operations + row predicate +
  field access (`HIDDEN` không bao giờ về client, kể cả qua cột
  bảng, chi tiết, Excel, báo cáo, mẫu in, lịch sử), `callerGroups`
  + SoD của hành động, tenant isolation. Ẩn element theo quyền là
  trải nghiệm, không phải kiểm soát. [observed cơ chế, own-decision
  áp cho element]
- Bảng/chi tiết/báo cáo/Excel dùng cùng một cổng: người không có
  `EXPORT` không xuất được dù thấy nút; không có `AGGREGATE` không
  chạy báo cáo; import Excel qua preview/confirm như API hiện có,
  không ghi thẳng từ element.
- Define: sửa/publish model trong Design theo quyền designer/admin
  hiện hành của Design; cài template vẫn chỉ admin tenant, preview
  admin/designer [observed]. Mở model từ element không nới quyền:
  không có quyền sửa thì mở read-only.
- Audit: ghi bản ghi/hành động/biến động để lại change log +
  execution record (idempotency key, actor, inputs đã che trường
  nhạy cảm) như runtime hiện có; lịch sử element chỉ đọc các bản
  ghi đó. Publish định nghĩa (loại/hành động/báo cáo/mẫu in/Biểu
  mẫu/Trang mẫu) version hoá; cài template ghi claim + kết quả
  từng bước + log audit [observed]. Chạy hành động từ BPMN/CMMN
  ghi thêm instance/activity vào execution record (§3.6).
- Trường `sensitive`/`projectable=false` (ví dụ `costPrice`,
  `reason` trong template mẫu) không xuất hiện trong cột mặc định,
  gợi ý picker cột, hay payload element; người thiết kế khai cột
  đó tường minh vẫn bị server cắt theo field access.

## 6. Phần không thể thiết lập bằng field của element

Các phần sau **không** đưa vào field element; chúng là định nghĩa
dùng chung, version hoá, publish độc lập trong Design (§2). Lý do
chung: một định nghĩa phục vụ nhiều element/màn hình/quy trình;
nhúng vào element sẽ nhân bản, lệch version, và biến publish màn
hình thành publish dữ liệu/quyền.

| Phần | Vì sao không phải field element | Nơi define |
|---|---|---|
| Loại bản ghi: trường, kiểu, reference/child/relation, computed/rollup, movement + guard số dư, lifecycle transition + guard, unique/index/searchable, sensitive/projectable | Là hợp đồng dữ liệu dùng chung mọi màn hình/quy trình/API; đổi trường ảnh hưởng dữ liệu đã lưu, cần kiểm tương thích khi publish | Model `recordType` trong Design (editor của `recordmodel`) |
| Hành động khai báo: steps (transition, appendMovement, forEach dòng con…), SoD, callerGroups, inputs | Logic giao dịch nhiều bước, chạy từ element, BPMN/CMMN, API; nhúng vào nút sẽ mỗi nút một bản logic không kiểm soát | Model `recordAction` trong Design |
| Chính sách dữ liệu: grants, row predicate, field override | Là quyền, không phải trình bày; để người thiết kế màn hình tự khai quyền trong element là leo thang đặc quyền | Model `dataAccessPolicy`, chỉ admin; element không mở sửa |
| Báo cáo: source, groupBy, measures, filter | Định nghĩa tổng hợp dùng chung, cần cổng `AGGREGATE` và kiểm trường aggregatable | Model `recordReport` trong Design |
| Mẫu in: titleField, fields, childField/childFields, layout | Layout in dùng chung nhiều nơi gọi; element chỉ chọn mẫu + bản ghi | Model `recordPrint` trong Design |
| Excel: mapping cột nhập, quy tắc preview/confirm, job | Mapping theo loại bản ghi + cổng `EXPORT`/ghi; element chỉ bật mode | Suy từ định nghĩa loại + runtime Excel hiện có |
| Dữ liệu mẫu + thứ tự cài + nhân bản hậu tố | Thuộc gói template, không thuộc màn hình | Gói template (§7); integrator đổi key khi nhân bản |
| Quy trình duyệt nhiều bước, SLA, phân công | Là BPMN/CMMN/SLA, element chỉ là một điểm chạm | Model BPMN/CMMN/SLA trong Design |

Hệ quả chấp nhận: dựng một ứng dụng vẫn cần define các model trên
trong Design trước/kèm theo; element giúp **lắp màn hình** nhanh
(bảng, chi tiết, nút hành động, Excel, báo cáo, in, số dư, lịch
sử) mà không cần code, nhưng không thay thế define dữ liệu/quyền.
Đây là ranh giới có chủ đích, không phải thiếu sót của element.

## 7. Template definition mẫu (lát C đã bổ sung)

Mỗi gói có thêm `definitions.json` — Biểu mẫu/Trang mẫu mẫu dựng
bằng element hiện có + field §3, tham chiếu đúng
types/actions/reports/print-templates của gói:

- `mini-management/definitions.json`: Trang mẫu chứng từ
  (`datatable` document + `excelMode` + nút in + `list` lịch sử +
  `actionButton` duyệt), Trang mẫu danh mục (`datatable`
  catalog_item + `kpi` số dư `onHand` + `chart` báo cáo
  `document_total_by_region`), Biểu mẫu chứng từ (input + regex mã
  chứng từ + `valueSource` tổng tiền + hành động duyệt), Biểu mẫu
  hàng (chi tiết + số dư + hành động nhập tồn với input số lượng).
- `leave-request/definitions.json`: Trang mẫu đơn phép
  (`datatable` leave_request + Excel + in + lịch sử + duyệt),
  Trang mẫu nhân viên (`datatable` employee + `kpi` số dư phép +
  `chart` báo cáo `leave_days_by_unit`), Biểu mẫu đơn phép (regex
  mã đơn, ngày, lý do), Biểu mẫu nhân viên (số dư + cấp phép).

Trạng thái ghi trong file: `"status": "runtime"`,
`"contractVersion": 1` (integrator 2026-12-24, sau khi merge
C `9fec7005` + A `741aaf3b` + B `b6b09304` lên `main` `8e2c3c93`):

- Loader template đọc `definitions.json`, chuyển hợp đồng giàu
  này sang schema element hiện có + field `recordBinding`
  (`view`/`typeKey`/`recordIdVariable`/`actionKey`/`reportKey`/
  `printTemplateKey`) + `valueSource` của lát A
  (`TemplateScreenConverter`), kiểm tham chiếu nội gói
  (loại/hành động/báo cáo/mẫu in phải thuộc gói), rồi publish
  Biểu mẫu/Trang mẫu khi cài gói qua cổng
  `TemplateScreenPublisher` (recordstore.api) do bề mặt Design
  cài đặt — đúng validator form/page, trùng mã khác nội dung
  chặn toàn bộ cài (D6-2), trùng mã đúng nội dung là no-op, nhân
  bản đổi key màn hình + `typeKey`/`actionKey` theo hậu tố.
  Báo cáo/mẫu in không nhân bản theo hành vi cũ của executor nên
  binding báo cáo/in của màn hình nhân bản giữ mã gốc.
- **Field giàu đã mang đủ** (lát A còn lại 2026-12-24):
  `columns`/`searchFields`/`selectionVariable`/`pageSize`/
  `showTotal`/`selectable` của bảng, `fields`/`mode` của chi
  tiết, `limit` của lịch sử, `inputs`/`confirm` của nút hành
  động, `field` của số dư nằm trong `recordBinding`;
  `events`/`excelMode`/`confirm` nằm trên element, `refreshOn`
  giữ trong `valueSource`. `excelMode` trực tiếp trên bảng (nút
  Xuất/Nhập trên thanh công cụ bảng, không còn nút Excel riêng
  trong schema publish). Chọn dòng ghi id vào
  `selectionVariable` nên chi tiết/nút kề bên tự nạp; `events`
  reload element đích; validator publish kiểm hình dạng + reject
  key lạ trong `recordBinding`/`valueSource`/`events` (§4.2).
  `kpi` số dư thành element `record` view `balances`, `chart`
  báo cáo thành `record` view `report`, `actionButton`/
  `work-action` thành `button` view `action` hiện trực tiếp.
- Test `TemplateDefinitionsContractTest` (recordstore) kiểm JSON
  hợp lệ, tham chiếu nội gói đúng (loại/trường/cột/hành động/
  inputs/báo cáo/mẫu in/trường movement), regex biên dịch được,
  nối biến chọn dòng → đích; `TemplateInstallAdversarialTest`
  kiểm publish màn hình khi cài, cài lại no-op, xung đột chặn,
  nhân bản hậu tố.

## 8. Thứ tự lát (đề xuất)

| Lát | Nội dung | Cổng ra |
|---|---|---|
| C (này) | Kế hoạch này + `definitions.json` hai gói + test hợp đồng | Test xanh; cài template không đổi |
| A | Schema/validator/palette/renderer: `recordBinding` cho bảng/chi tiết, `actionKey`+binding cho nút, `valueSource`, `events`, regex kế thừa; picker key + mở model `recordType`/`recordAction` trong Design | Dựng được Trang mẫu/Biểu mẫu chứng từ + đơn phép bằng element; publish chặn tham chiếu hỏng (§4.3) |
| B | `excelMode`, `reportKey`, `printTemplateKey`, số dư, lịch sử; model `recordReport`/`recordPrint` trong Design; BPMN/CMMN `recordActionKey` qua port; DMN cấp biến từ bước bản ghi | Đủ 8 tên tắt §3.1 chạy thật; hành động từ quy trình idempotent |
| Integrator | Loader đọc `definitions.json`, publish definition khi cài template, đổi key theo hậu tố, gỡ/thu hẹp builder riêng, UI Gate chụp màn hình thật | Cài hai gói ra ứng dụng dùng được chỉ bằng element; nghiệm thu §9 |

Thứ tự trong A/B có thể đổi nếu hợp đồng §3–§4 giữ nguyên; đổi hợp
đồng phải sửa tài liệu này + `definitions.json` + test cùng một diff.

## 9. Tiêu chí nghiệm thu

Nghiệm thu bằng người dùng thật trên stack thật, dựng **chỉ bằng
element** (không panel bản ghi riêng, không sửa JSON tay sau khi
cài). Mỗi mục ghi đạt/không đạt kèm bằng chứng (ảnh màn hình hoặc
kết quả API), không suy từ việc code đã merge.

### 9.1 ERP mini (`mini-management`)

1. Cài gói (admin) → loại `partner/catalog_item/document_line/document`,
   hành động `approve_document/receive_stock`, báo cáo, mẫu in,
   grants, dữ liệu mẫu có mặt; cài lần hai idempotent; nhân bản hậu
   tố `_x` ra bộ key riêng kể cả definition Trang mẫu/Biểu mẫu.
2. Trang mẫu chứng từ: bảng hiện chứng từ mẫu, tìm theo mã/vùng,
   chọn dòng → chi tiết + lịch sử đổi theo; tổng tiền bằng tổng
   dòng (rollup), sửa dòng thì tổng cập nhật sau `onRecordSaved`/
   reload.
3. Duyệt chứng từ bằng nút element: manager không phải người tạo
   duyệt được, tồn từng hàng giảm đúng số lượng dòng, trạng thái
   `APPROVED`, lịch sử có bước duyệt + biến động; người tạo tự
   duyệt bị SoD chặn; duyệt khi tồn không đủ bị guard chặn, không
   trừ một phần.
4. Nhập tồn bằng hành động có input số lượng: số dư `onHand` tăng
   đúng, `kpi` số dư cập nhật; input âm/thiếu bị validation chặn
   trước khi gọi server.
5. Phân quyền: sales chỉ thấy vùng của mình (row predicate), không
   thấy `costPrice` ở bảng/chi tiết/Excel/báo cáo/in; accountant
   xuất Excel + xem báo cáo tổng theo vùng được, sales không xuất
   được dù nút hiện; manager không sửa được chứng từ đã duyệt qua
   element.
6. Excel: xuất đúng cột được phép, nhập preview báo lỗi dòng hỏng
   và không ghi, confirm ghi đúng và có lịch sử; in chứng từ ra
   đúng mẫu `document_print` gồm dòng con.
7. Regex mã chứng từ `^CT-[0-9]+$` chặn mã sai ở Biểu mẫu và server
   vẫn chặn khi gọi API thẳng.

### 9.2 Duyệt phép (`leave-request`)

1. Cài gói → `employee/leave_request`, `approve_leave/
   grant_leave_balance`, báo cáo theo đơn vị, mẫu in, grants, mẫu.
2. Trang mẫu đơn phép: staff chỉ thấy đơn của mình, manager thấy
   đơn cùng đơn vị, HR thấy tất cả; `reason` ẩn với manager/HR
   theo grant, hiện với chính staff.
3. Cấp phép (HR) tăng số dư; duyệt đơn (manager, không phải người
   tạo) trừ đúng số ngày, số dư không âm được — đơn vượt số dư bị
   chặn nguyên giao dịch; từ chối/huỷ theo transition, lịch sử đủ.
4. Báo cáo ngày phép theo đơn vị khớp dữ liệu sau duyệt; Excel chỉ
   HR xuất được; in đơn đúng mẫu `leave_request_print`, không lộ
   `reason` cho người in không có quyền trường đó.
5. Biểu mẫu đơn phép: regex mã đơn, ngày kết thúc trước ngày bắt
   đầu bị chặn, số ngày ≤ 0 bị guard duyệt chặn.

### 9.3 Cổng chung

- Publish Biểu mẫu/Trang mẫu tham chiếu key/trường không tồn tại
  bị chặn nêu rõ element; schema cũ (không binding) render và
  submit như trước (differential).
- Mở model loại bản ghi/hành động/báo cáo/mẫu in từ element vào
  đúng model trong Design; người không quyền sửa mở read-only.
- UI Gate: chụp Trang mẫu/Biểu mẫu hai gói ở trạng thái có dữ
  liệu, một dòng, rỗng, lỗi quyền; icon/nút đúng nghĩa, không chữ
  thừa, không lộ key/UUID/mã lỗi thô.
- Không builder riêng nào là đường define bắt buộc cho hai ứng
  dụng mẫu; phần §6 define trong Design và được ghi rõ trong hướng
  dẫn cài đặt.

## 10. Quyết định mở

1. Tên model type cuối (`recordType`…) và nhóm tạo trong Design —
   chốt cùng lát A, sửa §2 nếu đổi.
2. Kiểm tham chiếu khi publish đặt ở Design surface hay app
   package integrator — miễn không tạo cạnh vòng §4.1.
3. `recordHistory` bằng `list` có đủ giàu không, hay cần element
   mới theo cổng §3.1 — quyết bằng ảnh UI Gate ở lát B.
4. Danh tính chạy hành động từ BPMN/CMMN (hệ thống hay người khởi
   tạo quy trình) và cách ghi audit — chốt trước khi nối §3.6.
