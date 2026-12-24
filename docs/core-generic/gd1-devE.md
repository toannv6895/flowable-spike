# GĐ1 lát E — tương thích/migration dataobject (Dev E)

Ngày 2026-12-23. Cụm file độc quyền: `modules/platform/dataobject/**`
+ báo cáo này. Neo: `gd1-design.md` §5.2/§7 lát E, checklist cổng
E3 (sở hữu ghi/telemetry/tiêu chí tắt) + E5 (migration khô/checksum/
rollback), dissent A4/A6 trong `gd1-adversarial.md`.

## Trạng thái

**Đã xây (chưa biên dịch được trên máy này — xem BLOCKED):**

- Adapter dataobject → recordstore cho definition đã cắt chuyển:
  API cũ `/api/data-objects/**` không đổi đường dẫn/trường trả về/mã
  lỗi ở trạng thái LEGACY và service-backed (đường code cũ nguyên
  trạng, chỉ thêm định tuyến + telemetry bọc ngoài). Ở trạng thái
  RECORD, cùng API cũ phục vụ từ recordstore qua adapter: id vẫn
  Long (ánh xạ id), data vẫn JSON number, `version`/`createdAt`/
  `createdBy` gốc giữ nguyên, search/lookup giữ đúng ngữ nghĩa cũ.
- Máy trạng thái sở hữu ghi theo (tenant, definition) + hàng rào
  ghi khi chuyển đổi; **không dual-write dữ liệu nghiệp vụ** ở bất
  kỳ trạng thái nào (ma trận §1).
- Công cụ chuyển đổi `DataObjectMigrationService` (hợp đồng api mới,
  đặc quyền vận hành, không phơi REST ở GĐ1): `dryRun` không ghi,
  phân loại bẩn theo lớp, đếm biến đổi, checksum chuẩn hoá;
  `apply` cắt chuyển có fence + sao chép upsert theo ánh xạ id
  ghi-trước + đối soát checksum mới lật cờ; `rollback` sao chép
  ngược mất mát bằng 0; `abort`; `verify` dual-read đối soát hai
  phía.
- Telemetry API cũ ở lớp service (mọi consumer, không chỉ REST):
  đếm theo tenant/thao tác/consumer/chủ ghi/kết quả + đếm riêng lời
  gọi actor hệ thống. Kiểm kê consumer P3.1 ở §3.
- Test đơn vị/vòng đời với fake recordstore + recordmodel đúng hợp
  đồng đóng băng S0 (lát C/D chưa có impl trên cây này):
  `RecordDataConverterTest`, `DefinitionConverterTest`,
  `LegacyApiTelemetryTest`, `MigrationLifecycleTest` (dry-run bẩn →
  apply bị chặn → cắt chuyển checksum khớp → adapter tạo/sửa/xoá →
  rollback khôi phục).

**BLOCKED / chưa chứng minh:**

1. **Biên dịch + chạy test: BLOCKED tại máy này** (không có
   java/mvn). Lệnh trên EC2: `tools/arch/build-module dataobject`
   rồi `tools/arch/arch-gate`. Chưa xanh hai lệnh này thì lát E
   chưa đóng cổng kiến trúc, bất kể code đã viết.
2. **Impl lát C/D chưa tồn tại trên cây** (recordmodel/recordstore
   mới có hợp đồng `api` đóng băng). Adapter/công cụ dựa đúng hợp
   đồng đó và nhận bean qua `ObjectProvider`: chưa có bean thì
   LEGACY chạy nguyên trạng, cắt chuyển trả 503
   `DATA_OBJECT_RECORD_STORE_UNAVAILABLE` tường minh. Diễn tập thật
   trên PostgreSQL (P3.4 cắt chuyển + lùi một tenant mẫu, P5.5 ghi
   sau cắt chuyển rồi lùi, checksum trên dữ liệu qf85ii) chỉ chạy
   được sau khi C/D merge — chưa tuyên bố đạt.
3. **Flyway V30 + index/ratchet/README là của integrator** (checklist
   S0): DDL đề xuất ở §6. Trên H2 dev Hibernate tự tạo bảng sổ sách;
   profile postgres `validate` sẽ fail nếu deploy trước V30, trừ
   đường đọc cờ có fail-open khi bảng cờ chưa tồn tại (khi đó chưa
   definition nào cắt chuyển được nên LEGACY là sự thật duy nhất).
   Cạnh `dataobject → recordmodel/recordstore` cần dòng
   `modules/README.md` + baseline ratchet + regenerate pom
   (`tools/arch/generate-poms.py`); pom dataobject đã thêm tay đúng
   các dependency tương ứng để build được trước khi regenerate.
