# GĐ0 — Spike hành động khai báo canonical: ba miền nghiệm thu

Ngày: 2026-12-23. Spike vứt đi tại `~/workspace/core-generic-spike/action/`
(không merge, không push). Kế hoạch neo: `ke-hoach-core-generic-2026-12-23.md`
§3.4–3.6, §4 GĐ0/GĐ2/GĐ3, §8.

Phạm vi theo chỉnh của Toàn 2026-12-23 20:35: core generic trung tính nghiệp
vụ. Ba nghiệp vụ dưới đây là **miền nghiệm thu chứng minh nguyên thuỷ**,
không phải tính năng ERP. Mọi nguyên thuỷ phải giải thích được không cần
kho/tiền/phép, và được kiểm chứng chéo giữa ba miền + miền lạ.

## 0. Kết luận trước

**ĐẠT cả ba miền lõi** bằng đúng 7 loại bước
`create/update/transition/appendMovement/assert/callService/startProcess`,
không vòng lặp tự do, không code riêng theo miền. Bằng chứng: 8 định nghĩa
hành động dạng JSON diff được + executor tối thiểu 484 dòng + **18/18 test
given/when/then PASS** (chạy thật 2026-12-23, `python3 test_action.py`).

Đạt với **ba tinh chỉnh nguyên thuỷ bắt buộc** phải ghi tường minh vào hợp
đồng GĐ2/GĐ3 — chúng nằm trong tinh thần §3.4 "đọc tập hợp → kiểm tra bất
biến → ghi tập hợp → phát sự kiện", nhưng §3.4 chưa viết ra:

1. **`forEach` tập hợp khai báo trên `appendMovement`** — lặp hữu hạn trên
   quan hệ dòng con, một cấp, không biến tích luỹ, trần governor, sắp theo
   khoá đích để khoá hàng chống deadlock. Không có nó, phiếu nhiều dòng
   không diễn đạt được (số dòng chỉ biết lúc chạy, không sinh bước lúc
   thiết kế được).
2. **Cổng `when` một biểu thức boolean trên bước** (không `else`, không
   lồng) + `$target` khả dụng sau khi phân giải đích — đây là cơ chế
   "trạng thái tự chuyển" OPEN→PARTIAL→PAID và ghi dấu vết duyệt vượt.
3. **`reverseMovementsOf`** (đảo ngược toàn bộ tập biến động của chứng từ
   nguồn, chặn đảo hai lần) + **đích theo khoá `onMissing: create`**
   (create-or-get bản ghi số dư, cần cho cấp phép lần đầu).

Kèm theo: `guard` trên `appendMovement` với `$balanceBefore/$balanceAfter/
$target/$delta` và thông điệp lỗi nội suy giá trị thật ("còn 3, cần 99") —
đây là một cơ chế chặn generic duy nhất cho âm kho / vượt phép / vượt hạn
mức / thu vượt, đúng yêu cầu §8.2.

Giới hạn lớn nhất tìm thấy: **phân bổ có thứ tự (allocation)** — thu tiền
phân bổ FIFO nhiều hoá đơn, xuất chọn lô FEFO/serial, phép vắt kỳ chia hai
kỳ — không diễn đạt được, xuất hiện ở cả ba miền. Đây mới là ranh giới
quyết lại khai báo/code, không phải `forEach`/`when`. Chi tiết §4.

Khuyến nghị: **mở GĐ2 sau GĐ1** với điều kiện ở §6 (wedge D8 vẫn là cổng
riêng; spike này không thay wedge).

## 1. Nguyên thuỷ trung tính và kiểm chứng chéo miền

Định nghĩa không biết nghiệp vụ: **số dư** là trường số chỉ đổi bằng biến
động có dấu + guard; **chứng từ** là bản ghi có vòng đời chỉ đổi qua
`transition`; **dòng** là tập hợp con khai báo. Ba miền chỉ khác nhau ở
khoá số dư và biểu thức guard:

