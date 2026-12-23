# Kế hoạch chi tiết xây dựng core generic (tầng 1)

Ngày 2026-12-23. Điều phối kiêm architect trưởng, với ba vai độc lập: architect core,
adversarial reviewer, product/QA. Architect quyết; dissent của adversarial reviewer ghi
nguyên văn ở §10 kèm cách xử lý từng điểm. Tài liệu này là **kế hoạch**, chưa giao xây dựng.

Nguồn neo: báo cáo test `test-flowable-qf85ii` (branch `main` `32044a2e`, EC2 tạm, Playwright
UI thật, pageerror 0), code cây đóng băng `~/workspace/flowable-test-army-freeze-2115`
(chỉ đọc), kế hoạch AI Agent/MCP 2026-12-23. Không chạm cây `flowable-refactor`.

## 0. Kết luận trước

Core generic là **một chương trình nền tảng 100–151 person-week, lịch khoảng 28–46 tuần**
với đội 4 FTE lõi, không phải vá hai gap của template. Nó chỉ đáng xây nếu Toàn chốt
định vị "nền tảng dựng ứng dụng nghiệp vụ bằng cấu hình" bên cạnh parity Flowable, và
chấp nhận cổng dừng sau từng giai đoạn. Nếu mục tiêu chỉ là đóng gap tồn kho/tổng tiền
cho một template, đừng xây chương trình này — vá hẹp rẻ hơn nhiều nhưng sẽ để lại code
nghiệp vụ cứng trong core, phá thước đo generic.

Ba điều kiện tiên quyết trước khi code Java giai đoạn 1, rút ra từ phản biện đối kháng
và được architect tiếp nhận:

1. **Cổng spike có quyền giết (GĐ0, 4–7 pw)** trả lời bằng số đo ba câu hỏi kiến trúc
   đắt nhất: lưu trữ JSONB bảng chung vs sinh bảng vật lý, biểu thức tự chế vs CEL,
   hành động khai báo có đủ diễn đạt nghiệp vụ mẫu không. Spike là mã vứt đi, không merge.
2. **Wedge/người dùng**: xác định một miền + người thiết kế thật sẽ dựng thử ở cổng
   nghiệm thu. Chưa có wedge thì GĐ0 vẫn làm được, nhưng không mở GĐ2 trở đi.
3. **Refactor**: code Java core chỉ bắt đầu sau checkpoint đóng bước 6 + chốt phạm vi 6c
   (§6). Phần song song an toàn làm ngay được, liệt kê ở §6.3.

## 1. Mục tiêu, thước đo generic, ngoài phạm vi

### 1.1 Mục tiêu

Low-code của project đủ sức dựng hệ quản lý/ERP mini bằng cấu hình: người thiết kế định
nghĩa loại bản ghi, quan hệ, biểu thức, hành động, vòng đời, phân quyền bằng UI; hệ thống
thực thi giao dịch đúng (nguyên tử, chống đua, chống trùng, chặn điều kiện) mà không cần
code riêng theo miền. Bằng chứng đạt cuối chương trình: dựng lại template mua/bán/kho/hoá
đơn của qf85ii **chỉ bằng UI**, cộng hai miền ngoài ERP (ngày phép, công nợ) dùng cùng
nguyên thuỷ, 0 vòng API, 0 code riêng (§8).

### 1.2 Thước đo generic

Core **mù nghiệp vụ**: chỉ biết bản ghi, trường có kiểu, quan hệ, giao dịch, sự kiện,
hành động, máy trạng thái, phân quyền dữ liệu. Nếu một khái niệm cần biết "kho" hay "tiền"
mới giải thích được, nó không thuộc core.

- Sổ cái kế toán **không** generic. Cơ chế generic là **biến động chỉ-ghi-thêm + số dư
  vật chất hoá suy diễn từ biến động + đảo ngược bằng biến động ngược + đối soát**.
  Tài khoản kế toán, bút toán kép nợ/có, kỳ khoá sổ là cấu hình/ứng dụng tầng trên.
- Vòng đời chứng từ generic = **máy trạng thái gắn loại bản ghi**; trạng thái cụ thể
  (nháp/duyệt/ghi sổ/huỷ) là cấu hình template.
- Rollup generic = trường suy diễn duy trì từ tập bản ghi liên quan theo biểu thức
  tổng hợp; tổng tiền đơn, tồn kho chỉ là hai cấu hình.
- Mọi cơ chế generic phải chỉ ra được **hai nhu cầu thật khác miền**; một nhu cầu thì
  làm thẳng cho nhu cầu đó, không tổng quát hoá (tiếp nhận phản biện R1).

### 1.3 Ngoài phạm vi

- **Tầng 2 — nghiệp vụ ERP**: định giá tồn kho (bình quân/FIFO), lô/hạn dùng/serial như
  quy tắc nghiệp vụ, bảng giá/chiết khấu nhiều tầng, thuế GTGT/hoá đơn điện tử, đa tiền
  tệ, kế toán bút toán kép + kỳ + khoá sổ, tuổi nợ, tài sản cố định, lương. Đây là
  template/ứng dụng xây trên core, dự án riêng theo ngành.
- **Tầng 3 — vận hành sản phẩm**: P0 production (fail-closed identity, secret vault,
  SSRF/egress, tenant isolation hạ tầng, staging auth thật, CI/CD, backup/restore diễn
  tập, observability), đóng gói/bán hàng/hỗ trợ. Kế hoạch này nêu điểm phụ thuộc P0
  (§6.5) nhưng không gồm chi phí đóng P0.
- AI agent runtime/MCP (kế hoạch riêng 2026-12-23); core chỉ cung cấp hợp đồng hành động
  làm nền cho agent tool (§6.6).
- BI/trình thiết kế báo cáo kéo-thả đầy đủ, offline/mobile đồng bộ, sharding đa vùng.

## 2. Hiện trạng neo code thật

Neo cây đóng băng `flowable-test-army-freeze-2115` (package `com.example.spike`) và báo
cáo qf85ii: define được 25/25 model bằng UI, Work hiển thị KPI/bảng thật; gap lõi là
phiếu nhập/xuất không cập nhật tồn, tổng đơn nhập tay, trạng thái enum nhập tay, define-by-UI
partial (nội dung từ điển/dữ liệu gốc/biểu mẫu/trang mẫu/dữ liệu mẫu phải vòng API).

### 2.1 Dữ liệu: Data Object / Dictionary / Master Data

- `dataobject` (24 file, ~1.400 dòng): định nghĩa versioned, `DataObjectInstanceService`
  CRUD/search, `DataObjectTask` cho BPMN/CMMN lookup/search/create/update/delete. Lưu trữ
  bảng `do_instance`, `data_json text`, cột hệ thống mỏng. **Tìm kiếm lọc trong bộ nhớ**
  (`findByTenantIdAndDefinitionKey…` rồi `stream().filter`) — không đẩy xuống DB, không
  chỉ mục trường, không sắp xếp/phân trang ở DB. Không xoá mềm, không quan hệ có ràng
  buộc (`do_reference_link` là link lỏng), phân quyền chỉ `allowedGroups` mức định nghĩa.
- `datadictionary` (13 file): `TypeDef`/`FieldDef` versioned — hạt nhân hệ kiểu dùng chung,
  nhưng FieldDef chưa có quan hệ tham chiếu, ràng buộc duy nhất/phạm vi, mặc định biểu
  thức, trường tính toán, rollup, biến động, phân quyền trường.
- `masterdata` (10 file): bản ghi tham chiếu đơn giản, trùng vai Data Object nội bộ.
- Audit: `do_audit_log`; `platform/audit` UnifiedAudit + `audit_outbox` (Flyway V16) cho
  Quickwit — outbox duy nhất hiện có, chỉ phục vụ chỉ mục audit.

**Quyết định**: dùng lại khung định nghĩa versioned + dictionary làm nền hệ kiểu (mở rộng
FieldDef); thay thế tầng lưu trữ/truy vấn instance phía sau cùng API; giữ tương thích ngược
API `/api/data-objects/**`, `/api/data-dictionary/**`, `/api/master-data/**`, định nghĩa cũ
đọc nguyên trạng. Master Data hội tụ thành loại bản ghi tham chiếu ở GĐ6, API cũ làm adapter.

### 2.2 Biểu thức và Form/Page

- Biểu thức chỉ ở frontend: `frontend/src/formspike/expression.ts` (662 dòng, parser +
  evaluator tự viết, không eval; hàm len/upper/lower/coalesce/round/abs/min/max; giới hạn
  độ dài/sâu/nút). Server không có bộ máy tương đương: computed/validation chỉ chạy ở
  browser, server không kiểm lại, tổng hợp dòng không tồn tại — đúng gap tổng tiền qf85ii.
