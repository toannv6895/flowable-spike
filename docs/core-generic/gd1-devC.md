# GĐ1 lát C — recordmodel core (Dev C)

Ngày 2026-12-23. Cụm file độc quyền theo `gd1-design.md` §7 lát C:
`modules/platform/recordmodel/**` + mở rộng additive
`modules/platform/datadictionary/api/DataDictionaryDefinition.java`
+ báo cáo này. Không sửa root pom, `modules/README.md`, baseline
ratchet, `tools/arch/*`, Flyway V29, `contracts/` (integrator sở hữu).

## Trạng thái

**Đã xây:**

- **FieldDef đầy đủ hai lớp** (design §2): dictionary FieldDef mở rộng
  additive 10 component tuỳ chọn; recordmodel FieldDef giữ nguyên hình
  dạng hợp đồng S0 và được thi hành đầy đủ bởi validator/compatibility/
  đếm bẩn (kind scalar/reference/childCollection/relation, required/
  unique/indexed/searchable/aggregatable, default/computed/requiredWhen,
  pattern/min/max, reference onDelete, child orderBy, labels VI/EN,
  order, projectable, sensitive; `promoted()` suy ra từ
  aggregatable/unique).
- **Definition version/publish đóng băng**: draft duy nhất theo
  (tenant, loại), publish đóng băng bất biến kèm `content_hash`
  SHA-256 trên JSON chuẩn hoá, bản published cũ chuyển `retired`,
  đọc bản đóng băng kiểm lại hash (sửa ngoài hệ thống bị phát hiện),
  sửa draft không chạm bản published.
- **Validator định nghĩa** ERROR chặn publish / WARNING cho draft:
  trần cứng, ngân sách chỉ mục/slot nêu con số, tổ hợp cờ, biểu thức
  mới type-check sạch mới publish (legacy chỉ cảnh báo), loại đích
  reference/child phải tồn tại cùng tenant.
- **Breaking publish từ chối khi có instance**: bảng phân loại thay
  đổi E5/P5.3 đầy đủ, kèm danh sách breaking + số instance; không đếm
  được instance cũng từ chối (fail-closed, không coi "không biết" là 0).
- **Đếm bẩn dữ liệu cũ P5.1/P5.2**: bộ phân tích dùng lại được
  (`DirtyDataAnalyzer` ở api) + endpoint `dirty-check`, phân lớp lỗi
  E5, corpus bẩn tổng hợp có test đếm đúng từng lớp.
- **Http định nghĩa** `/api/records/definitions/**` với sàn phân
  quyền E4: principal rỗng 403, `allowedGroups` rỗng = chỉ admin
  tenant, ngoài quyền 404 thống nhất.

**Partial / chờ lát khác:**

- Máy biểu thức (lát A) chưa có bean parser/type-checker trong cây
  lúc viết: biểu thức **mới** bị validator chặn fail-closed cho tới
  khi A đăng ký bean `ExpressionParser`/`TypeChecker` (validator nhận
  qua `ObjectProvider`, không cần sửa code C). Biểu thức legacy vẫn
  chỉ cảnh báo. Đây là hành vi có chủ đích theo cổng E2, không phải
  lỗi wiring.
- P5.1 trên **bản sao dữ liệu thật** (qf85ii 25 model / tenant mẫu):
  **BLOCKED** — cây không có fixture/DB mẫu nào (đã kiểm: `qf85ii`
  chỉ xuất hiện trong tài liệu). Bộ đếm + endpoint đã sẵn sàng; cách
  chạy ở §5 dưới đây. Số bẩn thật là đầu vào chốt lại ước tính
  migration (G5.1) nên không được suy từ corpus tổng hợp.
- Kiểm chứng PostgreSQL thật (JDBC repository, advisory lock, partial
  unique index draft) chưa chạy: máy này không có PostgreSQL/Maven.
  Integrator chạy trên EC2 theo lệnh ở §7.

## 1. datadictionary additive (một file duy nhất)