4. Differential API cũ (565 endpoint nền, chạy khi merge E) là việc
   lát F/integrator — chưa chạy.

## 1. Ma trận sở hữu ghi (G3.1)

Một chủ ghi duy nhất theo (tenant, definition) tại mọi thời điểm.
Dual-read = hệ thống đọc được cả hai phía qua cùng API cũ tuỳ trạng
thái + `verify` đọc cả hai phía đối soát; khi phục vụ chỉ đọc phía
chủ, không trộn kết quả hai kho (trộn sẽ che migration thiếu và làm
search/get lệch nhau).

| Trạng thái | Chủ ghi (nguồn sự thật) | API cũ đọc | API cũ ghi | API mới `/api/records` ghi | Bảng cũ |
|---|---|---|---|---|---|
| LEGACY (mặc định, không cờ) | `do_instance` | bảng cũ | bảng cũ | không có định nghĩa record (chưa publish) | chủ |
| MIGRATING | không ai (fence) | bảng cũ | **chặn 409** `DATA_OBJECT_MIGRATION_IN_PROGRESS` | định nghĩa vừa publish: ghi được về kỹ thuật, **cấm theo quy ước** (xem khoảng trống dưới) | chụp đọc |
| RECORD | `record_instance` | recordstore qua adapter | recordstore qua adapter (một đường duy nhất) | recordstore (cùng chủ; adapter cấp id cũ khi bề mặt API cũ thấy) | chụp đọc-only cho rollback, không nhận ghi nghiệp vụ |
| ROLLING_BACK | không ai (fence) | recordstore qua adapter | **chặn 409** như trên | cấm theo quy ước như MIGRATING | đang nhận sao chép ngược |
| Service-backed (mọi lúc) | Service Registry operation | service | service | không áp dụng | không dùng; cắt chuyển bị từ chối 409 |

Sổ sách adapter được ghi ở mọi trạng thái và **không** tính là
dual-write dữ liệu nghiệp vụ, liệt kê tường minh: cờ cắt chuyển
(`do_cutover_flag`), ánh xạ id (`record_migration_map` V29), siêu dữ
liệu version/created gốc (`do_legacy_instance_meta`), bộ cấp id cũ
(`do_legacy_id_counter`), audit cũ (`do_audit_log` + mirror như
trước; phía record còn change log của recordstore — dual-audit, hai
sổ đều chỉ thêm), link tham chiếu (`do_reference_link` khoá theo id
cũ ở cả hai trạng thái, không chuyển sang `record_relation` ở GĐ1).

Định nghĩa: `do_definition` là nguồn hình dạng API cũ; định nghĩa
record suy ra một chiều khi cắt chuyển. Deploy/xoá định nghĩa cũ khi
trạng thái khác LEGACY bị chặn 409 `DATA_OBJECT_MIGRATION_STATE_CONFLICT`
(sửa hình dạng mà không chuyển đổi lại = hai phía lệch). Dictionary
và master-data không đổi chủ ở GĐ1 (master-data hội tụ là GĐ6);
telemetry lát E chỉ phủ API dataobject, dictionary/master-data là
ngoài cụm.

**Khoảng trống ép buộc phía API mới:** recordstore không biết cờ cắt
chuyển, nên ghi qua `/api/records` trong MIGRATING/ROLLING_BACK và
sau rollback (định nghĩa record còn published) không bị chặn bằng
kiến trúc — hiện chỉ là quy ước trong ma trận này. Đây đúng là
dual-write trá hình mà E3 yêu cầu ép bằng kiến trúc/test. Cần
integrator + lát C/D chốt một trong: recordstore kiểm cờ theo
(tenant, typeKey) trước ghi; hoặc `RecordDefinitionService` có
retire/đóng băng để rollback/migration khoá định nghĩa. Lát E không
tự sửa hợp đồng đóng băng.

Hàng rào ghi hai lớp: trạng thái DB chặn ghi mới khi đang chuyển ở
mọi node; khoá đọc/ghi trong JVM chặn ghi đang bay đua lật cờ trong
cùng tiến trình. Nhiều node ghi đồng thời vẫn cần cửa sổ bảo trì
ngắn như thiết kế; khoá JVM và transaction commit nằm ngoài hàng rào
là giới hạn đã biết, không tuyên bố fence phân tán.