- `form` (61 file, ~15.000 dòng) + `page` (23 file): ~60 component, subform computed từng
  dòng, datasource nối Data Object, nút service/expression. `query` (12 file): truy vấn
  khai báo + aggregation đánh giá phía ứng dụng, chưa biên dịch xuống SQL/JSONB.

**Quyết định**: giữ cú pháp biểu thức hiện tại làm bề mặt tương thích; bộ máy biểu thức
mới quyết định ở GĐ0 giữa tự chế AST và CEL (§3.3). Form/Page giữ schema component;
computed/validation/nút chuyển sang hợp đồng mới qua adapter.

### 2.3 Hành động, Service Registry, Event, Identity

- `action` (14 file): ActionDefinition + bot registry (StartCase/CancelCase), bot chưa
  đăng ký trả 422. Tiền thân đúng hướng nhưng hẹp: không bước dữ liệu giao dịch,
  idempotency, điều kiện chặn, outbox.
- `serviceregistry` (55 file): gọi hệ ngoài đồng bộ; chưa có journal
  PREPARED→UNKNOWN→RECONCILED cho ghi ra ngoài.
- `eventregistry` (58 file): Event/Channel thật trên OSS Event Registry; sự kiện thay đổi
  bản ghi chưa phát ra đây.
- `identity` (109 file): IdP/OIDC/SAML/SCIM, org overlay, ABAC khung. Phân quyền tầng dữ
  liệu dùng chủ thể/nhóm/thuộc tính từ đây, không dựng hệ danh tính thứ hai.
- `modeltypes3`: 24 model type gồm sequence; refactor bước 6 tách thành `usermodel` +
  `businessapimodel` + `testmodel`, hạ tầng định nghĩa dùng chung về `design` (§6).
- Flyway V1–V25, PostgreSQL 15 thật, H2 dev (Flyway tắt). JSONB/chỉ mục biểu thức không
  có tương đương trung thực trên H2 — quyết định D6 (§9).

**Quyết định**: `action` mở rộng thành mô hình hành động canonical (bot cũ thành một loại
bước adapter); Service Registry giữ vai gọi ngoài, thêm journal/outbox dùng chung;
Event Registry là đích phát sự kiện bản ghi; Identity là nguồn chủ thể duy nhất.

## 3. Kiến trúc đích

### 3.1 Module phẳng đề xuất

Module phẳng một cấp theo quy ước refactor, hậu tố rõ vai, phụ thuộc một chiều kiểm bằng
ArchUnit/test kiến trúc từ GĐ1 (bài học bước 4: cycle pairs phải đo được).

| Module | Trách nhiệm | Hợp đồng công khai | Phụ thuộc vào |
|---|---|---|---|
| `recordmodel` | Định nghĩa loại bản ghi + trường có kiểu (mở rộng dictionary), version/publish đóng băng, máy trạng thái khai báo | `RecordTypeDefinition`, `FieldDef` mở rộng, validator | `design`, `datadictionary` |
| `recordstore` | Lưu trữ bản ghi: bảng chung + JSONB + chỉ mục, CRUD có version, xoá mềm, truy vấn đẩy xuống DB | `RecordStore`, `RecordQuery` | `recordmodel`, `identity`, `dataaccess` |
| `expression` | Biểu thức có kiểu: AST, type-check, evaluator server; đặc tả + test vector cho bản TypeScript | `ExpressionAst`, `TypeChecker`, `Evaluator` | `recordmodel` |
| `dataaction` | Hành động canonical: định nghĩa đóng băng, bước khai báo, giao dịch, idempotency, khoá, điều kiện chặn, phát sự kiện | `DataActionDefinition`, `ActionExecutor`, `ActionResult` | `recordstore`, `expression`, `eventoutbox`, `dataaccess` |
| `eventoutbox` | Outbox giao dịch + relay + journal gọi ngoài UNKNOWN/đối soát | `OutboxWriter`, `ExternalCallJournal` | `serviceregistry`, `eventregistry` |
| `dataaccess` | Phân quyền tầng dữ liệu loại/hàng/trường, biên dịch predicate hàng xuống truy vấn | `DataAccessPolicy`, `RowPredicate` | `identity` |
| `recordadapter` | Adapter bề mặt: nút form/page, nộp biểu mẫu, BPMN/CMMN task, tự động hoá sự kiện/lịch, agent tool | Đăng ký adapter, không logic nghiệp vụ | `dataaction`, `form`, `page`, engine |

Quy tắc biên: `recordstore` không biết hành động; `expression` không biết lưu trữ; mọi ghi
dữ liệu nghiệp vụ qua `dataaction` (CRUD đơn giản là hành động hệ thống sinh sẵn) để
audit/sự kiện/phân quyền không có đường vòng; đọc qua `recordstore` + `dataaccess`;
không module nào import ngược lên adapter.

### 3.2 Mô hình lưu trữ

Mặc định kiến trúc là bảng chung lai, **nhưng không phải giáo điều**: GĐ0 benchmark đối đầu
với sinh bảng vật lý theo loại, và thiết kế bắt buộc có đường **promotion** trường nóng
thành cột/index thật nếu số đo đòi (tiếp nhận phản biện R2/S1).

- `record_instance`: `id` UUIDv7, `tenant_id`, `type_key`, `type_version`,
  `business_key`, `external_id`, `status` (cột hệ thống vòng đời), `data jsonb`,
  `row_version` (khoá lạc quan), `created_at/by`, `updated_at/by`, `deleted_at/by`
  (xoá mềm), `source` (ui/api/process/agent/import). Chỉ mục: `(tenant_id, type_key,
  status)`, duy nhất một phần `(tenant_id, type_key, business_key)` khi chưa xoá, GIN
  `jsonb_path_ops`, chỉ mục biểu thức khai báo theo trường `indexed`/`unique` với trần
  số lượng theo tenant, tạo `CREATE INDEX CONCURRENTLY` qua job nền. Dòng hàng là bản ghi
  riêng có quan hệ cha, **không lồng mảng JSONB**, nếu còn muốn tổng hợp theo dòng.
- `record_definition`: tenant, key, version, definition_json, draft/published, hash.
  Publish đóng băng bất biến; sửa là version mới. Instance cũ đọc theo version của nó;
  trường mới có mặc định, trường bỏ giữ trong JSONB nhưng ẩn; không migration hàng loạt
  khi đổi định nghĩa trừ chuyển đổi khai báo tường minh. Phân loại thay đổi tương thích/
  không tương thích nằm trong mô hình định nghĩa (R6).
- `record_relation`: quan hệ cần toàn vẹn/truy vấn ngược (n-n): `from_id`, `relation_key`,
  `to_id`, duy nhất theo khai báo. Reference đơn trị nằm trong JSONB + kiểm tồn tại trong
  giao dịch.
- `record_movement`: biến động chỉ-ghi-thêm — `target_record_id`, `field_key`,
  `delta numeric`, `balance_after numeric`, `action_id`, `reversal_of`, `created_at/by`,
  `reason`. Không UPDATE/DELETE ở tầng ứng dụng, quyền DB tách vai ghi. **Số dư vật chất
  hoá trên bản ghi đích** (cột/trường số thật) cập nhật nguyên tử có điều kiện trong cùng
  giao dịch + CHECK ở DB cho bất biến cứng; đối soát nền chỉ là lưới phát hiện lệch thứ
  hai, không phải cơ chế đúng đắn chính (tiếp nhận R5/S4).
- `record_rollup_state`: giá trị rollup vật chất hoá, cập nhật trong giao dịch nguồn,
  đối soát nền báo cáo lệch. Giới hạn rollup khai báo tường minh như Salesforce (một cấp
  quan hệ, hàm COUNT/SUM/AVG/MIN/MAX, trần trường/loại) thay vì hứa tổng quát vô hạn.
- `data_action_execution`: `idempotency_key` duy nhất theo tenant+action, hash payload,
  trạng thái, kết quả lưu để replay trả nguyên kết quả cũ; trùng khoá khác payload → 409.
- `event_outbox`: ghi cùng giao dịch với thay đổi bản ghi; relay phát ít nhất một lần,
  phía nhận dedup theo `event_id`. `external_call_journal`: PREPARED → SENT →
  CONFIRMED/UNKNOWN → RECONCILED, dùng chung kế hoạch AI/MCP, không retry mù.
- Giới hạn cứng ngay từ đầu: số trường/loại/tenant, kích thước bản ghi, trần chỉ mục
  biểu thức; cast trong chỉ mục biểu thức phải an toàn với dữ liệu cũ (kiểm trước khi tạo
  chỉ mục, một bản ghi bẩn không được chặn mọi ghi — R2).

PostgreSQL thật cho dev/test core (Testcontainers/PG local), H2 chỉ còn module cũ (D6).
Giả lập JSONB trên H2 tạo hai hành vi truy vấn khác nhau, đúng lớp lỗi harness xanh thật đỏ.

