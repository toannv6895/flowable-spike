# Index module — điểm vào duy nhất để tra cứu

44 module Maven (`modules/{kernel,core,platform,surface}/<module>`, một module
một artifact `spike-<module>`, package phẳng `com.example.spike.<module>`)
cộng `app/` assembly ngoài 44. Root `pom.xml` liệt kê trực tiếp cả 44 entry,
43 module Maven (`modules/{kernel,core,platform,surface}/<module>`, một module
cộng `app/` assembly ngoài 43. Root `pom.xml` liệt kê trực tiếp cả 43 entry,
không pom trung gian ở `modules/` hay folder tầng. Import root pom vào IDE là
đủ. File này là index: tìm module theo trách nhiệm ở bảng dưới, xem phụ thuộc
ở [sơ đồ sinh tự động](#sơ-đồ-phụ-thuộc-sinh-từ-maven-graph) cuối file.

**Nhóm trách nhiệm chỉ để tìm module.** Nhóm không phải ranh giới phụ thuộc,
không phải ownership, không tạo quyền import. Quyền phụ thuộc do tầng + cạnh
khai trong pom quyết định:

| Tầng | Được phụ thuộc |
|---|---|
| kernel | không module nội bộ nào (framework allowlist: spring-context, jackson-databind) |
| core | kernel, core |
| platform | kernel, core, platform |
| surface | kernel, core, platform; surface→surface chỉ allowlist 8 cạnh trong thiết kế bước 8 §3 |
| app | cả 44 module; không module nào phụ thuộc app |
| app | cả 43 module; không module nào phụ thuộc app |

Giới hạn ghi thẳng: platform→platform không bị tầng hạn chế — Maven ép DAG và
cạnh đã khai ở biên kernel/core/surface; ranh giới trong 28 platform vẫn dựa
ratchet/api-door, đừng tưởng Maven đã ép xong. `web`/`secrets` là sink
platform; nhóm của `security` không biến nó thành tầng con.

## Lệnh thường dùng

```bash
# Build/test một module (kèm dependency nội bộ của nó)
mvn -pl modules/platform/form -am test

# Kiểm index này còn khớp root pom/đĩa/Maven graph/Dockerfile không
tools/arch/check-index --check
# Sinh lại sơ đồ phụ thuộc sau khi đổi dependency trong pom
tools/arch/check-index --write

# arch-gate: cổng chống drift local/EC2, bắt buộc khi đóng mỗi đợt việc
mvn -pl app -am verify -Dtest=ArchitectureRatchetTest,DependencyGraphTest
tools/arch/check-index --check
```

## Kernel và core

| Module | Tầng | Nhóm | Trách nhiệm | Không chịu / dễ nhầm với | Package | Đường dẫn |
|---|---|---|---|---|---|---|
| `kernel` | kernel | Nền dùng chung | Vocabulary dùng chung tối thiểu: tenant/user context, `ApiException`, hằng số header, paging contract | Policy/trạng thái nghiệp vụ; gate access-forms ở `web.api`, không ở kernel | `com.example.spike.kernel` | [`modules/kernel/kernel/`](kernel/kernel/) |
| `bpmn` | core | Engine chuẩn | Validate/compile/deploy và runtime BPMN trên Flowable: graph, XML, reference, timer rules | CMMN (`cmmn`), DMN (`dmn`), bề mặt authoring (`design`) | `com.example.spike.bpmn` | [`modules/core/bpmn/`](core/bpmn/) |
| `cmmn` | core | Engine chuẩn | Validate/compile/deploy và runtime CMMN case: sentry, case file, role, event listener | BPMN (`bpmn`), work inbox (`work`) | `com.example.spike.cmmn` | [`modules/core/cmmn/`](core/cmmn/) |
| `dmn` | core | Engine chuẩn | Validate/compile/deploy/evaluate DMN decision table và DRD | Decision service model/evaluation bề mặt (`decisionservice`) | `com.example.spike.dmn` | [`modules/core/dmn/`](core/dmn/) |
| `engineshared` | core | Engine chuẩn | Hạ tầng engine dùng chung: definition read/write, compiler task/model-type, expression, vocabulary `sr:reference`, port cho platform | Logic riêng BPMN/CMMN/DMN; năng lực platform; persistence ở đây là nợ có tên | `com.example.spike.engineshared` | [`modules/core/engineshared/`](core/engineshared/) |

## Platform — Danh tính, bảo mật & kiểm toán (5)

| Module | Tầng | Nhóm | Trách nhiệm | Không chịu / dễ nhầm với | Package | Đường dẫn |
|---|---|---|---|---|---|---|
| `identity` | platform | Danh tính, bảo mật & kiểm toán | Login/IdP (OIDC, SAML, SCIM), directory sync, session, app access, step-up, user availability | Org unit/position/delegate (`org`); ABAC policy (`security`) | `com.example.spike.identity` | [`modules/platform/identity/`](platform/identity/) |
| `org` | platform | Danh tính, bảo mật & kiểm toán | Overlay tổ chức nghiệp vụ: org unit, position, user profile, delegate rule, routing theo availability | Login/IdP/directory sync (`identity` sở hữu) | `com.example.spike.org` | [`modules/platform/org/`](platform/org/) |
| `security` | platform | Danh tính, bảo mật & kiểm toán | ABAC evaluator/resource, management access, model content guard, security policy, RBAC nền (permission registry, role version hoá, gán user/group, shadow differential) | Login/session (`identity`); lưu secret (`secrets`) | `com.example.spike.security` | [`modules/platform/security/`](platform/security/) |
| `secrets` | platform | Danh tính, bảo mật & kiểm toán | Resolve `secret://` reference qua vault lookup và HTTP transport có gắn secret; tenant secret store, bound-secret resolution và OAuth2 client registry theo tenant (chỉ giữ reference) và thu hồi token đã mint khi disable/rotate (denylist + RFC 7009) | Access policy (`security`); cấu hình IdP (`identity`) | `com.example.spike.secrets` | [`modules/platform/secrets/`](platform/secrets/) |
| `audit` | platform | Danh tính, bảo mật & kiểm toán | Ghi/đọc/tìm audit trail hợp nhất: outbox, mirror, index projection, app-log capture | Lịch sử nghiệp vụ/housekeeping (`history`); bề mặt HTTP vận hành audit (`hub`) | `com.example.spike.audit` | [`modules/platform/audit/`](platform/audit/) |

## Platform — Dữ liệu, nội dung & truy vấn (11)

| Module | Tầng | Nhóm | Trách nhiệm | Không chịu / dễ nhầm với | Package | Đường dẫn |
|---|---|---|---|---|---|---|
| `content` † | platform | Dữ liệu, nội dung & truy vấn | Content/document store: folder, version chain, document definition, template, rendition, file capability | Form/page authoring (`form`, `page`); work inbox (`work`) | `com.example.spike.content` | [`modules/platform/content/`](platform/content/) |
| `datadictionary` | platform | Dữ liệu, nội dung & truy vấn | Type system versioned của data dictionary và validate giá trị theo type | Data object instance (`dataobject`); master data collection (`masterdata`) | `com.example.spike.datadictionary` | [`modules/platform/datadictionary/`](platform/datadictionary/) |
| `dataobject` | platform | Dữ liệu, nội dung & truy vấn | Data object definition/instance, reference link và task engine BPMN/CMMN | Type system (`datadictionary`); dữ liệu tham chiếu (`masterdata`) | `com.example.spike.dataobject` | [`modules/platform/dataobject/`](platform/dataobject/) |
| `masterdata` | platform | Dữ liệu, nội dung & truy vấn | Master data collection/item phục vụ lookup, import, sort/favorite | Data object instance nghiệp vụ (`dataobject`) | `com.example.spike.masterdata` | [`modules/platform/masterdata/`](platform/masterdata/) |
| `history` | platform | Dữ liệu, nội dung & truy vấn | Lịch sử nghiệp vụ: engine history level, decision audit record, domain event trend, housekeeping/redaction | Audit trail hợp nhất và index (`audit`); bề mặt vận hành (`hub`) | `com.example.spike.history` | [`modules/platform/history/`](platform/history/) |
| `search` † | platform | Dữ liệu, nội dung & truy vấn | Search index/item/visibility, rebuild index và report trên dữ liệu đã index | Query definition/execution (`query`); audit search backend (`audit`) | `com.example.spike.search` | [`modules/platform/search/`](platform/search/) |
| `query` | platform | Dữ liệu, nội dung & truy vấn | Query definition, execution và aggregation trên dữ liệu runtime theo định nghĩa đã lưu | Full-text search index/report (`search`) | `com.example.spike.query` | [`modules/platform/query/`](platform/query/) |
| `expression` | platform | Dữ liệu, nội dung & truy vấn | AST, parser, type-checker và evaluator biểu thức có kiểu phía server; đặc tả ngữ nghĩa và corpus chung là hợp đồng với browser. | Lưu trữ và schema bản ghi cụ thể (recordmodel/recordstore); dịch biểu thức xuống SQL ngoài tập con đã chứng minh. | `com.example.spike.expression` | [`modules/platform/expression/`](platform/expression/) |
| `recordmodel` | platform | Dữ liệu, nội dung & truy vấn | Định nghĩa loại bản ghi và trường có kiểu (mở rộng dictionary), vòng đời draft/publish đóng băng, phân loại tương thích, validator định nghĩa. | Lưu instance và truy vấn (recordstore); đăng ký model type trong Design và builder UI (GĐ6, không phải model-type). | `com.example.spike.recordmodel` | [`modules/platform/recordmodel/`](platform/recordmodel/) |
| `recordstore` | platform | Dữ liệu, nội dung & truy vấn | Lưu trữ bản ghi JSONB + promotion slot + chỉ mục khai báo, CRUD có version/xoá mềm, truy vấn đẩy xuống DB, change log, executor hành động khai báo GĐ2 (một giao dịch, execution record, idempotency, ADR-0003). | Định nghĩa hành động publish/builder (cụm A/GĐ6), phân quyền hàng/trường đầy đủ (GĐ5; sàn giao nhau fail-closed), sự kiện/outbox relay (GĐ4). | `com.example.spike.recordstore` | [`modules/platform/recordstore/`](platform/recordstore/) |
| `datasource` | platform | Dữ liệu, nội dung & truy vấn | Registry nguồn dữ liệu và query contract dùng chung Grid/Page/Report/Form: descriptor trường/capability, filter/sort/page/aggregate, permission/masking phía server. | Lưu trữ/truy vấn từng nguồn do module sở hữu (recordstore, work, identity, org, content, audit, dataobject, datadictionary, serviceregistry); query definition đã lưu (query); renderer báo cáo (report). | `com.example.spike.datasource` | [`modules/platform/datasource/`](platform/datasource/) |
| `ledger` | platform | Dữ liệu, nội dung & truy vấn | Sổ cái generic: journal nhiều chân cân bằng debit=credit theo currency, kỳ open/closed/locked, dimension generic, append-only/reversal, số dư as-of và đối soát. | Biến động/rollup bản ghi (recordstore); định nghĩa loại bản ghi (recordmodel); biểu mẫu/trang mẫu (form/page). | `com.example.spike.ledger` | [`modules/platform/ledger/`](platform/ledger/) |
| `datagraph` | platform | Dữ liệu, nội dung & truy vấn | Graph du lieu generic co kieu: node/edge versioned theo node cha, effective-date, explosion nhieu cap co quantity/factor, where-used, snapshot va impact. | Graph BPMN/CMMN (bpmn/cmmn), ban ghi nghiep vu (recordstore), master data lookup (masterdata). | `com.example.spike.datagraph` | [`modules/platform/datagraph/`](platform/datagraph/) |

## Platform — Tích hợp & kênh (4)

| Module | Tầng | Nhóm | Trách nhiệm | Không chịu / dễ nhầm với | Package | Đường dẫn |
|---|---|---|---|---|---|---|
| `eventregistry` | platform | Tích hợp & kênh | Event/channel definition, mapping, deploy và runtime adapter internal/REST/webhook/broker/Camel | Gọi service đồng bộ (`serviceregistry`); email nghiệp vụ (`notification`) | `com.example.spike.eventregistry` | [`modules/platform/eventregistry/`](platform/eventregistry/) |
| `notification` † | platform | Tích hợp & kênh | Notification definition/template, email queue/delivery, approval link, lifecycle automation trigger | Pub/sub event/channel (`eventregistry`); bình luận (`comments`) | `com.example.spike.notification` | [`modules/platform/notification/`](platform/notification/) |
| `serviceregistry` | platform | Tích hợp & kênh | Service definition/operation, executor REST/DB/script/bean/expression, mapping/error, OpenAPI import, execution log | Kênh async event/channel (`eventregistry`) | `com.example.spike.serviceregistry` | [`modules/platform/serviceregistry/`](platform/serviceregistry/) |
| `web` | platform | Tích hợp & kênh | HTTP dùng chung: header identity/access contract, error handler, JSON error controller, transport | Logic nghiệp vụ; login/IdP (`identity`); là sink, không gọi ngược platform khác | `com.example.spike.web` | [`modules/platform/web/`](platform/web/) |

## Platform — Trình bày & biểu mẫu (4)

| Module | Tầng | Nhóm | Trách nhiệm | Không chịu / dễ nhầm với | Package | Đường dẫn |
|---|---|---|---|---|---|---|
| `dashboard` | platform | Trình bày & biểu mẫu | Dashboard và dashboard component definition/data cho màn hình tổng quan | Page/form definition (`page`, `form`); query model (`query`) | `com.example.spike.dashboard` | [`modules/platform/dashboard/`](platform/dashboard/) |
| `form` | platform | Trình bày & biểu mẫu | Form definition/schema/validation/submission, datasource và attachment file | Page definition (`page`); work inbox (`work`); content store (`content`) | `com.example.spike.form` | [`modules/platform/form/`](platform/form/) |
| `page` | platform | Trình bày & biểu mẫu | Page definition/validation và datatable datasource resolution cho trang mẫu | Form schema (`form`); gắn page vào Workspace App (`workspaceapp`) | `com.example.spike.page` | [`modules/platform/page/`](platform/page/) |
| `report` | platform | Trình bày & biểu mẫu | Report definition schema/validator, dataset contract và JasperReports renderer cho designer Báo cáo | Tổng quan tương tác (`dashboard`); dữ liệu bản ghi (`recordstore`) | `com.example.spike.report` | [`modules/platform/report/`](platform/report/) |

## Platform — Vận hành nghiệp vụ (6)

| Module | Tầng | Nhóm | Trách nhiệm | Không chịu / dễ nhầm với | Package | Đường dẫn |
|---|---|---|---|---|---|---|
| `action` | platform | Vận hành nghiệp vụ | Action definition và action bot khả dụng trên case/process, gồm start/cancel case | Assignment rule (`assignment`); gửi thông báo (`notification`) | `com.example.spike.action` | [`modules/platform/action/`](platform/action/) |
| `assignment` | platform | Vận hành nghiệp vụ | Assignment target, virtual group, authority enforcement và audit phân công | Cấu trúc tổ chức (`org`); login/danh tính (`identity`) | `com.example.spike.assignment` | [`modules/platform/assignment/`](platform/assignment/) |
| `comments` † | platform | Vận hành nghiệp vụ | Bình luận theo thread trên hồ sơ/process/task: mention, reaction, attachment, edit history | Gửi thông báo mention (`notification` delivery); lưu file (`content`) | `com.example.spike.comments` | [`modules/platform/comments/`](platform/comments/) |
| `decisionservice` † | platform | Vận hành nghiệp vụ | Decision service definition/evaluation và task bọc DMN cho quy trình/hồ sơ | DMN engine/rules ở core (`dmn`); service call ngoài (`serviceregistry`) | `com.example.spike.decisionservice` | [`modules/platform/decisionservice/`](platform/decisionservice/) |
| `sla` | platform | Vận hành nghiệp vụ | SLA definition, business calendar, clock đa cấp/operational timeout, escalation, urgency, summary | Phân công việc (`assignment`); delivery email (`notification`, sla chỉ gọi) | `com.example.spike.sla` | [`modules/platform/sla/`](platform/sla/) |
| `allocation` | platform | Vận hành nghiệp vụ | Phân bổ/giữ chỗ/cấn trừ generic: pool sức chứa, reservation hold-consume-release-expire, matching hai/nhiều chiều, ledger truy vết. | Số dư/biến động bản ghi (recordstore); định nghĩa loại bản ghi (recordmodel); bề mặt Form/Page (form/page). | `com.example.spike.allocation` | [`modules/platform/allocation/`](platform/allocation/) |
| `schedule` | platform | Vận hành nghiệp vụ | Generic business schedule/calendar: RRULE recurrence, working calendar, idempotent occurrence dispatch with claim/lease, retry/DLQ. | SLA clocks (sla), BPMN/CMMN timers (bpmn/cmmn), notification delivery (notification). | `com.example.spike.schedule` | [`modules/platform/schedule/`](platform/schedule/) |

† Module tranh cãi thứ cấp — xếp nhóm theo trách nhiệm chính, lý do:
`comments` vào Vận hành (gắn hồ sơ/task, mention/reaction là runtime cộng tác,
không phải kho nội dung); `decisionservice` vào Vận hành (definition/evaluation
phục vụ quy trình, DMN engine thuần ở core `dmn`, không phải tích hợp ngoài);
`search` vào Dữ liệu & truy vấn (index/report là năng lực dữ liệu, dù bề mặt
dùng ở Work/Hub); `content` vào Dữ liệu (document store/template/rendition,
dù template sinh tài liệu trình bày); `notification` vào Tích hợp & kênh
(delivery ra ngoài qua email/approval link, dù trigger đến từ vận hành).

## Surface

| Module | Tầng | Nhóm | Trách nhiệm | Không chịu / dễ nhầm với | Package | Đường dẫn |
|---|---|---|---|---|---|---|
| `design` | surface | Authoring & model type | Design registry: workspace/app/model, authoring gate, model reference, app package, simulation, kit versioned-definition dùng chung | Work inbox runtime (`work`); approval/Git governance (`governance`) | `com.example.spike.design` | [`modules/surface/design/`](surface/design/) |
| `usermodel` | surface | Authoring & model type | Model type User: definition versioned cùng deploy/read/runtime contribution trên kit của `design` | Người dùng đăng nhập (`identity`) | `com.example.spike.usermodel` | [`modules/surface/usermodel/`](surface/usermodel/) |
| `businessapimodel` | surface | Authoring & model type | Model type Business API: definition versioned cùng deploy/read/runtime contribution trên kit của `design` | Service definition gọi ngoài (`serviceregistry`) | `com.example.spike.businessapimodel` | [`modules/surface/businessapimodel/`](surface/businessapimodel/) |
| `testmodel` | surface | Authoring & model type | Model type Test: definition versioned cùng deploy/read/runtime contribution trên kit của `design` | Inspect instance đang chạy (`inspect`) | `com.example.spike.testmodel` | [`modules/surface/testmodel/`](surface/testmodel/) |
| `governance` | surface | Vận hành & bề mặt người dùng | Governance policy/role/approval, revision diff và app-level Git cho ứng dụng đã thiết kế | Authoring model (`design`); quản trị vận hành instance/job (`hub`) | `com.example.spike.governance` | [`modules/surface/governance/`](surface/governance/) |
| `hub` | surface | Vận hành & bề mặt người dùng | Bề mặt vận hành/quản trị: instance/job/content/identity admin và audit operator HTTP | Audit backend ghi/đọc/index (`audit`); governance approval (`governance`) | `com.example.spike.hub` | [`modules/surface/hub/`](surface/hub/) |
| `inspect` | surface | Vận hành & bề mặt người dùng | Inspect instance đang chạy: xem trạng thái, breakpoint và test/trigger phục vụ chẩn đoán | Work inbox (`work`); quản trị hệ thống (`hub`) | `com.example.spike.inspect` | [`modules/surface/inspect/`](surface/inspect/) |
| `work` | surface | Vận hành & bề mặt người dùng | Work inbox: task/case/process runtime view, tạo việc, task document/history | Form authoring/submission engine (`form`); design registry (`design`) | `com.example.spike.work` | [`modules/surface/work/`](surface/work/) |
| `workspaceapp` | surface | Vận hành & bề mặt người dùng | Workspace App: cấu hình, gắn page, access policy và user preference của app đã mount | Page definition (`page`); app registry trong Design (`design`) | `com.example.spike.workspaceapp` | [`modules/surface/workspaceapp/`](surface/workspaceapp/) |

`app/` (ngoài 44): assembly duy nhất — `SpikeApplication`, `FlowableConfig`,
resources/Flyway/seed một classpath, phụ thuộc cả 44 module, là jar chạy được
`app/` (ngoài 43): assembly duy nhất — `SpikeApplication`, `FlowableConfig`,
resources/Flyway/seed một classpath, phụ thuộc cả 43 module, là jar chạy được
duy nhất. Không đặt logic nghiệp vụ vào `app`.

## Cặp dễ nhầm

- `query` ≠ `search`: query chạy định nghĩa truy vấn/aggregation đã lưu;
  search duy trì index và tìm/report trên index.
- `history` ≠ `audit`: history là lịch sử nghiệp vụ/engine + housekeeping;
  audit là audit trail hợp nhất (ghi, mirror, index, tìm) — bề mặt HTTP vận
  hành audit nằm ở `hub`, backend ở `audit`.
- `governance` ≠ `hub`: governance duyệt/chính sách/revision/Git của app;
  hub vận hành instance/job và quản trị hệ thống đang chạy.
- `identity` ≠ `org` ≠ `security` ≠ `secrets`: IdP/login/sync; overlay tổ
  chức; ABAC/policy; resolve secret.
- `datadictionary` ≠ `dataobject` ≠ `masterdata`: type system; object
  definition/instance; dữ liệu tham chiếu lookup.
- `form` ≠ `page` ≠ `workspaceapp`: biểu mẫu; trang mẫu; app mount page.
- `serviceregistry` ≠ `eventregistry`: gọi đồng bộ một operation; pub/sub
  async qua event/channel.

## Thêm module mới

Module mới cần architect duyệt trước khi tạo (tiêu chí tầng/nhóm và quy ước
tên ở charter tăng trưởng + `docs/architect-rules.md`). Khi đã duyệt, một thay
đổi phải gồm đủ, thiếu một là `check-index` đỏ:

1. Folder `modules/<tầng>/<module>/` với `pom.xml` (artifact
   `spike-<module>`, dependency nội bộ đúng cạnh import thật) và
   `src/main/java/com/example/spike/<module>/package-info.java`.
2. Entry trực tiếp trong `<modules>` của root `pom.xml` (không pom trung
   gian) và dependency `spike-<module>` trong `app/pom.xml`.
3. Một dòng index ở bảng trên đúng tầng/nhóm/package/đường dẫn, cộng nhóm
   trong taxonomy `GROUPS` của `tools/arch/check-index` (module platform
   thêm cả dòng trong `tools/arch/groups.tsv`).
4. Dòng `COPY .../pom.xml` tương ứng trong `Dockerfile` đúng thứ tự root pom.
5. `tools/arch/check-index --write` sinh lại sơ đồ, rồi `--check` và
   `arch-gate` xanh trước khi đóng đợt.

## Khi nào xét lại cấu trúc folder (trigger C)

Index này đi kèm cấu trúc tầng phẳng (gói A+). Mở review chuyển sang folder
nhóm platform (phương án C) khi chạm một trigger đo được: platform ≥40 module
hoặc tổng ≥52; thêm ròng 8 module trong 6 tháng; dev toàn thời gian thứ hai
hoặc onboarding ≥2 người trong 12 tháng; một nhóm index vượt 10 module hoặc
3 module mới liên tiếp tranh cãi xếp nhóm; ≥3 sự cố/quý tìm/đặt sai module
hoặc index drift có hậu quả; benchmark điều hướng C+index hơn A+index ≥20%
thời gian trung vị mà không tệ hơn về chọn sai. Trigger chỉ mở review, không
tự chuyển; điều kiện chuyển gồm đồng thuận phân loại độc lập ≥85%, không nhóm
bãi chứa, charter chốt, folder nhóm không pom.

## Sơ đồ phụ thuộc (sinh từ Maven graph)

<!-- generated:deps -->
<!-- Sinh từ dependency nội bộ khai trong pom từng module (Maven graph) bằng `tools/arch/check-index --write`. Không sửa tay đoạn này; `--check` so khớp từng dòng. Mũi tên A --> B nghĩa là A phụ thuộc B. -->

Tổng: 44 module, 266 cạnh nội bộ (chưa kể `app` assembly phụ thuộc cả 44 module).
Tổng: 43 module, 250 cạnh nội bộ (chưa kể `app` assembly phụ thuộc cả 43 module).
Tổng: 43 module, 249 cạnh nội bộ (chưa kể `app` assembly phụ thuộc cả 43 module).
Tổng: 43 module, 264 cạnh nội bộ (chưa kể `app` assembly phụ thuộc cả 43 module).

```mermaid
flowchart LR
  subgraph kernel
    kernel
  end
  subgraph core
    bpmn
    cmmn
    dmn
    engineshared
  end
  subgraph platform
    action
    allocation
    assignment
    audit
    comments
    content
    dashboard
    datadictionary
    datagraph
    dataobject
    datasource
    decisionservice
    eventregistry
    expression
    form
    history
    identity
    ledger
    masterdata
    notification
    org
    page
    query
    recordmodel
    recordstore
    report
    schedule
    search
    secrets
    security
    serviceregistry
    sla
    web
  end
  subgraph surface
    businessapimodel
    design
    governance
    hub
    inspect
    testmodel
    usermodel
    work
    workspaceapp
  end
  bpmn --> dmn
  bpmn --> engineshared
  cmmn --> dmn
  cmmn --> engineshared
  dmn --> engineshared
  engineshared --> kernel
  action --> cmmn
  action --> engineshared
  action --> form
  action --> kernel
  action --> web
  allocation --> audit
  allocation --> kernel
  allocation --> recordstore
  allocation --> security
  assignment --> audit
  assignment --> engineshared
  assignment --> identity
  assignment --> kernel
  assignment --> org
  assignment --> web
  audit --> datasource
  audit --> engineshared
  audit --> kernel
  comments --> audit
  comments --> identity
  comments --> kernel
  comments --> notification
  comments --> web
  content --> assignment
  content --> audit
  content --> datasource
  content --> engineshared
  content --> identity
  content --> kernel
  content --> web
  dashboard --> engineshared
  dashboard --> form
  dashboard --> kernel
  dashboard --> page
  dashboard --> security
  dashboard --> web
  datadictionary --> datasource
  datadictionary --> kernel
  datadictionary --> security
  datagraph --> audit
  datagraph --> kernel
  datagraph --> security
  dataobject --> audit
  dataobject --> datadictionary
  dataobject --> datasource
  dataobject --> kernel
  dataobject --> recordmodel
  dataobject --> recordstore
  dataobject --> security
  dataobject --> serviceregistry
  datasource --> kernel
  datasource --> web
  decisionservice --> dmn
  decisionservice --> engineshared
  decisionservice --> form
  decisionservice --> history
  decisionservice --> kernel
  decisionservice --> page
  decisionservice --> security
  decisionservice --> web
  eventregistry --> audit
  eventregistry --> cmmn
  eventregistry --> form
  eventregistry --> kernel
  eventregistry --> secrets
  eventregistry --> web
  form --> assignment
  form --> audit
  form --> content
  form --> datadictionary
  form --> dataobject
  form --> datasource
  form --> engineshared
  form --> expression
  form --> identity
  form --> kernel
  form --> masterdata
  form --> org
  form --> recordstore
  form --> security
  form --> serviceregistry
  form --> web
  history --> audit
  history --> content
  history --> engineshared
  history --> form
  history --> identity
  history --> kernel
  history --> security
  history --> web
  identity --> audit
  identity --> datasource
  identity --> kernel
  identity --> org
  identity --> secrets
  identity --> web
  masterdata --> datasource
  ledger --> audit
  ledger --> kernel
  ledger --> security
  masterdata --> kernel
  masterdata --> security
  notification --> assignment
  notification --> content
  notification --> engineshared
  notification --> identity
  notification --> kernel
  notification --> org
  notification --> secrets
  notification --> security
  notification --> web
  org --> datasource
  org --> kernel
  page --> audit
  page --> datasource
  page --> engineshared
  page --> expression
  page --> form
  page --> kernel
  page --> masterdata
  page --> query
  page --> sla
  page --> web
  query --> engineshared
  query --> form
  query --> kernel
  query --> search
  query --> web
  recordmodel --> datadictionary
  recordmodel --> expression
  recordmodel --> kernel
  recordstore --> audit
  recordstore --> datasource
  recordstore --> engineshared
  recordstore --> expression
  recordstore --> kernel
  recordstore --> org
  recordstore --> recordmodel
  recordstore --> security
  report --> audit
  report --> kernel
  report --> recordmodel
  report --> recordstore
  report --> web
  schedule --> kernel
  schedule --> security
  search --> assignment
  search --> content
  search --> engineshared
  search --> form
  search --> identity
  search --> kernel
  search --> security
  search --> web
  secrets --> kernel
  security --> assignment
  security --> audit
  security --> datasource
  security --> engineshared
  security --> identity
  security --> kernel
  security --> org
  security --> web
  serviceregistry --> datasource
  serviceregistry --> engineshared
  serviceregistry --> kernel
  serviceregistry --> secrets
  serviceregistry --> security
  serviceregistry --> sla
  serviceregistry --> web
  sla --> assignment
  sla --> audit
  sla --> engineshared
  sla --> kernel
  sla --> notification
  sla --> org
  sla --> web
  web --> kernel
  businessapimodel --> action
  businessapimodel --> bpmn
  businessapimodel --> cmmn
  businessapimodel --> design
  businessapimodel --> kernel
  design --> action
  design --> assignment
  design --> audit
  design --> bpmn
  design --> cmmn
  design --> content
  design --> dashboard
  design --> datadictionary
  design --> dataobject
  design --> decisionservice
  design --> dmn
  design --> engineshared
  design --> eventregistry
  design --> form
  design --> history
  design --> identity
  design --> kernel
  design --> masterdata
  design --> notification
  design --> page
  design --> query
  design --> recordstore
  design --> security
  design --> serviceregistry
  design --> sla
  design --> web
  governance --> audit
  governance --> design
  governance --> engineshared
  governance --> kernel
  governance --> secrets
  governance --> web
  hub --> audit
  hub --> content
  hub --> dataobject
  hub --> eventregistry
  hub --> form
  hub --> history
  hub --> identity
  hub --> kernel
  hub --> masterdata
  hub --> search
  hub --> secrets
  hub --> security
  hub --> sla
  hub --> web
  inspect --> audit
  inspect --> bpmn
  inspect --> cmmn
  inspect --> design
  inspect --> engineshared
  inspect --> kernel
  inspect --> testmodel
  inspect --> web
  testmodel --> bpmn
  testmodel --> cmmn
  testmodel --> design
  testmodel --> dmn
  testmodel --> form
  testmodel --> kernel
  usermodel --> design
  usermodel --> kernel
  work --> assignment
  work --> audit
  work --> bpmn
  work --> cmmn
  work --> content
  work --> datasource
  work --> engineshared
  work --> form
  work --> identity
  work --> kernel
  work --> notification
  work --> org
  work --> page
  work --> recordstore
  work --> search
  work --> security
  work --> sla
  work --> web
  workspaceapp --> design
  workspaceapp --> engineshared
  workspaceapp --> governance
  workspaceapp --> kernel
  workspaceapp --> page
  workspaceapp --> recordstore
  workspaceapp --> security
```

| Module | Phụ thuộc nội bộ trực tiếp |
|---|---|
| `kernel` | — |
| `bpmn` | `dmn`, `engineshared` |
| `cmmn` | `dmn`, `engineshared` |
| `dmn` | `engineshared` |
| `engineshared` | `kernel` |
| `action` | `cmmn`, `engineshared`, `form`, `kernel`, `web` |
| `allocation` | `audit`, `kernel`, `recordstore`, `security` |
| `assignment` | `audit`, `engineshared`, `identity`, `kernel`, `org`, `web` |
| `audit` | `datasource`, `engineshared`, `kernel` |
| `comments` | `audit`, `identity`, `kernel`, `notification`, `web` |
| `content` | `assignment`, `audit`, `datasource`, `engineshared`, `identity`, `kernel`, `web` |
| `dashboard` | `engineshared`, `form`, `kernel`, `page`, `security`, `web` |
| `datadictionary` | `datasource`, `kernel`, `security` |
| `dataobject` | `audit`, `datadictionary`, `datasource`, `kernel`, `recordmodel`, `recordstore`, `security`, `serviceregistry` |
| `datasource` | `kernel`, `web` |
| `datadictionary` | `kernel`, `security` |
| `datagraph` | `audit`, `kernel`, `security` |
| `dataobject` | `audit`, `datadictionary`, `kernel`, `recordmodel`, `recordstore`, `security`, `serviceregistry` |
| `decisionservice` | `dmn`, `engineshared`, `form`, `history`, `kernel`, `page`, `security`, `web` |
| `eventregistry` | `audit`, `cmmn`, `form`, `kernel`, `secrets`, `web` |
| `expression` | — |
| `form` | `assignment`, `audit`, `content`, `datadictionary`, `dataobject`, `datasource`, `engineshared`, `expression`, `identity`, `kernel`, `masterdata`, `org`, `recordstore`, `security`, `serviceregistry`, `web` |
| `history` | `audit`, `content`, `engineshared`, `form`, `identity`, `kernel`, `security`, `web` |
| `identity` | `audit`, `datasource`, `kernel`, `org`, `secrets`, `web` |
| `masterdata` | `datasource`, `kernel`, `security` |
| `identity` | `audit`, `kernel`, `org`, `secrets`, `web` |
| `ledger` | `audit`, `kernel`, `security` |
| `masterdata` | `kernel`, `security` |
| `notification` | `assignment`, `content`, `engineshared`, `identity`, `kernel`, `org`, `secrets`, `security`, `web` |
| `org` | `datasource`, `kernel` |
| `page` | `audit`, `datasource`, `engineshared`, `expression`, `form`, `kernel`, `masterdata`, `query`, `sla`, `web` |
| `query` | `engineshared`, `form`, `kernel`, `search`, `web` |
| `recordmodel` | `datadictionary`, `expression`, `kernel` |
| `recordstore` | `audit`, `datasource`, `engineshared`, `expression`, `kernel`, `org`, `recordmodel`, `security` |
| `report` | `audit`, `kernel`, `recordmodel`, `recordstore`, `web` |
| `schedule` | `kernel`, `security` |
| `search` | `assignment`, `content`, `engineshared`, `form`, `identity`, `kernel`, `security`, `web` |
| `secrets` | `kernel` |
| `security` | `assignment`, `audit`, `datasource`, `engineshared`, `identity`, `kernel`, `org`, `web` |
| `serviceregistry` | `datasource`, `engineshared`, `kernel`, `secrets`, `security`, `sla`, `web` |
| `sla` | `assignment`, `audit`, `engineshared`, `kernel`, `notification`, `org`, `web` |
| `web` | `kernel` |
| `businessapimodel` | `action`, `bpmn`, `cmmn`, `design`, `kernel` |
| `design` | `action`, `assignment`, `audit`, `bpmn`, `cmmn`, `content`, `dashboard`, `datadictionary`, `dataobject`, `decisionservice`, `dmn`, `engineshared`, `eventregistry`, `form`, `history`, `identity`, `kernel`, `masterdata`, `notification`, `page`, `query`, `recordstore`, `security`, `serviceregistry`, `sla`, `web` |
| `governance` | `audit`, `design`, `engineshared`, `kernel`, `secrets`, `web` |
| `hub` | `audit`, `content`, `dataobject`, `eventregistry`, `form`, `history`, `identity`, `kernel`, `masterdata`, `search`, `secrets`, `security`, `sla`, `web` |
| `inspect` | `audit`, `bpmn`, `cmmn`, `design`, `engineshared`, `kernel`, `testmodel`, `web` |
| `testmodel` | `bpmn`, `cmmn`, `design`, `dmn`, `form`, `kernel` |
| `usermodel` | `design`, `kernel` |
| `work` | `assignment`, `audit`, `bpmn`, `cmmn`, `content`, `datasource`, `engineshared`, `form`, `identity`, `kernel`, `notification`, `org`, `page`, `recordstore`, `search`, `security`, `sla`, `web` |
| `workspaceapp` | `design`, `engineshared`, `governance`, `kernel`, `page`, `recordstore`, `security` |
| `app` (assembly, ngoài 44) | `kernel`, `bpmn`, `cmmn`, `dmn`, `engineshared`, `action`, `allocation`, `assignment`, `audit`, `comments`, `content`, `dashboard`, `datadictionary`, `dataobject`, `datasource`, `decisionservice`, `eventregistry`, `expression`, `form`, `history`, `identity`, `masterdata`, `notification`, `org`, `page`, `query`, `recordmodel`, `recordstore`, `report`, `search`, `secrets`, `security`, `serviceregistry`, `sla`, `web`, `businessapimodel`, `design`, `governance`, `hub`, `inspect`, `testmodel`, `usermodel`, `work`, `workspaceapp` |
| `work` | `assignment`, `audit`, `bpmn`, `cmmn`, `content`, `engineshared`, `form`, `identity`, `kernel`, `notification`, `org`, `page`, `recordstore`, `search`, `security`, `sla`, `web` |
| `app` (assembly, ngoài 43) | `kernel`, `bpmn`, `cmmn`, `dmn`, `engineshared`, `action`, `assignment`, `audit`, `comments`, `content`, `dashboard`, `datadictionary`, `dataobject`, `decisionservice`, `eventregistry`, `expression`, `form`, `history`, `identity`, `ledger`, `masterdata`, `notification`, `org`, `page`, `query`, `recordmodel`, `recordstore`, `report`, `search`, `secrets`, `security`, `serviceregistry`, `sla`, `web`, `businessapimodel`, `design`, `governance`, `hub`, `inspect`, `testmodel`, `usermodel`, `work`, `workspaceapp` |
| `workspaceapp` | `design`, `engineshared`, `governance`, `kernel`, `page`, `recordstore`, `security` |
| `app` (assembly, ngoài 43) | `kernel`, `bpmn`, `cmmn`, `dmn`, `engineshared`, `action`, `assignment`, `audit`, `comments`, `content`, `dashboard`, `datadictionary`, `datagraph`, `dataobject`, `decisionservice`, `eventregistry`, `expression`, `form`, `history`, `identity`, `masterdata`, `notification`, `org`, `page`, `query`, `recordmodel`, `recordstore`, `report`, `search`, `secrets`, `security`, `serviceregistry`, `sla`, `web`, `businessapimodel`, `design`, `governance`, `hub`, `inspect`, `testmodel`, `usermodel`, `work`, `workspaceapp` |
| `app` (assembly, ngoài 43) | `kernel`, `bpmn`, `cmmn`, `dmn`, `engineshared`, `action`, `assignment`, `audit`, `comments`, `content`, `dashboard`, `datadictionary`, `dataobject`, `decisionservice`, `eventregistry`, `expression`, `form`, `history`, `identity`, `masterdata`, `notification`, `org`, `page`, `query`, `recordmodel`, `recordstore`, `report`, `schedule`, `search`, `secrets`, `security`, `serviceregistry`, `sla`, `web`, `businessapimodel`, `design`, `governance`, `hub`, `inspect`, `testmodel`, `usermodel`, `work`, `workspaceapp` |
<!-- /generated:deps -->