## 2. Adapter: giữ mặt API cũ thế nào

- **Id:** Long ổn định qua `record_migration_map`. Bản ghi sinh phía
  record (API mới hoặc API cũ sau cắt chuyển) được cấp id cũ từ bộ
  đếm trên `max(do_instance.id)` khi API cũ lần đầu thấy; rollback
  chèn lại đúng id đó. Đọc có tác dụng phụ cấp id là hệ quả đã ghi
  nhận của việc giữ id số nguyên.
- **Dữ liệu:** chỉ trường cấp cao nhất kiểu số trong dictionary
  (integer/long/decimal/double/float) đổi number ↔ chuỗi thập phân
  chính xác tại một chỗ (`RecordDataConverter`); trường lạ và số
  lồng nhau đi nguyên cấu trúc, không qua double. Dictionary
  validation phía cũ chạy trước ghi như cũ, lỗi giữ nguyên mã.
- **Version/created:** offset trong siêu dữ liệu cộng vào
  `rowVersion`; `createdAt/createdBy` gốc thắng mốc chuyển đổi.
- **Search/lookup/listAll:** quét toàn bộ qua phân trang cursor API
  mới rồi lọc đúng ngữ nghĩa cũ (`q` chuỗi con của JSON, filter so
  `asText`, thứ tự id cũ tăng dần). Cố ý không dùng filter AST đẩy
  xuống DB: ngữ nghĩa lọc cũ không thuộc allowlist trường/kiểu của
  API mới, đổi sang là đổi hành vi im lặng. Giá: search API cũ vẫn
  O(n) như trước cắt chuyển; cổng E6 đo API mới, không đo đường này.
- **Update:** API cũ ghi-đè không kiểm version; adapter đọc
  `rowVersion` rồi update, xung đột thì thử lại tối đa 3 lần với bản
  mới nhất thay vì phơi 409 mới. `businessKey/externalId` suy từ
  data như phía cũ (xem khoảng trống hợp đồng §5).
- **Delete:** xoá mềm phía record; link không xoá vật lý (rollback
  phải khôi phục) nhưng endpoint links che link của bản ghi đã xoá
  để mặt API cũ không đổi.
- **Lỗi recordstore dịch về mã cũ:** NOT_FOUND →
  `DATA_OBJECT_INSTANCE_NOT_FOUND` 404; UNIQUE →
  `DATA_OBJECT_INSTANCE_INVALID` 409; VALIDATION →
  `DATA_OBJECT_INSTANCE_INVALID` 400; REQUIRES_POSTGRES/thiếu bean →
  503 `DATA_OBJECT_RECORD_STORE_UNAVAILABLE` (mã mới additive, chỉ ở
  definition đã cắt chuyển).

### Bảng phân kỳ ngữ nghĩa có chủ đích (P3.2, phần lát E)

| Điểm | Phía cũ LEGACY | Sau cắt chuyển RECORD | Lý do |
|---|---|---|---|
| Trùng external/business key khi tạo | cho phép (không unique) | **từ chối 409** | unique một phần của record core; migration cũng chặn dữ liệu trùng từ dry-run |
| Get/update/delete id của definition khác cùng tenant | trả/sửa được (tra theo tenant+id, bỏ qua key trong đường dẫn) | **404** | sửa rò chéo definition; chỉ chạm definition đã chuyển |
| Deploy/xoá định nghĩa | tự do, version tăng | **chặn 409 tới rollback** | tránh lệch hình dạng hai phía |
| Ghi trong cửa sổ chuyển đổi | không có khái niệm | **chặn 409** | fence một chủ ghi, cửa sổ bảo trì ngắn |
| `allowedGroups` rỗng | mọi người trong tenant | API cũ giữ nguyên qua nhóm tổng hợp `__legacy_open__`; API mới gọi thẳng fail-closed | E4 fail-closed không được đổi hành vi API cũ; chép nguyên rỗng sẽ khoá người dùng cũ |
| Principal vắng mặt (engine/nội bộ) | bỏ qua allowedGroups, tenant mặc định | giữ đúng phạm vi đó bằng actor hệ thống có tên `dataobject-internal` + đúng allowedGroups của definition, đếm telemetry riêng | REST luôn gắn principal (kể cả anonymous, vẫn bị allowedGroups chặn); siết thành 403 sẽ gãy `dataObjectTask` — quyết định cần Toàn/architect nếu muốn đổi, ghi ở §7 |
| Số ở trường kiểu số | JSON number | API cũ vẫn number; phía record chuỗi thập phân, scale chuẩn hoá (1.50 → "1.5" → 1.5) | chính xác decimal của record core; giá trị bằng nhau, dạng chữ có thể khác |
| Trường lạ ngoài dictionary | giữ nguyên | giữ nguyên, đếm `unknownFieldKept:*` ở dry-run | không mất dữ liệu, nhưng không có kiểu để validate phía record |

