# QA đối kháng core generic GĐ4 — 2026-12-24

Trạng thái: **PARTIAL — QA hợp đồng/giao thức xong, runtime BLOCKED**.
Main được giao `d47bd39` là merge GĐ3 (rollup/reverse/reconcile + tài
liệu thiết kế GĐ3/GĐ4), **chưa có mã GĐ4** (`eventoutbox`,
`external_call_journal`, projection bản ghi) trên main; các lát GĐ4
đang thi công song song ở cây/EC2 riêng, chưa merge. Local không có
cây main `d47bd39`, không Java/PostgreSQL, RAM trống ~0,7 GB — không
chạy được kill/restart thật trên sản phẩm. Phần dưới: (1) oracle viết
trước cho từng nhóm giao việc, (2) finding đối kháng **ngoài ma trận
`core-gd4-design/06`** hoặc chỗ ma trận kỳ vọng chưa chặt, mỗi finding
kèm ca tái hiện chạy ngay khi lát tương ứng merge, (3) spike giao thức
`spike_protocol_counterexamples.py` mã hoá đúng chữ thiết kế
`02`/`05` — **6/6 counterexample tái hiện** (Q1–Q6 dưới). Chưa finding
nào tuyên bố đã tái hiện trên sản phẩm; không push main.

## 0. Oracle trước (bất biến nghiệm thu, viết trước khi nhìn mã lát)

| # | Oracle | Phá oracle = |
|---|---|---|
| O1 | Commit nguồn ⇔ ý định sự kiện tồn tại; rollback ⇔ 0 sự kiện/delivery/journal | mất sự kiện hoặc sự kiện ma |
| O2 | Kill ở bất kỳ điểm nào (trước relay, giữa handler, giữa ghi SENT, giữa gọi ngoài) → sau restart hiệu ứng nội bộ đúng một lần, hiệu ứng ngoài tối đa một lần chưa đối soát | nhân đôi hoặc mất im lặng |
| O3 | Phát lại/replay không đổi `eventId`/payload, không nhân đôi hiệu ứng đã xác nhận | replay = gửi lại tiền/số lượng |
| O4 | Thứ tự perAggregate: n+1 không xử lý trước n trừ SKIPPED có audit tường minh | đảo thứ tự im lặng |
| O5 | Payload sự kiện/chiếu/console không chứa trường ẩn/nhạy cảm **và không suy ra được** qua tên trường, giá trị suy diễn, số đếm, thứ tự | rò trường ẩn |
| O6 | Tenant A không đọc/đếm/đoán/replay được của tenant B; mọi id ngoài tenant = 404 một mã một thông điệp | oracle đoán dữ liệu chéo |
| O7 | UNKNOWN không retry mù, không nằm vô hạn, đóng được hai chiều, quyết định đóng phát sự kiện quay lại quy trình chờ | kẹt chứng từ hoặc gửi đôi |
| O8 | Chiếu rebuild từ snapshot + phát lại chồng lấn = trạng thái PostgreSQL; `asOf` là mốc liên tục, không nhảy qua sự kiện kẹt | tìm kiếm thiếu/thừa mà nhãn nói đúng |
| O9 | Poison/crash-loop vào DLQ có trần; một tenant/người tiêu thụ không đói tenant/người khác | kẹt vĩnh viễn hoặc bão |
| O10 | Mọi cắt vòng/skip/abandon có audit nhìn thấy được; không bỏ im lặng | mất dấu vận hành |

## Finding major

### F1 — Delivery FAILED tự mở chặn thứ tự: đảo thứ tự im lặng (O4) [spike Q1]

`02` §3.2: chỉ delivery PENDING/SENDING cũ hơn mới chặn claim. Poison
event vào FAILED (DLQ) → delivery n+1 cùng bản ghi claim được ngay,
xử lý trước n mà không cần SKIPPED/audit. Tự động hoá nhận
`transitioned APPROVED` trước `created`, chiếu nhận version mới rồi
replay n ghi đè ngược (chiếu có so version, tự động hoá/processSignal
thì không). Điều khoản bổ sung: FAILED vẫn chặn thứ tự cho tới khi
replay thành công hoặc SKIPPED có lý do; console hiện "đang chờ sự
kiện hỏng trước đó". Ca: T-OUT-05 sửa kỳ vọng — bản ghi khác chảy,
**cùng bản ghi dừng**, skip mới mở.

### F2 — Crash-loop không bao giờ vào DLQ: attempts chỉ tăng khi handler sống sót (O9) [spike Q2]

