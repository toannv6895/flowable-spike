# Hợp nhất Page với Form engine — trạng thái

Ngày: 17/12/2026. Branch `dev` (sau Workspace App mounting `8e774e0`).
Page dùng chung schema/cây component/editor/renderer với Form; khác ở
model type `page`, palette page, ngữ cảnh runtime `$temp` +
`$currentUser` + `$route`, mount qua Workspace App. Editor block 8 loại
cũ không còn là đường chính (PageBuilder.tsx còn trong cây nhưng không
được mở từ Design/Work nữa).

## Done

- **Schema hợp nhất**: page definition lưu cây component cùng format Form
  + `modelType:"page"`, `schemaVersion:2`, `outcomes:[]`. Converter
  backend (`PageDefinitionConverter`) + frontend (`pageUnify.ts`):
  page cũ blocks đọc được (filterBar → text input `keyword`, detail →
  `scopeDetail`, text → label, datatable/kpi/chart/list giữ type +
  `pageDatasource`, cột `field` → `name`), deploy ghi format hợp nhất,
  version cũ đọc qua converter không mất dữ liệu. Seed + Workspace App
  seed chạy nguyên.
- **Palette Form 59 / Page 61 component** (chốt lại 2026-12-21,
  finding form-page-qa-ui-4): Form 59 + page-only datatable/kpi/
  scopeDetail − userEventListenerButton = Page 61. Số 58/60 cũ là
  trước khi `work-action` vào palette; component work-action
  [observed], đặt ở cả hai palette là [own-decision]. Page thiếu
  User Event Listener Button so với form [observed-demo].
  Component Enterprise chưa có tương đương trực tiếp: Abbyy/AI Agent
  (proprietary, ngoài scope), HTML display dùng label/richText thay thế,
  chart ngữ nghĩa báo cáo instance chưa có (chart datasource tùy ý).
- **Editor**: mở page model trong Design dùng FormBuilder (palette/canvas
  lưới 12 cột/tree/settings/undo-redo/JSON/preview/device/zoom),
  validate/deploy qua `/api/pages`, Settings ẩn Outcomes, property panel
  có editor page datasource + parameters JSON + cột + aggregate.
  Form/Page chọn lúc tạo, không chuyển type. Ctrl+K thêm component cho
  cả page.
- **Runtime Work**: render bằng AntdFormView trong Workspace App route;
  input ghi `$temp.*` (state page, không lưu server), biểu thức
  `{{...}}`/`$temp`/`$currentUser`/`$route` resolve trong
  label/text/href/visibleWhen/enabledWhen/datasource parameters;
  container panel/tabs/accordion/wizard/modal, subform lặp,
  input/selection/person/group, output/link/image/alert hoạt động.
  Sửa bug cũ: FieldControl không forward value/onChange của Form.Item
  nên `onValuesChange` không bắn (ảnh hưởng cả Form payload/visibleWhen).
- **Datasource + binding động**: datatable/select/list nhận parameters
  bind `$temp`/`$currentUser`/`$route`, đổi filter reload (debounce
  300ms); backend nhận `p_<field>=<value>` làm equality filter thuần,
  kiểm tra charset/độ dài, không eval/không nối query; giữ
  pagination/sort/multi-sort/export CSV/polling; row link `#/...` điều
  hướng nội bộ.
- **Action trên page**: actionButton/createInstanceButton (kèm
  `navigationUrl` + `$response.id`)/serviceButton/expressionButton/
  button/link chạy trong ngữ cảnh page; tạo case từ dashboard seed đã
  chứng minh ở browser. serviceButton gọi service thật vẫn BLOCKED
  sandbox (backend → stub), cần máy Olivia.
- **Backend validator dùng chung**: đệ quy container/tabs/steps/sections,
  chặn `userEventListenerButton` trên page, span/offset, datasource,
  binding syntax `{{path}}` an toàn; tenant/permission Workspace App giữ
  nguyên (viewer không cần `access-forms`, không quyền 403, khác tenant
  404); app package include page format mới, đọc format cũ qua converter.
- **KPI/chart aggregate phía server**: `GET /data?aggregate=true` tính
  count/sum/avg + chart points trên toàn bộ rows đã lọc, bỏ giới hạn
  200 rows client cho KPI/chart/list hợp nhất.
- **Seed dashboard hợp nhất**: filter radio + text ghi `$temp`, KPI ×3,
  nút tạo case, subform lặp, tabs SLA (chart + datatable bind
  `slaType`) / Task (datatable).

## Partial / not done