### 3.3 Biểu thức

- AST có kiểu; cú pháp bề mặt tương thích `expression.ts` hiện tại (biểu thức cũ parse
  được; không type-check được thì cảnh báo khi publish, không chặn chạy).
- **GĐ0 đánh giá CEL trước khi tự chế** (tiếp nhận R3/S2): CEL không Turing-complete, chi
  phí xác định, AST chuẩn. Chỉ tự chế khi spike chứng minh CEL/JSONLogic không đạt nhu
  cầu tổng hợp tập hợp + thông điệp lỗi tiếng Việt + chạy browser. SpEL bị loại (bề mặt
  RCE; dự án đã có lỗ `StandardEvaluationContext` cần đóng ở P0).
- Kiểu: number thập phân chính xác (không float cho tiền/số lượng, kể cả browser),
  string, boolean, date, datetime, enum, reference, array bản ghi con, null có kiểu.
  Tổng hợp `sum/count/avg/min/max` trên dòng con và quan hệ, điều kiện lọc là biểu thức
  boolean. Không vòng lặp tuỳ ý, không đệ quy, không gán, không gọi hệ ngoài.
- Phạm vi: `$record`, `$input`, `$currentUser`, `$now` (đồng hồ tiêm được), `$temp` chỉ
  ở form. Reference một cấp có khai báo (`customer.name`); sâu hơn bị từ chối khi
  type-check để tránh N+1 ẩn.
- Ba ngữ nghĩa phải khớp: browser, server, và SQL pushdown nếu có. Một đặc tả + bộ
  conformance corpus chung (decimal/làm tròn/null/chia 0/múi giờ/chuỗi tiếng Việt) chạy
  trên mọi bộ máy; lệch một ca tiền tệ là lỗi cổng. Cấm dịch SQL ngoài tập con đã chứng
  minh tương đương. Server luôn tính lại; computed từ client gửi lên bị bỏ qua.
- Giới hạn tài nguyên: độ dài/sâu/nút như hiện tại + trần phần tử tổng hợp + mô hình chi
  phí xác định kiểu CEL.

### 3.4 Hành động canonical — khai báo, không phải ngôn ngữ lập trình

Phản biện R4/S3 được tiếp nhận một phần: hành động **thu hẹp thành khai báo**
(đọc tập hợp → kiểm tra bất biến → ghi tập hợp → phát sự kiện), không vòng lặp tự do/
điều kiện lồng tuỳ ý. Phần vượt khai báo là code thật sau cổng mở rộng có kiểm soát.
Khác biệt ngữ nghĩa giữa bề mặt (form chưa lưu, BPMN chạy dài ngày, API máy gọi, lịch
không người, sự kiện at-least-once, agent không cầm tool ghi) được khai báo tường minh
trong hợp đồng adapter — ngữ cảnh xác thực, ranh giới giao dịch, ngữ nghĩa lỗi — không
giấu trong cờ của một mô hình (xem dissent D4 §10, architect giữ một executor nhưng
adapter có hợp đồng riêng).

Định nghĩa hành động: model type mới, version đóng băng khi publish, hash nội dung, đầu
vào có kiểu, điều kiện tiên quyết + thông điệp chặn, bước tuần tự, quyền gọi + phạm vi
dữ liệu được chạm, sự kiện phát ra. Loại bước:

1. `createRecord`/`updateRecord`/`deleteRecord` (xoá mềm), giá trị trường là biểu thức.
2. `transition` — chuyển trạng thái vòng đời, kiểm máy trạng thái.
3. `appendMovement` — ghi biến động + cập nhật số dư nguyên tử + điều kiện chặn.
4. `assert` — điều kiện chặn thuần, sai thì rollback toàn bộ với mã lỗi khai báo.
5. `callService` — đọc đồng bộ trong giao dịch có trần thời gian; ghi ra ngoài qua
   outbox/journal sau commit, UNKNOWN khi không rõ, đối soát theo khoá nghiệp vụ.
6. `startProcess`/`signalEvent` qua outbox. `bot` — bot cũ thành bước adapter.

Thực thi: một giao dịch DB cho bước dữ liệu; khoá hàng theo thứ tự id chuẩn hoá chống
deadlock (quy tắc core ép, không để người viết hành động tự nhớ); khoá lạc quan
`row_version` cho sửa từ UI, `SELECT … FOR UPDATE` cho số dư; cập nhật có điều kiện
nguyên tử + CHECK DB cho bất biến cứng (chống âm kho không dựa đọc-kiểm tra-ghi).
Idempotency: khoá do bề mặt cấp (nút bấm sinh UUID mỗi lần mở xác nhận, BPMN dùng
execution+activity id, agent dùng tool-call id), phạm vi tenant+action, thời hạn lưu
khai báo, trùng khoá trùng hash → replay, khác hash → 409.

Bắt buộc từ ngày đầu (R4): biểu diễn text diff được, test hành động headless
given/when/then trên dữ liệu mẫu, dry-run cho thấy sẽ ghi gì, governor limits (số bản
ghi đọc/ghi, thời gian, số bước), trace từng bước ai chạy/ghi gì/vì sao.

Quyền hai lớp tường minh (R7): quyền **gọi** hành động + **phạm vi dữ liệu** hành động
được chạm, kiểm tĩnh khi publish + kiểm động từng bản ghi. Không có "quyền hệ thống" vô
hạn; hành động duyệt-trừ-kho chạy bằng phạm vi khai báo, không mượn quyền người duyệt
cũng không mượn quyền hệ thống toàn năng. Tham số đầu vào không mở rộng phạm vi được.

### 3.5 Quan hệ, ràng buộc, rollup, biến động, vòng đời

- Reference: loại đích, bắt buộc/tuỳ chọn, hành vi khi đích xoá mềm (chặn mặc định/gỡ/
  cascade mềm). Ràng buộc: duy nhất theo tenant+loại một phần khi chưa xoá, phạm vi số,
  pattern, bắt buộc theo trạng thái, chéo trường bằng biểu thức boolean kiểm server khi ghi.
- Rollup: khai báo hàm + quan hệ/dòng con + lọc; vật chất hoá, cập nhật trong giao dịch
  nguồn; đối soát nền sửa lệch và báo cáo, lệch vượt ngưỡng là sự cố không tự sửa im lặng.
  Dòng cha nóng (mọi dòng con cập nhật một cha) là rủi ro tranh khoá phải đo ở GĐ3.
- Biến động: trường số khai báo `movement` thì không sửa trực tiếp, chỉ `appendMovement`;
  đảo ngược bằng biến động ngược liên kết `reversal_of`. Phiếu xuất = biến động âm +
  assert số dư sau ≥ 0 + khoá hàng số dư trong một giao dịch. Lô/serial/định giá là cấu
  hình trên cơ chế này, không phải code core.
- Vòng đời: máy trạng thái khai báo gắn loại bản ghi — trạng thái, chuyển đổi, hành động
  gắn chuyển đổi, quyền theo chuyển đổi, trường bắt buộc theo trạng thái. `status` là cột
  hệ thống, chỉ đổi qua `transition`, không sửa tay qua CRUD.

### 3.6 Sự kiện/outbox và phân quyền tầng dữ liệu

- Sự kiện chuẩn `record.created/updated/deleted/transitioned/movement.appended` + sự
  kiện khai báo từ hành động; payload id/loại/version/trường đổi trước-sau theo allowlist
  (không đổ toàn bộ JSONB), actor, execution id. Qua outbox → Event Registry hiện có.
  Tự động hoá sự kiện→hành động, lịch→hành động có chống vòng lặp (trần độ sâu chuỗi,
  dedup theo nguồn). UNKNOWN là sản phẩm vận hành: console tra cứu/đảo ngược, SLA xử lý,
  sổ tay — nằm trong GĐ4, không phải trạng thái kỹ thuật bỏ đó (R-§B).
- Phân quyền ba mức mặc định **fail-closed**: loại bản ghi, hàng (điều kiện biểu thức trên
  trường + thuộc tính chủ thể Identity/org, biên dịch xuống predicate SQL, không lọc sau
  trong bộ nhớ), trường (ẩn/chỉ-đọc áp cả đọc/ghi/xuất/sự kiện). Mọi truy vấn/aggregate/
  count/export qua cùng cổng phân quyền — số tổng cũng là dữ liệu (R7). Không khai báo
  quyền = chỉ admin tenant; migration sinh quyền tương đương `allowedGroups` cũ tường minh.
- Gọi dịch vụ ngoài từ hành động: danh sách đích cho phép, chặn IP nội bộ/metadata sau
  phân giải DNS và sau redirect, secret ở vault không ở định nghĩa — phụ thuộc P0 SSRF/
  secret vault, không mở `callService` ghi ngoài trước khi P0 phần đó đóng.

