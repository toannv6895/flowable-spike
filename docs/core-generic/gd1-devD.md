# GĐ1 lát D — recordstore + API core: báo cáo dev

Ngày 2026-12-23. Cây `flowable-core-generic`. Phạm vi đúng giao:
chỉ `modules/platform/recordstore/**` (kèm `pom.xml` của module) +
báo cáo này. Không sửa `api` đóng băng S0, không sửa Flyway V29,
root pom, `tools/arch/*`, frontend, module khác. App wiring: không
cần sửa app — `SpikeApplication` component-scan từ
`com.example.spike` nên bean recordstore tự được nhặt; app pom đã
có `spike-recordstore` từ S0.

## Trạng thái

- **Xong (code + unit test xanh):** CRUD JDBC thuần PostgreSQL,
  version/409, truy vấn đẩy xuống DB (lọc/sắp/trang cursor+offset),
  aggregate promoted, promotion slot + backfill + index job,
  change_log cùng giao dịch, API `/api/records/**` decimal chuỗi,
  ActorContext rỗng 403, sàn fail-closed tenant + loại.
- **Chưa kiểm chứng trên PostgreSQL thật (BLOCKED máy này):**
  không có PostgreSQL/docker trên máy dev này; tích hợp DB, race,
  EXPLAIN, benchmark là cổng F/EC2 (lệnh ở cuối báo cáo).
- **Phụ thuộc lát khác:** computed/default/requiredWhen chạy qua
  bean `ExpressionParser`/`Evaluator` của lát A (đã land
  `DefaultExpressionEngine` @Service, tự nhặt qua ObjectProvider);
  thiếu bean mà định nghĩa có biểu thức thì ghi bị chặn 503 rõ,
  không lưu giá trị client. Định nghĩa đọc trực tiếp từ
  `record_definition` (bản published của lát C), không gọi service
  recordmodel.

## Đã xây

### domain (logic thuần, test không cần DB)

- `FieldTypes`: phân loại kiểu lưu trữ từ `typeRef` (text/numeric/
  boolean/date/timestamp/other), luật promotion
  (aggregatable|unique, reference lên slot text, date lên slot
  timestamp — khớp `recordmodel.domain.FieldTypes.slotKind` của
  lát C), trần slot text 4 / num 4 / ts 2 / bool 2.
  `typeRef` là tên kiểu dictionary (enum/object/array):
  recordstore không đọc dictionary; trường đã khai
  indexed/searchable/aggregatable/unique được coi như text (enum),
  còn lại OTHER lưu nguyên không lọc/promotion — fail-closed,
  ghi nhận là khoảng trống tích hợp với dictionary.
- `DataNormalizer`: decimal/integer **dạng chuỗi** (giữ nguyên văn
  scale) hoặc BigDecimal nội bộ; mọi `Number` JSON (kể cả integer)
  bị từ chối kèm thông điệp; boolean/date/datetime ISO/reference
  UUID chuẩn hoá; pattern/min/max; required; trường lạ, trường hệ
  thống, sửa `status` qua CRUD (`RECORD_STATUS_READ_ONLY`) bị từ
  chối; giá trị computed client gửi bị bỏ; trần data 256 KB.
  Định nghĩa 0 trường (chuyển đổi thiếu dictionary của lát E):
  dữ liệu đi qua nguyên trạng trừ trường hệ thống.
- `DefinitionSnapshot`: sàn mức loại — `allowedGroups` rỗng = chỉ
  nhóm `admin`; có nhóm = thuộc nhóm hoặc admin.
- `RecordIds` UUIDv7; `CursorCodec` keyset mờ, cursor hỏng = 400.

### infrastructure (JDBC thuần, không JPA/ORM)