| Nguyên thuỷ | Xuất kho | Ngày phép | Công nợ | Miền lạ (mượn sách / đặt phòng) |
|---|---|---|---|---|
| Số dư theo khoá + `appendMovement` + guard | tồn theo (mã hàng, kho), `sau ≥ 0` | phép theo (nhân viên, loại, kỳ), `sau ≥ 0` | dư nợ khách `sau ≤ hạn mức`; đã thu của hoá đơn `sau ≤ tổng` | sách còn theo (đầu sách, chi nhánh) `sau ≥ 0`; phòng trống theo (loại phòng, đêm) `sau ≥ 0` |
| `forEach` dòng con | trừ từng dòng phiếu | — (một số dư) | — | trừ từng đêm đặt phòng (cần sinh tập ngày, §4) |
| `transition` + cổng `when` | DRAFT→APPROVED/CANCELLED | PENDING→APPROVED/CANCELLED | OPEN→PARTIAL→PAID tự chuyển theo đã thu | đang mượn→đã trả/quá hạn |
| `reverseMovementsOf` | huỷ phiếu hoàn tồn | huỷ đơn hoàn phép | huỷ phiếu thu hoàn dư nợ + trạng thái lùi | huỷ đặt phòng hoàn phòng trống |
| `assert`/tiền điều kiện | người tạo không tự duyệt (SoD) | chỉ quản lý trực tiếp duyệt | tổng khớp tổng dòng (server tính lại) | độc giả không nợ quá hạn |
| `create` trong hành động | — | chứng từ cấp phép | phiếu thu | phiếu mượn |
| `callService` đọc / `startProcess` outbox | báo kho sau duyệt | — | tra điểm tín dụng trước phát hành | tra lịch sử độc giả |

Không miền nào cần nguyên thuỷ riêng. Nguyên thuỷ mới ở miền sau phải kiểm
chứng ngược miền trước (§8.1) — ba tinh chỉnh ở §0 đều đã qua kiểm chứng
chéo: `forEach` chỉ kho dùng nhưng dạng tập hợp của `reverseMovementsOf`
dùng cả ba; `when` công nợ dùng, kho/phép không cần nhưng không bị phá.

## 2. Từng miền: đạt/không

### 2.1 Duyệt phiếu xuất nhiều dòng, trừ tồn, chặn âm nguyên tử — ĐẠT

Định nghĩa `issue.approve` / `issue.cancel`
(`definitions/stock.json`). Thứ tự bước rút ra từ test đỏ thật: **chiếm
trạng thái trước, hiệu ứng sau** — `transition` DRAFT→APPROVED đứng đầu,
rồi `appendMovement forEach lines` delta `-$line.qty` guard
`$balanceAfter >= 0`, `update` người duyệt, `startProcess` qua outbox.
Bản đầu để biến động trước transition: duyệt lần hai chạm lỗi thiếu tồn
thay vì lỗi trạng thái; sửa thứ tự thì đúng, và khi chạy thật transition
có điều kiện (`UPDATE ... WHERE status IN (...)`, kiểm rowcount) đóng vai
trò chiếm quyền chống duyệt đôi đồng thời. Rollback lo phần còn lại khi
biến động hỏng.

Test đã qua: duyệt 2 dòng trừ đúng 10→6, 3→0; dòng B cần 99 còn 3 → chặn
`INSUFFICIENT_BALANCE` nêu tồn hiện có, **dòng A đủ tồn cũng không bị
trừ**, trạng thái giữ DRAFT, không biến động/outbox rác; hai dòng cùng mã
6+6 trên tồn 10 bị chặn (guard chạy tuần tự trên số dư đã cập nhật trong
giao dịch); SoD người tạo tự duyệt bị chặn; duyệt hai lần
`INVALID_TRANSITION`; huỷ đảo ngược hoàn đủ 10/3, biến động gốc bất biến
chỉ gắn `reversedBy`, huỷ lần hai bị chặn.

### 2.2 Cấp/trừ ngày phép, chặn vượt, huỷ hoàn — ĐẠT

`leave.grant` (target nhân viên, tạo chứng từ cấp + `appendMovement`
create-or-get số dư theo (nhân viên, loại, kỳ)), `leave.approve`
(tiền điều kiện quản lý trực tiếp, trừ guard `sau ≥ 0`), `leave.cancel`
(đảo ngược). Cùng cơ chế guard với âm kho, chỉ khác khoá và thông điệp.

Test đã qua đúng kịch bản §8.1: cấp 12 → duyệt 3 còn 9 → đơn 10 chặn
"còn 9" cùng mã cơ chế → huỷ hoàn 12. Nửa ngày là decimal: cấp 12,5 trừ
0,5 còn 12,0. Quản lý phòng khác duyệt bị chặn ở tiền điều kiện (phạm vi
dữ liệu động, chưa phải phân quyền hàng GĐ5).

Không đạt ở biên: tính số ngày từ khoảng ngày (trừ cuối tuần/lễ), phép
vắt hai kỳ, hết hạn phép theo lô cấp, cộng dồn thâm niên — §4.

### 2.3 Thu công nợ từng phần, hạn mức tín dụng, trạng thái tự chuyển — ĐẠT

