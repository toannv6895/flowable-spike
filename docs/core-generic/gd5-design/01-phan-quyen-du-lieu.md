# Thiết kế GĐ5 core generic — phân quyền dữ liệu loại/hàng/trường

Ngày: 2026-12-24. Trạng thái: **thiết kế trước, hợp đồng đóng băng chuẩn
bị thi công** — không sửa cây sản phẩm, không push main. Neo: kế hoạch
core generic 2026-12-23 §3.6 (ba mức fail-closed, predicate xuống SQL,
số tổng cũng là dữ liệu), §4 GĐ5 + nghiệm thu (a)–(e), phụ lục chiếu
(phân quyền áp cả lớp chiếu); thiết kế GĐ4 (`core-gd4-design/01` §3,
`05` §3 — điểm cắm trường nhạy cảm); hiện trạng mã: `ActorContext`
(tenant+user+groups+source tường minh, principal rỗng bị từ chối),
`RecordQuery` (filter AST đẩy xuống DB, predicate do store biên dịch
một cổng), `FieldDef.sensitive/projectable/searchable/aggregatable`,
`allowedGroups` mức loại (rỗng = chỉ admin tenant), `AggregateQuery`
groupBy/measure trên trường promoted. Phụ thuộc cứng: P0 fail-closed
identity — xây trên danh tính còn system-bypass thì nghiệm thu vô nghĩa.

## 0. Kết luận trước

Một nguyên tắc: **mọi đường đọc/ghi/đếm/tổng hợp/tìm kiếm/xuất/sự kiện
đi qua một cổng phân quyền duy nhất biên dịch từ actor + chính sách đã
publish; caller không tự thêm/bỏ predicate được.** Sáu quyết định:

1. **Grant là đơn vị chính sách duy nhất.** Một grant = chủ thể (người/
   nhóm/đơn vị org/vai trò tenant/actor tự động hoá/agent) × loại bản
   ghi × thao tác × predicate hàng × quyền trường. Nhiều grant hợp
   (union) theo từng hàng: hàng thấy được nếu bất kỳ grant nào khớp;
   quyền trường trên hàng đó là mức cao nhất trong các grant khớp
   hàng đó. Không deny-rule ở v1 (deny + union là nguồn lỗi khó kiểm
   chứng); ngoại lệ cứng duy nhất: trường `sensitive` không bao giờ
   vào sự kiện/chiếu/xuất hàng loạt, bất kể grant.
2. **Predicate hàng là tập con biểu thức biên dịch được xuống cả SQL
   lẫn truy vấn chiếu**, type-check khi publish chính sách, không
   lọc sau trong bộ nhớ, không hàm tuỳ ý/subquery ở v1.
3. **Trường ẩn bị cấm ở mọi vị trí truy vấn** — filter, sort, groupBy,
   measure, facet, highlight, autocomplete — không chỉ vắng trong kết
   quả. Lọc/đếm trên trường ẩn là oracle dò giá trị bằng nhị phân
   (spike Q6 trong báo cáo QA GĐ4: 7 truy vấn count khôi phục đúng
   lương). Đây là điều khoản quan trọng nhất của giai đoạn.
4. **Số tổng/count/facet/aggregate tính sau predicate**, cùng cổng,
   không đường tắt "đếm nhanh toàn tenant". Tổng trên tập actor thấy
   được; UI không hiện tổng toàn cục kèm theo để trừ ra phần ẩn.
5. **Hành động kiểm hai lớp**: quyền gọi của actor ∩ phạm vi dữ liệu
   khai báo của hành động; không quyền hệ thống vô hạn, không leo
   thang qua tham số id/tenant/trường cấm (nghiệm thu e).
6. **Chính sách version hoá + publish đóng băng như định nghĩa**;
   migration `allowedGroups` sinh grant tương đương tường minh; không
   khai báo = chỉ admin tenant (fail-closed giữ nguyên từ GĐ1).

## 1. Mô hình chính sách

```jsonc
{
  "policyKey": "sales-own-region", "version": 3, "status": "published",
  "grants": [{
    "subject": {"kind": "group|user|orgUnit|tenantRole|automation|agent",
                "key": "sales", "includeSubtree": true},   // orgUnit
    "typeKey": "salesOrder",
    "operations": ["read","create","update","transition","export","aggregate"],
    "rowPredicate": "$record.region == $subject.region && $record.ownerId in $subject.orgMembers",
    "fields": {"default": "read",            // hidden|read|write
               "overrides": {"costPrice": "hidden", "discount": "write"}},
    "actions": ["approveOrder"]              // quyền gọi, giao với phạm vi hành động §5
  }]
}
```

