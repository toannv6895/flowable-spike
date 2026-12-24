# QA đối kháng core generic GĐ3 — 2026-12-24

Trạng thái: **PARTIAL / BLOCKED ở tầng runtime main `1b2f7d8`**.
Cây được giao `~/workspace/flowable-core-generic` ở `c642e67` (GĐ1 gate2),
không có mã Java `appendMovement`/`record_movement`/`balance_state` trong
toàn bộ `~/workspace` (grep toàn cây, 0 file). Mã GĐ3 trên main `1b2f7d8`
không có mặt local nên **không chạy được test runtime trên main**; phần dưới
là QA đối kháng trên hợp đồng thiết kế GĐ3 (`~/workspace/core-gd3-design/`
01–07), spike giao thức (`~/workspace/core-gd3-spike/spike.py`, đã ghi
16/16 PASS trên PostgreSQL 17) và executor GĐ2 trong cây
`core-gd2a-20261224/src`. Mọi finding đều viết dạng ca tái hiện được để
chạy ngay khi có cây main/EC2; chưa finding nào được tuyên bố đã tái hiện
trên sản phẩm.

Phạm vi giao: race âm/đua, đảo ngược trùng, đối soát lệch, tenant chéo,
append đa đích rollback. Ma trận gốc `05` §3 đã phủ ca thường; báo cáo này
chỉ ghi **lỗ hổng ngoài ma trận gốc** hoặc chỗ ma trận gốc kỳ vọng chưa đủ
chặt để bắt lỗi.

## Kết luận trước

Giao thức lõi (tiền-khoá chuẩn hoá + cập nhật có điều kiện biên trong
WHERE + CHECK + unique chống đảo hai lần) đúng hướng và spike chứng minh
được trên DB thật. Rủi ro còn lại không nằm ở một số dư đơn lẻ mà ở
**biên giao thức**: đích sinh ra giữa giao dịch (create-or-get), tập đảo
ngược nạp trước khoá, sửa lệch đối soát dựa trên snapshot cũ, guard đọc
dữ liệu ngoài tập khoá, và rò rỉ qua mã lỗi tenant chéo. Năm finding
major dưới đây đều thuộc lớp "báo cáo = thật" bị phá im lặng nếu thi công
đúng chữ thiết kế hiện tại mà không bổ sung điều khoản ghi kèm.

## Finding major

### F1 — Create-or-get phá tiền-khoá chuẩn hoá, deadlock cấu trúc (major)

`02` §4 bước 1 phân giải đích gồm `INSERT ... ON CONFLICT DO NOTHING`
trước bước 2 tiền-khoá. Đích chưa tồn tại thì không khoá được; hàng mới
chèn giữ khoá ghi trên business_key tới commit.

Ca tái hiện: tồn đích Y = 10. Hành động A: forEach [tạo đích key X (+5),
trừ Y 7]. Hành động B: forEach [trừ Y 7, tạo đích key X (+5)] (thứ tự
khai báo ngược, đúng ca T-RACE-03 nhưng có create-or-get). A chèn X
(giữ khoá speculative trên unique key), chờ khoá state Y. B khoá state Y,
rồi `ON CONFLICT` trên X chờ A commit/abort. Deadlock 40P01 dù đã sắp
xếp phần tử forEach, vì X chưa có id để sắp vào thứ tự chuẩn hoá lúc
tiền-khoá. Retry 3 lần (`02` §4) che được triệu chứng nhưng biến
"deadlock = 0 ở workload hành động–hành động" (cổng `05`) thành sai;
hai hành động cùng mẫu này lặp lại sẽ đói (starvation) một phía.

Điều khoản bổ sung cần đóng băng: (a) create-or-get chạy trong pha
phân giải **trước mọi khoá state**, theo thứ tự business_key chuẩn hoá
toàn cục, và chỉ sau khi mọi đích đã có id mới tiền-khoá; (b) hoặc cấm
trộn create-or-get với đích có sẵn trong cùng bước forEach ở v1;
(c) test T-RACE-03b đúng ca trên, kỳ vọng deadlock = 0 không tính retry.

### F2 — Tập đảo ngược nạp trước khoá: đảo một phần im lặng + ánh xạ lỗi unique (major)

`04` §1 nạp tập dòng gốc chưa đảo (bước 1) rồi mới tiền-khoá (bước 2).
Hai hệ quả chưa có điều khoản:

