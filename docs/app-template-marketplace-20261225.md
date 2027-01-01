# Marketplace / application template package — 2026-12-25

Trạng thái: thi công trên branch `app-template-marketplace-20261225` từ main
`aff10cad`. Không merge main trong lát này.

## Tham khảo trước khi tự tạo (adopt / build / license)

| Nguồn | Mẫu rút ra | Quyết định |
|---|---|---|
| Helm chart/release/revision (Apache-2.0) | Gói khai báo + dependency + revision history + rollback về revision trước; trạng thái cài lưu phía server | Adopt mẫu khái niệm (manifest/dependsOn/revision/rollback), không dùng code Helm: gói ở đây là định nghĩa nghiệp vụ trong tenant, không phải manifest Kubernetes |
| Odoo module manifest + XML ID + `noupdate` (LGPL-3.0, chỉ tham khảo hành vi) | `depends` trong manifest, định danh ổn định để cài lại idempotent, bản ghi khách đã sửa không bị ghi đè khi nâng cấp | Adopt mẫu: định danh ổn định theo (kind,key) + sổ hash nội dung đã cài; khác Odoo ở chỗ nâng cấp vẫn đến được với hạng mục chưa bị sửa, hạng mục đã sửa thì chặn và giữ nguyên thay vì đóng băng vĩnh viễn |
| App-package hiện có của dự án | Deploy model theo thứ tự phụ thuộc, snapshot/rollback, compensation | Adopt làm cơ chế deploy model của gói (snapshot/deploy qua module sở hữu), bổ sung `report` còn thiếu |
| Record-template hiện có | Preview diff, conflict không ghi đè, cloneSuffix, claim chống đua, grant/surface-access/sample idempotent | Adopt làm nền; lớp marketplace chỉ thêm manifest v2 + app/persona/model + dependency/upgrade/rollback |
| Ant Design / ProComponents (MIT) | Catalog card, drawer preview, table diff | Adopt qua component/token hiện có, không thêm thư viện UI |

Phần tự tạo (không có giải pháp sẵn khớp kiến trúc): manifest v2
(`kind/dependsOn/app.json/personas.json/models.json`), sổ hash hạng mục
(`record_template_item`) để phân biệt "chưa sửa, nâng cấp được" với "đã
tuỳ biến, giữ nguyên", placeholder Page resolve theo persona/group ở
runtime Workspace App, valueSource `system`/`custom` trên field của Page.

## Hợp đồng gói

- `template.json`: thêm `kind` (`application`|`record`, mặc định
  `record`), `dependsOn: [{templateKey, minVersion}]`.
- `app.json`: chỉ menu/menu con; lá menu trỏ `pageKey` (Trang mẫu chi
  tiết) hoặc `placeholderKey`. Không target loại khác trong gói ứng dụng.
  `placeholders[]`: binding theo persona/group -> pageKey + fallback.
  `access`: mode + groups/personas được vào ứng dụng (fail-closed).
- `personas.json`: persona mẫu (key, nhãn VI/EN, groups, roles). Persona
  là binding đặt tên trên group/role có sẵn, không tạo tài khoản.
- `models.json`: model đóng gói theo `modelType` (bpmn/cmmn/dmn/report/
  dashboardComponent/dataDictionary/dataObject/masterData/service/sla/
  notification/query/action), deploy qua snapshot/deploy của module sở
  hữu theo thứ tự phụ thuộc app-package. Cấm secret/credential trong gói;
  service chỉ khai `secretRef` dạng tham chiếu, mặc định không credential.
- Page field nguồn dữ liệu: `valueSource.kind=system` (người dùng/Hồ
  sơ/Việc/đơn vị hiện tại) hoặc `custom` (loại bản ghi/data object/
  dictionary/master data/service) khai ngay trên field trong Page
  designer; không có trang Nguồn dữ liệu riêng.

## Cài / nâng cấp / rollback

- Dependency cài trước theo thứ tự topo; vòng phụ thuộc hoặc gói thiếu
  là chặn fail-closed ở preview. Không tự cài ngầm ngoài preview: preview
  liệt kê dependency sẽ cài.
- Mỗi hạng mục model/app/persona/màn hình ghi hash nội dung đã cài vào
  `record_template_item` kèm nội dung revision trước. Nâng cấp: hạng mục
  hiện tại trùng hash đã cài -> `UPGRADE`; trùng nội dung mới ->
  `ALREADY_INSTALLED`; khác cả hai (đã tuỳ biến) -> `CONFLICT`, giữ
  nguyên, chặn nâng cấp toàn gói trước khi ghi.
- Rollback: publish lại nội dung revision trước của model/app/persona/
  màn hình từ sổ hạng mục; không xoá dữ liệu nghiệp vụ, không hạ cấp
  loại bản ghi/hành động (định nghĩa dữ liệu chỉ tiến, ghi rõ ở preview).
- `cloneSuffix` đổi tên nhất quán type/action/screen/model/app/persona/
  placeholder/menu target; dependency không nhân bản theo (dùng chung bản
  đã cài), preview nêu rõ.