- Thao tác tách riêng: `read/create/update/delete/transition/export/
  aggregate/search` — có `read` không tự có `export`/`aggregate`
  (xuất hàng loạt và tổng hợp là bề mặt rò riêng). `search` là đọc qua
  lớp chiếu, cùng predicate.
- Quyền trường ba mức `hidden < read < write`; mặc định của grant khai
  tường minh, override theo trường. Trường hệ thống (id/status/version/
  thời gian) đọc được khi hàng thấy được; `status` chỉ đổi qua
  transition (GĐ2), quyền transition theo chuyển đổi khai trong máy
  trạng thái giao với grant.
- Chủ thể lấy từ Identity/org (userId, groups, org unit + cây con,
  thuộc tính chủ thể có kiểu trong allowlist: `region`, `employeeId`,
  `managerId`…). Thuộc tính ngoài allowlist không dùng được trong
  predicate — validator publish chặn. Không dựng hệ danh tính thứ hai.
- Admin tenant: vai trò tường minh, thấy mọi loại trong tenant, mọi
  thao tác trừ ngoại lệ `sensitive` ở §0.1 và SoD §5; mọi truy cập
  admin vào dữ liệu nhạy cảm ghi audit. Không có actor không tenant,
  không system-bypass (kế thừa `ActorContext`).

## 2. Predicate hàng: ngôn ngữ và biên dịch

Tập con đóng băng v1 (mở rộng bằng version chính sách, không nới ngầm):

- So sánh trường scalar của bản ghi với hằng, thuộc tính chủ thể,
  hoặc tập thuộc tính (`in $subject.groups`, `in $subject.orgMembers`
  biên dịch thành tham số mảng/EXISTS trên bảng org đóng băng lúc
  truy vấn — không chụp danh sách thành viên vào chính sách).
- `== != < <= > >= in isNull/isNotNull`, `AND/OR/NOT`, ngoặc; enum/
  trạng thái so sánh bằng; reference một cấp so sánh id
  (`ownerId == $subject.employeeId`), **không traversal** sang trường
  của bản ghi đích ở v1 (tránh join ẩn + rò qua bản ghi đích).
- Cấm: hàm, tổng hợp, child-exists, biểu thức số học, tham chiếu
  trường computed suy diễn từ trường nhạy cảm (taint, §4), hằng chuỗi
  tự do dài (governor độ dài/sâu/nút như biểu thức).
- Ngữ nghĩa null fail-closed: so sánh với null = false; `NOT` trên
  biểu thức chứa null không tự thành true — biên dịch SQL bọc
  `COALESCE(pred, false)` ở lá so sánh để logic ba giá trị của SQL
  không mở hàng. Ca test bắt buộc: hàng thiếu trường predicate,
  grant `NOT (region == 'HN')`, actor không thuộc tính region.
- Biên dịch: trường promoted → cột slot; trường thường → biểu thức
  JSONB có cast an toàn theo kiểu định nghĩa; mọi hằng/thuộc tính là
  tham số bind, không nội suy chuỗi. Cùng AST biên dịch sang truy vấn
  chiếu (trường predicate phải có trong tài liệu chiếu, §6).
- Hiệu năng: trường dùng trong predicate của loại nào thì khuyến nghị
  `indexed`/promoted khi publish chính sách (validator cảnh báo, không
  chặn); cổng nghiệm thu (b) p95 truy vấn GĐ1 không vượt 2× khi bật
  predicate — đo trên bộ dữ liệu GĐ1, predicate điển hình owner/region/
  org-subtree.

Hợp nhiều grant: predicate hiệu lực = OR các predicate của grant khớp
chủ thể+loại+thao tác. Quyền trường theo hàng: trường f đọc được trên
hàng r nếu tồn tại grant khớp r với quyền f ≥ read. Hệ quả thi công:
truy vấn danh sách phải trả kèm mặt nạ trường theo hàng — biên dịch
thành `CASE WHEN <pred_i> THEN data->'f' END` cho trường có quyền
không đồng nhất giữa các grant; trường đồng nhất mọi grant thì cắt ở
tầng chiếu kết quả. Trần số grant/loại/tenant là governor (đề xuất
64) để CASE không phình vô hạn; vượt trần là lỗi publish rõ.

