# Rà soát bề mặt rò hiện trạng mã — trước GĐ5

Ngày: 2026-12-24. Phạm vi đọc: `core-gd4-integrate-20261224/src`
(recordstore api/application/infrastructure/http/domain, ProjectionApi,
DataActionExecutor, recordmodel, eventregistry relay). Cây này chỉ có
3 module; kernel/web/identity/frontend **không có trong cây** nên các
kết luận về header/danh tính ghi rõ "chưa kiểm chứng được lớp ngoài".
Grep caller ngoài recordstore/recordmodel trong cây: **0 caller** dùng
`RecordStore`/`ProjectionApi`/`DataActionExecutor`/`ActorContext`;
truy cập bảng trực tiếp ngoài module: `JdbcInstanceCountPort`
(recordmodel) và relay eventregistry đọc `event_outbox`.

Hiện trạng cổng duy nhất: `DefinitionSnapshot.actorAllowed`
(`domain/DefinitionSnapshot.java:115`) — admin (nhóm tên `admin`) hoặc
thuộc `allowedGroups` của loại; rỗng = chỉ admin. **Chưa có** predicate
hàng, quyền trường, tách thao tác read/export/aggregate/search ở bất kỳ
đường nào. Mọi dòng dưới đây là đường sẽ rò nếu GĐ5 chỉ gắn cổng vào
list/get mà quên bề mặt đó.

## Finding nghiêm trọng nhất

**F-G5-01 — Danh tính không nhất quán giữa các bề mặt (Nghiêm trọng,
phụ thuộc lớp ngoài chưa kiểm chứng).** recordstore dựng actor qua
`http/ActorFactory.java:38` (principal xác thực thắng, header groups bị
bỏ qua, lệch user/tenant = 403). Nhưng recordmodel tự dựng danh tính
chỉ từ header: `RecordDefinitionController.java:230` `requireIdentity`
lấy thẳng `X-User/X-Tenant/X-Groups`, không đối chiếu principal — ai
đặt được header `X-Groups: admin` là admin tenant trên bề mặt định
nghĩa (đọc/ghi/publish mọi loại, đổi allowedGroups). eventregistry
cùng mẫu header (`application/EventAccessControl.java:34`) và còn
`effectiveTenant()` rơi về `DEFAULT_TENANT="default"` khi tenant trống
(`EventAccessControl.java:29`, `api/EventDefaults.java:5`) — đúng mẫu
"rỗng thành mặc định" mà thiết kế GĐ5 cấm. Nếu gateway/OIDC bridge
không strip+đặt lại header ở mọi đường vào, toàn bộ GĐ5 vô nghĩa.
Cổng GĐ5 phải: một nguồn danh tính duy nhất cho cả ba module, bỏ
tenant mặc định, test header giả mạo (ma trận cắt ngang).

**F-G5-02 — Không mặt nạ trường ở đường đọc lõi (Nghiêm trọng khi bật
GĐ5 từng phần).** `JdbcRecordStore.toView` (`infrastructure/JdbcRecordStore.java:1994`)
trả mọi trường scalar trong định nghĩa; `definition()` (:281) trả toàn
bộ schema gồm tên trường sensitive/hidden cho actor qua được sàn loại.
List/get/children/query/aggregate/search/export (khi có) đều thừa
hưởng. Gắn predicate hàng mà quên mặt nạ theo hàng = salary lộ nguyên.

**F-G5-03 — Leo thang qua định nghĩa (Nghiêm trọng).** Thành viên
`allowedGroups` thường publish được định nghĩa
(`RecordDefinitionController.java` publish chỉ `requireAccess`, không
admin; saveDraft chỉ chặn đổi `allowedGroups` khi không admin). Người
đó sửa được `sensitive/projectable/searchable`, transition
`callerGroups`, computed/guard — tự mở trường nhạy cảm vào chiếu/sự
kiện hoặc tự cấp quyền chuyển trạng thái. Đối chứng: định nghĩa hành
động admin-only (`DataActionDefinitionService.java:86` requireAdmin).
GĐ5 cần quyền thiết kế tách khỏi quyền dữ liệu + phê duyệt thay đổi
phân loại (thiết kế §4).