`02` §3.3–3.4: `attempts+1` khi handler trả lỗi tạm thời; reclaim hết
lease "attempts giữ nguyên". Handler giết JVM (OOM, native crash,
kill -9 giữa handler) không ghi được kết quả → reclaim → claim lại →
giết tiếp, attempts đứng 0 vĩnh viễn, chặn thứ tự bản ghi đó vô hạn,
không DLQ, không cảnh báo theo attempts. Điều khoản: **tăng attempts
tại thời điểm claim** (hoặc đếm reclaim riêng có trần), vượt trần →
FAILED `crashLoop`. Ca: handler `System.exit` trong test, lặp
kill/restart 10 vòng, kỳ vọng DLQ + audit, bản ghi khác không ảnh hưởng.

### F3 — Replay SENT cho `externalCall` gửi lại hiệu ứng đã CONFIRMED (O3/O7) [spike Q3]

`02` §3.5 replay FAILED/SENT → PENDING không phân biệt kind. Replay
delivery externalCall đã SENT/CONFIRMED = POST lần hai phía đích.
Cùng lớp: replay automation đã xử lý thì inbox nuốt (an toàn nhưng
console báo "đã replay" trong khi không chạy gì — báo cáo ≠ thật);
replay processSignal có thể signal đôi nếu adapter dedup không cùng
giao dịch engine (F8). Điều khoản: replay theo kind — projection/
eventRegistry tự do; automation/processSignal qua inbox và console
nói rõ "đã xử lý trước, không chạy lại" hoặc ép chạy lại bằng
idempotency key mới có audit; **externalCall cấm replay trực tiếp**,
chỉ đi đường journal đối soát/gửi lại. Ca T-OUT-07 tách theo kind.

### F4 — Lease hết hạn giữa handler ngoài: fencing chặn ghi kết quả, không chặn hiệu ứng (O2) [spike Q5]

Lease 60 giây (`02` §3.1), handler gọi ngoài có trần thời gian đích
có thể > lease, GC pause/đứng máy > lease: relay-1 vẫn gửi POST xong
sau khi mất lease, relay-2 reclaim gửi lần hai; kiểm `claimed_by` khi
ghi SENT chỉ từ chối ghi đè, tiền đã đi hai lần. "Handler dài hơn
lease là lỗi thiết kế handler" không áp được cho HTTP ngoài. Điều
khoản: journal CAS `PREPARED→SENT` một người thắng **trước khi gửi**
(relay thua thấy SENT thì không gửi, chờ sweeper → UNKNOWN); lease
gia hạn heartbeat cho handler dài; trần timeout đích < lease hoặc
lease theo kind. Ca: ép rào chắn handler ngủ > lease rồi gửi, kỳ vọng
đích nhận đúng một POST, journal UNKNOWN/CONFIRMED một đường.

### F5 — Phân loại lỗi journal lạc quan: 5xx/4xx/timeout không chứng minh "chưa nhận" (O7)

`03` §2 + T-JRN-04 giả định 5xx = trước khi nhận, 4xx = vĩnh viễn,
DNS/connect = chưa gửi. Thực tế: 500 sau khi đích đã commit; 502 từ
proxy sau khi chuyển tiếp; 409 trùng khoá là **đã nhận**; 429 là tạm
thời; connect timeout qua proxy/pool không chắc byte đã đi chưa;
client HTTP tự retry ngầm. Phân loại sai một ca = retry mù đúng chỗ
UNKNOWN sinh ra để chặn. Điều khoản đóng băng bảng phân loại bảo thủ:
có bất kỳ đáp ứng HTTP nào → đã nhận, chỉ CONFIRMED/FAILED_FINAL khi
đích khai ngữ nghĩa mã đó trong định nghĩa đích; không đáp ứng sau
khi đã ghi byte → UNKNOWN; chỉ lỗi trước khi ghi byte chứng minh được
(phân giải DNS, connect refused) mới về PREPARED. 202 Accepted ≠
CONFIRMED, là SENT chờ xác nhận. Ca: đích giả lập commit rồi trả 500;
kỳ vọng UNKNOWN, 0 lần gửi lại tự động.

### F6 — Đối soát "chưa nhận" rồi gửi lại đua với commit muộn phía đích (O7)