## 3. Cổng thực thi theo bề mặt

Mọi bề mặt gọi cùng `DataAccessGate.authorize(actor, type, operation)`
trả về `CompiledAccess` (predicate SQL + mặt nạ trường + thao tác được
phép); store/query/aggregate/search/export không nhận predicate từ
caller.

| Bề mặt | Điều khoản |
|---|---|
| List/get/count | Predicate + tenant trong WHERE; get hàng ngoài phạm vi = 404 như không tồn tại; count sau predicate |
| Filter/sort của người dùng | Chỉ trường actor đọc được trên loại đó (đồng nhất mọi grant hoặc theo hàng thì cấm filter/sort — oracle); trường ẩn/sensitive → lỗi nêu trường, không lặng lẽ bỏ điều kiện |
| Aggregate/groupBy/facet | Cần thao tác `aggregate`; groupBy/measure chỉ trường đọc đồng nhất; tổng sau predicate; nhóm nhỏ (k-anonymity) không hứa ở v1, ghi rõ: aggregate trên tập thấy được là dữ liệu actor được phép suy ra |
| Search chiếu | §6 |
| Export/in | Cần `export`; cùng predicate + mặt nạ trường; file sinh qua job mang actor + policy version, tải lại kiểm quyền hiện tại (thu hồi quyền sau khi sinh file thì link chết) |
| Tạo/sửa/xoá | Hàng mới phải thoả predicate của grant `create` (không tạo hàng mình không thấy trừ grant khai `createOutsideScope` tường minh cho mẫu nộp đơn); sửa không được đẩy hàng ra ngoài phạm vi của chính mình nếu không có grant bao phủ trạng thái sau — chặn với lỗi nghiệp vụ, tránh "sửa xong mất dấu"; trường ẩn/read-only trong payload ghi → **từ chối nêu trường**, không bỏ qua im lặng (mass-assignment + báo cáo≠thật); computed/movement/rollup không ghi trực tiếp (kế thừa GĐ2/GĐ3) |
| Reference | Gán reference tới bản ghi ngoài phạm vi đọc: lỗi thống nhất như id không tồn tại, trừ loại đích khai `referenceable` cho grant (danh mục dùng chung) — khi đó chỉ lộ id + trường nhãn khai báo; traversal đọc `customer.name` khi hàng đích không thấy được → null + cờ ẩn, không 404 cả bản ghi cha |
| Rollup/movement | Giá trị rollup là trường của cha, theo quyền trường cha; danh sách nguồn/movement history lọc theo quyền loại nguồn + predicate nguồn, **không trả `sourcesHidden: n`** (số đếm nguồn ẩn tự nó là rò — QA GĐ3 F5); tổng rollup gồm nguồn ẩn là tuyên bố sản phẩm: ai đọc được trường rollup thì đọc được tổng đó |
| Sự kiện/automation/agent | Payload theo GĐ4 F9 (taint, lọc tên trường); automation/agent actor có grant riêng, đọc lại dữ liệu qua cổng với phạm vi của nó, không mượn payload vòng quyền |
| Định nghĩa/metadata | Danh sách loại/trường lọc theo quyền loại; trường ẩn không hiện trong schema trả cho actor không có quyền trường đó (tên trường cũng là dữ liệu), trừ admin/designer có quyền thiết kế riêng |
| Lỗi | Ngoài tenant/ngoài phạm vi/không tồn tại: 404 một mã một thông điệp; thiếu thao tác trên loại thấy được: 403 không kèm số liệu; lỗi guard không kèm giá trị trường ẩn (kế thừa luật số dư GĐ3) |

Cursor phân trang: keyset cursor ký (HMAC) chứa policy version +
hash actor-scope; đổi chính sách/thu hồi quyền giữa hai trang → trang
sau áp chính sách mới, cursor cũ không mở lại phạm vi cũ. Không trả
`total` toàn cục; `total` là tổng sau predicate nếu UI cần.

## 4. Trường nhạy cảm và taint

- `sensitive` (đã có ở `FieldDef`, validator GĐ1 đã chặn
  sensitive+projectable/searchable/aggregatable/indexed/unique) là
  phân loại dữ liệu, độc lập grant: grant có thể cho đọc trường
  sensitive trên hàng trong phạm vi qua đường nóng có audit, nhưng
  không vào sự kiện/chiếu/export hàng loạt/search.