- Datatable depth đã làm 17/12 (xem `archive/datatable-depth-status.md`):
  column config/favorite theo user, cell types + custom template,
  group-by, expandable, conditional formatting, selectable,
  infinite-scroll. Còn thiếu: inline edit/CRUD trong bảng, cell HTML
  thô kiểu Enterprise.
- Chart chưa đúng ngữ nghĩa Enterprise (báo cáo instance theo
  thời gian/định nghĩa); chart hiện tại là datasource tùy ý [own].
- Detail/scope: `scopeDetail` hiện biến case/process khi có `scopeId`
  trong `$temp`; chưa có điều hướng click dòng → detail page kèm scope,
  scope form chưa nhúng.
- Outcome/dialog metadata của page: không giữ (outcomes luôn rỗng,
  không nút submit) [own-decision để tránh hiểu lầm].
- Theme Workspace App vẫn chỉ lưu cấu hình; publish riêng chưa có
  (xem workspace-app-status.md).
- Engage/mobile page chưa quan sát được, không tuyên bố parity.

## Kiểm chứng

- Backend `PageFormUnifyTest` 3/3 (converter legacy → unified, validator
  chặn userEvent + binding xấu, container/subform deploy, aggregate
  server, seed unified). Full `mvn test`: **377 run / 0 fail / 6 skipped**.
- Frontend `pageUnify.test.ts` 5/5 (palette 61/59 (số cũ 60/58), expression, condition
  `$temp`, converter, normalize 2 format). Full vitest **261/261**,
  `tsc --noEmit` sạch, `npm run build` OK.
- Browser Chromium thật (backend + frontend preview, identity seed
  olivia): **12/12 PASS, pageerror 0** — Work dashboard hợp nhất,
  `$currentUser` resolve, filter radio/keyword reload datatable, tạo
  case từ page, Design page editor palette page, thêm container.
  Screenshot `docs/evidence-page-form-unify/01..06*.png` +
  `bao-cao-test-browser.md` (PNG local, snapshot push không mang binary).
  Stack đã tắt, port 8080/5173 sạch.

## Cập nhật 2026-12-17 tối — chart instance-report + click dòng detail

- Chart báo cáo instance: datasource cases/processes/tasks aggregate
  server-side theo chiều status/definitionKey/assignee/startedBy/
  startDay/startMonth/createDay/createMonth/dueDay/name (bucket thời
  gian suy từ timestamp ISO phía server, nhóm trống hiện "—", chiều
  thời gian xếp tăng dần, chiều phân loại xếp theo count giảm dần).
  Editor Datasource có select "Nhóm theo" + label/value field tùy ý
  (value trống = đếm). Row instance/task bổ sung status,
  definitionKey, businessKey, startedBy (case/process) và id/status/
  definitionKey/caseInstanceId (task). Seed dashboard thêm chart
  "Case theo định nghĩa" + "Task theo ngày tạo" (seed sync theo
  seedHash/seedManaged: bản seed cũ trên DB đã có được nâng version khi
  seed trong code đổi, bản user đã sửa không bị ghi đè; bản legacy chưa
  có hash được adopt một lần thành version mới, bản cũ còn trong
  history).
  Provenance: Enterprise chart báo cáo instance theo thời gian/định
  nghĩa là [observed-demo] trong báo cáo so sánh; bộ chiều cụ thể ở
  đây là [own] mở rộng trên cùng ngữ nghĩa, chưa đối chiếu từng
  option với Enterprise.
- Click dòng mở detail: datatable cấu hình `rowClickScopeType`
  (case/process/task) + `rowClickIdField` trong editor; click dòng
  (trừ nút/checkbox/link) mở Drawer hiển thị field dòng + biến scope
  thật qua `/api/forms/{case,process}-instances/{id}` hoặc
  `/api/forms/tasks/{id}` (tenant khác 404, thiếu access-forms 403 —
  hiện thông báo thân thiện, không lộ dữ liệu; dòng thiếu id báo rõ).
  Seed: bảng Task dashboard + bảng case Demo validation bật sẵn.
  Partial: scope form chưa nhúng dạng form sửa được trong drawer
  (chỉ xem biến), chưa điều hướng sang detail page riêng.
- Kiểm chứng: backend targeted ChartInstanceReportTest +
  DatatableDepthTest 5/5, vitest 312/312, build OK, browser Chromium
  9/9 PASS pageerror 0, canvas overflow matrix PASS; evidence
  `docs/evidence-chart-rowclick/`. Stack đã tắt, port sạch.
  Chưa redeploy AWS trong batch này.
