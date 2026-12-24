# GĐ5 core generic — phân quyền dữ liệu: ADR + hợp đồng lát A

Ngày: 2026-12-24. Trạng thái: **lát A (nền cổng + chính sách) thi
công xong trong cây patch, chưa tích hợp main**. Neo: thiết kế đóng
băng `02-thiet-ke-gd5-phan-quyen-du-lieu.md` (QA GĐ4/GĐ5) + kế hoạch
core generic §3.6/§4 GĐ5. Tài liệu này là quyết định architect của
lát A và hợp đồng chính xác cho lát B (hàng/mặt nạ), C (trường),
D (chiếu/search/export), E (hành động/SoD), F (mô phỏng/UI).

## 1. Quyết định đóng băng

1. **Grant là đơn vị chính sách duy nhất**: chủ thể × loại × thao
   tác × predicate hàng × quyền trường × quyền gọi hành động. Nhiều
   grant hợp union theo từng hàng; quyền trường trên hàng là mức cao
   nhất trong các grant khớp hàng đó. Không deny-rule v1.
2. **Một cổng duy nhất** `DataAccessGate.authorize(actor, definition,
   operation[, alias])` → `CompiledAccess`. Mọi bề mặt
   đọc/ghi/đếm/tổng hợp/tìm/xuất/sự kiện đi qua cổng; caller gắn
   `sqlPredicate` + bind `params`, không tự thêm/bỏ predicate.
   Thiếu quyền loại ném NOT_FOUND, thấy loại thiếu thao tác ném ACCESS_FORBIDDEN,
   không lộ tồn tại/số liệu.
3. **Thao tác tách riêng** READ/CREATE/UPDATE/DELETE/TRANSITION/
   EXPORT/AGGREGATE/SEARCH. Có READ không tự có EXPORT/AGGREGATE/
   SEARCH.
4. **Trường ẩn cấm ở mọi vị trí truy vấn** (filter/sort/groupBy/
   measure/facet/highlight/suggest/autocomplete) qua
   `assertFieldQueryable`; chỉ trường `readableFieldsUniform` (đọc
   được trên mọi hàng thấy được) mới truy vấn được. Trường đọc
   không đồng nhất (`partialFields`) chỉ cắt theo hàng, cấm truy
   vấn (oracle).
5. **Số tổng/count/facet/aggregate sau predicate**, cùng cổng,
   không đường đếm nhanh toàn tenant, không `total` toàn cục.
6. **Chính sách version hoá, publish đóng băng hash** như định
   nghĩa; sửa là version mới; một published/(tenant, policyKey);
   cổng đọc khoá `record-data`.
7. **Không khai báo = fail-closed**: chưa publish chính sách →
   grant legacy từ `allowedGroups`; `allowedGroups` rỗng = chỉ
   admin. Legacy không có EXPORT/AGGREGATE/SEARCH (bề mặt mới cần
   grant tường minh) — integrator tuyên bố khi bật cổng.

## 2. Mô hình (API `recordstore.api`, file mới)

- `Operation`, `FieldAccess` (HIDDEN<READ<WRITE, WRITE hàm ý đọc).
- `DataGrant(subjectKind, subjectKey, typeKey, operations,
  rowPredicate, fieldDefault, fieldOverrides, actions)`;
  `subjectKind` ∈ GROUP/USER/TENANT_ROLE/AUTOMATION/AGENT.
  `rowPredicate` là chuỗi JSON AST (null = true). Khớp chủ thể:
  GROUP/TENANT_ROLE = subjectKey ∈ actor.groups (role truyền qua
  claim nhóm); USER = userId; AUTOMATION = userId + source ∈
  {PROCESS, IMPORT, MIGRATION}; AGENT = userId + source AGENT.
  Chủ thể orgUnit/cây con chưa vào v1: phạm vi org qua thuộc tính
  `orgUnit` trong predicate.
- `DataAccessPolicy(tenantId, policyKey, version, status, grants,
  contentHash)`, status DRAFT/PUBLISHED/RETIRED.
