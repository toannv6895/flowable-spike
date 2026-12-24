# GĐ3 — Đảo ngược, đối soát, biến động mở đầu

Neo: kế hoạch §1.2 (đảo ngược bằng biến động ngược + đối soát), §3.5, nghiệm
thu GĐ3 (c)(d); spike GĐ0 `reverseMovementsOf` chặn đảo hai lần.

## 1. Ngữ nghĩa đảo ngược

`reverseMovementsOf(source)` trong một giao dịch hành động:

1. Nạp mọi dòng `kind='NORMAL'` có `source_record_id = source`, chưa có dòng
   đảo (tra unique index `reversal_of`), sắp `seq` **giảm dần** (đảo ngược
   thứ tự đã ghi — chuỗi balance_before/after của từng số dư quay lại đúng
   các mốc cũ nếu không có biến động chen giữa của chứng từ khác).
2. Tiền-khoá đích/state theo thứ tự chuẩn hoá (`02` §4) — tập đích biết
   được sau bước 1 nên vẫn tiền-khoá được trước khi ghi.
3. Mỗi dòng gốc sinh một dòng `REVERSAL`: cùng tenant/đích/trường,
   `delta = −delta_gốc`, `reversal_of = id_gốc`, `source_record_id` = chứng
   từ huỷ (thường là chính source, hoặc chứng từ điều chỉnh riêng nếu hành
   động khai), actor/lý do của lần huỷ, `execution_id` của hành động huỷ.
   Guard/biên áp như biến động thường theo `reversalGuard` (§2).
4. Không dòng nào để đảo: phân biệt hai ca — nguồn chưa từng có biến động
   gốc → `NOTHING_TO_REVERSE`; đã có nhưng đảo hết → `ALREADY_REVERSED`.
   Cả hai rollback toàn bộ hành động huỷ (trạng thái chứng từ không lùi nửa
   vời). `allowEmpty: true` chỉ khai khi huỷ chứng từ nháp chưa ghi biến
   động là luồng hợp lệ của template.
5. Đua huỷ hai lần đồng thời (hai execution khác idempotency key): cả hai
   nạp cùng tập gốc, một bên commit trước; bên thua chạm unique index
   `uq_movement_one_reversal` hoặc khoá state rồi thấy tập rỗng → dịch thành
   `ALREADY_REVERSED` 409, rollback sạch. Cùng idempotency key → replay kết
   quả huỷ đầu tiên (GĐ2), không phải lỗi.

Đảo một dòng đơn lẻ `reverseMovement(movementId)`: cùng cơ chế, dùng cho
điều chỉnh tay có kiểm soát; quyền gọi khai riêng trong định nghĩa hành
động, lý do bắt buộc. **Đảo một phần số lượng không có ở v1**: muốn hoàn một
phần thì ghi biến động NORMAL mới qua hành động nghiệp vụ (vd phiếu trả hàng
một phần là chứng từ riêng), không bẻ dòng đảo thành số khác delta gốc —
bất biến B6 giữ đơn giản và kiểm được bằng máy.

**Đảo của đảo bị cấm** (`REVERSAL_OF_REVERSAL`): huỷ nhầm rồi muốn khôi phục
thì chạy lại hành động gốc sinh biến động NORMAL mới (chứng từ mới hoặc
chuyển trạng thái lại theo vòng đời khai báo). Lịch sử đọc được thành chuỗi
nghiệp vụ, không thành vòng đảo qua lại.

## 2. Guard khi đảo ngược — ca khó phải chốt

Đảo phiếu nhập khi hàng đã xuất: số dư sau đảo âm. Ba chính sách, khai ở
trường (`reversalGuard`, `01` §1):

- `enforce` (mặc định): guard + biên cứng áp nguyên vẹn; huỷ bị chặn
  `BALANCE_GUARD_VIOLATED` nêu số dư hiện có. Người dùng phải xử lý nghiệp
  vụ trước (huỷ phiếu xuất trước, hoặc nhập bù) — đúng thứ tự chứng từ.
- `enforceWithOverride`: như enforce, nhưng actor có quyền
  `allowGuardOverride` + lý do thì qua được guard biểu thức (không qua biên
  cứng CHECK — muốn âm thật thì trường không được khai `minBalance`, xem
  `01` §3.5). Dòng đảo ghi `guard_override=true`.
- Không có chính sách "đảo luôn bất chấp": âm kho im lặng là đúng lớp lỗi
  chương trình này sinh ra để diệt.