Ngoài bảng này, phân kỳ phát hiện khi differential/verify là lỗi
cổng (G3.3), không carry-over im lặng.

## 3. Kiểm kê consumer API cũ (P3.1) + telemetry

Consumer trong code trên cây này (grep import/đường dẫn, 2026-12-23):

| Consumer | Bề mặt dùng | Phân loại telemetry |
|---|---|---|
| Frontend `DataObjectsPanel` qua `frontend/src/api/client.ts` | REST definitions list/deploy, instances search/create/update/delete, lookup, links | `rest` |
| Form `FormDatasourceService` (dataObjectSelect/datasource) | `search`, `listAll` | `form` |
| Form `FormQueryTableService` (dataObjectTable/query) | `listAll` | `form` |
| Design `AppPackageService` | definition service (đóng gói app) | `design` |
| Hub `AuditSiloBackfillService` | `DataObjectAuditTrail` backfill | `hub` (audit.recent đếm; backfill đặc quyền không đếm vào API cũ) |
| BPMN/CMMN `dataObjectTask` (`${dataObjectTask}`) | lookup/search/create/update/delete qua service, principal thường vắng mặt | `engine-task` |
| Test app (DataObjectEpicTest, FormParity*, HttpFlowTest...) | service + REST | `test` |

Chưa có bằng chứng consumer ngoài repo (script/template khách);
telemetry là cách đo phần đó khi chạy thật, không suy đoán.

Telemetry (`LegacyApiTelemetry.snapshot()`): đếm tại lớp service nên
thấy cả consumer nội bộ lẫn REST, theo
(tenant, thao tác, consumer, chủ ghi legacy/record/service/migrating/
rolling_back, kết quả ok/errorCode). Thao tác: `definition.list/get/
deploy/delete`, `instance.create/get/lookup/search/listAll/update/
delete`, `link.add/list`, `audit.recent`. Lời gọi định nghĩa từ nội
bộ dataobject tách `internal:dataobject` để không thổi phồng kiểm
kê. Phân loại consumer theo ngăn xếp gọi (khung đầu tiên ngoài nội
bộ dataobject) — đủ cho kiểm kê, không dùng cho phân quyền. Bộ đếm
trong bộ nhớ tiến trình, `since` là mốc cửa sổ đo; mất khi khởi động
lại. Bền hoá/flush là việc integrator khi chốt tiêu chí tắt (§4),
chưa hứa ngầm. Không ghi dữ liệu instance/user id vào telemetry.

## 4. Đóng băng tính năng + tiêu chí tắt API cũ (G3.2, đề xuất chờ chốt)

Đề xuất của lát E, **chưa phải quyết định**: từ GĐ1 API cũ chỉ sửa
lỗi bảo mật/mất dữ liệu, tính năng mới chỉ vào record core. Tắt API
cũ theo từng (tenant, definition) khi đồng thời: consumer nội bộ
(form/design/engine-task) = 0 trong telemetry hai chu kỳ phát hành
liên tiếp; lượng gọi `rest` còn lại dưới ngưỡng do Toàn chốt (đề
xuất khởi điểm: < 0,1% tổng lời gọi record API của tenant đó trong
30 ngày) và mọi definition của tenant đã ở RECORD ít nhất một chu
kỳ; người quyết là Toàn trên báo cáo telemetry + verify sạch. Thiếu
chốt ngưỡng/người quyết thì ghi thẳng: API cũ sống vô hạn và chi phí
duy trì adapter + telemetry cộng vào mọi giai đoạn sau. Lát E không
tự tuyên bố tắt được khi chưa có số telemetry chạy thật.

## 5. Công cụ chuyển đổi: khô, checksum, rollback (E5)

