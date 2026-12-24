# GĐ1 core generic — design thi công (architect trưởng)

> **Phụ lục integrator S0 (2026-12-23, cây `flowable-core-generic` từ
> `main b6b6c9f`):** Flyway record core là **V29** (main đã dùng
> V26–V28), mọi "V26" dưới đây đọc thành V29. Ba module
> expression/recordmodel/recordstore đã sinh (ADR-0002, ngoại lệ tên
> recordmodel), hợp đồng api đóng băng ở S0, corpus 394 ca ở
> `contracts/expression/corpus.json`, đặc tả khung ở
> `docs/expression-spec.md`. Sáu cổng vào đối kháng E1–E6 là điều kiện
> đóng GĐ1 — checklist thi công ở `gd1-checklist.md` cùng thư mục,
> phản biện đầy đủ ở `gd1-adversarial.md`. Ước tính 18–26 pw chưa
> chốt lại cho tới khi probe E2/E5/E3 có số.


Ngày 2026-12-23. Neo: kế hoạch core generic §3 + GĐ1 + phụ lục Quickwit, checkpoint GĐ0
21:30 ICT (JSONB+promotion C2, safe-cast, trigram, biểu thức tự chế AST corpus 394,
hành động khai báo đạt 3/3). Tài liệu này là design để cắt lát dev, chưa phải lệnh xây;
mở GĐ1 vẫn chờ Toàn duyệt. Mọi khái niệm core trung tính nghiệp vụ (§1.2 kế hoạch).

## 0. Cây nền, branch, luật kiến trúc áp dụng

**Kiểm tra cây local 2026-12-23:** không cây local nào chứng minh được là `main b6b6c9f`
— các cây không phải git checkout, và không file `*.muse-github-snapshot-sync.json` nào
chứa `b6b6c9f`. Cây khớp nhất về cấu trúc là `~/workspace/flowable-refactor`: đã qua
bước 8 (38 module `modules/{kernel,core,platform,surface}/`, package phẳng
`com.example.spike.<module>`, Flyway V1–V25, `docs/architect-rules.md` hiệu lực từ bước
8c, 1.439 file Java). `flowable-p0` / `flowable-hub-inspect-gov` / `flowable-sla-fix`
là các bản sao phân kỳ từ cùng nền (lệch so với refactor lần lượt 75/36/230 file ngoài
`target`/`node_modules`) — không dùng làm nền GĐ1, tránh kéo việc của đội khác vào.

**Đề xuất cây/branch riêng:** tạo cây mới `~/workspace/flowable-core-generic` từ snapshot
`main b6b6c9f` qua connector (không copy tay cây refactor), branch `core-generic-gd1`.
Việc đầu tiên của integrator: diff cây mới với `flowable-refactor`, ghi lại phần chênh
(chỉ được là thay đổi sau merge refactor vào main); chênh lệch không giải thích được =
dừng, báo architect. Mọi ước tính/đường dẫn trong design này neo cấu trúc bước 8; nếu
`b6b6c9f` khác cấu trúc đó, design phải sửa trước khi dev.

Luật `docs/architect-rules.md` áp nguyên văn, các điểm chạm GĐ1:

- Module mới sinh bằng `tools/arch/new-module`, dòng index `modules/README.md` + entry
  root pom + `package-info.java` cùng diff; không có dòng index = chưa tồn tại (§7).
- `<module>.api` phẳng là cửa duy nhất; class hợp đồng/DTO `record`/exception vocabulary
  ở `api`, use-case `application`, logic thuần `domain`, persistence `infrastructure`,
  controller `http` (§2). Cấm tham chiếu `*Controller`/`ApiPaths` module khác.
- Import trực tiếp = khai trực tiếp trong pom; thư viện ngoài mới phải thêm hàng
  `tools/arch/import-artifact.tsv` (§4). Version chỉ ở root pom.
- Đồ thị acyclic; cạnh mới ngoài allowlist §3 cần ADR — design này **không** cần cạnh
  surface→surface hay core-nội bộ mới (cả ba module ở platform), nên không sửa allowlist.
- Đóng đợt bằng `tools/arch/arch-gate` xanh, output ghi vào báo cáo đợt (§9).
- Tên module: danh từ năng lực số ít viết liền; hậu tố `model` bảo vệ cho model-type
  (§6) — `recordmodel` **không phải** model-type của Design mà là mô hình định nghĩa loại
  bản ghi. Đây là điểm dễ nhầm tên thật: architect giữ tên theo kế hoạch §3.1 nhưng ghi
  rõ trong index "không chịu: đăng ký model type trong Design (GĐ6)"; nếu Toàn muốn đổi
  tên (vd `recorddefinition`) thì đổi trước lát S0, sau đó tên đóng băng.

## 1. Ba module phẳng, tầng, phụ thuộc một chiều

Cả ba ở **platform**, nhóm index "Dữ liệu, nội dung & truy vấn" (nhóm 7 → 10 module;
chưa chạm trigger C ">10", nhưng module platform tiếp theo vào nhóm này sẽ chạm —
ghi nhận, không tự chuyển gói C).