- `JdbcRecordStore` (`@Profile("postgres")`): mỗi lệnh một giao
  dịch tường minh trên `DataSource`.
  - Create: định nghĩa published + quyền (ngoài quyền = 404 thống
    nhất), default/computed server tính, reference kiểm tồn tại/
    cùng tenant/đúng loại/quyền loại đích + `FOR SHARE` chống đua
    xoá, unique kiểm bằng advisory lock theo giá trị (đúng cả khi
    unique index chưa tạo xong), `clientId` trùng cùng payload =
    replay, khác payload = 409, dòng con khoá cha + `line_no` tự
    cấp + trần 1.000, slot promotion ghi cùng giao dịch.
  - Update: `rowVersion` bắt buộc ở HTTP (thiếu 400), lệch 409
    kèm phiên bản hiện tại; validate theo `type_version` của chính
    bản ghi; computed tính lại gồm tổng hợp dòng con; cha được
    tính lại + tăng version khi dòng con đổi (đệ quy lên trên,
    trần sâu 5).
  - Delete mềm/restore: onDelete của reference tới
    (block nêu số lượng / detach / cascadeSoft đệ quy trần 10),
    restore kiểm lại reference + unique; business_key/external_id
    trùng do unique index V29 chặn → 409 thông điệp trung tính.
  - Query: filter AST (and/or/not sâu ≤5, nút ≤50;
    eq/ne/lt/lte/gt/gte/in/range/contains/startsWith/isNull/
    referenceEq/childExists) biên dịch SQL bind parameter, trường
    ngoài allowlist định nghĩa = 400 nêu trường, contains chỉ
    trường `searchable`, trường `sensitive` không lọc/sắp được với
    non-admin (chống oracle E4), sort chỉ hệ thống/promoted/
    indexed (≤3 khoá), trang keyset cursor (NULLS LAST, id khoá
    cuối) hoặc offset trần 10.000, limit trần 200, count cùng vị
    từ + predicate. Mọi truy vấn gắn `tenant_id` +
    `deleted_at IS NULL` tại một cổng.
  - Aggregate: groupBy một trường promoted/indexed/hệ thống,
    count/sum/avg/min/max trên trường số đã promotion; slot chưa
    ready thì đi safe-cast JSONB (đúng kết quả). Sum nhóm toàn
    null = 0.
  - Children/relations/history: quyền cả loại cha/nguồn và loại
    đích; relations thay toàn bộ trong một giao dịch, trần 1.000;
    history từ change_log, trần 200.
  - Change log: ghi cùng giao dịch mọi create/update/delete/
    restore (kể cả detach/cascade/recompute cha), `changed_fields`
    diff thật, payload chỉ trường `projectable` trước/sau.
- `PromotionRegistry`: registry `record_field_index` — slot cấp
  theo (tenant, loại, trường) và đóng băng (version sau chỉ nhận
  slot trống, vượt trần lỗi nêu con số), advisory lock chỉ khi
  thiếu hàng registry; backfill lô 5.000 resumable ngoài giao dịch
  ghi, `dirty_count` quarantine đếm được; worker `@Scheduled`
  (poll mặc định 60s, `spike.recordstore.index-poll-ms`) +
  `runOnce()` công khai: tạo chỉ mục biểu thức safe-cast, trigram
  GIN, unique trên slot bằng `CREATE INDEX CONCURRENTLY`, drop
  INVALID index còn sót rồi tạo lại, thất bại ghi `failed` +
  `last_error` (không tự retry hàng failed trong vòng scheduled).
- `QueryCompiler`: đường đọc trường hệ thống → slot ready →
  safe-cast JSONB (`safe_numeric/safe_timestamptz/safe_date/
  safe_boolean` của V29); ngày so ở mốc nửa đêm UTC khớp slot
  `prom_ts`.
- `DefinitionRepository`: parse `definition_json` dung sai biểu
  thức dạng chuỗi trần hoặc object; cột `allowed_groups` là nguồn
  sự thật, fallback JSON.
- `StubRecordStore` (`@Profile("!postgres")`): app H2 boot nguyên
  trạng, mọi thao tác ném `RECORD_STORE_REQUIRES_POSTGRES` → 503.

### http (`/api/records/**`, định nghĩa thuộc lát C)

- `POST/GET /{typeKey}/instances`, `GET/PUT/DELETE
  /{typeKey}/instances/{id}`, `POST .../{id}/restore`,
  `GET .../{id}/history`, `GET .../{id}/children/{childField}`,
  `GET/PUT .../{id}/relations/{relationKey}`,
  `POST /{typeKey}/query`, `POST /{typeKey}/aggregate`.
  Create mới 201, replay `clientId` 200.
- `ActorFactory`: principal `CurrentUserContext` nếu có, không thì
  header `X-User`/`X-Tenant`/`X-Groups`; rỗng user/tenant = 403
  `RECORD_FORBIDDEN` (không kế thừa unset = system bypass); hai
  nguồn lệch user/tenant = 403; principal có mặt thì header groups
  bị bỏ qua.