- **Dry-run** (`dryRun`): chuyển đổi định nghĩa trong bộ nhớ (trường
  từ dictionary TypeDef, mặc định không indexed/searchable/
  aggregatable/unique/projectable thêm; `lookupKeyField` →
  business_key, `externalIdField` → external_id qua cột cũ;
  allowedGroups chép nguyên trừ trường hợp rỗng ở §2), quét instance
  theo lô 500 cursor id, phân loại bẩn không dừng ở lỗi đầu tiên:
  `INVALID_JSON`, `NOT_OBJECT`, `DICTIONARY_VALIDATION`,
  `DUPLICATE_EXTERNAL_ID`, `DUPLICATE_BUSINESS_KEY`; cảnh báo
  `SYSTEM_FIELD_NAME` (vd trường `id` của customer mẫu — giữ nguyên
  tên, publish phía recordmodel có thể chặn, khi đó apply dừng ở
  MIGRATING với báo cáo, không tự đổi tên), `NO_DICTIONARY_TYPE`,
  `FIELD_FROM_MAPPING_ONLY`, `FIELD_LIMIT`, `SERVICE_BACKED`...;
  đếm biến đổi `numberToDecimalString:<field>`,
  `numericStringKept:<field>`, `unknownFieldKept:<field>`. Không ghi
  gì, chạy được trước khi C/D có impl — đây là đầu vào P5.1 đếm bẩn
  trên dữ liệu thật khi integrator chạy trên bản sao dữ liệu.
- **Checksum chuẩn hoá (G5.3):** JSON khoá sắp xếp, mảng giữ thứ tự,
  số chuẩn hoá scale, chuỗi số ở trường kiểu số ≡ number, null khác
  thiếu trường; SHA-256 từng bản ghi, aggregate SHA-256 trên dòng
  `legacyId:checksum` theo id tăng dần. Chỉ tập sạch vào checksum
  đối soát; bẩn liệt kê riêng (danh sách cắt 200, `dirtyTotal` là số
  thật).
- **Apply:** chạy khô lại; bẩn thì chặn trừ `excludeDirty` tường
  minh (bản ghi bẩn ở lại bảng cũ, biến mất khỏi API cũ tới rollback,
  id liệt kê trong báo cáo). Lật MIGRATING (fence) → publish định
  nghĩa record (tái dùng nếu đã published tương đương; breaking theo
  CompatibilityReport thì dừng MIGRATING + báo cáo) → sao chép
  upsert theo lô: ánh xạ id ghi trước khi tạo (sự cố giữa chừng chạy
  lại dùng đúng clientId, replay idempotent), bản ghi đã có thì
  restore/update theo checksum, offset version tính lại → đối soát
  checksum hai phía → mới lật RECORD + ghi checksum/đếm vào cờ.
  Gọi lại khi MIGRATING là tiếp tục; khi RECORD là verify.
- **Rollback:** lật ROLLING_BACK (fence, đọc phía record) → sao chép
  ngược mọi bản ghi sống (tạo mới chèn đúng id đã cấp qua SQL tường
  minh, sửa ghi đè khôi phục version/created gốc, xoá mềm thành xoá
  hàng cũ; link giữ nguyên) → đối soát checksum → lật LEGACY. Dữ
  liệu phía record giữ nguyên cho lần cắt chuyển sau; ánh xạ/siêu dữ
  liệu giữ để cắt chuyển lại hội tụ. Mất mát mục tiêu bằng 0, kể cả
  ghi sau cắt chuyển (P5.5) — chứng minh hiện tại là test vòng đời
  với fake, diễn tập PostgreSQL thật còn BLOCKED ở §Trạng thái.
- **Abort:** MIGRATING → LEGACY; bản ghi đã sao chép thành mồ côi
  không chủ, ánh xạ giữ để apply sau tiếp tục đúng chỗ.
- **Verify:** dual-read đối soát đếm + checksum từng id, lớp lệch
  `MISSING_IN_RECORD`/`MISSING_IN_LEGACY`/`CHECKSUM_DIFF`, cảnh báo
  `EXTRA_IN_RECORD` (sinh qua API mới, chưa cấp id cũ). Ở trạng thái
  RECORD, lệch so với bản chụp cũ là ghi sau cắt chuyển, báo cáo nói
  rõ thay vì báo lỗi giả.

**Khoảng trống hợp đồng đóng băng cần integrator/C/D xử lý:**