Excel/in ấn/báo cáo là adapter trên query + phân quyền, nhưng **không nhẹ** (tiếp nhận
S5/R8): nhập Excel qua hành động theo lô có idempotency + báo cáo dòng lỗi + chống
formula-injection; xuất không vượt quyền trường/hàng; in ấn mẫu chứng từ tiếng Việt;
báo cáo tổng hợp là lớp ngữ nghĩa chỉ tiêu/chiều thời gian. Ước tính riêng ở GĐ6, không
gộp một dòng "adapter".

## 4. Giai đoạn theo cổng bằng chứng

Nguyên tắc: mỗi giai đoạn kết thúc bằng bằng chứng chạy thật và **điều kiện giết/thu hẹp
viết trước**, không tự chấm bằng "code xong/test xanh" (tiếp nhận R10/D11). Đội hình giả
định mọi ước tính: **4 FTE lõi** (2 backend, 1 frontend/builder, 1 QA đối kháng) +
kiến trúc sư ~0,3 FTE + Toàn chốt quyết định theo cổng. Person-week tách năm cột:
code / QA đối kháng / UI builder / migration / đóng gói. Giả định PostgreSQL thật dev/test
(D6); giữ H2 tương đương cộng 15–25% vào GĐ1/GĐ3. Ước tính phần QA nghiệm thu độc lập
của product/QA là 9–15 pw toàn chương trình, nằm trong cột QA dưới đây.

### GĐ0 — Spike cổng giết + wedge (làm ngay, song song refactor)

Phạm vi: mã vứt đi có ngày hết hạn, không merge nguyên trạng. (a) Benchmark đối đầu lưu
trữ JSONB bảng chung vs sinh bảng vật lý theo loại trên dữ liệu ≥10× wedge dự kiến
(1 triệu bản ghi, dòng hàng bản ghi riêng, aggregate báo cáo, lọc+sắp xếp+phân trang,
join dòng, ghi đồng thời, đổi định nghĩa, tạo chỉ mục biểu thức trên dữ liệu bẩn).
(b) Đánh giá CEL/JSONLogic vs tự chế: tổng hợp tập hợp, lỗi tiếng Việt, chạy browser,
conformance corpus tiền/làm tròn/null/ngày/chuỗi tiếng Việt. (c) Mô hình hành động khai
báo diễn đạt được ba nghiệp vụ mẫu (duyệt phiếu xuất nhiều dòng, cấp/trừ phép, thu công
nợ) không vòng lặp tự do không. (d) Retest tay editor Từ điển/Dữ liệu gốc (nợ qf85ii,
2–4 giờ) phân biệt gap UI thật hay selector. (e) Chốt wedge + người thiết kế thật cho
cổng GĐ6, ngân sách quy mô bằng số (bản ghi/loại, dòng/chứng từ, đồng thời, độ trễ).

Nghiệm thu/cổng giết: số đo p95 từng phương án lưu trữ ghi cấu hình máy; chênh lệch vượt
ngưỡng định trước thì đổi lựa chọn, không tranh luận khẩu vị. CEL đạt corpus thì dùng
CEL, tự chế bị loại. Hành động khai báo không diễn đạt nổi nghiệp vụ mẫu thì thu hẹp
tham vọng hoặc dừng chương trình. Không có wedge/người dùng sau GĐ0 thì không mở GĐ2+.

Ước tính: code spike 2–3, QA 1–2, UI 0, migration 0, đóng gói 1–2 → **4–7 pw**, lịch 2–3 tuần.

### GĐ1 — Nền bản ghi có kiểu + biểu thức hai phía (đóng gap tổng tiền)

Phạm vi: `recordmodel` + `recordstore` + `expression`; FieldDef mở rộng (reference,
unique, indexed, computed, mặc định biểu thức); bảng `record_instance`/`record_definition`/
`record_relation`; truy vấn đẩy xuống DB; biểu thức theo kết quả GĐ0 + test vector chung;
tổng hợp dòng con; API mới song song API cũ, dữ liệu cũ đọc qua lớp tương thích; computed
server tính lại khi ghi. Chưa gồm: hành động nhiều bước, biến động, phân quyền hàng/trường.

Nghiệm thu: (a) tổng đơn `sum(lines.amount)` đúng browser+server trên corpus ≥300 ca
decimal/null/làm tròn, lệch 0; (b) lọc+sắp xếp+phân trang 1 triệu bản ghi p95 < 300 ms
với chỉ mục khai báo trên PG ghi cấu hình máy (ngưỡng chốt lại theo ngân sách quy mô GĐ0);
(c) định nghĩa/instance qf85ii qua API cũ không đổi hành vi; (d) biểu thức form cũ parse
100%, ca không type-check liệt kê tường minh.

Ước tính: code 10–14, QA 4–6, UI 1–2, migration 2–3, đóng gói 1 → **18–26 pw**, 5–7 tuần.
Điều kiện dừng: truy vấn không đạt p95 ở quy mô wedge → quay lại quyết định lưu trữ D2
với số đo, cân nhắc promotion/bảng vật lý trước khi xây tiếp trên nền sai.

### GĐ2 — Hành động canonical + vòng đời (đóng gap trạng thái nhập tay)

Phạm vi: `dataaction` + máy trạng thái + `data_action_execution`; bước create/update/
delete/transition/assert/startProcess/signalEvent/bot; giao dịch một thể, khoá thứ tự id,
idempotency+replay, governor, dry-run, test headless, biểu diễn diff được; adapter nút
form/page + nộp biểu mẫu + `dataActionTask` BPMN/CMMN (adapter chờ bước 7, §6); audit nối
UnifiedAudit. Chưa gồm: biến động/rollup, ghi ngoài qua journal, tự động hoá sự kiện.

Nghiệm thu: (a) duyệt đơn mua bằng hành động+chuyển trạng thái, sửa `status` qua CRUD bị
từ chối; (b) trùng idempotency key 100 lần đồng thời → đúng 1 thực thi, 99 replay;
(c) hành động 5 bước hỏng bước 4 → rollback toàn bộ, không sự kiện/audit rác; (d) hai
hành động sửa cùng bản ghi không mất cập nhật, 409 có hướng dẫn nạp lại; (e) bot cũ qua
executor mới không đổi hành vi; (f) dry-run dự báo đúng tập ghi của lần chạy thật.

Ước tính: code 11–16, QA 5–7, UI 2–4 (cấu hình hành động dạng form, chưa kéo-thả),
migration 1–2, đóng gói 1 → **20–30 pw**, 6–8 tuần.
Điều kiện dừng: hành động khai báo phải nới thành vòng lặp tự do mới diễn đạt nổi wedge
→ dừng, quyết lại ranh giới khai báo/code.

### GĐ3 — Quan hệ đầy đủ + rollup + biến động chỉ-ghi-thêm (đóng gap tồn kho)

Phạm vi: ràng buộc reference/duy nhất/chéo trường đầy đủ; `record_movement` +
`record_rollup_state`; trường biến động không sửa trực tiếp; đảo ngược; đối soát nền +
báo cáo lệch; bước `appendMovement`; số dư vật chất hoá + cập nhật nguyên tử có điều
kiện + CHECK DB; chống âm/đua. Chưa gồm: lô/serial/định giá nghiệp vụ, kế toán.

Nghiệm thu: (a) phiếu nhập/xuất tự cập nhật tồn, xuất quá tồn chặn nguyên tử lỗi nêu tồn
hiện có; (b) race 2 phiếu xuất 7+7 trên tồn 10 lặp ≥20 vòng → đúng một qua, tồn cuối 3,
không âm ở mọi lần đọc; 50 luồng xuất đồng thời tồn 10 → đúng 10 thành công; (c) đảo
ngược khôi phục tồn, biến động gốc bất biến, huỷ hai lần không sinh đảo ngược thứ hai;
(d) ≥500 hành động ngẫu nhiên hạt giống cố định → đối soát lệch = 0; cố ý làm lệch vật
chất hoá → đối soát phát hiện đúng bản ghi/mức lệch trong một chu kỳ; (e) xoá mềm còn
reference chặn theo khai báo; (f) rollup dòng cha nóng đo tranh khoá ở quy mô GĐ0.

Ước tính: code 9–13, QA 4–6, UI 1–2, migration 1–2, đóng gói 1 → **16–24 pw**, 5–7 tuần.
Điều kiện dừng: khách/wedge thật cần kế toán hơn core generic → dừng ở GĐ3 bán wedge hẹp,
không xây GĐ4–6 theo giả định.

### GĐ4 — Sự kiện/outbox + gọi hệ ngoài có journal + tự động hoá