- Filter JSON: `{"and":[...]}`, `{"field":"amount","op":"gte",
  "value":"100.00"}`; giá trị số dạng number JSON bị từ chối.
- Lỗi: `{errorCode, message}` tiếng Việt; 404 thống nhất ngoài
  quyền/không tồn tại, 409 version/unique/reference-blocked, 413
  quá lớn, 503 requires-postgres/expression-unavailable/store-error,
  còn lại 400.

## Kiểm chứng đã chạy (máy này, offline, heap giới hạn)

```bash
export JAVA_HOME=/home/hatch/.local/tools/jdk-21.0.13.1+2
mvn -B -o -Dmaven.repo.local=/home/hatch/workspace/tools/m2-repository \
  -pl modules/platform/recordstore -am -DskipTests compile
# BUILD SUCCESS (14 module reactor, recordstore 29 file)

mvn -B -o -Dmaven.repo.local=/home/hatch/workspace/tools/m2-repository \
  -pl modules/platform/recordstore -am \
  -Dtest=RecordStoreDomainTest,QueryCompilerTest,ActorFactoryTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
# Tests run: 14, Failures: 0, Errors: 0 — BUILD SUCCESS
```

14 test thuần phủ: decimal chuỗi giữ scale + number bị từ chối,
status/trường lạ/computed-client-bị-bỏ, allowedGroups fail-closed,
cursor round-trip + null, UUIDv7, SQL safe-cast + bind param,
slot ready thắng JSONB, contains/sort allowlist, sensitive oracle,
cấp slot + trần promotion, actor rỗng/lệch 403, filter decimal
number bị từ chối. Cảnh báo deprecation một chỗ ở
`FilterJsonParser` (Jackson `asText`), không chặn build.

## BLOCKED / chưa làm, việc của integrator + F

1. **PostgreSQL thật chưa chạy:** CRUD/query/aggregate/backfill/
   index job/race/EXPLAIN/benchmark 1M chưa có số. Lệnh kiểm trên
   EC2 có PostgreSQL 17:
   `SPRING_PROFILES_ACTIVE=postgres SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/<db> SPRING_DATASOURCE_USERNAME=<u> SPRING_DATASOURCE_PASSWORD=<p> mvn -pl app -am spring-boot:run`
   rồi publish một định nghĩa qua API lát C và gọi
   `POST /api/records/{typeKey}/instances` với header
   `X-User/X-Tenant/X-Groups: admin`, data decimal dạng chuỗi;
   kỳ vọng 201, `GET .../query` lọc `amount gte` đúng, hai PUT
   cùng `rowVersion` một 200 một 409, principal rỗng 403.
2. **arch-gate chưa chạy** (nặng, integrator đóng đợt):
   `tools/arch/arch-gate`. Trước đó integrator chạy lại
   `tools/arch/generate-poms.py --place` (pom recordstore đã khớp
   import thật: expression/kernel/recordmodel + spring-context/
   spring-web/jackson-databind/slf4j + starter-test test scope) và
   thêm hàng `recordstore spring-boot-starter-test` vào
   `tools/arch/declared-not-imported.tsv` nếu cổng đòi.
3. **Testcontainers PostgreSQL** chưa thêm (checklist S0: integrator
   kiểm chứng artifact từ jar thật rồi mới thêm); test tích hợp DB
   thuộc F sau bước đó.
4. Chưa tuyên bố: phân quyền hàng/trường (GĐ5, chỉ sàn tenant+loại
   + sensitive-oracle), outbox relay/Quickwit (GĐ4, chỉ change_log
   + projectable), builder UI (GĐ6), enum theo tên dictionary
   không khai cờ thì không lọc/promotion được, quét reference khi
   xoá là O(số loại trong tenant), trigram index không partial
   theo tenant/loại (GIN một cột; truy vấn vẫn lọc tenant/loại),
   unique index slot trùng cột giữa các loại dùng chung slot là
   chỉ mục thừa nhưng đúng.
5. `typeKey = "definitions"` va đường dẫn định nghĩa của lát C;
   mapping tĩnh của lát C thắng mapping biến của lát D trong
   Spring, nhưng validator định nghĩa nên cấm tên này.
