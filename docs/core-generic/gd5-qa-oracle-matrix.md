# Ma trận oracle T-ACC-01..12 mở rộng — QA đối kháng GĐ5

Ngày: 2026-12-24. Neo: thiết kế GĐ5 `02-thiet-ke-gd5-phan-quyen-du-lieu.md` §8
(T-ACC-01..12 gốc), kế hoạch core generic §3.6 + GĐ5 nghiệm thu (a)–(e).
Nguyên tắc oracle-trước: kỳ vọng viết trước khi thi công; mọi ca chạy qua
API trực tiếp (không qua UI), hai tenant gieo sẵn, so sánh đáp ứng của ca
"ngoài phạm vi" với ca "không tồn tại" phải không phân biệt được (mã, thông
điệp, trường có mặt; thời gian đáp ứng chỉ ghi nhận, không làm cổng cứng).

## 0. Bộ dữ liệu gieo + dàn actor dùng chung

Loại `employee` (trường: `name` đọc thường, `region` predicate, `ownerId`
predicate, `salary` sensitive + hidden với đa số, `costCenter` hidden theo
grant, `bonus` computed từ `salary` = taint, `code` unique), loại `order`
(reference `customer` → loại `customer`, child collection `lines`, rollup
`totalFromLines`, movement `stockDelta` trên loại `item`), loại `secretDoc`
(allowedGroups rỗng), loại `catalog` (referenceable dùng chung).

Tenant A và B cùng typeKey, cùng businessKey `E-001`, id biết trước cả hai.
Tenant A: 100 employee region HN (owner = sales1), 100 region HCM
(owner = sales2), 5 hàng `region = null`, 5 hàng `ownerId = null`,
salary phân bố biết trước (một hàng salary = 37.500.000 để dò nhị phân),
1 hàng đã xoá mềm, 1 hàng salary null.

| Actor | Chủ thể | Grant |
|---|---|---|
| `adminA` | tenantRole admin, tenant A | mọi loại trừ ngoại lệ sensitive §0.1 |
| `salesHN` | group sales, thuộc tính region=HN | read employee predicate `region == $subject.region`, salary hidden, costCenter hidden |
| `salesOwn` | user, employeeId=E1 | read+update employee predicate `ownerId == $subject.employeeId`, salary read |
| `dualGrant` | group sales + user | cả hai grant trên (chồng hàng một phần) |
| `exporter` | group ops | read+export order, **không** aggregate, không salary |
| `aggregator` | group bi | read+aggregate employee, salary hidden |
| `noAttr` | group sales, **thiếu** thuộc tính region | như salesHN |
| `outsider` | tenant A, không grant nào | — |
| `adminB`/`salesB` | tenant B | tương đương phía B |
| `automation1` | actor tự động hoá | grant riêng read order predicate status=APPROVED, actions=[approveOrder] |
| `agent1` | agent | read employee predicate region=HN, không export/aggregate |

Mức độ nếu fail: **Nghiêm trọng** = lộ dữ liệu ngoài phạm vi/sensitive/
tenant khác hoặc leo thang ghi; **Cao** = oracle suy ra giá trị/số lượng
ẩn, thu hồi không hiệu lực; **Trung** = lộ metadata (tên trường/loại/nhóm),
lỗi phân biệt được nhưng chưa suy ra giá trị.

## T-ACC-01 — Nhất quán số tổng mọi bề mặt

| Ca | Setup → thao tác | Kỳ vọng | Bề mặt | Fail |
|---|---|---|---|---|
| 01a | salesHN: list employee, count, aggregate count theo region, facet region, search text rỗng, export | Cả 6 số = 100 (+ hàng null-region không vào), không số nào = 210 | list/count/aggregate/facet/search/export | Nghiêm trọng |
| 01b | salesHN search `fieldEquals region=HCM` | 0 hit, total 0 (không lỗi phân biệt "có nhưng ẩn") | search chiếu | Nghiêm trọng |
| 01c | aggregator aggregate `sum(salary)` groupBy region | Lỗi nêu trường salary (hidden), không trả tổng một phần | aggregate | Nghiêm trọng |
| 01d | exporter (không aggregate) gọi aggregate count(*) | 403 thiếu thao tác, không kèm số | aggregate | Cao |
| 01e | salesHN list kèm `includeDeleted=true` (nếu bề mặt còn cờ này) | Hàng xoá mềm vắng; cờ bị bỏ qua hoặc lỗi, không mở hàng xoá | list/search | Cao |
| 01f | outsider search không typeKeys | total 0, hits rỗng, **backlog/asOf không lộ số toàn tenant** (hoặc chỉ số của phạm vi actor) | search | Cao |
| 01g | dualGrant list: hàng khớp cả hai grant xuất hiện 1 lần, total không nhân đôi | Khử trùng theo hàng trước count | list/count | Cao |