Phạm vi: `eventoutbox` + relay + `external_call_journal` + console UNKNOWN; sự kiện bản
ghi chuẩn sang Event Registry; `callService` ghi ngoài sau commit, UNKNOWN/đối soát;
tự động hoá sự kiện/lịch→hành động chống vòng lặp; hợp đồng agent tool (allowlist hành
động đã publish, payload hash đóng băng, executor chung) — chỉ hợp đồng + adapter tối
thiểu, không agent runtime. Chưa gồm: MCP server/client, connector ERP cụ thể.

Nghiệm thu: (a) giết tiến trình giữa commit và relay → sự kiện vẫn phát, nhận dedup không
xử lý hai lần; (b) ghi ngoài timeout → UNKNOWN, không retry mù, đối soát đóng cả hai
chiều; console UNKNOWN có người xử lý được theo sổ tay; (c) chuỗi tự động hoá vòng lặp
cắt ở trần độ sâu có audit; (d) cùng payload qua BPMN/nút/tự động hoá/agent tool cho cùng
kết quả/audit/idempotency.

Ước tính: code 8–12, QA 4–6, UI 1–2 (console UNKNOWN), migration 0–1, đóng gói 1 →
**14–22 pw**, 4–6 tuần. Phụ thuộc P0 secret vault/SSRF cho `callService` ghi ngoài (§6.5).

### GĐ5 — Phân quyền tầng dữ liệu

Phạm vi: `dataaccess` ba mức loại/hàng/trường, predicate hàng xuống SQL, fail-closed mặc
định, migration quyền tương đương `allowedGroups`; áp cho đọc/ghi/hành động/sự kiện/xuất/
aggregate; SoD khai báo trên hành động (người tạo không tự duyệt — cơ chế generic, chính
sách là cấu hình); quyền gọi + phạm vi dữ liệu của hành động kiểm tĩnh+động. Chưa gồm:
ABAC biểu thức tuỳ ý ngoài thuộc tính Identity/org đã có.

Nghiệm thu: (a) ma trận actor × thao tác × bề mặt (UI/API/BPMN/agent/Excel/aggregate)
không ô rò rỉ, QA đối kháng độc lập; gọi API trực tiếp bị chặn không rò trong lỗi;
(b) predicate hàng không làm p95 GĐ1 vượt 2×; (c) tenant A không đọc/ghi/đoán id tenant B
mọi bề mặt, 404 thống nhất; (d) trường ẩn vắng trong sự kiện/xuất; (e) hành động hệ thống
không leo thang qua tham số id tenant khác/số âm/trường cấm.

Ước tính: code 7–9, QA 3–5, UI 1–2, migration 1, đóng gói 0–1 → **12–18 pw**, 4–5 tuần.
Phụ thuộc cứng P0 fail-closed identity: xây trên danh tính còn system-bypass thì nghiệm
thu vô nghĩa.

### GĐ6 — Builder + Excel/in/báo cáo + template nghiệm thu

Phạm vi: builder UI loại bản ghi/trường/quan hệ/vòng đời/hành động/rollup/biến động/
quyền (form cấu hình + kéo-thả nơi đáng, không JSON tay); sửa gap define-by-UI dictionary/
master-data theo kết quả retest GĐ0; Master Data hội tụ loại bản ghi tham chiếu; Excel
nhập/xuất qua hành động theo lô; mẫu in + báo cáo adapter; template quản lý mini đóng gói
cấu hình mẫu gồm cấu hình lô hàng chứng minh biến động đủ sâu; template ngày phép mẫu.
Chưa gồm: BI kéo-thả đầy đủ, đa ngôn ngữ ngoài VI/EN.

Nghiệm thu — cổng đóng chương trình (§8): (a) người không viết core dựng lại toàn bộ
template mini chỉ bằng UI, 0 vòng API, 0 JSON dán tay, Playwright + screenshot desktop/
mobile, pageerror 0; (b) hai miền ngoài ERP cùng nguyên thuỷ; (c) nhập Excel 10.000 dòng
có dòng lỗi → báo đúng dòng, dòng tốt vào đủ, chạy lại không nhân đôi; xuất 50.000 dòng
< 60 giây đúng tổng; (d) in/xuất không vượt quyền GĐ5; (e) người thiết kế thật dựng miền
lạ không báo trước, ≥2/3 hoàn thành trong 4 giờ (ngưỡng product/QA đề xuất).

Ước tính: code 6–9, QA 3–5, UI 5–7, migration 1–2, đóng gói 1 → **16–24 pw**, 5–7 tuần.
Điều kiện dừng: builder phình thành dự án UI riêng → cắt in/báo cáo ra sau, giữ cổng
template-chỉ-bằng-UI; core đạt kỹ thuật nhưng người thiết kế không dựng nổi thì kết luận
tách riêng "builder chưa đạt sản phẩm", không trộn thành ĐẠT.

### 4.1 Tổng, lịch, chưa gồm gì

| Giai đoạn | pw | Lịch 4 FTE |
|---|---|---|
| GĐ0 spike cổng giết + wedge | 4–7 | 2–3 tuần |
| GĐ1 nền bản ghi + biểu thức | 18–26 | 5–7 tuần |
| GĐ2 hành động + vòng đời | 20–30 | 6–8 tuần |
| GĐ3 rollup + biến động | 16–24 | 5–7 tuần |
| GĐ4 sự kiện/outbox/journal | 14–22 | 4–6 tuần |
| GĐ5 phân quyền dữ liệu | 12–18 | 4–5 tuần |
| GĐ6 builder + adapter + template | 16–24 | 5–7 tuần |
| **Tổng** | **100–151 pw** | **32–46 tuần tuần tự** |

Chồng lấn an toàn (GĐ4 relay sau hợp đồng outbox GĐ2; builder từng phần sau hợp đồng định
nghĩa từng giai đoạn; QA thăm dò song song refactor) rút lịch còn khoảng **28–40 tuần**.
Thêm người không rút tuyến tính: đường găng là hợp đồng + QA đối kháng. Chưa gồm: P0
production, AI/MCP runtime, kế toán/định giá/đa tiền tệ (tầng ứng dụng), BI, offline,
sharding, pentest ngoài, đào tạo/hỗ trợ khách, vận hành đối soát UNKNOWN dài hạn.
Quy tắc ngón tay cái adversarial: engine thường chỉ 1/3–1/2 chi phí tới dùng thật; khoảng
trên đã tách QA/UI/migration/đóng gói nhưng vẫn phải đọc là ước tính trước spike GĐ0,
chốt lại sau GĐ0 bằng số đo.

## 5. Migration và tương thích ngược

- Định nghĩa cũ đọc nguyên trạng; công cụ chuyển đổi một chiều sinh `record_definition`
  v1 tương đương (trường mới mặc định = hành vi cũ, quyền sinh tường minh từ
  `allowedGroups`), chạy khô báo cáo trước, không ghi đè định nghĩa cũ. Phân loại thay
  đổi tương thích/không tương thích trong mô hình; migration định nghĩa là hành động dữ
  liệu có version, chạy khô được, đảo ngược được, đo trên bản sao dữ liệu thật.
- Dữ liệu cũ: `do_instance` chuyển theo lô kiểm đếm + checksum, giữ `business_key`/
  `external_id`, `data_json` → `data jsonb`; dual-read một chu kỳ, **không dual-write**;
  cắt chuyển theo tenant cửa sổ bảo trì ngắn, rollback trỏ lại bảng cũ chưa xoá.
- Ma trận version hành động × định nghĩa dữ liệu × instance BPMN đang chạy × form: quy
  tắc vá khẩn cấp hành động đã đóng băng (ai duyệt, instance đang chạy đổi theo không)
  viết trước GĐ2, không chờ sự cố. Nâng cấp template khách đã tuỳ biến: merge ba chiều
  là bài toán riêng, cổng GĐ6 kiểm nâng cấp template có dữ liệu + tuỳ biến không mất dữ
  liệu, có đường lùi.
- API cũ giữ tối thiểu hai chu kỳ phát hành sau GĐ6, deprecated trong tài liệu, không đổi
  mã lỗi/trường trả về; `dataObjectTask` giữ nguyên, `dataActionTask` là task mới; biểu
  thức form cũ parse tương thích; Form/Page schema không đổi. Flyway forward-only; mỗi
  migration có script kiểm chứng sau chạy; không hứa down-migration cho biến động đã ghi,
  đường lùi là backup đã diễn tập ở P0.

## 6. Đường găng: refactor bước 6–8, P0, AI/MCP

### 6.1 Trạng thái refactor và biên core chạm vào

Tại 2026-12-23 14:17 ICT: bước 6 lát 6b Senior QA PASS 13:57, còn QA đối kháng 6b rồi
integrator tổng hợp checkpoint đóng bước 6; phạm vi 6c chờ Toàn chốt. Bước 7 tách god
class (`WorkTaskService` 3.649 dòng, `ModelTypeTaskCompiler` 4.899, `BpmnValidator`
4.888), bước 8 Maven module + package (kèm quyết định tên package gốc thay
`com.example.spike`, folder cha theo tầng hay phẳng — chờ Toàn, chốt trước bước 8).