1. **Đảo một phần im lặng.** Một dòng của chứng từ đã bị đảo riêng lẻ
   trước đó (`reverseMovement` tay). `reverseMovementsOf` sau đó chỉ nạp
   phần còn lại và thành công — chứng từ chuyển trạng thái huỷ trong khi
   một phần hiệu ứng đã được đảo ở ngữ cảnh/lý do khác. Đây có thể là
   ngữ nghĩa đúng, nhưng thiết kế không tuyên bố; `ALREADY_REVERSED` chỉ
   khi đảo hết. Cần chốt tường minh: hoặc "đảo phần còn lại là hợp lệ,
   trace liệt kê dòng đã đảo trước", hoặc "có bất kỳ dòng nào đã đảo
   trước → `PARTIALLY_REVERSED` 409, người vận hành quyết". Im lặng chọn
   phương án đầu là lỗi nghiệp vụ chờ xảy ra (huỷ phiếu sau điều chỉnh
   tay sẽ không ai thấy cảnh báo).
2. **Ánh xạ lỗi.** Bên thua đua huỷ đôi chạm unique
   `uq_movement_one_reversal` giữa chừng (đã ghi một số dòng đảo của
   đích khác trong cùng giao dịch — rollback sạch, đúng) nhưng dịch
   SQLState 23505 thành `ALREADY_REVERSED` phải kiểm **tên constraint**:
   cùng giao dịch còn `uq_movement_execution_step` và unique
   business_key; ánh xạ mù theo SQLState biến bug ghi trùng bước thành
   lỗi nghiệp vụ 409, giấu lỗi thật khỏi vận hành. Điều khoản: chỉ
   constraint `uq_movement_one_reversal` mới thành `ALREADY_REVERSED`;
   còn lại là lỗi hệ thống có audit. Sau khi giành khoá state, phải
   **nạp lại tập chưa đảo dưới khoá** và so với tập đã nạp; lệch → tính
   lại từ đầu hoặc `ALREADY_REVERSED`, không ghi theo tập cũ.

Ca tái hiện: huỷ đôi đồng thời chứng từ 200 dòng đa đích (W10 + T-RACE-05
gộp), ép rào chắn sau bước nạp tập; kỳ vọng đúng một bên qua, bên kia
409 đúng mã, số dư khôi phục đúng một lần, 0 dòng đảo mồ côi.

### F3 — Sửa lệch đối soát từ snapshot cũ ghi đè số dư mới hợp lệ (major)

`04` §6.1 đọc snapshot `REPEATABLE READ` theo lô; §6.3 sửa lệch "dưới
khoá" nhưng không yêu cầu **kiểm lại tại thời điểm sửa**. Giữa snapshot
và lúc người vận hành bấm sửa (có thể hàng giờ sau run), số dư đã đổi
hợp lệ qua biến động mới. Đường "tin biến động" đặt state/gương =
Σ delta của snapshot cũ → xoá mất biến động hợp lệ chen giữa, và chính
đối soát tạo ra lệch nó sinh ra để diệt. Rollup tự sửa cùng lớp lỗi nếu
giá trị tính lại lấy từ snapshot rồi ghi dưới khoá mà không tính lại
dưới khoá.

Điều khoản bổ sung: sửa lệch là giao dịch mới gồm khoá state/cha →
tính lại Σ delta (hoặc rollup từ nguồn) **tại thời điểm sửa** → so với
finding (diff còn nguyên? đã tự hết? đã đổi mức?) → chỉ sửa theo số
mới, finding ghi cả số snapshot lẫn số lúc sửa; diff đã biến mất →
`accepted`/tự đóng có audit, không ghi gì. Thêm CAS theo
`balance_state.version` + `last_movement_seq` của finding làm lưới thứ
hai. Ca tái hiện: cố ý lệch gương +1, chạy đối soát, ghi thêm biến động
hợp lệ +5, rồi sửa tin biến động; kỳ vọng số dư cuối = Σ delta thật
(gồm +5), không phải Σ của snapshot.

Kèm theo: watermark `max(seq)` chỉ là nhãn báo cáo, **không được dùng
làm mốc tăng dần** cho run sau — `seq` cấp lúc insert, giao dịch seq
thấp commit muộn có thể nằm dưới watermark đã báo. Run tăng dần theo
watermark sẽ bỏ sót vĩnh viễn đúng dòng đó. Ghi thành bất biến B11.

### F4 — Guard đọc ngoài tập khoá: hạn mức đổi giữa chừng (major)