`invoice.issue`: transition chiếm trạng thái, `appendMovement` dư nợ khách
delta `+total`, guard `$balanceAfter <= $target.creditLimit or
hasPermission('credit.override')`; tiền điều kiện tổng khớp
`sumBy(lines,'amount')` (server tính lại, client sửa tổng bị chặn
`TOTAL_MISMATCH`). `invoice.receivePayment`: tiền điều kiện thu không vượt
còn phải thu, `create` phiếu thu, hai biến động (đã thu của hoá đơn guard
`sau ≤ tổng`; dư nợ khách guard `sau ≥ 0`), hai `transition` cổng `when`
→ PAID khi đủ, PARTIAL khi chưa. `invoice.cancelPayment`: đảo ngược cả
hai biến động theo nguồn phiếu thu, trạng thái lùi OPEN/PARTIAL theo
`$target.paidAmount`.

Test đã qua: phát hành 600 dư nợ 600; thu 250 → PARTIAL dư nợ 350; thu
350 → PAID dư nợ 0; thu 601 chặn nêu còn 600; phát hành thêm 500 trên hạn
mức 1000 chặn nêu "sau phát hành 1100, hạn mức 1000", hoá đơn giữ DRAFT,
dư nợ không đổi; người có quyền `credit.override` qua được và ghi dấu vết
người duyệt vượt; huỷ phiếu thu 600 → OPEN, đã thu 0, dư nợ về 600, huỷ
lần hai `ALREADY_REVERSED`. Đối soát: số dư vật chất hoá = tổng biến động
ở cả ba miền (test riêng).

Một vết chưa sạch: bước `update` ghi dấu vết duyệt vượt có cổng
`when: hasPermission(...)` nên ghi cả khi trong hạn mức (người có quyền
phát hành hoá đơn thường cũng bị gắn dấu vượt). Muốn chính xác cần biểu
thức thấy dư nợ khách từ hoá đơn — reference một cấp §3.3 đã hứa
(`$record.customerRef.outstanding + $record.total > ...creditLimit`).
Prototype chưa có join nên ghi nhận là yêu cầu GĐ2, không phải lỗi nguyên
thuỷ.

## 3. Governor / dry-run / idempotency / trace áp thế nào

Đã cài trong executor spike và có test; cột phải là dịch sang DB thật:

- **Idempotency**: khoá bề mặt cấp, phạm vi tenant+action, hash nội dung
  (target+input). Trùng khoá trùng hash → replay kết quả đã lưu, không trừ
  tồn hai lần (test); trùng khoá khác hash → 409 (test). Chỉ lưu khi
  commit — lần chạy bị guard chặn không tiêu khoá, sửa dữ liệu rồi thử lại
  cùng khoá phải chạy thật. DB thật: unique `(tenant, action, key)` chèn
  trong cùng giao dịch với hiệu ứng; 100 lần đồng thời đúng 1 thực thi là
  nghiệm thu GĐ2 §4, spike một luồng chưa chứng minh.
- **Dry-run**: chạy toàn bộ trên bản sao, trả tập ghi dự báo (bản ghi ghi,
  biến động, ý định outbox), không commit, không tiêu khoá idempotency;
  chạy thật sau đó cho đúng tập ghi (test). DB thật nên dùng giao dịch
  `BEGIN...ROLLBACK` thay bản sao, nhưng không giữ khoá hàng lâu và
  `callService` không gọi thật → dự báo là có điều kiện, phải gắn nhãn
  "theo dữ liệu lúc xem trước", race có thể làm lần chạy thật khác.
- **Governor**: tĩnh khi publish (≤50 bước khai báo, loại bước trong
  allowlist, `forEach` chỉ trên `appendMovement`, cấm lồng bước/`else`/
  `while`, chạm ngoài `scope.touch` bị chặn, `callService` ghi bị chặn —
  đều có test kiểm tĩnh); động khi chạy (bước mở rộng, phần tử `forEach`,
  số biến động, bản ghi ghi, timeout) vượt → rollback mã
  `GOVERNOR_LIMIT` (test phiếu 201 dòng). Trần số cụ thể chốt theo ngân
  sách quy mô wedge GĐ0, spike để 200.
- **Trace**: từng bước ai chạy/ghi gì/số dư trước-sau; `startProcess` chỉ
  ghi ý định outbox trong giao dịch, relay sau commit (test thấy ý định,
  và rollback thì không có ý định rác).