`DataDictionaryDefinition.FieldDef` thêm sau `order`:
`referenceType`, `unique`, `indexed`, `searchable`, `aggregatable`
(Boolean), `defaultExpression`, `computedExpression`, `minValue`,
`maxValue`, `onDeleteBehavior` (String) — tất cả nullable, biểu thức
giữ dạng chuỗi mờ (dictionary không parse/type-check). Constructor
6-tham-số cũ giữ nguyên uỷ quyền sang canonical nên mọi caller cũ
biên dịch nguyên trạng; validator dictionary cũ không sửa, bỏ qua
trường mới đúng design §2.1. Mỗi component mới có
`@JsonInclude(NON_NULL)`: định nghĩa cũ serialize **không thêm khoá
JSON nào** (đã kiểm bằng Jackson thật, §7), JSON cũ thiếu trường mới
đọc thành null. Helper `uniqueOrFalse()`/`indexedOrFalse()`/
`searchableOrFalse()`/`aggregatableOrFalse()` có `@JsonIgnore`.

Lưu ý cho lát E: `DefinitionConverter.toRecordField` hiện chưa map
các component mới này sang record FieldDef (unique/indexed/searchable/
aggregatable/referenceType/default/computed/min/max/onDelete đều bị
bỏ). Khi dictionary cũ đã khai các trường đó, chuyển đổi sẽ mất
thông tin — E bổ sung mapping, phía C đã có đủ chỗ chứa.

## 2. Vòng đời định nghĩa + đóng băng

- `RecordDefinitionServiceImpl` (application) thi hành hợp đồng S0
  nguyên văn. `saveDraft` chuẩn hoá tenant từ tham số (tenant trong
  nội dung lệch → 400), gán version = version draft hiện có hoặc
  max+1, trạng thái DRAFT, hash null. Draft lưu được cả khi chưa hợp
  lệ (cảnh báo ở validate), chỉ chặn cấu trúc tối thiểu
  tenant/user/typeKey.
- `publish`: validate ERROR → 400 kèm `details` từng lỗi;
  compatibility breaking + instance > 0 → 409
  `RECORD_DEFINITION_BREAKING_CHANGE` kèm danh sách + số instance
  trong thông điệp; breaking + không đếm được → 503
  `RECORD_INSTANCE_COUNT_UNAVAILABLE`. Publish thành công: hash tính
  trên nội dung draft, draft chuyển PUBLISHED, bản published cũ
  chuyển RETIRED — trong một giao dịch JDBC tường minh ở repository
  (không dựa transaction manager JPA có enlist JdbcTemplate hay
  không), kèm `pg_advisory_xact_lock` khoá
  `record-definition:<tenant>:<typeKey>`. **Lát D cần lấy cùng khoá
  này khi tạo instance** để publish breaking và tạo instance đầu
  tiên không chen nhau giữa lúc đếm và lúc đóng băng; phía C đã lấy
  khoá, phía D chưa thì race còn hở một phía.
- Canonical hoá (`domain/CanonicalDefinition`, quy tắc G5.3 viết
  trước): khoá object sắp xếp, trường sắp xếp theo name (thứ tự danh
  sách không phải nội dung, thứ tự hiển thị ở `order`),
  allowedGroups sắp xếp/bỏ trùng, chuỗi trim/rỗng→null, min/max giữ
  nguyên dạng chuỗi (scale là nội dung). Hash gồm typeKey,
  dictionaryKey, fields, allowedGroups, initialStatus, labels;
  không gồm tenant/version/status/contentHash. Đọc published/retired
  kiểm lại hash, lệch → 500 không phục vụ.
- Persistence JDBC thuần trên `record_definition` V29, profile
  `postgres`; profile khác stub ném 503
  `RECORD_DEFINITION_REQUIRES_POSTGRES` (app H2 boot nguyên trạng,
  đúng §3/§8.8). `definition_json` lưu JSON đầy đủ của
  `RecordTypeDefinition` (component name chuẩn), cột
  status/version/content_hash/allowed_groups là nguồn sự thật cho
  trạng thái — khớp cách lát D `DefinitionRepository` đang đọc
  (`status='published'` mới nhất, `retired` cho version cũ,
  `allowed_groups` cột). Đã đối chiếu code D trong cây: tương thích.
- Đếm instance qua cổng api mới `InstanceCountPort` (recordmodel
  không phụ thuộc recordstore): bản mặc định đếm trực tiếp
  `record_instance` gồm cả xoá mềm; bảng chưa có/profile khác → ném
  `INSTANCE_COUNT_UNAVAILABLE`, không bao giờ trả 0 khi không biết.
  `CompatibilityReport.instanceCount = -1` nghĩa là chưa đếm được.

## 3. Validator (ERROR chặn publish)