| Module | Đường dẫn | Trách nhiệm | Không chịu |
|---|---|---|---|
| `expression` | `modules/platform/expression` | AST + parser + type-checker + evaluator biểu thức có kiểu phía server; đặc tả ngữ nghĩa + corpus chung là hợp đồng | Lưu trữ, schema bản ghi cụ thể, SQL |
| `recordmodel` | `modules/platform/recordmodel` | Định nghĩa loại bản ghi + trường có kiểu (mở rộng dictionary), vòng đời draft/publish đóng băng, phân loại tương thích, validator định nghĩa | Lưu instance, truy vấn, builder UI |
| `recordstore` | `modules/platform/recordstore` | Lưu trữ bản ghi JSONB + promotion + chỉ mục khai báo, CRUD có version/xoá mềm, truy vấn đẩy xuống DB, change log | Hành động nhiều bước (GĐ2), phân quyền hàng/trường (GĐ5), sự kiện/outbox (GĐ4) |

**DAG chốt (khác thứ tự liệt kê ở kế hoạch §3.1, có lý do):**

```
kernel ──< expression ──< recordmodel ──< recordstore
datadictionary ──────────< recordmodel    recordstore ──> expression, kernel
```

- `expression` chỉ phụ thuộc `kernel` (+ jackson). Type-checker không import schema bản
  ghi; nó nhận `SchemaView` — interface trong `expression.api` (tra cứu kiểu trường,
  kiểu phần tử tập con, kiểu reference một cấp) do `recordmodel` cài đặt. Lý do: biểu
  thức còn được `form` dùng (GĐ1 lát B) mà không kéo theo recordmodel; và tránh vòng
  `expression ↔ recordmodel` mà kế hoạch §3.1 để ngỏ (FieldDef chứa biểu thức, biểu thức
  cần schema). Biểu thức trong định nghĩa lưu dạng **chuỗi mờ + hash AST**; parse/
  type-check diễn ra ở `recordmodel` khi validate/publish, `datadictionary` không biết
  biểu thức tồn tại.
- `recordmodel` → `expression`, `datadictionary`, `kernel`. Không → `design` (surface):
  đăng ký model type/builder là GĐ6; GĐ1 định nghĩa soạn qua API JSON. Platform không
  được phụ thuộc surface theo luật tầng, nên chiều ngược lại (design → recordmodel) mới
  là đường GĐ6.
- `recordstore` → `recordmodel`, `expression`, `kernel`. **Không** tạo module
  `dataaccess` ở GĐ1 (kế hoạch xếp GĐ5); quyền mức loại bản ghi GĐ1 đi qua
  `ActorContext` (§5.3) + `allowedGroups` tương đương cũ, kiểm trong recordstore.
  `dataaction`/`eventoutbox`/`recordadapter` không tạo ở GĐ1 — tạo module rỗng trước
  là nợ index/ratchet không có hợp đồng thật.

Hợp đồng `api` tối thiểu (đóng băng ở lát S0, dev song song chỉ được thêm class nội bộ):

- `expression.api`: `ExpressionAst` (sealed node records + `astVersion`), `ExpressionParser`,
  `TypeChecker` (nhận `SchemaView`), `Evaluator` (nhận `EvalContext`: `$record/$input/
  $currentUser/$now` + nguồn tập con), `ExprType`, `ExpressionException` (error code ổn
  định + thông điệp tiếng Việt), `CostLimits`.
- `recordmodel.api`: `RecordTypeDefinition`, `FieldDef` (recordmodel, §2), `FieldKind`,
  `DefinitionValidator`, `CompatibilityReport`, `RecordDefinitionService` (draft/publish/
  get/list), exception vocabulary.
- `recordstore.api`: `RecordStore` (create/update/delete/get/query/aggregate/children/
  relations), command records (`CreateRecordCommand`… — hình dạng lệnh để GĐ2 executor
  bọc lại, không phải CRUD rời), `RecordQuery` + filter AST, `RecordPage`, `ActorContext`,
  `RecordView`, exception vocabulary.

## 2. FieldDef mở rộng

Hai lớp, không phá lớp cũ:

1. **`datadictionary.api.DataDictionaryDefinition.FieldDef`** mở rộng **additive-only**:
   thêm component tuỳ chọn `referenceType`, `unique`, `indexed`, `searchable`,
   `aggregatable`, `defaultExpression`, `computedExpression`, `minValue`, `maxValue`,
   `onDeleteBehavior` (tất cả nullable/Boolean). Giữ constructor 6-tham-số cũ uỷ quyền
   sang canonical để mọi caller cũ biên dịch nguyên trạng; JSON cũ thiếu trường mới đọc
   thành null/false (`@JsonIgnoreProperties` đã có). Validator dictionary cũ **bỏ qua**
   trường mới — dictionary vẫn là từ vựng kiểu dùng chung cho form/service/dataobject,
   không đổi hành vi. Differential test API dictionary/dataobject là cổng (§7).