Core generic chạm đúng biên đang dời:

- **Bước 6** tách `modeltypes3` → `usermodel` + `businessapimodel` + `testmodel`, hạ tầng
  định nghĩa versioned về `design`. `recordmodel`/định nghĩa hành động là model type mới:
  xây trước checkpoint đóng bước 6 là đăng ký vào `modeltypes3` sắp tách rồi dời theo,
  sửa hai lần đúng chỗ đăng ký/validator/compiler.
- **Bước 7**: `ModelTypeTaskCompiler` là nơi `dataActionTask` cắm vào BPMN/CMMN,
  `BpmnValidator` quyết validate extension element, `WorkTaskService` là bề mặt Work mà
  adapter nộp biểu mẫu/nút bấm đi qua. Viết adapter trước bước 7 là viết vào god class
  sắp bị xẻ — xung đột merge gần chắc chắn, khó review.
- **Bước 8**: mọi module core mới đổi package + khai báo Maven. Xây sau bước 8 được biên
  module ép phụ thuộc một chiều; xây trước phải trả chi phí dời cơ học chạm mọi file.

### 6.2 Chờ bước nào, vì sao

| Phần core | Chờ | Lý do |
|---|---|---|
| Đăng ký model type `recordmodel`/`dataaction`, validator định nghĩa | Checkpoint đóng bước 6 + chốt phạm vi 6c | Hạ tầng định nghĩa + nơi đăng ký đang dời |
| Adapter BPMN/CMMN `dataActionTask`, validate extension | Bước 7 (lát `ModelTypeTaskCompiler` + `BpmnValidator`) | God class đích cắm adapter sắp tách |
| Adapter Work/nộp biểu mẫu, kịch bản UI Work/form builder đóng cổng | Bước 7 (lát `WorkTaskService`) | Bề mặt Work đang tách; nghiệm thu trước là thăm dò |
| Package/Maven cuối của 7 module core | Bước 8 hoặc quyết định package sớm D7 | Tránh đổi package toàn core lần nữa |
| GĐ5 phân quyền dữ liệu | P0 fail-closed identity | §4 GĐ5 |
| `callService` ghi ngoài GĐ4 | P0 secret vault + SSRF guard | §3.6 |
| Hợp đồng agent tool | Không chờ AI/MCP; AI/MCP chờ hợp đồng này | §6.6 |

Điểm quyết định theo **sự kiện** (checkpoint bước 6, chốt 6c, hình dạng sau bước 7),
không theo ngày đoán. Rủi ro chờ là 6c/7/8 phình hoặc đổi phạm vi; rủi ro không chờ là
xung đột **ngữ nghĩa** — refactor đổi hành vi biên (thứ tự kiểm quyền, compile model,
đường ghi) trong khi core giả định hành vi cũ, merge xanh test xanh từng nhánh hợp lại sai.

### 6.3 Làm song song an toàn ngay

Không chạm biên đang dời, làm ngay không cần chờ refactor:

- Toàn bộ **GĐ0 spike** ngoài cây chính (benchmark lưu trữ, CEL, hành động khai báo) —
  mã vứt đi có hạn, không lén thành code sản phẩm phải merge.
- Đặc tả + conformance corpus biểu thức và bản TypeScript phía frontend `formspike`
  (ngoài phạm vi bước 6–8 backend); AST JSON là hợp đồng ổn định bất kể package Java.
- Hợp đồng JSON định nghĩa loại bản ghi/trường/hành động/vòng đời + fixture template mini
  dạng cấu hình + oracle tính tay + kịch bản QA/Playwright khung.
- Retest tay gap define-by-UI dictionary/master-data; kiểm chứng wedge/người dùng.
- Thiết kế + kiểm chứng P0 identity/SSRF/secret ở mức core sẽ cần.

An toàn giả, cấm: "chỉ thêm module mới" (vẫn phải cắm compiler/work/form/identity);
"viết theo interface chưa chốt" (bước 7 đổi chính interface); "làm trên cây đóng băng
rồi port" (port là viết lại + merge ngữ nghĩa); "builder UI song song" (chốt mô hình
canonical bằng UI vô tình); sửa `dataobject`/`action` tại chỗ theo hướng core mới khi
hai đội cùng một biên; đăng ký model type mới vào `modeltypes3`.

### 6.4 Chi phí rebase/merge nhánh riêng, thời điểm khởi động

Nhánh core Java riêng sống song song refactor, chi phí tích hợp theo mốc merge (ước tính
architect; adversarial cho rằng thường bị đánh giá thấp vì rebase lặp + test lại toàn bộ
+ nút cổ chai người giữ ngữ cảnh hai nhánh + snapshot push qua connector không propagate
deletion tốt):

- Merge sau checkpoint bước 6 (khuyến nghị): xung đột đăng ký model type + `design`,
  **1–2 pw** + differential API.
- Sống qua bước 7: hoãn adapter như §6.2 thì **2–3 pw**; đã viết adapter thì cao hơn.
- Sống qua bước 8: đổi package cơ học toàn core + Maven + test kiến trúc **3–5 pw** +
  hồi quy đầy đủ. Nhánh càng dài càng đắt.

Khuyến nghị: ngay bây giờ GĐ0 + §6.3 (4–7 pw, không cần quyết định chặn ngoài D6);
code Java GĐ1 sau checkpoint bước 6 + chốt 6c; executor/giao dịch GĐ2 không chờ bước 7,
adapter BPMN/CMMN/Work chờ lát bước 7 liên quan; khai báo Maven khi bước 8 có quyết
định package — nếu bước 8 trượt quá một quý, xây core trên package hiện tại chấp nhận
3–5 pw dời, đừng để core chờ vô hạn vì refactor. Mọi ước tính song song cộng chi phí
rebase/merge/test lại tường minh, nêu chủ sở hữu merge.

### 6.5 Phụ thuộc P0 production

P0 là cổng riêng ngoài 100–151 pw. Phụ thuộc cứng: GĐ5 chờ fail-closed identity (đóng
dev-header/system-bypass, lỗ identity rỗng-thành-hệ-thống, SpEL); `callService` ghi ngoài
GĐ4 chờ secret vault + SSRF/egress; nghiệm thu tải/đồng thời GĐ1/GĐ3 cần staging
PostgreSQL thật + backup/restore diễn tập để số đo có nghĩa; tenant isolation kiểm ở
tầng ứng dụng (§8) không thay P0 hạ tầng. Làm song song với dữ liệu giả được: GĐ0–GĐ3
trên môi trường kiểm soát, template nghiệm thu, builder. Không được: mở hành động hệ
thống/`callService` ghi ngoài cho dữ liệu thật trước P0 tương ứng. Bán wedge trên core
trước P0 là quyết định kinh doanh của Toàn, không mặc định kỹ thuật.

### 6.6 Điểm giao AI Agent/MCP

Hành động canonical là nền cho agent tool, khớp kế hoạch AI Agent/MCP 2026-12-23: agent
không cầm tool ghi trực tiếp, chỉ đề xuất hành động đã publish trong allowlist, payload
đóng băng hash, phê duyệt người gắn hash, executor dùng chung, idempotency/journal
UNKNOWN/đối soát dùng chung một cơ chế. Ranh giới an toàn nằm ở quyền gọi + phạm vi dữ
liệu của hành động + payload đóng băng + người duyệt, không nằm ở "không có tool ghi"
(agent gọi được hành động là ghi gián tiếp — R-§B). Thứ tự đúng: hợp đồng hành động
GĐ2/GĐ4 trước, agent platform sau; làm agent trước phải dựng journal/idempotency riêng
rồi hợp nhất — bài học hai hệ SLA song song. Wedge hoá đơn 3-way matching chạy được trên
GĐ2+GĐ4 không chờ GĐ5/GĐ6 nếu pilot kiểm soát; MCP client/server vẫn theo kế hoạch AI riêng.

## 7. Builder UI

Người thiết kế định nghĩa bằng UI ít text, icon rõ nghĩa, câu tiếng Việt nghiệp vụ,
không JSON/UUID/mã lỗi/thuật ngữ kỹ thuật (rollup/outbox/idempotency không lộ ra UI).
Thuật ngữ chốt: Hồ sơ/Biểu mẫu/Trang mẫu/Tổng quan. Mỗi builder là sản phẩm con có trạng
thái rỗng/một mục/danh sách ngắn/dài, mobile, i18n VI/EN, lỗi có con số + hướng xử lý —
ước tính tách riêng trong GĐ6, không gộp một dòng UI (tiếp nhận R9).