Guard thấy `$target` (snapshot đã khoá) nhưng biểu thức reference một
cấp kiểu `$target.customer.creditLimit` (nếu type-check cho phép, kế
hoạch §3.3 cho reference một cấp khai báo) đọc bản ghi **không nằm trong
tập tiền-khoá**. Đua: hành động trừ dư nợ đọc hạn mức 100, đồng thời
CRUD hạ hạn mức xuống 50 commit trước, hành động vẫn qua với số dư 90 —
guard đúng trên dữ liệu cũ, sai trên dữ liệu thật tại commit. Cùng lớp:
guard đọc `$record` chứng từ nếu chứng từ không được tiền-khoá (thiết
kế nói có, phải có test ép), và `assert` tổng hợp trên tập bản ghi
không khoá (kế hoạch đã ghi ngữ nghĩa "đúng tại thời điểm đọc" — nhưng
assert dùng làm cổng tiền/số lượng thì ngữ nghĩa đó là lỗ).

Điều khoản bổ sung: validator guard cấm traversal reference ra ngoài
đích (chỉ trường scalar của đích + `$balanceBefore/After/$delta/$input`),
hoặc executor mở rộng tập tiền-khoá theo đóng gói reference của guard
và khoá cả chúng. Chọn một, ghi vào hợp đồng `01` §1; test: hạ hạn mức
đồng thời với append chạm trần, kỳ vọng một trong hai thắng sạch theo
thứ tự khoá, không trạng thái "qua guard với hạn mức đã bị hạ".

### F5 — Tenant chéo rò qua mã lỗi và thứ tự kiểm tra (major)

Thiết kế tuyên bố 404 thống nhất (B9, T-MOV-07, T-SEC-01) nhưng chưa
khoá **thứ tự kiểm tra** ở các đường sau, mỗi đường là một oracle đoán
dữ liệu tenant khác nếu thi công sai thứ tự:

- `reverseMovement(movementId)` với id của tenant khác: kiểm
  `kind='REVERSAL'` trước tenant → `REVERSAL_OF_REVERSAL` 422 lộ sự tồn
  tại + loại dòng; kiểm đã đảo trước tenant → `ALREADY_REVERSED` 409 lộ
  trạng thái. Kỳ vọng: mọi id ngoài tenant → 404 một mã, một thông điệp,
  kể cả id không tồn tại thật (không phân biệt được hai ca).
- Đích `by: key` trùng business_key ở tenant khác: unique index
  business_key phải là `(tenant_id, type_key, business_key)`; nếu unique
  toàn cục (DDL chưa ghi trong `02`), create-or-get của tenant B chạm
  `ON CONFLICT` với hàng tenant A → hoặc lỗi lộ tồn tại, hoặc tệ hơn
  đọc lại hàng thắng của tenant A và ghi biến động chéo. Đây là điều
  khoản DDL phải đóng băng, không để thi công tự quyết.
- Lỗi guard kèm `balanceBefore` (`01` §5) khi đích phân giải qua
  reference trỏ sang tenant khác (reference bẩn do import/migration):
  phân giải đích phải kiểm tenant **trước** guard và trả 404 không kèm
  con số; test gieo reference chéo tenant bằng sửa tay DB.
- API lịch sử/rollup sources: `sourcesHidden: n` (`01` §6) tự nó là số
  đếm nguồn actor không có quyền — với tenant chéo phải là 404 toàn
  phần, không phải tổng + số ẩn. Phân biệt rõ "cùng tenant thiếu quyền
  loại nguồn" (ẩn dòng) với "khác tenant" (404).

## Finding minor / cần chốt

- **F6 (minor) Gương đa trường ghi đè nhau.** Append đa trường cùng đích
  (`01` §3.2) cập nhật gương từng trường: nếu thi công đọc `data` vào bộ
  nhớ, sửa một trường, ghi lại toàn bộ JSONB, trường thứ hai ghi đè
  gương trường thứ nhất bằng giá trị cũ. Điều khoản: gương cập nhật
  bằng `jsonb_set` nối chuỗi trong một `UPDATE` SQL, hoặc một lần ghi
  duy nhất sau khi mọi delta đã áp. Test T-MOV-09 mở rộng: đa trường
  thành công, kiểm cả hai gương + slot, không chỉ ca guard hỏng.