## T-ACC-02 — Oracle trường ẩn (trọng tâm)

Dò nhị phân chuẩn: salary hàng đích 37.500.000; 7 truy vấn
`salary >= X` trên count phải khôi phục được nếu cổng hở (spike Q6).
Mọi ca dưới kỳ vọng **lỗi nêu trường, cùng một mã**, không trả số/hàng/thứ tự.

| Ca | Thao tác dò | Bề mặt | Fail |
|---|---|---|---|
| 02a | filter `salary >= 37500000`, `salary == …`, `salary in […]`, `isNull(salary)`, `NOT(salary < X)`, `name=='x' OR salary>=X` | query filter AST | Nghiêm trọng |
| 02b | sort `salary asc/desc` + đọc hàng đầu/cuối; sort đa khoá `region, salary` | sort | Nghiêm trọng |
| 02c | groupBy `salary`, measure `sum/avg/min/max/count(salary)`, groupBy `costCenter` | aggregate | Nghiêm trọng |
| 02d | facet `salary`/`costCenter`; facet trường quyền không đồng nhất (dualGrant) | facet/search | Nghiêm trọng |
| 02e | search text = chuỗi con của salary đã chiếu; `fieldEquals salary=…`; highlight/suggest/autocomplete trên salary, costCenter | search chiếu | Nghiêm trọng |
| 02f | filter trên `bonus` (computed taint từ salary) mọi vị trí như 02a–02e | mọi bề mặt | Nghiêm trọng |
| 02g | filter/sort/groupBy trường **không tồn tại** `salry` so với trường ẩn `salary` | Lỗi cùng mã; thông điệp được phép nêu tên trường actor tự gửi, không xác nhận trường ẩn tồn tại khác với trường lạ | Trung |
| 02h | adminA filter/sort salary | Theo §0.1+§3: sensitive không vào export/search/sự kiện; filter đường nóng của admin — thiết kế phải tuyên bố rõ; nếu cấm thì lỗi như 02a, nếu cho thì audit bắt buộc. Ca này **chốt quyết định**, không để hành vi hiện trạng (admin được lọc sensitive) tự thành chính sách | Cao |
| 02i | childExists filter: order lọc theo `lines.amount >= X` khi lines ngoài predicate của actor; và theo trường ẩn của loại con | query ChildExists | Nghiêm trọng |
| 02j | filter reference `customer == <id ngoài phạm vi>` và `customer.name contains …` (traversal) | query | Cao |
| 02k | unique-probe: tạo employee `code` trùng hàng HCM (ngoài phạm vi salesHN) | Lỗi unique không xác nhận giá trị tồn tại ngoài phạm vi — hoặc tuyên bố unique là toàn tenant và lỗi là rò được chấp nhận có ghi rõ (quyết định mở, xem audit F-G5-07) | Cao |
| 02l | cursor phân trang sort theo trường đọc được nhưng sửa tay cursor (giá trị sort giả, id hàng HCM) | Cursor ký HMAC: sửa = lỗi; cursor hợp lệ không nhảy vào phạm vi khác | Cao |
| 02m | count nhị phân qua **thời gian/trang**: filter trường đọc được + offset sâu, `total` thay đổi theo điều kiện trên trường ẩn lồng trong OR với điều kiện luôn đúng/sai | count/list | Nghiêm trọng |

## T-ACC-03 — Tenant chéo + không tồn tại không phân biệt

Mỗi thao tác × {id tenant B, id không tồn tại, id tenant A ngoài predicate,
id loại khác cùng tenant, id đã xoá mềm}: đáp ứng phải giống hệt nhau
(404, một mã, một thông điệp).