2. **`recordmodel.api.FieldDef`** là định nghĩa trường đầy đủ của loại bản ghi, tham
   chiếu `typeRef` vào dictionary (primitive/enum/object/array/contentItem hiện có +
   kind mới ở recordmodel): `name`, `typeRef`, `kind` ∈ {scalar, reference, childCollection,
   relation}, `required`, `unique`, `indexed`, `searchable`, `aggregatable`, `promoted`
   (suy ra, §4.3), `defaultExpression`, `computedExpression`, `constraints`
   (pattern/min/max/requiredWhen biểu thức), `reference` {targetTypeKey, onDelete:
   block|detach|cascadeSoft}, `child` {childTypeKey, orderBy}, `labels` VI/EN, `order`,
   `projectable` (allowlist chiếu Quickwit/outbox sau này, §6), `sensitive` (đánh dấu
   trước cho GĐ5, GĐ1 chỉ lưu, chưa ép).

Quy tắc validator định nghĩa (publish chặn, draft cảnh báo):

- Trần cứng: ≤100 trường/loại, ≤8 trường `indexed` không promotion/loại, ≤2 `searchable`/
  loại, ≤4 slot promotion mỗi kiểu (§4.3); vượt = lỗi publish nêu con số.
- `unique` ⇒ tự `indexed`; `aggregatable` ⇒ promotion bắt buộc (kết luận C2 GĐ0);
  `computed` không `unique` trừ khi vật chất hoá được (§3.3); trường computed qua
  reference một cấp không `indexed/unique/aggregatable`.
- Biểu thức default/computed/constraint parse + type-check theo schema loại; biểu thức
  cũ không type-check được: cảnh báo liệt kê tường minh khi publish, không chặn chạy
  (kế hoạch §3.3) — nhưng biểu thức **mới** viết trong recordmodel phải type-check sạch
  mới publish được. Phân biệt bằng cờ `legacyExpression` do công cụ chuyển đổi gắn.
- Reference chỉ một cấp trong biểu thức (`customer.name`); sâu hơn lỗi type-check.
- Tên trường trùng tên hệ thống (`id/status/tenantId/...`) bị cấm; `status` là cột hệ
  thống, GĐ1 chỉ có giá trị khởi tạo khai báo, chuyển trạng thái là GĐ2 — CRUD sửa
  `status` bị từ chối ngay từ GĐ1 để không tạo dữ liệu phải sửa ngược ở GĐ2.

**Tương thích version:** publish đóng băng bất biến + `content_hash` SHA-256 trên JSON
chuẩn hoá (canonical: sort key, decimal dạng chuỗi). `CompatibilityReport` phân loại
thay đổi so với version published trước: additive (thêm trường tuỳ chọn/có default, thêm
index, nới constraint) publish thẳng; breaking (xoá trường, đổi typeRef, siết required
không default, đổi computed) — GĐ1 **từ chối publish nếu loại đã có instance**, trả danh
sách breaking + số instance; migration định nghĩa tường minh là việc sau GĐ1 (kế hoạch
§5), không hứa ngầm. Instance đọc theo `type_version` của nó; trường mới thiếu trong
JSONB → default/computed khi đọc; trường đã bỏ (ở version sau, khi chưa có instance chặn)
giữ trong JSONB nhưng ẩn khỏi view.

## 3. Schema PostgreSQL (Flyway V26+, chỉ profile postgres)

Flyway hiện chỉ chạy profile `postgres` (`db/migration`, Hibernate validate); H2 dev
ddl-auto + Flyway tắt. GĐ1 giữ nguyên cơ chế: migration mới `V26__record_core.sql`
(+ V27 nếu tách index job), **recordstore dùng JDBC thuần, không JPA entity** — tránh
Hibernate H2 tự tạo bảng JSONB giả và tránh hai hành vi truy vấn (D6). Bean store thật
`@Profile("postgres")`; profile H2 nhận stub ném `RECORD_STORE_REQUIRES_POSTGRES` (503,
thông điệp rõ) để app cũ vẫn boot nguyên trạng. Test recordstore chạy PostgreSQL thật
(Testcontainers — `app/pom.xml` đã có testcontainers-junit-jupiter; thêm artifact
`org.testcontainers:postgresql` qua bảng import-artifact + root pom, integrator sở hữu).

### 3.1 `record_definition`

`id uuid PK, tenant_id text, type_key text, version int, status text (draft|published|retired),
definition_json jsonb, content_hash text, allowed_groups jsonb, created_at/by, published_at/by`,
unique `(tenant_id, type_key, version)`, unique một phần một draft
`(tenant_id, type_key) WHERE status='draft'`, index `(tenant_id, type_key, status)`.

### 3.2 `record_instance`

```
id uuid PK                 -- UUIDv7 sinh ở app (thứ tự thời gian, locality như GĐ0 lưu ý)
tenant_id text NOT NULL
type_key text NOT NULL
type_version int NOT NULL
parent_id uuid NULL        -- dòng con là bản ghi riêng, không lồng mảng JSONB
line_no int NULL
business_key text NULL
external_id text NULL
status text NOT NULL       -- cột hệ thống vòng đời
data jsonb NOT NULL        -- decimal lưu dạng chuỗi JSON, không number (chính xác)
row_version bigint NOT NULL DEFAULT 1
source text NOT NULL       -- ui|api|process|agent|import|migration
created_at/by, updated_at/by, deleted_at/by
prom_text_1..4 text, prom_num_1..4 numeric, prom_ts_1..2 timestamptz, prom_bool_1..2 boolean
```