- Header: typeKey `^[A-Za-z][A-Za-z0-9_-]{0,99}$`, `initialStatus`
  bắt buộc khai (pattern chữ/số/_ ≤50; `active` của lát E hợp lệ),
  dictionaryKey khai mà không tìm thấy → lỗi tường minh,
  allowedGroups rỗng → cảnh báo fail-closed, trùng nhóm → cảnh báo.
- Trường: tên hợp lệ, cấm trùng tên hệ thống
  (id/status/tenantId/typeKey/typeVersion/parentId/lineNo/
  businessKey/externalId/rowVersion/created*/updated*/deleted*/
  source, không phân biệt hoa thường — định nghĩa cũ có trường
  `status` sẽ bị chặn publish đúng như cảnh báo của lát E, chờ quyết
  định đổi tên phía dữ liệu, C không tự đổi), trùng tên, ≤100 trường.
- Theo kind: scalar phải có typeRef phân giải được trong dictionary;
  reference/relation phải có targetTypeKey tồn tại (draft hoặc
  published) cùng tenant, không khai typeRef/child thừa;
  childCollection phải có childTypeKey tồn tại, cấm trỏ vào chính
  loại mình (cây đệ quy chưa hỗ trợ GĐ1), orderBy phải là trường của
  loại con. Kho định nghĩa chưa sẵn sàng (không phải PostgreSQL) thì
  cảnh báo chưa kiểm tra được thay vì kết luận sai.
- Tổ hợp cờ: child/relation không required/unique/indexed/
  searchable/aggregatable/projectable/computed/default; reference
  không searchable/aggregatable/computed/default; object/array
  không unique/indexed/searchable/aggregatable; aggregatable chỉ
  trường số; searchable chỉ chữ/enum; computed không kèm default/
  required; required không kèm requiredWhen; sensitive không
  projectable/searchable (lỗi), sensitive + indexed/aggregatable/
  unique cảnh báo oracle (sàn E4 phía recordstore thi hành).
- Ngân sách nêu con số: indexed không promotion ≤8, searchable ≤2,
  slot promotion text ≤4/num ≤4/ts ≤2/bool ≤2 (reference→slot text,
  date→slot ts); vượt trần lỗi `RECORD_INDEX_BUDGET_EXCEEDED`/
  `RECORD_PROMOTION_SLOT_EXCEEDED` kèm tên trường phải bỏ.
- Ràng buộc: pattern chỉ chữ/enum + biên dịch được; min/max chỉ
  số/ngày, parse được, min ≤ max.
- Biểu thức default/computed/requiredWhen: semanticsVersion ∈ {1,2};
  parse + type-check qua `RecordSchemaView` (trường cấp một, dòng
  con `lines.amount`, reference một cấp `customer.name`; loại đích
  không tra được → UNKNOWN để không kết luận sai); kiểu kết quả phải
  khớp kiểu trường (enum≈string, date≈datetime), requiredWhen phải
  BOOLEAN; tự tham chiếu và chu trình computed A→B→A bị chặn;
  computed đi qua reference một cấp không được indexed/unique/
  aggregatable (không vật chất hoá được, §3.3); chưa kiểm chứng được
  tính vật chất hoá thì cũng chặn các cờ đó. Legacy: mọi lỗi biểu
  thức hạ xuống WARNING liệt kê tường minh.

## 4. Bảng phân loại tương thích (E5/P5.3)

`domain/CompatibilityClassifier`, thay đổi ngoài bảng mặc định
breaking. Additive: tạo mới; thêm trường tuỳ chọn hoặc bắt buộc có
default/computed; thêm unique không default (cảnh báo); mở rộng kiểu
integer→long/decimal, long→decimal; nới required; bỏ unique; thêm/bỏ
indexed/searchable/aggregatable (cảnh báo index/backfill nền); đổi
default (cảnh báo chỉ bản ghi mới); bỏ pattern/requiredWhen; nới
min/max; đổi orderBy dòng con; đổi nhãn/order/projectable/sensitive;
đổi initialStatus/allowedGroups (cảnh báo nhóm mất/được cấp quyền —
đổi quyền không chặn publish khi có instance, nếu không admin không
siết quyền được đúng lúc cần).