- **`callService`**: chỉ đọc, allowlist, kết quả vào `$temp` cho `assert`
  (test điểm tín dụng). Chạy thật phải đọc **trước** khi mở giao dịch ghi
  (không giữ khoá hàng chờ mạng), đóng băng kết quả + kiểm version khi
  ghi; ghi ra ngoài qua outbox/journal GĐ4, kiểm tĩnh chặn `mode: write`
  ngay từ GĐ2.

## 4. Không diễn đạt được — nguyên thuỷ mới hay code thoát hiểm

Xếp theo mức chặn wedge:

1. **Phân bổ có thứ tự (allocation)** — cả ba miền + miền lạ: thu một khoản
   phân bổ FIFO cho nhiều hoá đơn mở; xuất hàng chọn lô FEFO/serial tới
   khi đủ; đơn phép vắt kỳ chia hai số dư; đặt phòng chọn phòng cụ thể.
   Bản chất là tiêu thụ tập hợp có thứ tự với phần dư — `forEach` hiện tại
   cấm biến tích luỹ nên không diễn đạt được, và nới cho tích luỹ là mở
   cửa vòng lặp tự do. Lựa chọn: (a) nguyên thuỷ khai báo thứ 8
   `allocate` (nguồn tập hợp có thứ tự + nhu cầu + sinh biến động từng
   phần, phần dư xử lý khai báo) — phải kiểm chứng chéo ba miền trước khi
   nhận; (b) code thoát hiểm sau cổng mở rộng cho wedge cụ thể. Khuyến
   nghị: **không đưa vào GĐ2/GĐ3**, ghi ứng viên, chỉ mở khi wedge thật
   chứng minh cần; đây là điều kiện quyết lại ranh giới khai báo/code
   thay cho điều kiện dừng mơ hồ hiện tại của GĐ2.
2. **Lịch và sinh tập ngày**: ngày làm việc giữa hai ngày trừ lễ, tập đêm
   đặt phòng, hết hạn phép theo lô, cộng dồn theo tháng. Cần hàm lịch
   trong biểu thức (`workdaysBetween` + tham chiếu lịch khai báo) và/hoặc
   lịch→hành động (GĐ4) chạy cấp/hết hạn. Nửa ngày đã đạt bằng decimal.
3. **Biến động đa trường nguyên tử**: giá vốn bình quân/COGS (số lượng +
   giá trị), công nợ đa tiền tệ (gốc + quy đổi), phép (ngày + giờ).
   Mở rộng `appendMovement` thành map trường→delta cùng một guard là tự
   nhiên và kiểm chứng chéo được; cân nhắc ở GĐ3, không cần GĐ2.
4. **Số chứng từ tuần tự** theo chi nhánh/năm không trùng khi đồng thời:
   `assert` không đủ vì race. Diễn đạt một phần bằng biến động trên bản
   ghi đếm, nhưng cần biến kết quả bước (`$step.balanceAfter`) để gán số
   vào chứng từ — hiện chưa có. Hoặc nguyên thuỷ `sequence` khai báo.
5. **Truy vấn tập hợp trong điều kiện**: trùng duy nhất theo chi nhánh
   (§8.2), tồn tại bản ghi thoả điều kiện, tổng trên quan hệ (không phải
   dòng con nhúng). Cần `exists/count/sum` trên truy vấn khai báo có chỉ
   mục + phạm vi quyền — phụ thuộc GĐ1/GĐ3 quan hệ, prototype chỉ có
   `sumBy/count` trên dòng con.
6. **Rẽ nhánh phê duyệt theo ngưỡng** (tiền lớn lên giám đốc): thuộc
   gateway BPMN/CMMN, không thuộc hành động — đúng ranh giới, không phải
   thiếu sót. Hành động chỉ chiếm trạng thái + hiệu ứng + chặn.
7. **Xoá mềm**: không miền nào cần (huỷ = transition + đảo ngược đúng
   §3.5); `deleteRecord` vẫn cần cho CRUD sinh sẵn ở GĐ2, ngoài spike này.

## 5. Giới hạn bằng chứng của spike

- Một luồng, store bộ nhớ, giao dịch bằng bản sao: chứng minh **diễn đạt
  và ngữ nghĩa**, không chứng minh race/deadlock/hiệu năng. Bất biến cứng
  khi chạy thật phải nằm ở DB theo §3.4: cập nhật số dư có điều kiện
  nguyên tử (`UPDATE ... SET qty = qty - :d WHERE id = ? AND qty >= :d`,
  rowcount 0 → lỗi guard nêu tồn hiện có), CHECK DB, khoá hàng thứ tự id
  chuẩn hoá (prototype đã sắp `forEach` theo khoá đích để mô phỏng thứ tự
  này), transition có điều kiện. Race 7+7 trên tồn 10 và 50 luồng là
  nghiệm thu GĐ3, chưa chạy ở đây.