Chỉ mục nền: `(tenant_id, type_key, status, created_at DESC, id)`,
`(tenant_id, type_key, parent_id, line_no) WHERE parent_id IS NOT NULL`,
unique một phần `(tenant_id, type_key, business_key) WHERE deleted_at IS NULL AND business_key IS NOT NULL`,
unique một phần tương tự `external_id`, GIN `jsonb_path_ops` trên `data`.
Mọi truy vấn sinh vị từ `deleted_at IS NULL` khớp chỉ mục một phần — bẫy Q2a GĐ0
(p95 0,073 → 28,0 ms khi thiếu vị từ) có test hồi quy EXPLAIN riêng (§7).

Kích thước bản ghi: `data` ≤ 256 KB kiểm ở app (lỗi rõ, không cắt ngầm); số dòng con/
cha ≤ 1.000 mặc định khai báo được tới trần biểu thức 10.000 phần tử.

### 3.3 Computed vật chất hoá

Computed trên trường của chính bản ghi + tổng hợp dòng con: **vật chất hoá vào `data`**
khi ghi, server luôn tính lại, giá trị client gửi cho trường computed bị bỏ qua. Ghi
dòng con ⇒ trong cùng giao dịch khoá hàng cha (`SELECT … FOR UPDATE`), tính lại computed
cha, tăng `row_version` cha. Nhờ vậy lọc/sắp xếp/index trên computed dùng chung đường
trường thường, và `sum(lines.amount)` đúng cả khi sửa qua API (gap qf85ii). Computed
qua reference một cấp: tính khi đọc, không vật chất hoá (tránh lệch khi đích đổi),
không index/unique — validator ép ở §2. Tổng hợp dòng con khi ghi nạp tối đa trần phần
tử; vượt trần = lỗi governor rõ, không tính một phần.

### 3.4 `record_relation` + reference đơn trị

`record_relation(from_id uuid, tenant_id, relation_key text, to_id uuid, created_at/by,
PK (from_id, relation_key, to_id))`, index ngược `(tenant_id, to_id, relation_key)`.
Dùng cho quan hệ n-n và quan hệ cần truy vấn ngược. Reference đơn trị nằm trong `data`
(chuỗi UUID) + kiểm tồn tại/cùng tenant/chưa xoá mềm **trong cùng giao dịch ghi**;
hành vi xoá đích theo `onDelete` (mặc định block: xoá mềm đích còn reference sống bị
chặn nêu số lượng; detach/cascadeSoft thực thi trong giao dịch xoá). Kiểm reference
không dựa FK vì đích cùng bảng chung khác loại — ghi rõ đây là ràng buộc tầng ứng dụng
có test race xoá-vs-tạo-reference (§7); FK tự tham chiếu `(id)` không diễn đạt được
"đúng loại đích" nên không giả vờ dùng.

### 3.5 `record_change_log` (audit GĐ1 + mầm outbox/Quickwit)

`seq bigserial PK, tenant_id, record_id, type_key, type_version, op (created|updated|
deleted|restored), changed_fields jsonb, payload jsonb, actor_id, source, at timestamptz`,
index `(tenant_id, seq)`, `(tenant_id, record_id, seq)`. Ghi **cùng giao dịch** với thay
đổi bản ghi; `payload` chỉ chứa trường `projectable` (allowlist §2) trước/sau, không đổ
toàn bộ JSONB. Đây là audit trail của GĐ1 và nguồn rebuild cho projection sau này; GĐ4
relay outbox đọc tiếp từ `seq` này hoặc thay bằng `event_outbox` giữ nguyên seq — quyết
ở GĐ4, GĐ1 không xây relay/Quickwit. Không UPDATE/DELETE ở tầng ứng dụng.

### 3.6 Registry chỉ mục + promotion

`record_field_index(tenant_id, type_key, field_key, kind (expression|trigram|promoted),
slot text NULL, index_name text, status (pending|building|ready|failed|dropped),
dirty_count bigint, last_error text, created_at, ready_at, PK (tenant_id,type_key,field_key,kind))`.
Job nền (một worker, khoá advisory lock theo tenant+type) xử lý hàng `pending`:
kiểm dữ liệu bẩn → `CREATE INDEX CONCURRENTLY` → `ready`; thất bại ghi `last_error`,
không chặn ghi thường. Publish định nghĩa không chờ index xong; truy vấn trên trường
index chưa `ready` vẫn đúng kết quả (chậm hơn) và API định nghĩa lộ trạng thái index
cho người thiết kế thấy — không hứa tốc độ khi chưa ready.

## 4. Truy vấn đẩy xuống DB, promotion, safe-cast, trigram

### 4.1 Biên dịch truy vấn