- Taint khi publish định nghĩa/chính sách/hành động: computed, rollup,
  payload mapping, điều kiện guard hiển thị lỗi — biểu thức đọc trường
  sensitive thì đầu ra mang taint sensitive, áp cùng luật. Validator
  chặn khai taint-output là projectable/searchable/aggregatable.
- Đổi phân loại hồi tố: đánh dấu sensitive sau khi dữ liệu đã phát —
  job khử nhạy cảm quét outbox/chiếu/bằng chứng (QA GĐ4 F10), console
  lọc theo chính sách hiện tại. Bỏ sensitive cũng là thay đổi chính
  sách có audit + phê duyệt admin.

## 5. Hành động, SoD, chống leo thang

- Định nghĩa hành động khai phạm vi: loại + thao tác + trường đọc/ghi
  tối đa. Thực thi: tập chạm thực tế ⊆ phạm vi hành động ∩ quyền actor
  trên từng hàng chạm (kiểm động dưới khoá, không chỉ kiểm tĩnh lúc
  publish — hàng có thể đổi chủ giữa chừng). Hành động "hệ thống"
  (automation/lịch) có actor + grant riêng như §1, không vô hạn
  (dissent D7 kế hoạch).
- Tham số đầu vào không đổi được tenant/actor/phạm vi: id bản ghi
  ngoài phạm vi → 404 thống nhất; số âm/trường cấm theo validator
  hành động (nghiệm thu e).
- SoD khai báo trên chuyển đổi/hành động: `actor != record.createdBy`
  (và biến thể `!= lastModifiedBy`, `notInSameOrgUnitAs creator`) là
  cơ chế generic, chính sách là cấu hình; uỷ quyền (delegation) có thời
  hạn + audit, người được uỷ vẫn bị SoD theo người gốc. Automation
  không thoả SoD thay người duyệt.
- Dry-run hành động áp cùng cổng: bản xem trước không lộ hàng/trường
  actor không thấy, payload hash đóng băng như hợp đồng agent GĐ4.

## 6. Lớp chiếu/search không rò

- Tài liệu chiếu chứa: trường projectable không sensitive + trường
  dùng trong predicate hàng của loại (kể cả không hiển thị) + tenant +
  version. Trường predicate nhạy cảm thì loại đó không chiếu predicate
  đó — validator chính sách chặn publish tổ hợp (predicate trên
  trường sensitive + search bật) thay vì chiếu trường nhạy cảm.
- Truy vấn chiếu do cổng sinh: predicate tenant (từ actor, không từ
  tham số) + predicate hàng biên dịch từ cùng AST + mặt nạ trường theo
  actor. Facet/aggregate/highlight/suggest chỉ trường đọc đồng nhất;
  số tổng/facet sau predicate; suggest/autocomplete là truy vấn như
  mọi truy vấn (nguồn rò kinh điển).
- Trường quyền không đồng nhất giữa grant: kết quả cắt trường theo
  hàng ở tầng truy vấn chiếu; facet trên trường đó bị cấm (không cắt
  được số đếm theo hàng).
- Thu hồi quyền/đổi chính sách: không cần rebuild chiếu (predicate áp
  lúc truy vấn), nhưng đổi tập trường projectable/predicate-field thì
  rebuild phạm vi loại; cache kết quả search khoá theo policy version.
- `asOf` liên tục + tồn đọng theo QA GĐ4 F11; kết quả search không hứa
  đọc-sau-ghi, đường nóng cho nhu cầu đúng ngay.

## 7. Vòng đời chính sách, migration, vận hành

- Chính sách draft → publish đóng băng version + hash; sửa là version
  mới; mọi quyết định phân quyền ghi audit kèm policy version (tra
  được "lúc đó ai thấy gì theo bản nào"). Cache biên dịch khoá
  (tenant, policyVersion, hash thuộc tính chủ thể); thu hồi có hiệu
  lực ở truy vấn kế tiếp, không chờ hết TTL phiên.
- Migration: mỗi `allowedGroups` hiện có → một grant read/create/
  update/delete, predicate `true`, trường mặc định read/write như
  hành vi cũ, sinh tường minh trong báo cáo migration để admin rà
  trước khi bật; loại không allowedGroups giữ chỉ-admin. Bật GĐ5 theo
  tenant có cờ, tắt cờ quay về hành vi allowedGroups trong cửa sổ
  chuyển đổi tuyên bố rõ.