1. `UpdateRecordCommand` không mang business/external key và
   `RecordTypeDefinition` không đánh dấu trường khoá: đổi khoá qua
   update API cũ làm cột `business_key/external_id` phía record cũ
   hơn data. Adapter suy khoá từ data khi đọc/lookup/rollback nên
   mặt API cũ đúng, nhưng unique phía record trên khoá đã đổi không
   được ép. Cần một trong: update command nhận hai khoá, hoặc định
   nghĩa đánh dấu trường business/external để store tự suy.
2. Fence phía API mới sau rollback/trong chuyển đổi (§1).
3. Trường tên hệ thống (`id`) trong định nghĩa chuyển đổi: validator
   recordmodel cấm hay có ngoại lệ legacy/alias khoá dữ liệu — quyết
   trước khi cắt chuyển definition kiểu customer mẫu.

## 6. DDL đề xuất Flyway V30 (integrator sở hữu)

```sql
create table do_cutover_flag (
    tenant_id      text not null,
    definition_key text not null,
    state          text not null check (state in
                       ('LEGACY','MIGRATING','RECORD','ROLLING_BACK')),
    checksum       text,
    migrated_count bigint not null default 0,
    cutover_at     timestamptz,
    updated_at     timestamptz not null,
    updated_by     text,
    primary key (tenant_id, definition_key)
);

create table do_legacy_instance_meta (
    tenant_id      text not null,
    definition_key text not null,
    old_id         text not null,
    version_offset bigint not null,
    created_at     timestamptz,
    created_by     text,
    primary key (tenant_id, definition_key, old_id)
);

create table do_legacy_id_counter (
    id         bigint primary key,
    next_value bigint not null
);
insert into do_legacy_id_counter (id, next_value)
select 1, coalesce(max(id), 0) + 1 from do_instance
on conflict (id) do nothing;

-- Ánh xạ V29 mới có PK (tenant, definition, old_id); adapter tra
-- ngược theo new_id và theo old_id trần (endpoint links).
create index ix_record_migration_map_new_id
    on record_migration_map (tenant_id, definition_key, new_id);
create index ix_record_migration_map_old_id
    on record_migration_map (tenant_id, old_id);
```

## 7. Quyết định cần Toàn / architect

1. Nhóm tổng hợp `__legacy_open__` cho allowedGroups rỗng (§2) —
   chấp nhận, hay đổi hành vi API cũ thành fail-closed khi cắt
   chuyển (gãy người dùng hiện tại của definition mở)?
2. Principal vắng mặt qua actor hệ thống có tên (§2) — giữ tương
   thích `dataObjectTask`, hay siết 403 và sửa engine gắn principal
   tường minh trước khi cho cắt chuyển definition dùng trong quy
   trình?
3. Ngưỡng + người quyết tắt API cũ (§4) và bền hoá telemetry.
4. Ba khoảng trống hợp đồng §5 (khoá update, fence API mới, trường
   tên hệ thống) — sửa hợp đồng đóng băng qua integrator hay ghi
   nhận là giới hạn GĐ1?

## 8. File đã chạm (chỉ cụm dataobject + báo cáo này)

Mới: `api/DataObjectMigrationService.java`,
`api/LegacyApiTelemetry.java`,
`application/DataObjectRecordAdapter.java`,
`application/DataObjectMigrationServiceImpl.java`,
`application/DefinitionConverter.java`,
`application/RecordDataConverter.java`,
`application/CutoverStateService.java`,
`application/LegacyIdAllocator.java`,
`application/LegacyApiTelemetryImpl.java`,
`infrastructure/persistence/{CutoverFlag,MigrationMap,
LegacyInstanceMeta,LegacyIdCounter}{Entity,Repository}.java`,
4 test dưới `src/test/.../application/`.

Sửa: `api/ErrorCodes.java` (3 mã additive),
`application/DataObjectInstanceServiceImpl.java` (định tuyến +
telemetry + fence; thân đường cũ giữ nguyên),
`application/DataObjectDefinitionServiceImpl.java` (chặn sửa định
nghĩa khi không LEGACY + telemetry),
`application/DataObjectAuditTrailService.java` (telemetry),
`infrastructure/persistence/DataObjectInstanceRepository.java`
(quét lô + maxId), `DataObjectInstanceEntity.java` (restore cho
rollback), `package-info.java`, `pom.xml` (dependency lát E, chờ
integrator regenerate).

Không chạm: controller/ApiPaths API cũ, frontend, recordmodel/
recordstore/expression, Flyway, `modules/README.md`, tools/arch.