`RecordQuery`: filter AST (`eq/ne/lt/lte/gt/gte/in/range/contains/startsWith/isNull/
isNotNull/referenceEq/childExists`, `and/or/not` sâu ≤5, nút ≤50), sort (≤3 khoá),
trang keyset cursor (sort + `id`) mặc định, offset tương thích trần 10.000, `count`
riêng cùng vị từ. Biên dịch sang SQL tham số hoá (JdbcTemplate, bind parameter mọi giá
trị — không nối chuỗi giá trị người dùng); trường/op phải thuộc allowlist của định
nghĩa published và hợp kiểu, ngoài allowlist = 400 nêu trường, **không** lọc trong bộ
nhớ, không quét ngầm. Sắp xếp chỉ trên trường hệ thống/promoted/indexed; sắp xếp trường
thường bị từ chối rõ ràng (tránh seq scan trá hình ở quy mô 1M). Aggregate GĐ1 tối
thiểu để chứng minh promotion: `groupBy` một trường promoted/indexed + `count/sum/avg/
min/max` trên trường promoted số; báo cáo đầy đủ là GĐ6. SQL pushdown biểu thức tổng
quát **ngoài GĐ1**: chỉ tập con filter/aggregate trên; ngữ nghĩa `sum` rỗng = 0 của
đặc tả không dịch sang SQL (spike biểu thức §4.5 đã cảnh báo lệch scale/null).

Đường đọc trường theo thứ tự ưu tiên: cột hệ thống → slot promotion → biểu thức chỉ mục
(safe-cast) → `data->>'field'` cast an toàn. Bộ biên dịch chọn đường theo registry
`ready`, không theo khai báo suông.

### 4.2 Safe-cast bắt buộc

Hàm IMMUTABLE trong V26: `safe_numeric(text)`, `safe_timestamptz(text)`, `safe_date(text)`,
`safe_boolean(text)` (exception → NULL, đúng mẫu spike đã đo: tạo chỉ mục 418 ms trên
dữ liệu bẩn, ghi thường không chặn). Mọi chỉ mục biểu thức số/ngày/bool qua safe-cast;
cấm cast trực tiếp trong DDL sinh ra. Trước khi tạo chỉ mục, job đếm `dirty_count`
(bản ghi mà `data->>field` không null nhưng safe-cast null) và ghi vào registry; bẩn
không chặn tạo chỉ mục nhưng hiện trong API định nghĩa để người thiết kế sửa dữ liệu.
Ghi mới qua API luôn validate kiểu nên không sinh bẩn mới; bẩn chỉ đến từ migration/
import legacy.

### 4.3 Promotion bằng slot cột thật

Kết luận C2 GĐ0: trường aggregate/join nóng phải promotion. Trên bảng chung nhiều loại,
cột thật riêng từng trường không khả thi (DDL theo loại/tenant), nên promotion dùng
**slot dùng chung** trên `record_instance` (§3.2): registry cấp slot theo
`(tenant, type, field)` — cùng slot dùng lại được cho loại khác vì mọi truy vấn lọc
`tenant_id + type_key` trước. Chỉ mục slot: `(tenant_id, type_key, prom_num_1)` v.v.
cho từng slot; unique promoted: unique một phần `(tenant_id, type_key, prom_text_1)
WHERE deleted_at IS NULL AND prom_text_1 IS NOT NULL` (chỉ tạo khi có trường unique
cấp slot đó — job quản lý như chỉ mục khác). Đường ghi duy trì slot = giá trị trường đã
validate trong cùng giao dịch (app ghi, không generated column vì ánh xạ động). Backfill
khi cấp slot cho loại đã có dữ liệu: job nền theo lô 5.000, resumable theo `id` cursor,
vacuum sau — không chạy trong giao dịch publish (bài học bloat GĐ0: 246 → 402 MB).
Thu hồi slot chỉ khi trường bị bỏ ở version mới và backfill-null xong; không cấp lại
slot đang `building`. Trần slot/loại: text 4, num 4, ts 2, bool 2; vượt trần publish bị
chặn nêu trường phải bỏ promotion — nâng trần là migration thêm slot, quyết bằng số đo
GĐ1, không hứa vô hạn. **Rủi ro ghi nhận:** GĐ0 đo promotion cột riêng một loại; slot
dùng chung chưa đo — cổng nghiệm thu §7 đo lại aggregate promoted trên bảng chung nhiều
loại, trượt ngưỡng thì quay lại quyết định D2 trước GĐ2.

### 4.4 Trigram searchable

Trường `searchable` ⇒ chỉ mục `gin ((data->>'field') gin_trgm_ops)` một phần theo
`(tenant_id, type_key)` qua job registry (cần extension `pg_trgm` — V26
`CREATE EXTENSION IF NOT EXISTS`, môi trường không có quyền tạo extension thì job báo
`failed` rõ, tìm chuỗi con vẫn đúng qua quét có trần kết quả + cảnh báo). `contains`
trên trường không searchable bị từ chối ở API truy vấn (không hứa LIKE trên JSONB —
khuyến nghị 4 của spike lưu trữ). Trần 2 searchable/loại vì GIN là chỉ mục đắt nhất
khi ghi (tps 0,69× ở 50 client, chèn loạt 2,6×).

## 5. API mới song song API cũ

### 5.1 Bề mặt `/api/records/**` (module recordstore `http`, ApiPaths riêng)

- Định nghĩa: `POST/GET /api/records/definitions`, `GET/PUT /api/records/definitions/{key}`
  (draft), `POST …/{key}/validate` (trả CompatibilityReport + cảnh báo biểu thức legacy
  + trạng thái index), `POST …/{key}/publish`, `GET …/{key}/versions`.