- Công cụ vận hành bắt buộc cùng lát: mô phỏng chính sách (chọn actor
  mẫu × loại → hàng/trường thấy được trên dữ liệu mẫu, giải thích grant
  nào khớp), báo cáo grant mồ côi (nhóm/org không còn tồn tại), cảnh
  báo predicate `true` + export trên loại có trường sensitive.
- UI cấu hình quyền là form theo grant (chủ thể/loại/thao tác/predicate
  dựng bằng chọn trường+toán tử+thuộc tính, không gõ biểu thức tay ở
  v1 builder); JSON là dạng lưu trữ, không phải bề mặt người thiết kế.

## 8. Cắt lát, ma trận test, quyết định mở

Cắt lát: S0 integrator (schema chính sách + cổng + AST predicate +
biên dịch SQL) → A loại/thao tác + migration allowedGroups → B hàng
(predicate + mặt nạ theo hàng) → C trường (filter/sort/aggregate cấm
trường ẩn, taint) → D chiếu/search/export → E hành động/SoD →
F mô phỏng/UI → G QA đối kháng. Ước tính giữ kế hoạch 12–18 pw.

Ma trận nghiệm thu oracle-trước (actor × thao tác × bề mặt, dữ liệu
gieo hai tenant, ba mức quyền trường, predicate owner/region/org):

| ID | Ca | Kỳ vọng |
|---|---|---|
| T-ACC-01 | List/count/aggregate/facet/search/export cùng actor | Bốn số khớp nhau, đều sau predicate, 0 hàng ngoài phạm vi |
| T-ACC-02 | Filter/sort/groupBy/measure/highlight trên trường ẩn, dò nhị phân | Lỗi nêu trường mọi bề mặt, không suy ra giá trị (spike Q6) |
| T-ACC-03 | Get/replay/reference id tenant khác + id không tồn tại | 404 một mã một thông điệp, không phân biệt được |
| T-ACC-04 | Sửa payload chứa trường ẩn/read-only/computed; tạo hàng ngoài predicate | Từ chối nêu trường; không ghi một phần |
| T-ACC-05 | Predicate null/NOT/thuộc tính chủ thể thiếu | Fail-closed, 0 hàng mở oan |
| T-ACC-06 | Hai grant chồng hàng, quyền trường khác nhau | Mặt nạ theo hàng đúng; facet trường không đồng nhất bị cấm |
| T-ACC-07 | Thu hồi grant giữa phân trang/export job/search cache | Trang/file/kết quả sau thu hồi không còn dữ liệu |
| T-ACC-08 | Hành động hệ thống chạm id tenant khác/số âm/trường cấm; SoD tự duyệt + uỷ quyền | Chặn, lỗi không rò; SoD giữ cả qua uỷ quyền |
| T-ACC-09 | Rollup cha thấy được, nguồn ẩn; movement history | Không `sourcesHidden`; nguồn ẩn vắng, tổng theo tuyên bố §3 |
| T-ACC-10 | Predicate owner/region/org-subtree trên dữ liệu GĐ1 | p95 ≤ 2× nền GĐ1 (nghiệm thu b) |
| T-ACC-11 | Đổi trường thành sensitive sau khi đã chiếu/phát | Search/console/replay vắng trường sau job khử (F10 GĐ4) |
| T-ACC-12 | Migration allowedGroups, loại rỗng, grant mồ côi | Hành vi tương đương cũ; rỗng = chỉ admin; báo cáo mồ côi |

Quyết định mở: D5-1 deny-rule có cần ở v2 không (đề xuất: chưa, chờ
nhu cầu thật); D5-2 aggregate nhóm nhỏ ngưỡng k (đề xuất: tuyên bố
không hứa v1, xem lại khi có khách nhạy cảm); D5-3 predicate traversal
reference một cấp (đề xuất: v2, cần đo join + luật rò bản ghi đích);
D5-4 trần grant/loại 64 và trần nút predicate; D5-5 `createOutsideScope`
mặc định tắt. Rủi ro chính: mặt nạ trường theo hàng làm truy vấn danh
sách phình CASE khi nhiều grant — đo ở lát B với 64 grant trước khi
chốt trần; và predicate org-subtree trên cây sâu — vật chất hoá đường
dẫn org (materialized path) ở Identity nếu đo đòi.