- `CompiledAccess(allowed, operation, sqlPredicate, params,
  readableFieldsUniform, writableFieldsUniform, partialFields,
  hiddenFields, sensitiveFields, matchedGrants, allowedActions,
  adminBypass, policyKey, policyVersion)`. Legacy:
  `policyKey="legacy:allowedGroups"`, `policyVersion=0`. Alias bảng
  mặc định `r`, truyền được qua overload.
- `DataAccessGate`: `authorize`, `rowMatches(actor, definition,
  grant, data)` (cần definition để ép kiểu — lệch có chủ đích so
  với phác thảo không-definition), `readableFieldsForRow`,
  `writableFieldsForRow`, `assertFieldQueryable` (ném
  `RecordStoreException` mã `DATA_FIELD_NOT_QUERYABLE` /
  `DATA_ACCESS_DENIED`; mã mới ở `DataAccessErrorCodes`, integrator
  gộp vào `ErrorCodes` giữ nguyên chuỗi).
- Quy ước tích hợp lát B: `sqlPredicate` alias `r` cho
  `record_instance`, `params` bind theo thứ tự `?`;
  `hiddenFields`=ẩn mọi grant, `readableFieldsUniform`=đọc mọi
  grant, `writableFieldsUniform`/`writableFieldsForRow` tường minh
  cho mặt ghi; `sqlPredicate` không bao giờ rỗng (thiếu quyền thì
  ném, xem mục 1.2). Fixture test tích hợp:
  `DataAccessTestFixtures.groupRead/groupGrant/eqSubjectAttr`.
- `SubjectAttributes` provider: thuộc tính ngoài userId/groups.
  Allowlist đóng băng `userId, groups, region, employeeId,
  managerId, orgUnit`. Cổng gắn userId/groups từ actor, ghi đè
  provider; provider vắng/lỗi/sai kiểu = thuộc tính vắng =
  fail-closed. Mặc định `SubjectAttributes.empty()`.

## 3. Predicate hàng

JSON AST: `{"op":"true"|"and"|"or"|"not"|"cmp", "args":[...],
"field":..., "cmp":"eq|ne|lt|le|gt|ge|in|isNull|isNotNull",
"value":hằng|"subjectAttr":tên}`. Đúng một nguồn giá trị; khoá lạ
bị chối. Governor: sâu ≤8, nút ≤64, args ≤32, chuỗi hằng ≤256,
IN ≤200.

- Trường: scalar/reference một cấp (so id), kiểu lưu trữ nhận diện
  được; cấm child/relation/traversal/hàm/tổng hợp/số học.
- `in` với hằng danh sách hoặc thuộc tính tập `groups`; thuộc tính
  vô hướng không dùng `in`; so thuộc tính chỉ trường chuỗi/reference.
- Hằng ép kiểu theo trường lúc publish (số thập phân dạng
  chuỗi/BigDecimal, không float; boolean không so thứ tự).
- **Ngữ nghĩa null fail-closed (T-ACC-05)**: logic ba giá trị
  trong cây, `COALESCE(...,FALSE)` ở gốc mỗi grant; `NOT(region=
  'HN')` trên hàng thiếu region = false. (Bọc COALESCE ở lá sẽ mở
  hàng đó — không làm.) `ne` với null = false ở gốc. Thuộc tính
  vắng/tập rỗng = lá `FALSE` đóng. isNull/isNotNull là lá hai giá
  trị tường minh. Evaluator Java (Kleene) khớp SQL.
- Biên dịch SQL: `alias.data->>'field'` + safe-cast `safe_*` theo
  kiểu (date ở nửa đêm UTC như slot), mọi hằng/thuộc tính bind
  param. Slot promotion là tối ưu lát B (đo T-ACC-10); JSONB luôn
  đúng vì `data` là nguồn sự thật.
- Validator publish: trường tồn tại, override tồn tại, loại tồn
  tại/chưa publish là lỗi, trần 512 grant/chính sách và 64/loại,
  tên hành động hợp lệ, predicate qua kiểm trên.