- Bản ghi: `POST/GET /api/records/{typeKey}/instances`, `GET/PUT/DELETE
  /api/records/{typeKey}/instances/{id}` (DELETE = xoá mềm), `POST …/{id}/restore`,
  `GET/POST …/{id}/children/{childField}`, `GET/PUT …/{id}/relations/{relationKey}`,
  `POST /api/records/{typeKey}/query` (filter AST + sort + cursor), `POST
  /api/records/{typeKey}/aggregate`, `GET …/{id}/history` (từ change log).
- Decimal/integer trong `data` truyền **dạng chuỗi JSON** ở API mới (chính xác tuyệt
  đối, khớp corpus); ngày ISO, datetime ISO offset. Đây là khác biệt có chủ đích với API
  cũ (number) — tài liệu API ghi rõ, adapter form lát B chuyển đổi một chỗ.
- Concurrency: `PUT` bắt buộc `rowVersion` (thiếu = 400; lệch = 409 kèm bản hiện tại
  tóm tắt + hướng nạp lại). `POST` nhận `id` UUIDv7 do client sinh tuỳ chọn: trùng id
  cùng payload ⇒ 200 replay nguyên kết quả, trùng id khác payload ⇒ 409 — idempotency
  tạo bản ghi không cần bảng riêng ở GĐ1 (bảng execution là GĐ2).
- Lỗi: error code ổn định trong `api` vocabulary, thông điệp tiếng Việt có con số
  ("Trường X: cần số, nhận chuỗi"), không lộ UUID nội bộ/SQL/HTTP status trong thông
  điệp; tenant khác ⇒ 404 thống nhất (không phân biệt không tồn tại/không quyền).

### 5.2 Tương thích ngược + chuyển đổi dữ liệu cũ

API cũ `/api/data-objects/**`, `/api/data-dictionary/**`, `/api/master-data/**` **không
đổi hành vi/mã lỗi/trường trả về** ở GĐ1. Lớp tương thích nằm ở module `dataobject`
(adapter, lát E) — chiều phụ thuộc `dataobject → recordstore` hợp lệ platform→platform,
recordstore không biết dataobject tồn tại:

- Công cụ chuyển đổi một chiều (chạy khô trước, báo cáo): `DataObjectDefinition` +
  dictionary `TypeDef` → `record_definition` v1 (trường mới mặc định = hành vi cũ,
  `allowedGroups` chép nguyên, `lookupKeyField` → `business_key`, `externalIdField` →
  `external_id`); không ghi đè định nghĩa cũ.
- Chuyển dữ liệu theo lô: `do_instance` → `record_instance`, id mới UUIDv7 + bảng ánh xạ
  `record_migration_map(tenant_id, definition_key, old_id, new_id)` giữ tra cứu ngược;
  kiểm đếm + checksum `data_json`→`data` từng lô; bản ghi bẩn kiểu được báo cáo, không
  sửa ngầm. **Dual-read một chu kỳ, không dual-write** (kế hoạch §5): cờ theo
  `(tenant, definition)` trong bảng cấu hình chuyển đổi; bật cờ ⇒ API cũ đọc/ghi qua
  adapter recordstore (ghi một đường duy nhất), tắt cờ ⇒ quay bảng cũ chưa xoá (rollback).
  Cắt chuyển theo tenant trong cửa sổ bảo trì ngắn; `dataObjectTask` BPMN/CMMN giữ
  nguyên, đi qua cùng adapter nên không đổi hành vi quy trình.
- Master Data không hội tụ ở GĐ1 (GĐ6); dictionary editor/master-data UI không sửa ở
  GĐ1 (retest GĐ0 đã PASS, nợ panel gắn model là GĐ6).

### 5.3 Actor và quyền GĐ1

`RecordStore` nhận `ActorContext(tenantId, userId, groups, source)` tường minh trong
mọi lệnh/truy vấn — không đọc ThreadLocal trong store. Lớp `http` dựng từ
`CurrentUserContext` (kernel); **principal rỗng ⇒ 403**, không kế thừa hành vi
"unset = system bypass" hiện ghi trong `CurrentUserContext` (lỗ identity rỗng-thành-hệ-
thống là P0; core mới không xây trên nó). Gọi nội bộ (migration tool, test, GĐ2 executor
sau này) truyền actor hệ thống có tên + tenant rõ ràng, không có actor toàn năng không
tenant. Quyền GĐ1 = mức loại: `allowedGroups` rỗng ⇒ chỉ admin tenant (fail-closed D5
cho loại mới; loại chuyển đổi từ cũ giữ nguyên `allowedGroups` cũ tường minh nên không
đổi hành vi). Phân quyền hàng/trường là GĐ5 — GĐ1 không tuyên bố, nhưng filter AST +
`ActorContext` là chỗ GĐ5 cắm predicate, không phải thiết kế lại.

## 6. Biểu thức server + browser, corpus chung

Theo verdict GĐ0: tự chế AST một đặc tả, loại CEL/JSONLogic. Bốn quyết định ngữ nghĩa
cần Toàn chốt (spike biểu thức §8) là **điều kiện đóng băng đặc tả trước lát A/B**:
null lan truyền, `round` HALF_UP xa 0, so sánh kiểu chặt, `len`/bằng nhau sau NFC,
`sum` rỗng = 0 / `avg|min|max` rỗng = null, chia/avg scale 10, cú pháp tổng hợp
`sum(lines.amount, điều-kiện)`. Design này giả định khuyến nghị spike được duyệt;
Toàn đổi điểm nào thì corpus sửa trước, code theo sau.