- **F7 (minor) Chuỗi đứt sửa bằng ADJUSTMENT che mất bằng chứng.**
  `04` §6.3 đã cảnh báo chain_break không sửa máy móc, nhưng đường "tin
  số dư" vẫn đóng finding được: ADJUSTMENT làm Σ khớp state trong khi
  chuỗi before/after vẫn đứt và `last_movement_seq` trỏ dòng đã mất.
  Điều khoản: finding `chain_break` không đóng bằng hai đường sửa
  thường; đóng phải kèm báo cáo điều tra + run đối soát lại sạch chuỗi
  (trừ mắt đứt đã ghi nhận vĩnh viễn trong finding). Test T-REC-02 xoá
  một dòng giữa chuỗi: kỳ vọng hai finding (sum_vs_state + chain_break
  đúng seq), sửa tin số dư xong run lại vẫn còn chain_break.
- **F8 (minor) OPENING đua biến động thường.** Unique một phần chỉ chặn
  hai OPENING; OPENING ghi sau khi đã có NORMAL bị chặn bằng "kiểm tra
  trong giao thức" (`04` §4) — kiểm tra đó phải chạy dưới khoá state
  cùng giao thức append, nếu không đua OPENING/NORMAL cùng thấy chuỗi
  rỗng. Migration đóng băng ghi là lá chắn chính; ghi rõ OPENING qua API
  hành động thường bị cấm (chỉ migration/nhập đầu kỳ có quyền riêng),
  tránh đường vòng tạo số dư không chứng từ.
- **F9 (minor) Rollback đa đích phải kiểm cả hệ quả phụ.** T-MOV-02 kiểm
  số dư/trạng thái; bổ sung kỳ vọng: rollup cha của nguồn tạo trong cùng
  hành động, `row_version` đích/chứng từ, change log, execution record
  đều nguyên vẹn, và **idempotency key không bị tiêu** — sửa tồn rồi
  chạy lại cùng key phải thành công như lần đầu, không replay lỗi cũ
  cũng không 409. Đây là ca "append đa đích rollback" đầy đủ theo giao
  việc; thiếu nó, rollback đúng số dư nhưng rò version/log vẫn qua cổng.
- **F10 (minor) Tràn số ở rollup/aux.** `BALANCE_OVERFLOW` mới ghi cho
  số dư; `aux_sum` rollup và Σ đối soát trên `numeric(38,10)` cùng trần.
  Nguồn giá trị cực lớn hợp lệ từng dòng nhưng tổng tràn → lỗi phải là
  mã nghiệp vụ 422 nêu trường, không SQL exception lộ ra, và ghi nguồn
  gây tràn rollback sạch cả maintenance cha khác.
- **F11 (minor) Đảo chứng từ huỷ có cả NORMAL lẫn REVERSAL.** Chứng từ
  điều chỉnh vừa đảo dòng cũ vừa ghi NORMAL bù; `reverseMovementsOf`
  trên chính nó chỉ đảo phần NORMAL, để lại REVERSAL mồ côi ngữ nghĩa.
  Chốt trong hợp đồng: mẫu này bị validator cảnh báo/chặn, hoặc ngữ
  nghĩa tuyên bố rõ. Liên quan F2.1.

## Trạng thái theo phạm vi giao

| Phạm vi | Trạng thái | Ghi chú |
|---|---|---|
| Race âm/đua | Thiết kế đạt, runtime BLOCKED | Giao thức + spike 16/16; F1/F4 là lỗ biên chưa phủ |
| Đảo ngược trùng | Thiết kế gần đạt | Unique DB là trọng tài đúng; F2/F11 cần chốt ngữ nghĩa |
| Đối soát lệch | Thiết kế gần đạt | F3 là major thật: sửa từ snapshot cũ |
| Tenant chéo | Chưa đóng băng đủ | F5: thứ tự kiểm tra + unique business_key theo tenant |
| Append đa đích rollback | Thiết kế đạt, kỳ vọng test thiếu | F6/F9 bổ sung kỳ vọng hệ quả phụ |

## Việc cần để đóng QA runtime

1. Cấp cây main `1b2f7d8` local hoặc quyền chạy probe trên EC2 đang giữ
   main đó; chạy ma trận `05` §3 + ca F1–F11 trên PostgreSQL thật, rào
   chắn ép giao thoa, không sleep.
2. Architect chốt điều khoản bổ sung F1–F5 vào `01`/`02`/`04` trước lát
   thi công tương ứng; F2.1 và F11 là quyết định ngữ nghĩa, không phải
   chi tiết thi công.
3. Không tuyên bố GĐ3 đạt cổng nghiệm thu (a)–(f) từ spike: spike chứng
   minh giao thức DB, chưa qua executor, chưa cha nóng quy mô nghiệm
   thu, chưa guard biểu thức dưới khoá (đã ghi ở `07` §2).