- **Quan hệ/ràng buộc**: chọn đối tượng đích từ danh sách, chọn hành vi khi xoá bằng
  icon+câu ngắn; ràng buộc duy nhất/phạm vi/bắt buộc theo trạng thái bằng bộ chọn, điều
  kiện chặn bằng câu mẫu "Không cho … khi …" kèm thông điệp lỗi người thiết kế tự viết.
- **Hành động**: danh sách bước dạng thẻ icon + câu tóm tắt ("Trừ tồn theo phiếu",
  "Chuyển trạng thái Đã duyệt"), cấu hình từng bước bằng form chọn trường/biểu thức có
  gợi ý và kiểm kiểu ngay; nút chạy thử dry-run hiện sẽ ghi gì trước khi publish;
  diff version xem được như văn bản.
- **Rollup/biến động**: chọn nguồn tổng hợp từ quan hệ/dòng con bằng bộ chọn; trường
  biến động hiển thị lịch sử biến động, không có ô sửa số dư; đảo ngược là hành động
  "Huỷ" sinh biến động ngược, người dùng không thấy cơ chế.
- **Máy trạng thái**: sơ đồ trạng thái/chuyển đổi kéo-thả tối giản, gắn hành động/quyền
  theo chuyển đổi bằng bộ chọn vai trò.
- **Phân quyền**: ma trận vai trò × loại bản ghi, điều kiện hàng bằng câu mẫu
  ("chỉ chi nhánh của tôi"), trường ẩn/chỉ-đọc theo vai; trình mô phỏng "xem như vai trò X".
- Kiểm chứng: Playwright + screenshot desktop 1440×900/mobile 390×844 từng bước, trạng
  thái một mục/danh sách ngắn, icon đoán được không cần hover, pageerror 0, vòng kiểm tay
  người thiết kế thật ở GĐ6. Dán JSON không tính là dựng bằng UI.

## 8. Kiểm chứng và nghiệm thu generic

Định nghĩa đạt: dựng miền mới chỉ bằng cấu hình UI, 0 vòng API, 0 code/endpoint/bảng
riêng theo miền, oracle lệch 0, mọi bất biến xanh. Một bất biến đỏ (nguyên tử, race,
idempotency, tenant, phân quyền) = giai đoạn không đạt. Phải code riêng ở miền nào thì
ghi thất bại ở nguyên thuỷ nào, không "đạt có điều kiện".

### 8.1 Ba miền nghiệm thu

- **Mua/bán/kho/hoá đơn** dựng lại template qf85ii 11 bước chỉ bằng UI: 9 đối tượng +
  quan hệ chọn từ danh sách; trường có kiểu chặn nhập sai; tổng tiền tự cộng dòng khớp
  oracle từng đồng kể cả sửa qua API (server không tin browser); duyệt BPMN gắn hành
  động, đơn nháp không sinh phiếu; phiếu nhập/xuất ghi biến động cộng/trừ tồn; chặn âm
  kho nguyên tử lỗi nêu tồn hiện có; huỷ bằng đảo ngược, huỷ hai lần bị chặn; hoá đơn
  thu từng phần rollup số còn phải thu, thu vượt bị chặn, trạng thái tự chuyển; KPI
  Tổng quan khớp oracle lệch 0; in/Excel khớp màn hình không lộ UUID.
- **Ngày phép**: cấp 12 → duyệt đơn 3 ngày còn 9 → đơn 10 ngày chặn bởi cùng cơ chế điều
  kiện chặn như âm kho → huỷ hoàn 12; nửa ngày/vắt kỳ là cấu hình, không diễn đạt được
  thì ghi giới hạn nguyên thuỷ; quản lý duyệt phòng mình, nhân viên xem số dư của mình.
- **Công nợ**: dư nợ biến động hai chiều, hạn mức tín dụng là điều kiện chặn generic,
  vượt hạn mức là cấu hình phân quyền + audit người duyệt vượt; đối soát cuối kỳ lệch 0.
- **Chống generic giả**: QA đề xuất miền lạ thứ ba không báo trước (mượn sách/đặt phòng),
  dựng chỉ bằng cấu hình trong giới hạn thời gian; bảng nguyên thuỷ × miền nộp kèm;
  nguyên thuỷ mới ở miền sau phải kiểm chứng ngược miền trước.

### 8.2 Bất biến

Nguyên tử nhiều hiệu ứng (giết giữa chừng: tất cả hoặc không gì, không biến động mồ côi);
race đồng thời §4 GĐ3; idempotency bấm đúp/F5/retry/timeout/huỷ hai lần; điều kiện chặn
generic qua sáu trường hợp (âm kho, vượt phép, vượt hạn mức, thu vượt, đơn chưa duyệt,
trùng duy nhất theo chi nhánh) cùng cơ chế không nhánh code miền; đối soát rollup/biến
động lệch 0 sau ≥500 hành động ngẫu nhiên; phân quyền chi nhánh/trường/hành động chặn ở
API kể cả Excel/aggregate; tenant isolation 404 thống nhất; audit diff dựng lại lịch sử
phiếu nháp→duyệt→huỷ; outbox đúng một lần phía nhận; governor limits chặn hành động đốt
tài nguyên; biểu thức conformance khớp ba bề mặt.

Hiệu năng quy mô mục tiêu đề xuất product/QA, cần Toàn chốt ở GĐ0: 100.000 bản ghi/đối
tượng chính, 1.000.000 biến động, danh sách tìm kiếm+lọc+pager p95 < 1 giây; đơn 200
dòng tổng tiền p95 < 2 giây; 50 người đồng thời, 10 hành động duyệt/giây, không 5xx,
p95 hành động < 2 giây; đối soát 1 triệu biến động < 5 phút không khoá thao tác thường;
xuất Excel 50.000 dòng < 60 giây. Đo hạt giống cố định, p50/p95/p99, lặp 3 lấy lần xấu
nhất, ghi cấu hình máy/DB/build; không đạt không tự động là generic thất bại nhưng chặn
tuyên bố pilot ở quy mô đó.

QA đối kháng theo charter dự án: equivalence class biên/trạng thái/quyền/thời gian/đồng
thời/lặp; actor thật gồm kế toán kho, quản lý, nhân viên chi nhánh khác, admin tenant
khác, người thiết kế không phải dev core; oracle tính tay lập trước độc lập; tối đa hai
vòng sửa–retest, bất biến tenant/phân quyền đỏ hoặc phải code riêng ở miền ngoài ERP là
dừng leo thang. Biên bản mỗi giai đoạn: commit + gate/hợp đồng + mức kết luận thăm dò/
đóng cổng, bảng bước × tiêu chí × bằng chứng, số vòng API/code riêng, bảng nguyên thuỷ
× miền, finding/carry-over, thời gian dựng, pageerror. Thiếu mục = chưa đóng cổng.
Nghiệm thu trên nền refactor đang dời ghi nhãn commit/hợp đồng; đóng cổng chỉ trên build
sau checkpoint tương ứng, hồi quy sau bước 7/8 bắt buộc (1–2 pw trong cột QA).

## 9. Quyết định cần Toàn chốt

### 9.1 Chặn khởi động

Chốt trước code Java GĐ1; riêng GĐ0 chỉ cần D6 và đồng ý spike vứt đi.

| # | Quyết định | Khuyến nghị architect |
|---|---|---|
| D1 | Chương trình core generic theo cổng 100–151 pw, hay vá hẹp 2 gap template? | Chương trình theo cổng, quyền dừng từng giai đoạn; vá hẹp tồn kho không hành động/giao dịch sẽ thành code nghiệp vụ cứng phá generic. Nếu không có wedge/người dùng sau GĐ0, dừng ở GĐ0 |
| D2 | Lưu trữ bảng chung JSONB + chỉ mục biểu thức, không bảng vật lý từng loại? | Đồng ý có điều kiện: GĐ0 benchmark đối đầu + đường promotion trường nóng; số đo trượt thì đổi, không giữ giáo điều |
| D3 | Mọi ghi nghiệp vụ qua hành động canonical, CRUD là hành động sinh sẵn? | Đồng ý — không đường ghi vòng thì audit/sự kiện/quyền không bao giờ đủ |
| D4 | Trường biến động không sửa trực tiếp, chỉ append + đảo ngược? | Đồng ý — cơ chế generic thay sổ cái; sửa trực tiếp số dư là mất đối soát |
| D5 | Phân quyền dữ liệu fail-closed mặc định, đổi hành vi `allowedGroups` rỗng? | Đồng ý, migration sinh quyền tương đương tường minh |
| D6 | PostgreSQL thật dev/test core, H2 chỉ module cũ? | Đồng ý — JSONB/chỉ mục biểu thức không giả lập trung thực trên H2 |
| D7 | Package gốc + Maven module core chốt sớm cùng bước 8, hay xây trên `com.example.spike` rồi dời 3–5 pw? | Chốt sớm nếu bước 8 bắt đầu trong ~4 tuần sau bước 6; ngược lại xây rồi dời, đừng chặn core |
| D8 | Wedge + người thiết kế thật cho cổng nghiệm thu là miền/ai? | Chốt trước mở GĐ2; GĐ0 làm song song trong lúc chốt. Không wedge thì không chương trình |
| D9 | Ngân sách quy mô hiệu năng (§8.2) có phải mục tiêu pilot không? | Chốt con số ở GĐ0; mọi tranh luận lưu trữ/rollup neo vào số này |