Trạng thái chứng từ khi huỷ bị chặn: giữ nguyên (rollback), thông điệp nêu
đích/trường/số dư chặn — người dùng biết phải gỡ chứng từ nào trước. Trace
ghi lần huỷ thất bại ở audit hành động (GĐ2), không ghi dòng movement rác.

## 3. Thứ tự huỷ và trạng thái tự chuyển

Mẫu chuẩn cho hành động huỷ (rút từ GĐ0 công nợ): `transition` chiếm trạng
thái huỷ trước → `reverseMovementsOf` → các `transition` cổng `when` lùi
trạng thái liên quan (vd hoá đơn PAID→PARTIAL/OPEN theo số dư sau đảo, đọc
`$target.<trường biến động>` đã cập nhật trong giao dịch). Validator hành
động cảnh báo `reverseMovementsOf` đứng trước transition huỷ trên cùng
chứng từ, cùng lý do thứ tự duyệt.

## 4. Biến động mở đầu và điều chỉnh

- **OPENING**: sinh khi (a) chuyển trường số thường đang có dữ liệu thành
  trường biến động, (b) nhập số dư đầu kỳ từ hệ cũ qua hành động nhập liệu.
  Delta = giá trị hiện tại/mở đầu, `balance_before = 0`. Một đích/trường chỉ
  có tối đa một OPENING và nó phải là dòng đầu chuỗi — ép bằng unique index
  một phần `(tenant_id, target_record_id, field_key) WHERE kind='OPENING'`
  cộng kiểm tra trong giao thức ghi (OPENING khi đã có dòng khác →
  `OPENING_NOT_FIRST`). Số dư mở đầu 0 thì không ghi dòng (delta 0 bị cấm).
- **ADJUSTMENT**: sửa số dư có kiểm soát ngoài luồng chứng từ (kiểm kê lệch,
  sửa nhập sai đã đảo không được). Chỉ qua hành động khai tường minh bước
  điều chỉnh + quyền riêng + lý do bắt buộc; guard/biên vẫn áp (điều chỉnh
  làm âm kho vẫn bị chặn trừ override). ADJUSTMENT không có
  `source_record_id` chứng từ nhưng bắt buộc `reason` + actor; báo cáo đối
  soát liệt kê riêng tổng ADJUSTMENT theo kỳ để kiểm toán thấy mức độ sửa
  tay — sửa tay nhiều là tín hiệu quy trình hỏng, không giấu trong tổng.
- **Migration trường thường → biến động** (một chiều, chạy khô trước):
  đóng băng ghi loại đó (cờ maintenance theo tenant+loại), quét mọi bản ghi
  có giá trị ≠ 0 sinh OPENING + state + gương khớp giá trị cũ, kiểm đếm +
  checksum tổng trước/sau, mở băng. Rollback: bỏ cờ định nghĩa về version
  cũ, movement/state giữ lại không xoá (chỉ-ghi-thêm), ghi nhận lần migration
  hỏng trong báo cáo. Không dual-write trong lúc chuyển.

## 5. Ngày hiệu lực và số dư quá khứ — giới hạn nói thẳng

`effective_at` là nhãn nghiệp vụ (ngày chứng từ), **không** sắp lại chuỗi
số dư: `balance_before/after` luôn theo thứ tự ghi `seq`. Ghi lùi ngày không
tính lại các mốc lịch sử. Hệ quả:

- "Số dư tại ngày X" tính bằng `Σ delta WHERE effective_at ≤ X` (hoặc
  `created_at ≤ X` cho góc nhìn hệ thống) — truy vấn tổng hợp trên index
  đích, đúng và kiểm được, nhưng không đọc từ một cột mốc có sẵn.
- Kỳ khoá sổ (cấm ghi lùi vào kỳ đã đóng) là cấu hình tầng ứng dụng bằng
  `assert` trên `effective_at` + trạng thái kỳ; core chỉ cung cấp trường và
  assert. Không hứa cơ chế kỳ trong GĐ3.

## 6. Đối soát nền

Mục đích: lưới phát hiện lệch thứ hai (kế hoạch §3.2), không phải cơ chế
đúng đắn chính — đúng đắn chính là giao thức ghi. Đối soát phải bắt được
bug ghi, sửa tay DB, gương lệch, chuỗi đứt.

### 6.1 Phạm vi và lịch

- Đơn vị chạy: (tenant, loại đích, trường) cho biến động; (tenant, loại cha,
  trường) cho rollup. Chạy nền theo lịch (mặc định hằng đêm toàn tenant +
  chạy tay qua API `01` §6), một worker, advisory lock theo đơn vị để không
  hai lần chạy chồng nhau; resumable theo cursor đích.