`03` §3: tra cứu khẳng định không có → gửi lại an toàn. Tra cứu đọc
replica trễ/chỉ mục tra cứu cập nhật chậm → "không có" sai, gửi lại
nhân đôi. An toàn chỉ khi đích hỗ trợ idempotency key và **ép** dedup
phía đích; thiết kế hiện để idempotency key là "nếu hỗ trợ". Điều
khoản: gửi lại tự động chỉ khi đích khai `idempotencyEnforced: true`;
không có thì UNKNOWN đóng tay hoặc chờ cửa sổ trễ khai báo của đích +
tra cứu lại. Ca: đích tra cứu trễ 5 phút, UNKNOWN đối soát ở phút 1,
kỳ vọng không gửi lại tự động.

### F7 — Payload gọi ngoài lưu ở đâu? Journal giữ hash, relay cần thân yêu cầu (O2/O7)

`03` §2.4: journal giữ `request_hash` + tham chiếu kho bằng chứng;
payload sự kiện là allowlist bản ghi, không phải thân yêu cầu đích.
Kill sau commit trước relay: relay dựng lại thân yêu cầu từ đâu?
Dựng lại từ bản ghi hiện tại thì bản ghi đã đổi → hash lệch, gửi nội
dung khác ý định đã duyệt; lấy từ kho bằng chứng thì kho đó là payload
store thật, cần mã hoá/giữ liệu/quyền đọc riêng — chưa thiết kế.
Điều khoản: thân yêu cầu đóng băng lưu cùng ý định (bảng/kho riêng,
mã hoá, TTL theo journal), hash kiểm trước gửi, lệch hash = FAILED
vận hành không gửi. Ca: commit ý định, sửa bản ghi nguồn, kill/restart
relay, kỳ vọng đích nhận đúng payload lúc duyệt.

### F8 — Dedup processSignal/automation không cùng giao dịch với hiệu ứng engine (O2)

Inbox ghi cùng giao dịch hiệu ứng (`02` §3.4) đúng cho automation qua
executor. `processSignal`/`startProcess`: hiệu ứng nằm ở engine
Flowable, giao dịch engine có thể tách khỏi giao dịch inbox tuỳ cách
adapter gọi — kill giữa hai commit = signal đôi hoặc mất. Tương tự
eventRegistry phát ra ngoài hệ thống: phía nhận dedup theo `eventId`
là **giả định về người nhận**, không phải bất biến của ta; webhook
đích không dedup thì nhận đôi khi relay chết giữa handler và SENT.
Điều khoản: ghi rõ từng kind dedup ở đâu, cùng giao dịch nào; kind
không chứng minh được thì tuyên bố at-least-once trong hợp đồng đăng
ký, không hứa E5. Ca: kill giữa signal và ghi inbox bằng rào chắn.

### F9 — Rò trường ẩn qua payload: tên trường, trường suy diễn, mapping khai báo (O5)

Ba đường `01` §3 chưa đóng: (a) `changedFields` chứa **tên** trường
nhạy cảm + thời điểm đổi — biết lương vừa đổi, đổi bao nhiêu lần;
(b) computed/rollup suy diễn từ trường nhạy cảm (hạng lương từ lương,
tổng quỹ từ từng lương) không mang cờ `sensitive` nên qua allowlist;
(c) payload mapping sự kiện khai báo là biểu thức tự do trên
`$record` — validator mới chặn allowlist chứa trường nhạy cảm, chưa
chặn biểu thức đọc trường nhạy cảm rồi ghi kết quả vào payload.
Cùng lớp: `aggregate.version` tăng lộ số lần sửa; delta biến động lộ
số dư trường ẩn. Điều khoản: taint tracking khi publish — biểu thức
đọc trường nhạy cảm/suy diễn từ nó thì kết quả là nhạy cảm; changedFields
lọc cả tên; rollup/movement event theo quyền trường của trường đích.
Ca: khai sự kiện `salaryBand` computed từ `salary` sensitive, kỳ vọng
validator chặn hoặc payload vắng trường.

### F10 — Trường trở thành nhạy cảm sau khi đã phát: outbox/chiếu giữ bản cũ 90 ngày (O5/O6)

Đổi định nghĩa đánh dấu trường `sensitive` (hoặc yêu cầu xoá dữ liệu
một bản ghi) không chạm payload đã nằm trong `event_outbox` (chỉ-ghi-thêm,
giữ 90 ngày), tài liệu chiếu, kho bằng chứng journal. Append-only và
quyền xoá xung đột chưa có điều khoản. Điều khoản: job khử nhạy cảm
có kiểm chứng quét outbox/chiếu/bằng chứng theo trường/bản ghi, ghi
audit số lượng, ngoại lệ append-only tuyên bố rõ cho vận hành; console
hiển thị payload lọc theo chính sách **hiện tại**, không theo lúc phát.
Ca: phát sự kiện chứa trường X, đánh dấu X sensitive, kiểm console/
replay/chiếu/search đều vắng X.