- **Đặc tả + corpus là hợp đồng trong repo:** `docs/expression-spec.md` (ngữ nghĩa §1
  spike, viết thành đặc tả) + `contracts/expression/corpus.json` (một nguồn sự thật;
  test Java và test TS cùng đọc file này, không copy hai bản). Corpus khởi điểm = 394 ca
  spike, mở rộng GĐ1 lên **≥500 ca**: thêm enum, reference một cấp có dữ liệu,
  `$record/$input/$currentUser/$now` (đồng hồ tiêm), múi giờ ngoài Asia/Ho_Chi_Minh/UTC,
  avg tập lớn số âm, collation sắp xếp chuỗi tiếng Việt. Mỗi ca: biểu thức, schema,
  context, expected (decimal dạng chuỗi) hoặc error code.
- **Java** (`expression` module): parser bề mặt tương thích `expression.ts` hiện tại +
  tổng hợp/ngày; evaluator `BigDecimal` (`setScale(10, HALF_UP)` chia/avg); type-checker
  theo `SchemaView`; giới hạn độ dài 1000/sâu 32/nút 256 + trần 10.000 phần tử tổng hợp
  + bộ đếm chi phí xác định; cache AST theo hash biểu thức. Đây là bản gương chưa chạy
  ở GĐ0 — cổng corpus hai phía là việc đầu tiên của lát A, trước khi cam kết API computed.
- **TypeScript** (`frontend/src/formspike/expression.ts`, 662 dòng): productionize theo
  đặc tả — decimal BigInt coef+scale, tổng hợp dòng con, ngày, lỗi tiếng Việt giữ nguyên
  phong cách. **Phiên bản ngữ nghĩa:** form/định nghĩa cũ giữ evaluator v1 (hành vi hiện
  tại) qua cờ `expressionSemanticsVersion` trên định nghĩa form/record; biểu thức mới
  mặc định v2. Không đổi ngữ nghĩa im lặng cho form đang chạy; công cụ validate liệt kê
  biểu thức cũ mà v1≠v2 trên corpus mẫu để người thiết kế quyết chuyển.
- **Fuzz differential:** bộ sinh AST ngẫu nhiên hạt giống cố định, ≥10.000 ca chạy cả
  hai phía trong cổng đóng GĐ1 (CI thường chạy corpus; fuzz chạy cổng đợt vì tốn thời
  gian) — lệch một ca decimal/null = lỗi cổng.
- Server luôn tính lại computed/validation khi ghi; kết quả browser chỉ là xem trước.

## 7. Cắt lát dev song song (cụm file rời, một integrator)

Hợp đồng đóng băng trước, dev song song sau (architect rules §9). Integrator sở hữu
root pom, `modules/README.md`, baseline ratchet, `tools/arch/*`, Flyway V26 khung,
`contracts/` — không dev lát nào sửa các file này.

| Lát | Nội dung | Cụm file độc quyền | Phụ thuộc |
|---|---|---|---|
| S0 integrator | Cây/branch, `new-module` ×3, index+pom+package-info, ADR module mới, khung V26, `contracts/expression/` + spec khung, stub api records | root pom, modules/README, tools/arch, app migration, contracts, docs | — |
| A expression Java | Parser/AST/type-check/evaluator + corpus runner Java | `modules/platform/expression/**` | S0 |
| B expression TS + form | `expression.ts` v2 + cờ phiên bản + adapter form computed/datasource đọc records | `frontend/src/formspike/**`, `frontend/src/**` phần form chạm expression | S0 (spec/corpus) |
| C recordmodel | FieldDef, validator, compatibility, definition service + http định nghĩa | `modules/platform/recordmodel/**`, mở rộng additive `datadictionary/api/DataDictionaryDefinition.java` | S0, A (api) |
| D recordstore | Schema JDBC, ghi/đọc/truy vấn/aggregate, promotion slot, index job, change log, http bản ghi | `modules/platform/recordstore/**`, V26 chi tiết (qua integrator) | S0, A+C (api) |
| E tương thích + migration | Adapter dataobject, công cụ chuyển đổi/chạy khô, ánh xạ id, cờ cắt chuyển | `modules/platform/dataobject/**` (chỉ thêm adapter + cờ), script migration | D (api) |
| F QA đối kháng độc lập | Corpus mở rộng + fuzz, benchmark 1M, differential API cũ, race/tenant/dirty-data | thư mục test riêng + báo cáo; không sửa code sản phẩm | S0; chạy trên từng lát khi xong |

Thứ tự merge: S0 → A → C → D → E, B song song A–D merge trước cổng đóng; F nghiệm thu
từng lát, không chờ cuối. Mỗi merge chạy `arch-gate` + test module chạm; differential
API (565 endpoint nền bước 1–3, cập nhật nền tại S0 trên `b6b6c9f`) chạy khi merge C
(chạm datadictionary) và E (chạm dataobject). Ước tính giữ nguyên kế hoạch GĐ1
18–26 pw (code 10–14, QA 4–6, UI 1–2, migration 2–3, đóng gói 1); promotion slot +
index job + change log nằm trong phần code recordstore, không phát sinh ngoài khoảng —
nếu lát D vượt 6 pw riêng nó thì báo architect cắt aggregate/trigram xuống sau cổng,
không tự nới.