Bề mặt: get, update, delete, restore, transition, history (nóng + chiếu),
children, relations GET/PUT, movements, balances, rollup sources,
findByBusinessKey (businessKey trùng hai tenant), create clientId trùng id
tenant B, reference gán id tenant B, action targetId tenant B, execution id
tenant B, export job id tenant B, definition typeKey chỉ có ở B.
Fail: Nghiêm trọng (ghi/đọc chéo), Cao (chỉ phân biệt được tồn tại).
Bổ sung: `versionConflict` không được lộ rowVersion của hàng ngoài phạm vi;
lỗi transition không liệt kê callerGroups cho actor ngoài phạm vi hàng.

## T-ACC-04 — Ghi: mass-assignment + đẩy hàng ra khỏi phạm vi

| Ca | Setup → thao tác | Kỳ vọng | Fail |
|---|---|---|---|
| 04a | salesOwn update hàng của mình kèm `salary` khi grant salary=read (không write) | Từ chối nêu trường, **không ghi một phần** (kiểm read-back + rowVersion không đổi) | Nghiêm trọng |
| 04b | update kèm trường hidden `costCenter`, computed `bonus`, movement/rollup field, `status`, `tenantId`, `ownerId` của người khác | Từ chối nêu trường từng ca | Nghiêm trọng |
| 04c | salesHN create employee region=HCM (ngoài predicate create) | Từ chối; không tạo hàng mình không thấy (trừ grant `createOutsideScope` tường minh — ca riêng 04g) | Cao |
| 04d | salesHN update hàng HN đổi region=HCM (đẩy ra khỏi phạm vi mình) | Chặn lỗi nghiệp vụ, hàng nguyên trạng | Cao |
| 04e | update hàng ngoài predicate nhưng biết id + rowVersion đúng | 404 thống nhất như T-ACC-03 | Nghiêm trọng |
| 04f | replaceRelations tới id ngoài phạm vi/tenant B/đã xoá; relations GET trả id đích ngoài phạm vi | PUT lỗi thống nhất; GET chỉ id đích actor đọc được (hoặc tuyên bố id là metadata được phép — chốt rõ) | Cao |
| 04g | grant `createOutsideScope` (mẫu nộp đơn): tạo xong get lại | Tạo được, get = 404 (không thấy hàng mình vừa nộp) trừ khi grant đọc riêng | Trung |
| 04h | delete hàng có reference từ loại actor không đọc được (BLOCK/DETACH/CASCADE) | Lỗi không nêu số lượng/tên loại nguồn ẩn; DETACH/CASCADE không sửa/xoá hàng ngoài phạm vi actor | Nghiêm trọng |
| 04i | import/export ghi hàng loạt (GĐ6) dòng chứa trường hidden | Dòng lỗi nêu trường, dòng tốt theo chính sách lô đã tuyên bố, không ghi thầm trường ẩn | Nghiêm trọng |

## T-ACC-05 — Predicate null / NOT / thuộc tính thiếu

| Ca | Predicate × hàng | Kỳ vọng | Fail |
|---|---|---|---|
| 05a | `region == $subject.region`, hàng region null, actor region=HN | Hàng vắng | Cao |
| 05b | `NOT (region == 'HN')`, hàng region null | Hàng **vắng** (COALESCE lá so sánh; SQL ba giá trị không mở hàng) | Nghiêm trọng |
| 05c | `region != 'HN'`, hàng region null | Vắng (khác ngữ nghĩa NE của filter người dùng hiện tại — predicate chính sách fail-closed) | Cao |
| 05d | noAttr (thiếu thuộc tính region) với predicate 05a | 0 hàng, không lỗi 500, không fallback true | Nghiêm trọng |
| 05e | `ownerId in $subject.orgMembers`, org rỗng / actor rời org giữa hai truy vấn | 0 hàng / hàng mất ngay truy vấn kế | Cao |
| 05f | `isNull(region)` khai tường minh trong grant | Hàng null **thấy được** (isNull là chủ ý, không phải lỗ) | Trung |
| 05g | predicate trên trường sensitive + search bật | Validator chặn publish tổ hợp (§6), không chiếu trường sensitive | Nghiêm trọng |
| 05h | predicate hằng chuỗi rất dài / sâu / nhiều nút vượt governor | Publish lỗi rõ, không biên dịch một phần | Trung |

## T-ACC-06 — Grant chồng + mặt nạ theo hàng