- Dòng con nhúng trong bản ghi; quan hệ bản ghi riêng + rollup là GĐ1/GĐ3.
  Chọn `paidAmount` bằng biến động thay rollup `sum(payments)`: số dư có
  guard phải một nguồn sự thật là biến động (đảo ngược/audit được), rollup
  chỉ hiển thị/báo cáo và đối soát chéo — cần chốt trong hợp đồng GĐ3 để
  không hai cơ chế cùng ghi một trường.
- Phân quyền mới ở mức tiền điều kiện biểu thức + `scope.touch` kiểm tĩnh;
  phân quyền hàng/trường fail-closed là GĐ5, spike không tuyên bố.
- Biểu thức là tập con tự chế trong spike (decimal, so sánh, `sumBy`,
  `hasPermission`); chọn CEL hay tự chế là spike biểu thức riêng của GĐ0,
  định nghĩa hành động chỉ phụ thuộc hợp đồng biểu thức §3.3.

## 6. Khuyến nghị mở GĐ2 sau GĐ1

**Mở được**, vì cổng giết GĐ0 phần (c) đạt: hành động khai báo diễn đạt nổi
ba nghiệp vụ mẫu không vòng lặp tự do. Điều kiện:

1. **GĐ1 xong trước** — hành động đứng trên bản ghi có kiểu + biểu thức hai
   phía + reference một cấp (vết duyệt vượt §2.3 cần nó). Không xây
   executor trên nền dữ liệu cũ.
2. **Wedge + người thiết kế thật (D8) vẫn là cổng riêng** theo §4 GĐ0:
   "không có wedge/người dùng sau GĐ0 thì không mở GĐ2+". Spike này gỡ
   rủi ro diễn đạt, không gỡ rủi ro sản phẩm.
3. **Hợp đồng GĐ2 ghi tường minh** ba tinh chỉnh §0 với giới hạn cứng
   (`forEach` một cấp, không tích luỹ, trần governor; `when` một boolean,
   không `else`; đảo ngược theo nguồn chống hai lần) và quy tắc thứ tự
   transition-trước-hiệu-ứng. Đồng thời sửa điều kiện dừng GĐ2: ranh giới
   quyết lại là **allocation** (§4.1), không phải `forEach`/`when`.
4. **Không tuyên bố quá phạm vi giai đoạn**: cả ba miền đều cần
   `appendMovement` (GĐ3) để đóng trọn; GĐ2 chỉ có
   create/update/transition/assert/startProcess nên nghiệm thu GĐ2 là
   duyệt chứng từ + trạng thái không sửa tay + idempotency/dry-run/
   governor, gap tồn kho đóng ở GĐ3 như kế hoạch đã chia.
5. Ước tính GĐ2 20–30 pw **giữ nguyên**: executor lõi không lớn (spike 484
   dòng), phần khó là giao dịch/khoá/idempotency trên DB thật, adapter
   form/BPMN, builder cấu hình và QA đối kháng — spike không rút được các
   phần đó.

## 7. Bằng chứng và cách chạy lại

- Định nghĩa: `~/workspace/core-generic-spike/action/definitions/`
  (`stock.json` 2 hành động, `leave.json` 3, `debt.json` 3) — JSON
  diff được, biểu thức là chuỗi, builder form ở GĐ6 sinh đúng dạng này.
- Executor: `~/workspace/core-generic-spike/action/executor.py` (484 dòng).
- Test: `~/workspace/core-generic-spike/action/test_action.py` (368 dòng),
  `python3 test_action.py` → **18 PASS, 0 FAIL** (2026-12-23). Bao phủ:
  nguyên tử chặn âm, dòng trùng mã, SoD, duyệt/huỷ hai lần, idempotency
  replay + 409, dry-run không commit/không tiêu khoá, governor 201 dòng,
  phép 12→9→chặn→hoàn 12, nửa ngày, phạm vi quản lý, thu từng phần
  PARTIAL→PAID, thu vượt, hạn mức + duyệt vượt có dấu vết, huỷ phiếu thu,
  tổng lệch, `callService` đọc + chặn ghi ở kiểm tĩnh, kiểm tĩnh chặn
  `while`/`else`/ngoài scope/`forEach` sai chỗ, `status` không sửa tay,
  đối soát số dư = tổng biến động ba miền.
- Không push, không merge; mã vứt đi theo đúng phạm vi GĐ0.