## 4. Ngoại lệ sensitive (không grant nào vượt)

`sensitive` + taint suy diễn (`FieldSensitivity`) là phân loại dữ
liệu độc lập grant:

- EXPORT/SEARCH/AGGREGATE: trường sensitive/taint vắng khỏi mọi
  tập đọc/ghi và mặt nạ theo hàng, **kể cả admin**.
- Predicate trên trường sensitive/taint: cấm khi grant có SEARCH
  hoặc EXPORT (validator publish chặn); đường nóng READ/UPDATE
  được phép (hàng trong phạm vi, audit ở bề mặt).
- Admin tenant bypass predicate mọi thao tác, trừ ngoại lệ trên.
  Truy cập admin vào sensitive qua READ phải ghi audit (lát B).
- Lọc/sắp/groupBy/measure trên sensitive: **cấm mọi actor** ở
  SEARCH/EXPORT/AGGREGATE và cấm non-admin mọi thao tác; admin chỉ
  lọc sensitive ở READ (chốt QA §6). `assertFieldQueryable` thi
  hành đúng luật này; trường hệ thống (id/status/createdAt/…)
  luôn truy vấn được khi hàng thấy được.

## 5. Lưu trữ + vòng đời

Migration `V43__data_access_policy.sql`: `data_access_policy
(id, tenant_id, policy_key, version, status, grants jsonb,
content_hash, created_by/at, updated_by/at, published_by/at)`,
unique (tenant, key, version), partial unique một draft + một
published mỗi (tenant, key). Cây nguồn hiện tới V39 (ba file V39
trùng số) — V43 theo phân công, integrator renumber nếu cần.

`JdbcDataAccessPolicyRepository` (profile postgres) +
`DataAccessPolicyService`: chỉ admin tenant draft/validate/
publish/retire/đọc; publish validate với định nghĩa published
trong tenant (caller cấp `DefinitionLookup`, không tra được là
chặn), đóng băng `contentHash` SHA-256 trên JSON chuẩn hoá
(grant/thao tác sắp xếp, predicate chuẩn hoá qua AST), retire bản
cũ + đóng băng draft nguyên tử dưới advisory lock. Retire bản
published → cổng quay về legacy. Không cache ở lát A: thu hồi có
hiệu lực truy vấn kế tiếp.

## 6. Tiền điều kiện QA đối kháng (chốt architect)

### F-G5-01 — danh tính không nhất quán

Hiện trạng kiểm chứng trên cây nguồn: `RecordDefinitionController`
(recordmodel) tự dựng identity từ header X-User/X-Tenant/X-Groups
(đặt `X-Groups: admin` thành admin nếu request tới được controller
mà không qua lớp xác thực); `EventAccessControl` (eventregistry)
rơi tenant `default` khi thiếu tenant, và các service eventregistry
còn fallback `DEFAULT_TENANT` ở tầng service. `ActorFactory`
(recordstore) đã đúng mẫu: principal `CurrentUserContext` thắng,
header lệch 403, header groups bị bỏ qua khi có principal. Cấu hình
đã có `spike.identity.mode=dev-header|oidc`, dev-header chỉ profile
dev.

**Quyết định**: mọi bề mặt dùng principal đã xác thực qua một
factory dùng chung (mẫu `ActorFactory`); header chỉ nhận ở profile
dev khi không có principal; không tenant mặc định ở bất kỳ tầng
nào — thiếu user/tenant là 403. GĐ5 không nghiệm thu trên danh
tính header tự khai ngoài dev.

**Lát sửa**: cây patch lát A kèm bản sửa hai file ngoài recordstore
(integrator quyết áp): `RecordDefinitionController` (principal-first
+ header chỉ dev + F-G5-03) và `EventAccessControl` (thiếu
user/tenant 403, bỏ fallback default). Còn lại cho integrator/lát
identity: gỡ fallback `DEFAULT_TENANT` trong
`ChannelDefinitionService`, `EventDefinitionService`,
`MappingDefinitionService` và `effectiveTenant()` của các định
nghĩa event (seed dùng hằng tường minh thì giữ), rà mọi controller
còn đọc header trực tiếp.