- Đọc nhất quán: giao dịch `REPEATABLE READ READ ONLY` cho một lô đích
  (snapshot tại thời điểm bắt đầu lô) — so tổng biến động với state/gương
  trong cùng snapshot, ghi đang chạy song song không tạo lệch giả. Lô mặc
  định 5.000 đích; watermark `max(seq)` của snapshot ghi vào run để báo cáo
  nói rõ "đối soát tới seq N".
- Kiểm tra mỗi đích/trường biến động: (i) `Σ delta` vs `balance_state`;
  (ii) gương `data`/slot vs `balance_state`; (iii) chuỗi before/after liên
  tục + `last_movement_seq` khớp dòng cuối; (iv) số dư trong biên cứng;
  (v) mọi REVERSAL có delta phủ định đúng gốc (kiểm mẫu toàn phần bằng join
  trên index, rẻ). Rollup: tính lại từ nguồn (hàm + filter) vs state vs
  gương; `aux_sum/aux_count` khớp tính lại.

### 6.2 Bảng run/finding

```sql
create table record_reconciliation_run (
    id uuid primary key, tenant_id text not null,
    scope_kind text not null check (scope_kind in ('movement','rollup')),
    type_key text not null, field_key text not null,
    status text not null check (status in ('running','done','failed')),
    watermark_seq bigint, targets_checked bigint not null default 0,
    findings_count int not null default 0,
    started_at timestamptz not null, finished_at timestamptz,
    triggered_by text not null  -- schedule | actor id
);
create table record_reconciliation_finding (
    id uuid primary key, run_id uuid not null references record_reconciliation_run(id),
    tenant_id text not null, target_record_id uuid not null, field_key text not null,
    check_kind text not null,  -- sum_vs_state | mirror_vs_state | chain_break | bound | reversal_delta | rollup_recompute
    expected numeric(38,10), actual numeric(38,10), diff numeric(38,10),
    detail jsonb not null default '{}',
    resolution text check (resolution in ('auto_repaired','repaired_trust_movements',
                                          'repaired_trust_balance','accepted')),
    resolved_by text, resolved_at timestamptz,
    created_at timestamptz not null
);
```

### 6.3 Chính sách sửa lệch

- **Rollup lệch**: tự sửa state+gương dưới khoá cha theo giá trị tính lại từ
  nguồn, ghi finding `auto_repaired` + change log. Tần suất tự sửa vượt
  ngưỡng (mặc định >0,1% đích trong một run hoặc cùng một cha lệch 3 run
  liên tiếp) → nâng thành sự cố vận hành, không tự sửa im lặng mãi.
- **Biến động lệch bất kỳ mức nào ≠ 0**: sự cố, **không tự sửa**. Người vận
  hành chọn một trong hai đường, cả hai có audit + lý do:
  1. *Tin biến động* (`repaired_trust_movements`): đặt lại
     `balance_state`/gương = Σ delta dưới khoá; không sinh dòng movement.
     Dùng khi state/gương bị bug/sửa tay làm lệch.
  2. *Tin số dư* (`repaired_trust_balance`): ghi dòng `ADJUSTMENT` delta =
     state − Σ delta để hai phía khớp; lịch sử tự giải thích. Dùng khi
     thiếu dòng biến động do sự cố ngoài hệ thống.
  Chuỗi đứt (chain_break) không sửa bằng hai đường trên một cách máy móc —
  báo cáo phải chỉ đúng `seq` đứt để điều tra trước khi chọn đường sửa.
- Cố ý làm lệch để test (nghiệm thu (d)): sửa tay state/gương trong môi
  trường test → run kế tiếp phát hiện đúng đích/mức lệch trong một chu kỳ.
  Đây là test bắt buộc, không phải tính năng demo.

### 6.4 Chi phí và trần

Đối soát 1M biến động: spike GĐ0 đo aggregate thuần 0,20 giây trên PG17
EC2; job đầy đủ cộng so gương/chuỗi/lô snapshot dự kiến vẫn dưới cổng
5 phút của kế hoạch §8.2 rất xa — benchmark `05` đo job thật ở 1M và 10M
dòng, gồm cả lúc ghi song song, để chốt lịch chạy (hằng đêm hay theo giờ)
bằng số. Đối soát không khoá ghi thường (snapshot đọc), trừ khoảnh khắc sửa
rollup từng cha.