## Bảng bề mặt đầy đủ

Đường dẫn rút gọn: RS = `modules/platform/recordstore/.../recordstore/`,
RM = `modules/platform/recordmodel/.../recordmodel/`,
EV = `modules/platform/eventregistry/.../eventregistry/`.

| # | Bề mặt | File:dòng | Cổng hiện tại | Rò nếu không qua gate GĐ5 |
|---|---|---|---|---|
| 1 | List/query + total | RS `JdbcRecordStore.java:1188,1243` runQuery, total :1283 | sàn loại + tenant trong WHERE | total toàn loại; filter/sort trường ẩn oracle (xem #3) |
| 2 | Get/getForUpdate/lockAll | RS `JdbcRecordStore.java:1057,1077,1108` | tenant+loại, ngoài quyền vắng mặt | Hàng ngoài predicate trả nguyên; lockAll khoá được hàng ngoài phạm vi |
| 3 | Filter/sort/groupBy/measure | RS `QueryCompiler.java:357` requireField, :366 sensitive | sensitive bị cấm lọc **trừ admin**; trường thường không giới hạn | Admin lọc/sắp sensitive = oracle §0.1 chưa chốt; hidden (GĐ5) chưa có khái niệm; lỗi phân biệt trường lạ ("không có trong định nghĩa") vs sensitive ("không được phép lọc") |
| 4 | ChildExists filter | RS `QueryCompiler.java:131` | kiểm sàn loại con | Không predicate hàng con/cha: dò giá trị dòng con ngoài phạm vi qua tồn tại |
| 5 | Children | RS `JdbcRecordStore.java:1197` | sàn loại cha + con | Cha ngoài predicate vẫn liệt kê con; con ngoài predicate vẫn hiện |
| 6 | loadChildCollections (computed/guard/update) | RS `JdbcRecordStore.java:1784` | **không kiểm sàn loại con** | Computed/guard tính trên dòng con actor không đọc được; kết quả computed thành oracle |
| 7 | Aggregate | RS `JdbcRecordStore.java:1361` | sàn loại; groupBy system field businessKey/externalId được phép | Không tách thao tác aggregate; tổng toàn loại; LIMIT 1000 cắt lặng |
| 8 | Create/update/delete/restore/transition | RS `JdbcRecordStore.java:428,636,725,1015,748` | sàn loại (+callerGroups transition :764, lỗi liệt kê nhóm) | Không predicate create/update-đẩy-ra-ngoài; payload trường hidden ghi thẳng (DataNormalizer chỉ chặn trường lạ/hệ thống, `domain/DataNormalizer.java:51`); định nghĩa 0 trường = passthrough mọi khoá |
| 9 | Reference check + guardRecord | RS `JdbcRecordStore.java:1653,831` | sàn loại đích; guard nạp toàn bộ giá trị đích gồm sensitive | Guard/assert oracle trên trường ẩn đích; traversal tương lai phải theo §3 |
| 10 | checkUnique | RS `JdbcRecordStore.java:1694` | tenant+loại, hàng sống | Oracle tồn tại giá trị unique ngoài predicate (dò bằng tạo/sửa) — cần quyết định tuyên bố |
| 11 | handleIncomingReferences | RS `JdbcRecordStore.java:921`, lỗi :946 | **không kiểm quyền loại nguồn** | BLOCK lộ số lượng + tên loại nguồn ẩn; DETACH/CASCADE sửa/xoá hàng ngoài phạm vi actor |
| 12 | Relations GET/PUT | RS `JdbcRecordStore.java:1465,1492` | sàn loại nguồn + đích | GET trả to_id đích ngoài phạm vi/đã xoá (không join kiểm); PUT lỗi phân biệt đích |
| 13 | History nóng | RS `JdbcRecordStore.java:1583`, changed_fields :1595 | sàn loại | Tên trường sensitive/hidden trong changedFields không lọc (chiếu có lọc, nóng không); actor_id/source lộ |
| 14 | Movement history/balances | RS `MovementEngine.java:787,848` | sàn loại đích | sourceRecordId/sourceType/reason/actor của nguồn ẩn; balances mọi trường movement kể cả hidden |
| 15 | Reverse movement(s) | RS `MovementEngine.java:600,663` | tenant + sàn loại **đích** khi apply (:154) | Không kiểm quyền loại nguồn: đảo biến động của chứng từ không đọc được; lỗi ALREADY_REVERSED/NOTHING_TO_REVERSE là oracle trạng thái nguồn |
| 16 | Rollup explain | RS `RollupEngine.java:630`, hidden :663; `api/MovementApi.java:132` | sàn loại cha + nguồn (mức loại) | `sourcesHidden` + auxSum/auxCount lộ số/tổng nguồn ẩn — đúng điều §3 cấm, chưa sửa từ QA GĐ3 F5 |
| 17 | Reconcile/repair | RS `JdbcRecordStore.java:2140,2150` | admin tenant | Finding chứa expected/actual toàn loại — đúng nếu admin thật; phụ thuộc F-G5-01 |
| 18 | findByBusinessKey/createOrGet | RS `MovementEngine.java:1422,1487` | qua get/getForUpdate sàn loại | Dò businessKey ngoài predicate; createOrGet trả hàng ngoài phạm vi |
| 19 | Search chiếu | RS `JdbcProjectionService.java:383`, backlog :390, includeDeleted :427, fieldEquals :1271 | sàn loại theo allowedTypes; trường projectable | backlogCount/tuổi tồn đọng **toàn tenant** cho mọi người search; `includeDeleted` do client bật (`http/ProjectionController.java:64`) đọc được hàng xoá mềm; fieldEquals chỉ cần projectable ở *một* loại nào đó; external search lọc sau khi fetch nên total là tập con đã fetch |
| 20 | History chiếu + movementTotals | RS `JdbcProjectionService.java:561,601` | sàn loại theo typeKey | Không kiểm hàng tồn tại/trong phạm vi: biết recordId + qua sàn loại là đọc lịch sử mọi hàng; totals gồm movement trường hidden nếu projectable |
| 21 | Projection admin status/rebuild/desensitize/skip | RS `JdbcProjectionService.java:667,700,764,912` | admin tenant | Số đếm toàn tenant cho admin — chấp nhận nếu admin thật |
| 22 | Sự kiện outbox payload | RS `EventOutboxWriter.java:81,133` | lọc sensitive/taint, changedFields cùng allowlist | Không lọc theo grant người nhận: mọi subscriber/automation nhận before/after projectable của hàng ngoài predicate của nó; movement payload mang delta/balance/source id |
| 23 | Relay + delivery ops | EV `relay/EventDeliveryRepository.java:126`, `relay/EventDeliveryOpsService.java:50` | tenant + tồn tại (F12) | Replay phát lại payload cũ; quyền replay/skip theo tenant, không theo grant dữ liệu |
| 24 | Khử nhạy cảm outbox | RS `EventOutboxMaintenance.java:44` | admin, tenant-scoped | **Không có caller nào trong cây** (grep chỉ chính file + javadoc): đường khử F10 chưa nối bề mặt vận hành |
| 25 | Hành động execute/dryRun | RS `JdbcDataActionExecutor.java:104,164`, requireCaller :196 | callerGroups + sàn loại từng bước qua store | Không phạm vi dữ liệu khai báo ∩ grant hàng/trường; dry-run oracle như chạy thật nếu cổng thiếu |
| 26 | Execution tra cứu/replay | RS `JdbcDataActionExecutor.java:328`; hash gồm actor `DataActionPayloads.java:454` | chính chủ/admin; replay khác actor = xung đột | Tốt; còn thiếu kiểm quyền hiện tại khi replay sau thu hồi (T-ACC-07g) |
| 27 | Định nghĩa hành động list/available/versions | RS `DataActionDefinitionService.java:128,145,222` | caller thấy bản published gọi được | Trả **toàn bộ steps** (tên loại/trường/logic) cho người gọi thường; versions gồm bản retired |
| 28 | Định nghĩa loại list/get/versions/validate/dirty-check | RM `RecordDefinitionController.java:66,104,138,116,153` | canAccess theo allowedGroups | Schema đầy đủ gồm trường sensitive; validate trả instanceCount toàn loại gồm xoá mềm (`JdbcInstanceCountPort.java:31`) = oracle số lượng; dirty-check nhận mẫu ngoài vào |
| 29 | Cursor phân trang | RS `domain/CursorCodec.java:26` | Base64 không ký, chứa giá trị sort dạng rõ | Sửa tay cursor nhảy vị trí; giá trị sort trường nhạy cảm đọc được trong cursor; không gắn policy version/actor |
| 30 | purgeExpiredExecutions | RS `JdbcDataActionExecutor.java:144` | **không actor, không tenant** | Caller API nội bộ xoá execution mọi tenant; job retention `ExecutionRetentionJob.java:50` là đường dự kiến duy nhất — phải khoá bề mặt |
| 31 | Job nền: promotion/projection poller/relay | RS `PromotionRegistry.java:382`, `JdbcProjectionService.java:99` | hệ thống đa tenant | Đúng bản chất job; rủi ro là kết quả job (chỉ mục slot trường sensitive, tài liệu chiếu) trở thành bề mặt đọc vòng — slot sensitive phải theo cùng luật filter |
| 32 | Export/import/báo cáo/in/suggest/facet/highlight | — | **chưa tồn tại** trong recordstore | GĐ6 dựng mới: bắt buộc qua gate ngay từ đầu, không đường tắt đọc bảng |
| 33 | Lỗi phân biệt | RS `JdbcRecordStore.java:764` (liệt kê callerGroups), versionConflict kèm rowVersion, `QueryCompiler.java:357` | một phần thống nhất 404 | Metadata rò qua thông điệp; chốt danh mục lỗi §3 |
| 34 | Nhóm `admin` là chuỗi ma thuật | RS `DefinitionSnapshot.java:23`, `ProjectionDefinitions.java:30`, RM `RecordDefinitionController.java:42` | groups chứa "admin" | Nhóm IdP tên admin ở bất kỳ tenant/ngữ cảnh nào thành admin tenant; GĐ5 cần vai trò tường minh tách namespace |
| 35 | allowedGroups parse hai nơi | RS `DefinitionRepository.java:102`, `ProjectionDefinitions.java:121` | fallback đọc JSON gốc khi cột rỗng | Hai bản sao logic phân quyền: sửa một quên một = lệch cổng giữa đường nóng và chiếu; gate duy nhất phải thay cả hai |

## Kết luận cho thi công GĐ5

1. Cổng `DataAccessGate` phải thay **cả** `actorAllowed` ở đường nóng,
   `ProjectionDefinitions.actorAllowed` ở chiếu, `canAccess` ở
   recordmodel và `canCall` ở hành động — bốn bản sao hiện tại là bốn
   chỗ lệch tương lai.
2. Thứ tự lát an toàn: danh tính thống nhất (F-G5-01) → gate + mặt nạ
   toView/definition (#2) → filter/sort/aggregate/search (#3,#7,#19)
   → ghi/reference/unique/incoming (#8–#12) → history/movement/rollup
   (#13–#16) → sự kiện/relay (#22–#24) → hành động (#25–#27).
3. Ba quyết định phải chốt trước khi code, không để hiện trạng tự
   thành chính sách: admin lọc sensitive (#3/T-ACC-02h), unique oracle
   (#10/T-ACC-02k), relations GET trả id đích ngoài phạm vi (#12).