### F11 — `asOf` chiếu nhảy qua sự kiện kẹt; rebuild chồng lấn cửa sổ archive đếm đôi (O8) [spike Q4]

`05` §1 `asOf` = sự kiện mới nhất đã chiếu theo tenant: một bản ghi
poison kẹt ở t=20, bản ghi khác chiếu tới t=50 → nhãn "cập nhật tới
50" trong khi tìm kiếm thiếu thay đổi t=20. Cùng lớp watermark seq đã
cảnh báo ở E8 nhưng `asOf` mắc lại. Điều khoản: `asOf` là mốc liên
tục theo người tiêu thụ (sự kiện chưa chiếu già nhất − 1) kèm số
lượng/độ tuổi tồn đọng; UI hiện cả hai. Rebuild/archive: cửa sổ nóng
và archive chồng lấn, lịch sử hợp nhất + tổng biến động phải khử trùng
theo `movementId`, test T-PRJ-07 kỳ vọng tổng trước/sau khớp nhưng
chưa ép ca chồng lấn đúng biên cắt + biến động commit muộn trong lúc
archive chạy. Ca: archive trong lúc ghi biến động đồng thời, đối soát
tổng hai lớp lệch 0.

### F12 — Tenant chéo rò qua thứ tự kiểm tra và khoá thiếu tenant (O6)

- Replay: `REPLAY_FORBIDDEN` 403 vs `DELIVERY_NOT_FOUND` 404 (`01`
  §5) — kiểm quyền trước tồn tại/tenant thì tenant A replay id của B
  nhận 403 = biết id tồn tại. Thứ tự đóng băng: tenant+tồn tại trước
  (404 thống nhất), quyền sau.
- `event_inbox` PK `(consumer_key, event_id)` không có `tenant_id`
  trong khi `consumer_key` chỉ duy nhất theo tenant (`01` §4): hai
  tenant cùng `automation:notify`, tra inbox không kèm tenant là
  đường rò/nuốt sự kiện chéo chờ thi công sai một câu WHERE. PK thêm
  `tenant_id`; `event_delivery` unique `(event_id, consumer_key)`
  thêm tenant cho đối soát.
- Console UNKNOWN: số tổng danh sách, lọc theo đích — đích/khoá nghiệp
  vụ tenant khác phải 404 toàn phần, không phải tổng + số ẩn.
- Idempotency journal unique `(tenant, destination, idempotency_key)`
  đúng; nhưng khoá suy từ business_key + operation (`03` §2.2): hai
  lần ghi hợp lệ cùng khoá nghiệp vụ (trả hai đợt cùng hoá đơn) đụng
  unique → lần hai bị chặn/nuốt. Khoá phải chứa danh tính ý định
  (execution + step), business_key chỉ để đối soát.

## Finding minor / cần chốt

- **F13 Claim đói theo tenant và lô bị chặn đầu hàng.** Claim
  `ORDER BY created_at LIMIT batch` toàn cục: tenant ồn 10k delivery
  đói tenant khác; lô chứa toàn delivery bị chặn thứ tự thì relay
  quay vòng rỗng. Claim phải loại delivery bị chặn ngay trong SQL +
  công bằng theo tenant/consumer (quota lô), metric tuổi già nhất
  theo tenant.
- **F14 Trần độ sâu không phải ngân sách.** Depth ≤ 8 nhưng fan-out
  32 đăng ký/loại: cây nhân quả bùng nổ theo cấp số nhân trong trần
  độ sâu; governor theo correlation đếm execution phải nguyên tử
  (đua hai nhánh cùng qua trần). Lịch/manual khởi tạo correlation mới
  vòng qua governor chuỗi — tuyên bố rõ là ranh giới, không phải lỗ
  được hứa đóng.
- **F15 Filter đăng ký đánh giá trong giao dịch nguồn.** Filter đắt/
  lỗi làm chậm hoặc DLQ hàng loạt giao dịch nghiệp vụ; filter đọc
  trường ngoài payload thì thành đường vòng phân quyền. Filter chỉ
  trên phong bì, trần chi phí biểu thức, `filterError` có trạng thái
  delivery tuyên bố rõ (hiện chưa rõ FAILED hay cờ phụ).