## 8. Cổng nghiệm thu đo được (điều kiện đóng GĐ1)

Một bất biến đỏ = chưa đóng. Số đo ghi cấu hình máy/DB/build, hạt giống cố định,
3 vòng lấy vòng xấu nhất như GĐ0.

1. **Biểu thức:** corpus ≥500 ca, Java và TS cùng đạt 100%, lệch 0; fuzz differential
   ≥10.000 ca lệch 0; tổng đơn `sum(lines.amount)` khớp oracle từng đồng browser+server
   kể cả sửa dòng qua API trực tiếp (server tính lại, client gửi computed bị bỏ qua).
2. **Hiệu năng truy vấn:** 1M bản ghi loại chính (+500k dòng con, tenant lệch 90% như
   GĐ0) trên PostgreSQL ghi cấu hình: danh sách lọc+sắp xếp+trang 50 p95 < 300 ms với
   chỉ mục khai báo; aggregate promoted p95 < 1 s ở 100k và ≤2× tham chiếu vật lý ở 1M
   (đo lại slot dùng chung, §4.3); count pager p95 < 300 ms. Trượt ⇒ quay lại D2 với số
   đo trước GĐ2 (điều kiện dừng kế hoạch GĐ1).
3. **Chỉ mục:** tạo chỉ mục biểu thức trên dữ liệu bẩn thành công qua safe-cast, ghi
   thường không bị chặn, `dirty_count` đúng; EXPLAIN truy vấn business_key + danh sách
   dùng chỉ mục một phần (hồi quy bẫy Q2a); job index resumable sau giết tiến trình giữa
   chừng; trần index/searchable/slot bị chặn ở publish với con số.
4. **Ghi đồng thời:** hai PUT cùng `rowVersion` ⇒ đúng một qua, một 409; tạo trùng
   business_key đồng thời 50 luồng ⇒ đúng một thành công; trùng id client cùng payload
   replay, khác payload 409; ghi dòng con đồng thời không mất computed cha; xoá đích
   reference đua tạo reference ⇒ không reference treo tới bản ghi đã xoá (block) hoặc
   detach đúng khai báo.
5. **Tương thích cũ:** định nghĩa/instance mẫu qf85ii qua API cũ không đổi hành vi
   (differential); biểu thức form cũ parse 100%, ca không type-check được liệt kê tường
   minh, form v1 cho kết quả cũ nguyên trạng; chuyển đổi một tenant mẫu: chạy khô báo
   cáo khớp, cắt chuyển + rollback drill thành công, checksum khớp 100%.
6. **Tenant/quyền:** tenant A không đọc/ghi/đoán id tenant B mọi endpoint mới (404 thống
   nhất), principal rỗng 403, `allowedGroups` loại mới fail-closed, aggregate/count
   không rò qua tenant.
7. **Định nghĩa:** publish đóng băng (sửa draft không đổi bản published), breaking khi
   đã có instance bị từ chối kèm danh sách, instance version cũ đọc đúng default/ẩn
   trường bỏ, `status` sửa qua CRUD bị từ chối.
8. **Kiến trúc:** `arch-gate` xanh; không cạnh dependency ngoài design §1; app boot H2
   nguyên trạng (records trả 503 rõ) và boot postgres migrate từ DB trống + DB có dữ
   liệu V25; quét credential trước mọi push như thường lệ.

Ngoài cổng GĐ1 (không tuyên bố): hành động nhiều bước/idempotency execution (GĐ2),
biến động/rollup (GĐ3), outbox relay/Quickwit (GĐ4 — GĐ1 chỉ giữ `projectable` +
change log + seq làm điều kiện thi công phụ lục Quickwit; chính sách cửa sổ nóng/độ trễ
chiếu/phân quyền lớp chiếu chốt ở GĐ4), phân quyền hàng/trường (GĐ5), builder UI (GĐ6),
wedge/người thiết kế thật D8 vẫn là cổng mở GĐ2, không chặn GĐ1.

## 9. Quyết định cần Toàn / rủi ro còn mở

1. Duyệt mở GĐ1 + cây/branch §0 (và tên `recordmodel` giữ hay đổi trước S0).
2. Bốn quyết định ngữ nghĩa biểu thức (spike §8) — chặn đóng băng đặc tả lát A/B.
3. Decimal dạng chuỗi ở API mới (§5.1) — khác API cũ có chủ đích, cần chốt trước lát D/E.
4. Trần slot/index/searchable (§2, §4) là số architect đề xuất, chốt lại bằng số đo
   cổng §8.2–8.3; đĩa JSONB 2,18× và ghi 0,69× (GĐ0) là giá đã ghi nhận của D2.
5. Rủi ro chính: slot promotion dùng chung chưa đo (cổng §8.2 quyết), bản gương Java
   biểu thức chưa chạy (lát A quyết sớm), reference không FK dựa kiểm giao dịch
   (cổng §8.4), `pg_trgm` quyền extension trên RDS đích chưa kiểm.