Breaking: xoá trường; thêm trường bắt buộc không default; thêm
unique kèm default; đổi kind; đổi typeRef ngoài mở rộng trên; siết
required không default; thêm unique lên trường cũ (dữ liệu trùng có
thể tồn tại, cần đếm bẩn trước); đổi computed (kể cả chỉ đổi
semanticsVersion); thêm/đổi requiredWhen; thêm/đổi pattern (không
chứng minh được lỏng hơn nói chung); siết min/max; đổi
targetTypeKey/onDelete/childTypeKey; đổi dictionaryKey.

Giới hạn đã biết: thu hẹp `enumValues` trong dictionary không phân
loại được ở đây vì hợp đồng `compatibility(next, previous, count)`
không nhận hai version dictionary. Dictionary deploy là versioning
riêng; nếu dictionary thu hẹp enum trong khi loại bản ghi đang dùng,
publish định nghĩa bản ghi sẽ không thấy. Integrator/E quyết định:
hoặc dictionary chặn thu hẹp enum đang được tham chiếu, hoặc mở
rộng hợp đồng compatibility nhận thêm dictionary trước/sau.

## 5. Đếm bẩn P5.1/P5.2

Api mới: `DirtyDataAnalyzer` + `DirtyDataReport` (countsByClass +
examples có trần 5/lớp, 50 tổng, chi tiết không chứa giá trị gốc) +
`LegacyInstanceSample` (ref, businessKey, externalId, data giữ
nguyên kiểu JSON để phân biệt số dạng chuỗi). Lớp lỗi:
`WRONG_TYPE`, `MISSING_REQUIRED`, `NUMERIC_AS_STRING`, `INVALID_DATE`,
`UNKNOWN_ENUM`, `UNKNOWN_FIELD`, `INVALID_PATTERN`, `OUT_OF_RANGE`,
`DUPLICATE_BUSINESS_KEY`, `DUPLICATE_EXTERNAL_ID`,
`DUPLICATE_UNIQUE_FIELD`, `BROKEN_REFERENCE` (sai định dạng UUID
hoặc không nằm trong tập đích đã biết khi caller cấp
`knownReferenceIds`), `CHILD_DATA_EMBEDDED` (dòng con/quan hệ còn
lồng trong dữ liệu cha). Đệ quy object/array theo dictionary; trường
computed có giá trị cũ không tính bẩn (server tính lại); trường hệ
thống trong dữ liệu cũ được bỏ qua; trùng khoá tính cho mọi bản ghi
trong nhóm trùng. Không ép kiểu im lặng, không dừng ở lỗi đầu tiên.

Endpoint: `POST /api/records/definitions/{key}/dirty-check` với
`{samples:[...], knownReferenceIds:{field:[ids]}}`, trần 10.000 mẫu/
lần (chia lô), dùng định nghĩa hiện hành (draft ưu tiên để kiểm
trước publish, vd thêm unique lên dữ liệu trùng), cùng sàn quyền
như đọc định nghĩa. Lát E gọi thẳng `DirtyDataAnalyzer` trong
process khi migration khô, không cần qua http.

Chạy P5.1 thật khi có bản sao dữ liệu: xuất `do_definition` +
`do_instance` của tenant mẫu, chuyển định nghĩa bằng converter lát
E, nạp instance theo lô vào `dirty-check` (hoặc analyzer trong
process), báo cáo số lượng + ví dụ theo lớp cho từng loại; đó là
đầu vào G5.1 chốt lại ước tính migration. Corpus tổng hợp trong
test gieo đủ 13 lớp và đếm đúng từng lớp (P5.2 phía C xong; P5.1
số thật còn BLOCKED như trên).

## 6. Http + sàn phân quyền E4

`GET/POST /api/records/definitions`, `GET/PUT /{key}` (GET trả draft
nếu có, không thì published hiện hành — `status` phân biệt),
`POST /{key}/validate` (issues + compatibility, warnings gộp cảnh
báo validator/legacy), `POST /{key}/publish`, `GET /{key}/versions`,
`POST /{key}/dirty-check`. Phần instances/query thuộc lát D, C không
khai mapping trùng.

Danh tính qua header `X-User`/`X-Tenant`/`X-Groups` như module quản
trị hiện có, nhưng thiếu user/tenant → 403 (không default tenant,
không system bypass). Quyền mức loại: admin (nhóm `admin`) hoặc
thuộc allowedGroups; rỗng = chỉ admin. Loại mới: người tạo phải là
admin hoặc thuộc allowedGroups đã khai. Đổi allowedGroups của loại
đã tồn tại: chỉ admin. Ngoài quyền → 404 thống nhất; danh sách lọc
theo quyền. Lỗi trả `{errorCode, message, details?}` tiếng Việt.