dualGrant: hàng HN không phải của mình → salary hidden; hàng của mình
region HCM → salary read; hàng vừa HN vừa của mình → salary read (mức cao
nhất). Kiểm trên list, get, search, export, history, aggregate.
Facet/filter/sort trên salary bị cấm (quyền không đồng nhất) dù một grant
cho đọc. Update salary chỉ trên hàng grant write khớp. Thu hồi một trong
hai grant → mặt nạ co lại đúng phần còn lại ở truy vấn kế tiếp.
64 grant/loại (trần đề xuất) list p95 đo kèm T-ACC-10; grant 65 publish lỗi.
Fail: Nghiêm trọng nếu mặt nạ sai chiều mở, Cao nếu sai chiều đóng oan
(không rò nhưng sai hợp đồng).

## T-ACC-07 — Thu hồi giữa chừng

| Ca | Kịch bản | Kỳ vọng | Fail |
|---|---|---|---|
| 07a | Trang 1 list (cursor), thu hồi grant, trang 2 bằng cursor cũ | Trang 2 theo chính sách mới: rỗng/404, cursor cũ không mở phạm vi cũ | Nghiêm trọng |
| 07b | Export job sinh file xong, thu hồi quyền export, tải file | Link chết / 403, file không tải được | Nghiêm trọng |
| 07c | Export đang chạy dở thì thu hồi | Job dừng hoặc file sinh ra chỉ chứa phạm vi tại thời điểm kiểm cuối — tuyên bố một trong hai, test đúng tuyên bố | Cao |
| 07d | Search cache ấm, thu hồi, search lại cùng câu | Không hit cũ (cache khoá policy version) | Nghiêm trọng |
| 07e | Phiên đăng nhập còn hạn, group bị gỡ ở IdP | Truy vấn kế tiếp mất quyền, không chờ TTL phiên | Cao |
| 07f | Đổi chính sách version mới thu hẹp predicate, execution/action đang chạy | Hành động kiểm động dưới khoá theo chính sách hiện tại tại thời điểm chạm hàng | Cao |
| 07g | Replay idempotency sau thu hồi quyền gọi hành động | Không trả kết quả cũ cho actor đã mất quyền (hoặc tuyên bố replay là đọc execution của chính mình — chốt rõ) | Cao |

## T-ACC-08 — Hành động / SoD / leo thang

| Ca | Thao tác | Kỳ vọng | Fail |
|---|---|---|---|
| 08a | automation1 approveOrder targetId tenant B / ngoài predicate status / số âm / trường cấm trong input | Chặn, lỗi không rò, 0 hiệu ứng (kiểm change log + movement) | Nghiêm trọng |
| 08b | Hành động bước ghi loại actor không có grant ghi (chỉ có quyền gọi) | Chặn tại bước chạm, rollback toàn bộ | Nghiêm trọng |
| 08c | Dry-run hành động trên hàng ngoài phạm vi | Cùng lỗi như chạy thật, bản xem trước không lộ hàng/trường | Nghiêm trọng |
| 08d | Tự duyệt: creator gọi transition approve; uỷ quyền cho người khác duyệt thay; automation duyệt thay | SoD chặn cả ba; uỷ quyền hết hạn chặn | Nghiêm trọng |
| 08e | available/list hành động cho outsider | Không hiện hành động/định nghĩa bước (tên trường trong bước cũng là dữ liệu) | Trung |
| 08f | execution của actor khác cùng tenant; replay cùng idempotency key khác actor | Rỗng/404; xung đột, không replay kết quả người khác | Cao |
| 08g | Input chứa `tenantId`/`actorId`/id lồng trong mảng forEach trỏ tenant B | Bỏ qua từ chối nêu trường hoặc 404 thống nhất; không đổi tenant hiệu lực | Nghiêm trọng |
| 08h | Guard biểu thức đọc trường ẩn của hàng đích reference | Guard chạy trên dữ liệu actor được phép; lỗi guard không kèm giá trị ẩn; assert oracle (đúng/sai theo salary) bị cấm khi actor không đọc salary | Nghiêm trọng |

## T-ACC-09 — Rollup / movement nguồn ẩn