### 9.2 Hoãn theo dữ liệu

Trần chỉ mục biểu thức/tenant và chính sách tạo chỉ mục (sau spike GĐ1); rollup đồng bộ
vs bất đồng bộ độ trễ khai báo (mặc định đồng bộ, đổi khi quan hệ quá lớn đo được); độ
sâu reference biểu thức một cấp và tổng hợp n-n (khi template thật cần, kèm corpus);
builder kéo-thả đầy đủ vs form cấu hình (GĐ6 theo thời gian dựng template; cổng là chỉ
bằng UI, không phải kéo-thả); hội tụ Master Data và tắt API cũ (sau GĐ6 theo lượng dùng);
lô/serial/định giá/đa tiền tệ/kế toán (tầng ứng dụng khi khách kéo); thời hạn lưu
idempotency key và SLA xử lý UNKNOWN (theo vận hành pilot).

## 10. Dissent của adversarial reviewer và cách xử lý

Adversarial reviewer kết luận gốc: chưa nên duyệt xây core generic như một chương trình
trước khi có wedge/người dùng, đóng define-by-UI và P0. Architect tiếp nhận phần lớn
thành cổng GĐ0/điều kiện tiên quyết, nhưng giữ quyết định chương trình theo cổng nếu
Toàn chốt D1/D8. Từng dissent ghi nguyên ý, kèm xử lý:

| # | Dissent | Xử lý của architect |
|---|---|---|
| D1 | Chưa wedge/người dùng cam kết; generic trước là nền tảng không ai dùng | **Tiếp nhận**: GĐ0 + D8, không mở GĐ2+ khi chưa wedge; chương trình chỉ chạy khi Toàn chốt định vị |
| D2 | "Không sinh bảng vật lý" là giáo điều chưa đo; cần benchmark đối đầu + promotion | **Tiếp nhận**: D2 có điều kiện, GĐ0 benchmark cổng giết, promotion bắt buộc trong thiết kế §3.2 |
| D3 | Tự chế biểu thức hai/ba bộ máy là mặc định sai; CEL phải bị loại bằng bằng chứng | **Tiếp nhận**: GĐ0 đánh giá CEL trước, tự chế chỉ khi spike chứng minh thư viện không đạt; conformance corpus ba bề mặt |
| D4 | Một mô hình hành động mọi bề mặt che giấu khác biệt ngữ nghĩa; adapter không xoá khác biệt | **Tiếp nhận một phần**: một executor + hợp đồng adapter riêng khai báo ngữ cảnh/giao dịch/lỗi; hành động thu hẹp khai báo. Dissent còn lại: reviewer cho rằng vẫn là nhiều mô hình giấu trong một — kiểm chứng ở GĐ2/GĐ4 tiêu chí cùng payload mọi bề mặt |
| D5 | Đối soát nền không tạo đúng đắn; số dư đúng tại giao dịch bằng vật chất hoá + cập nhật nguyên tử + CHECK DB | **Tiếp nhận toàn bộ**: §3.2/§3.5, đối soát là lưới thứ hai |
| D6 | Hành động vòng lặp/điều kiện/truy vấn/gọi dịch vụ là ngôn ngữ lập trình; không diff/test/debug/governor từ đầu thì không gọi khai báo | **Tiếp nhận**: thu hẹp khai báo, vượt khai báo là code; diff/test headless/dry-run/governor/trace bắt buộc GĐ2 |
| D7 | Quyền hệ thống cho hành động là leo thang quyền (tiền lệ Mendix microflow vòng entity access); P0 chưa đóng không mở hành động hệ thống | **Tiếp nhận**: quyền gọi + phạm vi dữ liệu khai báo, không quyền hệ thống vô hạn; GĐ5/`callService` chờ P0 tương ứng |
| D8 | Excel/in ấn/báo cáo không phải adapter nhẹ, là sản phẩm con ước tính riêng | **Tiếp nhận**: §3.6/GĐ6 tách ước tính, điều kiện cắt in/báo cáo nếu builder phình |
| D9 | Builder UI là chi phí lớn nhất chưa chứng minh; define-by-UI còn partial qf85ii | **Tiếp nhận**: retest GĐ0, builder từng phần theo hợp đồng, cổng người thiết kế thật GĐ6, kết luận builder tách riêng |
| D10 | Mở nhánh code core trước checkpoint bước 6 + chốt 6c là tốc độ giả; chi phí rebase/merge/test lại qua 7–8 phải trong ước tính; spike phải vứt đi có hạn | **Tiếp nhận**: §6.2–6.4, cấm an toàn giả liệt kê tường minh, chi phí merge theo mốc + chủ sở hữu merge |
| D11 | Cổng tự chấm "đã xây xong/test xanh" không phải cổng bằng chứng; cổng đo người dùng/dữ liệu/đồng thời thật, điều kiện giết viết trước | **Tiếp nhận**: mọi giai đoạn §4 có nghiệm thu đo được + điều kiện dừng; §8 định nghĩa đạt |

Điểm architect **không** theo reviewer: reviewer đề xuất chỉ tổng quát hoá phần bị ép
bởi ít nhất hai miền sau wedge, tức hoãn chương trình core. Architect giữ chương trình
theo cổng vì hai miền nghiệm thu (kho + ngày phép/công nợ) đã được chỉ định trước làm
thước generic, và GĐ0/GĐ1 (biểu thức, nền bản ghi) có giá trị độc lập đóng gap qf85ii
kể cả khi dừng sau đó. Nếu Toàn không chốt D1/D8, khuyến nghị của reviewer thắng mặc định:
chỉ làm GĐ0 + vá hẹp có ý thức.

## 11. Tóm tắt báo cáo

Sáu giai đoạn sau spike: GĐ0 spike cổng giết + wedge 4–7 pw; GĐ1 nền bản ghi + biểu thức
18–26 pw đóng gap tổng tiền; GĐ2 hành động + vòng đời 20–30 pw; GĐ3 rollup + biến động
16–24 pw đóng gap tồn kho/chống âm/đồng thời; GĐ4 sự kiện/outbox/journal 14–22 pw;
GĐ5 phân quyền dữ liệu 12–18 pw; GĐ6 builder + Excel/in/báo cáo + template chỉ bằng UI
16–24 pw. Tổng **100–151 pw**, lịch 32–46 tuần tuần tự (28–40 chồng lấn an toàn), đội
4 FTE lõi; chưa gồm P0, AI/MCP, kế toán. Refactor: GĐ0/đặc tả/spike làm ngay song song;
code Java GĐ1 chờ checkpoint bước 6 + chốt 6c; adapter BPMN/CMMN/Work chờ bước 7;
package/Maven theo bước 8 hoặc chấp nhận 3–5 pw dời. Quyết định chặn D1–D9 §9.1, quan
trọng nhất D1 chương trình hay vá hẹp, D8 wedge/người dùng, D2 lưu trữ có điều kiện số
đo, D6 PostgreSQL dev/test. Chưa giao xây dựng.

## Phụ lục 2026-12-23 — Quickwit projection (chốt sau GĐ0)

PostgreSQL là nguồn sự thật và đường nóng của core generic: bản ghi hiện tại, số dư vật chất hoá, hành động canonical, khoá chống đua, ràng buộc. Quickwit không làm system of record (append-only, không transaction/khoá/ràng buộc, độ trễ thấy dữ liệu), mà là lớp chiếu rebuildable trên S3 cho lịch sử dài hạn, movement cũ, tìm kiếm toàn văn bản ghi và báo cáo quét lớn.

Cơ chế chiếu là outbox GĐ4, không CDC: sự kiện ghi cùng giao dịch với thay đổi bản ghi, relay phát ít nhất một lần, consumer Quickwit dedup theo event_id, payload theo allowlist trường. CDC chỉ xét khi cần chiếu dữ liệu legacy không đi qua hành động canonical.

Điều kiện thi công ghi vào GĐ1/GĐ4: chính sách cửa sổ nóng PostgreSQL và archive sang Quickwit; độ trễ chiếu chấp nhận được cho tìm kiếm; phân quyền loại/hàng/trường áp cả ở lớp Quickwit (kết quả search và số tổng cũng là dữ liệu); mất index dựng lại từ PostgreSQL/outbox; tenant tách bằng index riêng hoặc trường tenant có kiểm chứng cách ly. Tên công nghệ không lộ ra UI.