## 7. Kiểm chứng đã chạy / chưa chạy

Máy này không có Java/Maven/PostgreSQL sẵn; đã tải Temurin JDK
21.0.13.1 về `~/.local/jdk` và kiểm chứng cục bộ:

- Biên dịch toàn bộ `recordmodel` main+test + `expression` api +
  phần api datadictionary/kernel liên quan bằng `javac` với stub tối
  thiểu cho Spring/Jackson-annotation/JUnit (stub chỉ ở `/tmp`,
  không vào cây): **COMPILE_OK**. Quá trình này bắt được 2 lỗi thật
  đã sửa (lossy long→int trong analyzer; constructor validator mơ
  hồ khi truyền null — thêm factory `withoutExpressionEngine()`).
- Chạy 34 unit test (classifier 8, canonical 2, dirty 2, validator
  9, service 8, controller 5) bằng runner phản xạ trên stub JUnit:
  **34/34 PASS** sau khi sửa 1 ca validator báo trùng lỗi loại đích
  dòng con tự trỏ.
- JSON bằng Jackson thật 2.21 (annotations cùng bản app dùng;
  databind app là tools.jackson 3 nên integrator kiểm lại trên EC2):
  field dictionary cũ serialize không thêm khoá, field mới hiện đủ
  component đã set, JSON cũ parse thành null; `RecordTypeDefinition`
  round-trip bằng nhau, helper method không lọt vào JSON, draft JSON
  tối thiểu parse được.

**Chưa chạy (integrator/EC2):** Maven build thật, Spring wiring/boot
H2 + postgres, JDBC trên PostgreSQL thật (partial unique index,
advisory lock, jsonb cast), arch-gate/ratchet, differential API
dictionary/dataobject khi merge C. Lệnh đề xuất:

```bash
mvn -pl modules/platform/recordmodel,modules/platform/datadictionary -am test
tools/arch/arch-gate
```

Thay đổi hợp đồng api so với stub S0 để integrator cập nhật
baseline api-surface/ratchet: thêm `InstanceCountPort`,
`DirtyDataAnalyzer`, `DirtyDataReport`, `LegacyInstanceSample`;
`ErrorCodes` thêm 4 mã (`DEFINITION_FORBIDDEN`,
`DEFINITION_CONFLICT`, `REQUIRES_POSTGRES`,
`INSTANCE_COUNT_UNAVAILABLE`); `RecordModelException` thêm
`status()`/`details()` + constructor tương ứng (constructor cũ giữ
nguyên); `FieldDef`/`RecordTypeDefinition` thêm helper
`@JsonIgnore` + annotation ignoreUnknown (hình dạng record không
đổi); cạnh nội bộ mới `recordmodel → kernel` (ApiHeaders) đúng DAG
design §1. Pom recordmodel đã cập nhật theo import thật (internal
datadictionary/expression/kernel; spring-context/jdbc/tx/web,
jackson-annotations, tools jackson-databind, starter-test test
scope) — integrator chạy `generate-poms` kiểm chứng thay vì tin bản
sửa tay này.

## 8. Carry-over / quyết định cần integrator chốt

1. Lát D lấy cùng advisory lock `record-definition:<tenant>:<typeKey>`
   khi tạo instance (đặc biệt instance đầu tiên) — chưa làm thì race
   publish-breaking vs tạo instance còn hở.
2. Thu hẹp enum trong dictionary chưa phân loại được (§4) — chọn
   chặn phía dictionary hoặc mở rộng hợp đồng compatibility.
3. Lát E map component mới của dictionary FieldDef khi chuyển đổi
   (§1); trường cũ trùng tên hệ thống bị chặn publish như E đã cảnh
   báo — cần quyết định đổi tên dữ liệu, C không tự đổi.
4. Biểu thức mới bị chặn tới khi lát A đăng ký bean parser/
   type-checker; nếu A đăng ký nhiều bean cùng kiểu,
   `ObjectProvider.getIfAvailable()` sẽ ném — A đăng ký đúng một
   bean mỗi hợp đồng hoặc C đổi sang `@Qualifier` theo tên A chốt.
5. P5.1 số bẩn thật BLOCKED chờ bản sao dữ liệu (§5); chưa có số đó
   thì ước tính migration G5.1 chưa chốt lại được.