- Quyền: catalog cho actor đã xác thực; preview admin/designer; cài/
  nâng cấp/rollback chỉ admin tenant; mọi lần cài ghi audit log + lịch sử
  cài. Ẩn menu không thay authorization: app/page access + grant +
  row predicate + report ACL cùng cài, server chặn deep-link.

## Giới hạn đã biết

- Loại bản ghi/hành động/grant/report tổng hợp/mẫu in giữ luật cũ:
  trùng mã khác nội dung là conflict, chưa nâng cấp tại chỗ (cần diff
  migration dữ liệu riêng). Gói ứng dụng mẫu không sửa ERP đã cài.
- Persona chưa có registry riêng ở main (branch persona chưa merge):
  persona của gói lưu cùng cấu hình ứng dụng và resolve theo group;
  test-as-user đầy đủ chờ branch persona.
- Placeholder branch chưa merge: placeholder ở đây là hợp đồng gói +
  resolve runtime tối thiểu trong Workspace App, chưa phải designer
  placeholder đầy đủ.

## Chi tiết hợp đồng đã chốt khi thi công

- Menu node dùng `id` + `type` (`menu`/`submenu`/`item`), sâu tối đa 3;
  item đúng một `pageKey` hoặc `placeholderKey`; cấm
  `targetKind/targetKey/path` trong gói. Node của gói khi hợp nhất vào
  cấu hình ứng dụng mang id tiền tố `tpl-`; node người dùng tự thêm giữ
  nguyên khi nâng cấp.
- Hash nội dung canonical (`TemplateContentHash`): sort key, bỏ field
  volatile (version/tenantId/thời gian/status/contentHash...) và field
  null tường minh, chuẩn hoá số. Installer, sổ hạng mục và các adapter
  dùng chung một hash để phân biệt chưa sửa/đã tuỳ biến.
- Model service/dataDictionary/dataObject/masterData mang `tenantId`
  trong thân definition: deploy snapshot đóng dấu tenant đích
  (`withTenant`), tránh rơi vào tenant mặc định.
- Clone đổi cả id process/case/decision trong chuỗi XML
  BPMN/CMMN/DMN, không chỉ mã JSON.
- Flyway `V68` (bảng `record_template_item`, `layout_json` mở
  2000 -> 100000, status `ROLLED_BACK`) trùng số với các branch chưa
  merge khác cùng ngày: integrator phải renumber khi merge.
- Architecture baseline cập nhật exact (design->report=2,
  design->recordstore=6, workspaceapp->recordstore=8,
  crossModuleImports=1206, moduleEdges=211): cần architect review khi
  merge, không nới buffer.
- Sửa kèm hai lỗi có sẵn trên PostgreSQL: sentinel `"\u0000no-user"`
  trong RBAC guard làm abort transaction (đổi `system:no-user`), và
  claim cài kẹt `IN_PROGRESS` khi executor ném exception (đóng claim
  `PARTIAL` kèm bước `FAILED`).

## Bằng chứng kiểm chứng (2026-12-25, PostgreSQL 17 riêng)

- Tenant tươi `fresh-mkt15`: cài `sales-receivables` (kèm dependency
  `erp`) `INSTALLED` 168 bước (162 CREATED, 6 MERGED); cài lại
  `ALREADY_INSTALLED` 168 bước (164 ALREADY, 4 persona MERGED).
- Persona: sales/accountant/treasurer/manager thấy placeholder chi
  tiết tương ứng, deep-link `ar-detail` 200; người ngoài group: không
  thấy ứng dụng, deep-link 403 fail-closed.
- Tuỳ biến SLA sau cài rồi cài lại: `BLOCKED`, 1 CONFLICT, nội dung
  tuỳ biến giữ nguyên.
- Clone `_b` trên tenant tươi `fresh-mkt17`: `INSTALLED` 166 bước,
  ứng dụng `salesReceivablesApp_b` riêng; rollback khi chưa có revision
  trước trả SKIPPED rõ ràng, không lỗi.
- Viewer gọi install: 403. Catalog/preview/app theo persona/Grid phân
  bổ chụp Chromium 1440x900, pageerror = 0.
- Test: MarketplaceTemplateTest 6/6, record-template regression 31/31,
  WorkspaceApp 26/26, ArchitectureRatchet 3/3 + DependencyGraph 6/6,
  frontend templateLogic + recordBinding 20/20, tsc sạch, vite build
  thành công. Chưa chạy full suite.

## Giới hạn còn lại

- Application designer hiện có chưa bị sửa trong lát này: luật
  menu-only enforce ở package loader + runtime, designer vẫn sửa được
  shell theo hợp đồng cũ (placeholder/persona/hash được giữ khi lưu).
- valueSource `custom` runtime mới resolve `recordType`; dataObject/
  dataDictionary/masterData/service khai được trên field và validate
  được, chưa resolve giá trị runtime.
- Chuỗi marketplace UI nằm trong `templateLogic.ts` (VI/EN đủ hai
  ngôn ngữ) theo pattern cũ, chưa đưa vào `i18n/messages.ts`.
- Nâng cấp version thật (gói v2) chứng minh bằng unit test
  upgrade/rollback với fake publisher; chưa có gói v2 thật trên
  catalog để test nâng cấp end-to-end trên tenant.