- **F16 Đóng UNKNOWN tay/abandon không phát sự kiện quay lại.** `03`
  §3 sự kiện xác nhận cho đường đối soát tự động; `manual_confirmed`/
  `abandoned`/`manual_reversed` phải phát `externalCall.confirmed/
  failed` tương đương, nếu không chứng từ chờ xác nhận kẹt dù console
  đã đóng. Hai người vận hành đóng đua: CAS trạng thái + một audit
  thắng (T-JRN-05 đã có, giữ).
- **F17 Đồng hồ lease.** `lease_until`/`next_attempt_at` phải dùng
  đồng hồ DB nhất quán mọi instance; trộn `now()` app/DB lệch giờ
  máy làm reclaim sớm (nhân đôi) hoặc muộn. Ghi thành bất biến E9.
- **F18 Schema version khi replay.** Người tiêu thụ nâng cấp bỏ version
  cũ, replay sự kiện cũ trong thời hạn giữ liệu → handler lỗi vĩnh
  viễn hay dịch version? Tuyên bố: replay giữ nguyên version, handler
  phải chịu mọi version trong thời hạn giữ liệu, validator đăng ký
  cảnh báo khi rút version còn delivery tồn.

## Ma trận kill/restart/replay/dedup bổ sung (chạy khi lát merge)

Ép giao thoa bằng rào chắn/fault injection, không sleep; PostgreSQL
thật; mỗi ca ghi oracle trước như §0.

| ID | Điểm kill/ép | Kỳ vọng |
|---|---|---|
| K1 | Sau commit nguồn, trước relay; restart | Phát đủ, hiệu ứng nội bộ 1 lần (O1/O2) |
| K2 | Giữa handler automation và ghi SENT | Phát lại, inbox nuốt, execution 1 |
| K3 | Handler giết JVM lặp 10 vòng | DLQ crashLoop, không kẹt vô hạn (F2) |
| K4 | Lease hết hạn giữa gọi ngoài (rào chắn) | Đích nhận 1 POST (F4) |
| K5 | Sau POST đích commit, trước ghi journal | UNKNOWN, không gửi lại, đối soát đóng |
| K6 | Replay SENT từng kind | externalCall bị cấm đường replay (F3) |
| K7 | Poison FAILED rồi sự kiện sau cùng bản ghi | Dừng thứ tự tới skip/replay (F1) |
| K8 | Hai relay tranh 10k delivery, tenant lệch 90% | Không đôi hiệu ứng, tenant nhỏ không đói (F13) |
| K9 | Rebuild chiếu + phát lại chồng lấn + archive đồng thời ghi | Lệch 0, không đếm đôi (F11) |
| K10 | Replay/console/đếm chéo tenant mọi bề mặt | 404 thống nhất, 0 số đếm rò (F12) |
| K11 | Payload: trường sensitive, computed suy diễn, mapping đọc sensitive, đổi sensitive sau phát | Vắng cả tên/giá trị mọi bề mặt (F9/F10) |
| K12 | Đích commit rồi 500; tra cứu trễ; 409/429/202 | UNKNOWN/phân loại bảo thủ (F5/F6) |

## Trạng thái theo phạm vi giao

| Phạm vi | Trạng thái |
|---|---|
| Kill/restart/replay, dedup | Thiết kế gần đạt; F1–F4, F8 là lỗ giao thức, spike Q1/Q2/Q3/Q5 |
| Payload rò trường ẩn | Chưa đóng: F9/F10, chờ GĐ5 taint + khử nhạy cảm hồi tố |
| Tenant chéo | Chưa đóng băng thứ tự kiểm tra + khoá inbox: F12 |
| Journal UNKNOWN | Gần đạt; F5/F6/F7/F16 phải chốt trước lát gọi ngoài (cùng cổng P0 SSRF/secret) |
| Projection rebuild | Gần đạt; F11 `asOf` liên tục + chồng lấn archive |
| Runtime trên main `d47bd39` | **BLOCKED**: main chưa có mã GĐ4, local không có cây/EC2 của lát |

Việc cần để đóng: architect chốt điều khoản F1–F12 vào
`core-gd4-design/01–05` trước khi lát tương ứng merge; integrator chạy
K1–K12 trên PostgreSQL thật ở cây lát; không tuyên bố nghiệm thu
GĐ4 (a)–(d) từ spike giao thức.