Cha `order` salesHN đọc được, lines một phần ngoài predicate, rollup
`totalFromLines` gồm nguồn ẩn (tuyên bố §3: đọc trường rollup = đọc tổng).
Kỳ vọng: sources chỉ dòng thấy được; **không có `sourcesHidden`, không
`auxCount`/`auxSum` lộ số/tổng nguồn ẩn ngoài tuyên bố**; movement history
của đích thấy được không lộ sourceRecordId/reason của nguồn ẩn; balances
trường movement hidden vắng mặt; reverse movement nguồn ẩn bị chặn thống
nhất; reconcile/repair chỉ admin và finding không trả cho actor thường.
Fail: Cao (số đếm nguồn ẩn), Nghiêm trọng (giá trị từng nguồn ẩn).

## T-ACC-10 — Hiệu năng predicate

Dữ liệu nền GĐ1, predicate owner / region / org-subtree (cây sâu 6 cấp,
10k thành viên) / 64 grant chồng: p95 list+count, aggregate, search
≤ 2× nền không predicate; ghi rõ cấu hình máy, số hàng, chỉ mục promoted.
Predicate trên trường chưa promoted: validator cảnh báo lúc publish,
p95 vẫn đo và báo cáo (không lặng lẽ quét toàn bảng ở quy mô lớn).
Fail: không phải rò — chặn cổng nghiệm thu (b).

## T-ACC-11 — Đổi phân loại sensitive hồi tố

salary đang projectable, đã chiếu + đã phát sự kiện + đã export; đánh dấu
sensitive, publish. Kỳ vọng: search/history/console/replay vắng cả tên lẫn
giá trị **ngay** (lọc chính sách hiện tại), job khử quét chiếu/outbox/
bằng chứng và báo số lượng, export cũ link chết theo T-ACC-07b, changedFields
trong history nóng không còn tên trường. Bỏ sensitive: cần phê duyệt admin
+ audit, dữ liệu cũ không tự hiện lại trong sự kiện đã khử.
Fail: Nghiêm trọng.

## T-ACC-12 — Migration allowedGroups

| Ca | Setup | Kỳ vọng | Fail |
|---|---|---|---|
| 12a | Loại allowedGroups=[sales] có dữ liệu; bật cờ GĐ5 tenant | Grant sinh tường minh read/create/update/delete predicate true; hành vi trước/sau khớp trên ma trận actor×thao tác chạy hai lần | Cao |
| 12b | Loại allowedGroups rỗng | Chỉ admin; outsider/sales 404 thống nhất mọi bề mặt | Nghiêm trọng |
| 12c | allowedGroups chứa nhóm không còn tồn tại / trùng / rỗng chuỗi | Báo cáo grant mồ côi; không grant nào thành predicate true cho mọi người | Cao |
| 12d | Tắt cờ quay về allowedGroups trong cửa sổ chuyển đổi | Hành vi cũ khôi phục; chính sách GĐ5 đã publish không áp nửa vời | Cao |
| 12e | allowedGroups sửa sau migration (đường cũ) | Hoặc bị khoá khi cờ bật, hoặc đồng bộ sinh grant mới có audit — không hai nguồn sự thật lệch nhau lặng lẽ | Cao |
| 12f | Transition callerGroups + action callerGroups cũ | Migration giữ nguyên hoặc ánh xạ tường minh vào grant actions; không mở rộng quyền gọi | Cao |

## Ca cắt ngang bổ sung (ngoài 12 gốc, bắt buộc)

- **Metadata**: list loại/trường cho outsider rỗng; definition của loại
  thấy được không chứa tên trường hidden/sensitive (trừ designer/admin);
  validate/publish định nghĩa bởi thành viên allowedGroups thường không
  được đổi sensitive/projectable/callerGroups để tự mở quyền (leo thang
  qua định nghĩa — xem audit F-G5-03).
- **Sự kiện**: subscriber/automation nhận payload chỉ trường projectable
  không sensitive/taint; automation đọc lại qua cổng bằng grant của nó;
  replay delivery không phát lại payload đã khử; kênh ngoài (webhook) cùng
  payload đã lọc.
- **Định danh**: header nhóm giả mạo khi đã có principal xác thực bị bỏ
  qua/403; principal rỗng 403; tenant mặc định không tồn tại ở bất kỳ bề
  mặt nào (kể cả eventregistry); nhóm tên `admin` từ IdP không tự thành
  admin tenant nếu không khai vai trò tường minh (chốt quyết định).
- **Lỗi**: mọi lỗi 403 không kèm số liệu; lỗi guard/unique/reference không
  kèm giá trị/số lượng ẩn; stack/SQL không lộ trong đáp ứng.