### F-G5-03 — quyền thiết kế tách quyền dữ liệu

Hiện trạng: thành viên `allowedGroups` publish được định nghĩa và
đổi `sensitive/projectable/callerGroups` (chỉ `allowedGroups` bị
khoá admin). **Quyết định**: publish + đổi cờ an toàn
(sensitive/projectable/searchable/aggregatable/unique/indexed,
trường mới mang sensitive/projectable, `callerGroups`,
`allowedGroups` giữ admin-only) chỉ **admin/designer** (nhóm
`designer` là quy ước mới). Thành viên allowedGroups sửa draft
thường được, không publish, không đổi cờ an toàn. Quản trị chính
sách phân quyền: chỉ admin (đã thi hành ở service lát A). Bản sửa
nằm trong patch `RecordDefinitionController` ở trên.

### Ba quyết định mở QA

1. **Admin lọc sensitive: cấm** trừ READ (mục 4). Oracle dò giá
   trị không có ngoại lệ admin ở bề mặt xuất/tổng hợp/tìm.
2. **Unique oracle**: tạo/sửa trùng giá trị unique của hàng ngoài
   phạm vi không được lộ tồn tại. Chốt: lỗi unique chỉ nêu trường
   (không giá trị, không id hàng trùng) và chỉ khi actor có quyền
   ghi trường đó trên loại; trường unique mà actor không đọc được
   (hidden/partial/sensitive) thì thông điệp chung "giá trị không
   hợp lệ" không phân biệt trùng/lỗi khác. Không hứa chống dò
   tuyệt đối khi actor tự ghi được giá trị đoán (đó là kênh ghi
   vốn có), nhưng không thêm oracle đọc. Lát B thi hành ở đường
   ghi + test T-ACC bổ sung.
3. **Relations/reference id đích ngoài phạm vi**: id đích trong
   hàng actor thấy được nhưng đích ngoài phạm vi đọc → trả id kèm
   cờ ẩn, không lộ trường nhãn, traversal `customer.name` = null +
   cờ ẩn, không 404 cả hàng cha; gán reference tới đích ngoài phạm
   vi = lỗi thống nhất như id không tồn tại, trừ loại đích khai
   `referenceable` cho grant (khi đó chỉ id + trường nhãn khai
   báo). Danh sách relation lọc theo quyền loại đích + predicate
   đích, không trả số đếm phần ẩn. Lát B/C thi hành.

## 7. Cắt lát + việc còn lại

- **A (lát này)**: API + AST/parser/validator/SQL/evaluator +
  validator chính sách + legacy + cổng + lưu trữ/publish + ADR +
  patch F-G5-01/F-G5-03 hai file. Chưa gắn cổng vào store (không
  sửa file cũ theo phân công).
- **B**: gắn cổng vào list/get/count/create/update/delete/
  transition (404 thống nhất, tạo/sửa trong phạm vi, payload
  trường ẩn bị chối nêu trường, unique oracle, reference/relation
  theo §6.3, audit admin-sensitive, mặt nạ CASE nếu đo cần).
- **C**: filter/sort/aggregate/facet qua `assertFieldQueryable`,
  taint khi publish định nghĩa/hành động, metadata lọc theo quyền.
- **D**: chiếu/search/export (predicate cùng AST vào tài liệu
  chiếu, export job mang actor+policyVersion, tải lại kiểm quyền).
- **E**: hành động/SoD (quyền gọi ∩ phạm vi hành động, dry-run
  cùng cổng). **F**: mô phỏng chính sách + UI builder + báo cáo
  grant mồ côi. **G**: QA đối kháng ma trận T-ACC-01..12.

Quyết định mở giữ nguyên từ thiết kế: deny-rule v2, k-anonymity
aggregate, traversal reference, `createOutsideScope` (mặc định
tắt, chưa có trong grant v1 — tạo ngoài phạm vi bị chặn ở lát B).