## UI Gate / Senior QA fix — 2026-12-25 (branch marketplace-uigate-20261225)

Nền `main 37f51cee`. Adopt-vs-build: giữ Ant Design/component-token
hiện có của dự án (`Btn/Chip/TextField/SelectField/CheckboxField`,
MIT qua stack hiện tại), học pattern catalog card + detail của
VS Code Marketplace/Atlassian/Odoo Apps (chỉ pattern, không sao chép
code/asset); không adopt Backstage (Apache-2.0 nhưng framework portal
riêng, bundle/vận hành không tương xứng một màn catalog) và không
thêm thư viện virtualization/search khi catalog còn nhỏ. Phần tự tạo
là nghiệp vụ gói: trạng thái cài, preflight, preview token, rollback,
audit, persona policy.

- Catalog card grid + detail: toolbar tìm (bỏ dấu, phạm vi rõ) +
  lọc loại/trạng thái + sắp xếp + tổng số + xoá lọc; card chỉ tên,
  mô tả ngắn, version, loại/lĩnh vực, trạng thái, phụ thuộc thiếu,
  2 số liệu, CTA theo trạng thái; metadata đếm, phụ thuộc, vai trò,
  lịch sử cài thật ở detail. Empty/no-result/loading/error/
  no-permission/readonly tách riêng, VI/EN, keyboard/focus/aria.
- Preview gắn đúng gói + version + tuỳ chọn ở FE và preview token
  SHA-256 phía server (diff + trạng thái đã cài): đổi gói/checkbox
  hoặc trạng thái đổi giữa preview và install là chặn, xem trước lại.
- Dependency chưa thoả chặn cả khi tắt cài kèm; minVersion bắc cầu
  lấy max mọi cạnh; hạ cấp version chặn; rollback chỉ khi sổ hạng
  mục có revision trước, xác nhận phạm vi, version đích ghi đúng
  trạng thái đang chạy; bản sao không giả danh bản chính.
- Quyền theo permission RBAC `marketplace:template:view|preview|
  install` (role hệ thống template-admin/designer/viewer map group
  cũ cho tenant đã seed; deny tường minh thắng cầu nối legacy).
  Preview/install/rollback/deny ghi audit hash-chain dùng chung.
- Claim theo (tenant, gói, hậu tố) thay vì theo version (Flyway
  V80 — integrator renumber nếu trùng branch khác); `finish=false`
  trả PARTIAL không báo thành công; sổ hạng mục ghi một câu upsert
  atomic, previous chỉ đổi khi hash đổi.

## Vòng sửa 2 (UI Gate retest 7,1 + Senior QA retest, 2026-12-25)

- CTA card một hàm duy nhất theo trạng thái/quyền mọi locale: đã cài
  bản mới nhất chỉ "Mở ứng dụng" (gói không vỏ ứng dụng thì không CTA
  giả), chưa cài/có bản mới là "Xem trước để cài/nâng cấp" vào đúng
  bước xem trước; bỏ nút Chi tiết trùng đường vào; footer card cố
  định "N màn hình · M loại bản ghi" mọi trạng thái/locale; icon chữ
  cái đầu theo gói; taxonomy suy từ workspace/app của gói (11 Ứng
  dụng / 2 Dữ liệu); thứ tự đề xuất ổn định theo khoá gói.
- Preview hiện nhãn VI/EN từ định nghĩa trong gói (không mã thô),
  nhóm theo loại + tóm tắt số hạng mục theo hành động, không chip
  Tạo mới lặp, header gói sticky, cảnh báo server là mã ổn định được
  UI dịch VI/EN, detail dịch theo mẫu đã biết (mẫu lạ ẩn ở EN).
  No-result một khung empty toàn vùng nêu từ khoá, một nút xoá lọc.
- RBAC/audit fail-closed đường lỗi: decide lỗi không rơi xuống
  legacy; audit không ghi được thì preview/cài/hoàn tác chặn trước
  effect, audit chốt lỗi hạ kết quả xuống PARTIAL; IN_PROGRESS có
  audit (outcome chuẩn hoá FAILURE/ALLOW, trạng thái gốc ở detail).
  Group literal `designer` không canonical nên không cấp quyền;
  designer thật là `access-modeling-write`. Tab Mẫu sẵn ẩn khi thiếu
  `templateView`; cổng bề mặt map endpoint record-templates sang
  permission marketplace tương ứng.
- Rollback có xem trước diff (`POST /{key}/rollback/preview`),
  preflight toàn bộ hạng mục trước khi ghi (conflict ⇒ BLOCKED,
  không đổi hạng mục nào; publish lỗi giữa chừng ⇒ PARTIAL), version
  đích là min previousVersion khi lệch revision, roll-forward bị
  chặn/ẩn (lên bản mới dùng nâng cấp), hoàn tác chỉ bản chính.
- Claim: reclaim xoá steps cũ; đã kiểm chứng PostgreSQL thật đua
  hai lần cài (một INSTALLED, một IN_PROGRESS), claim tươi chặn,
  claim stale được tiếp quản, Flyway V80 success trên DB sạch.
