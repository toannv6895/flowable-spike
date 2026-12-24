# GĐ3 — Schema bảng movement/balance và bất biến chống đua/âm

Neo: kế hoạch §3.2 (`record_movement`, số dư vật chất hoá, CHECK DB, đối
soát là lưới thứ hai), §3.4 (khoá thứ tự id, cập nhật có điều kiện nguyên
tử). Schema GĐ1 thật: `record_instance` JSONB + slot `prom_num_1..4`,
decimal trong `data` dạng chuỗi, `row_version` khoá lạc quan, Flyway chỉ
profile postgres, recordstore JDBC thuần. Migration GĐ3 là số Flyway kế tiếp
sau số cao nhất tại thời điểm thi công (không chốt cứng số ở thiết kế này —
cây đang chạy song song GĐ2).

## 1. `record_movement` — chỉ-ghi-thêm

```sql
create table record_movement (
    id               uuid primary key,          -- UUIDv7 sinh ở app
    seq              bigserial not null,        -- thứ tự toàn cục cho đối soát/cursor; lỗ do rollback là bình thường
    tenant_id        text not null,
    target_record_id uuid not null,             -- bản ghi mang số dư
    target_type_key  text not null,
    field_key        text not null,
    delta            numeric(38,10) not null check (delta <> 0),
    balance_before   numeric(38,10) not null,
    balance_after    numeric(38,10) not null,
    kind             text not null check (kind in
                       ('NORMAL','REVERSAL','OPENING','ADJUSTMENT')),
    source_record_id uuid,                      -- chứng từ sinh biến động (phiếu/đơn), null với OPENING/ADJUSTMENT tay
    source_type_key  text,
    action_key       text,                      -- hành động đã publish sinh ra dòng này
    action_version   int,
    execution_id     uuid,                      -- data_action_execution (GĐ2)
    step_index       int,
    step_ordinal     int,                       -- thứ tự trong forEach/đa trường
    reversal_of      uuid references record_movement(id),
    guard_override   boolean not null default false,
    reason           text,
    actor_id         text not null,
    source           text not null,             -- ui|api|process|agent|import|migration
    effective_at     timestamptz,               -- ngày hiệu lực nghiệp vụ nếu khai; KHÔNG đổi thứ tự chuỗi số dư (04 §5)
    created_at       timestamptz not null,      -- clock_timestamp() lúc ghi
    check (balance_after = balance_before + delta),
    check ((kind = 'REVERSAL') = (reversal_of is not null)),
    check (not guard_override or reason is not null)
);

-- Lịch sử một số dư + đối soát theo đích
create index ix_movement_target
    on record_movement (tenant_id, target_record_id, field_key, seq);
-- Đảo ngược theo chứng từ nguồn
create index ix_movement_source
    on record_movement (tenant_id, source_record_id, seq)
    where source_record_id is not null;
-- Chống đảo hai lần: DB là trọng tài
create unique index uq_movement_one_reversal
    on record_movement (reversal_of) where reversal_of is not null;
-- Một execution không ghi trùng một bước (lưới thứ hai sau idempotency GĐ2)
create unique index uq_movement_execution_step
    on record_movement (execution_id, step_index, step_ordinal, field_key)
    where execution_id is not null;
-- Đối soát quét theo tenant + watermark
create index ix_movement_tenant_seq on record_movement (tenant_id, seq);
```

Quyết định kèm theo:

- **Không cột `reversed_by`**: cập nhật dòng gốc phá chỉ-ghi-thêm. Trạng
  thái "đã bị đảo" suy ra bằng tra `uq_movement_one_reversal` (index-only).
  Spike GĐ0 gắn `reversedBy` trong bộ nhớ; ở DB thật cách này sạch hơn và
  được ghi là thay đổi có chủ đích so với prototype.
- **Không FK tới `record_instance`** cho target/source: đích cùng bảng chung
  nhiều loại, FK không diễn đạt được "đúng loại" (cùng lập luận GĐ1 §3.4 về
  reference). Toàn vẹn do giao thức ghi + đối soát; xoá mềm đích còn số dư
  khác 0 hoặc còn biến động → chặn xoá (xem §5).
- `numeric(38,10)`: scale trường tối đa 10 (`01` §1), phần nguyên 28 chữ số
  đủ cho mọi số dư thực tế; tràn → lỗi DB phải được dịch thành
  `BALANCE_OVERFLOW` 422 ở tầng ứng dụng kiểm trước (cộng bằng BigDecimal
  kiểm biên), không để lộ SQL exception.
- Phân vùng (partition) theo tháng/tenant: **không ở v1**, nhưng `seq` +
  `created_at` là khoá phân vùng tương lai; benchmark ở `05` đo ngưỡng cần
  phân vùng (dự kiến >50M dòng/tenant). Không hứa lưu trữ vô hạn: chính sách
  lưu trữ/nén lịch sử là quyết định vận hành sau, biến động không bao giờ bị
  xoá bởi housekeeping thường.

### Ép chỉ-ghi-thêm ở tầng DB

Ba lớp, vì "không UPDATE/DELETE ở tầng ứng dụng" (kế hoạch §3.2) là chưa đủ
trước bug/migration tay:

1. Vai DB của ứng dụng chỉ có `INSERT, SELECT` trên `record_movement`
   (migration chạy vai riêng). Môi trường dev một vai thì lớp 2/3 gánh.
2. Trigger `before update or delete` raise exception — kể cả vai owner vô
   tình sửa. Đường sửa hợp lệ duy nhất là biến động mới (đảo/điều chỉnh).
3. Test kiến trúc/CI: grep code sản phẩm không có `UPDATE record_movement` /
   `DELETE FROM record_movement`; ArchUnit tương đương cho JDBC string là
   test quét chuỗi trong module recordstore.

Hệ quả phải nói rõ: sửa sai lịch sử **không bao giờ** bằng sửa dòng cũ, kể
cả khi nhập sai delta — đảo ngược + ghi lại đúng. Đây là tính chất sản phẩm,
builder/UI phải trình bày như vậy ("Huỷ" sinh dòng ngược, không xoá dòng).

## 2. `record_balance_state` — số dư vật chất hoá

```sql
create table record_balance_state (
    tenant_id        text not null,
    target_record_id uuid not null,
    target_type_key  text not null,
    field_key        text not null,
    balance          numeric(38,10) not null default 0,
    min_balance      numeric(38,10),   -- snapshot biên cứng từ định nghĩa lúc tạo hàng
    max_balance      numeric(38,10),
    last_movement_seq bigint,          -- seq dòng biến động cuối đã áp
    version          bigint not null default 1,
    updated_at       timestamptz not null,
    primary key (tenant_id, target_record_id, field_key),
    check (min_balance is null or balance >= min_balance),
    check (max_balance is null or balance <= max_balance)
);
create index ix_balance_type_field
    on record_balance_state (tenant_id, target_type_key, field_key, balance);
```

- Hàng state sinh lười (lazy) ở biến động đầu tiên hoặc lúc tạo bản ghi đích
  nếu loại có trường biến động — chọn **sinh lúc tạo bản ghi** cho mọi
  trường biến động của loại, trong cùng giao dịch tạo: đọc số dư không bao
  giờ phải phân biệt "chưa có hàng = 0" ở nhiều đường code, và đối soát có
  tập đích đầy đủ để quét. Chi phí: loại có 8 trường biến động → 8 hàng
  state/bản ghi; benchmark `05` đo chi phí tạo bản ghi này.
- Snapshot biên vào hàng là cái giá để có CHECK thật theo từng trường trên
  bảng dùng chung. Đổi biên khi đã có biến động bị validator chặn (`01` §1)
  nên snapshot không lệch định nghĩa trong vận hành thường; migration biên
  tường minh (sau GĐ3) phải cập nhật snapshot + quét số dư ngoài biên trong
  một job có báo cáo.
- **Gương**: cùng giao dịch cập nhật `record_instance.data` (jsonb_set
  trường = balance dạng chuỗi) + slot `prom_num_*` đã cấp + `row_version =
  row_version + 1` + `updated_at/by`. Gương là bản sao đọc; nguồn sự thật là
  tổng biến động, bản vật chất hoá vận hành là balance_state. Ba chiều lệch
  nhau đều là finding đối soát (`04` §6).
- `row_version` tăng khi số dư đổi: bản ghi đích thật sự đã đổi, client giữ
  version cũ sửa trường thường phải nhận 409 nạp lại thay vì ghi đè gương
  bằng dữ liệu cũ. Đường CRUD update đồng thời phải **giữ nguyên trường
  biến động/rollup từ DB** (không tin payload) — hai lớp bảo vệ chồng nhau.

## 3. Bất biến (một bất biến đỏ = giai đoạn chưa đạt)

| # | Bất biến | Ép ở đâu |
|---|---|---|
| B1 | `balance_state.balance = Σ delta` của (tenant, đích, trường) tại mọi điểm commit | Giao thức ghi §4 + đối soát |
| B2 | Gương `data`/slot = `balance_state.balance` tại mọi điểm commit | Cùng giao dịch + đối soát |
| B3 | Chuỗi `balance_before/after` liên tục theo `seq` trong từng (đích, trường): `before` của dòng sau = `after` của dòng trước; dòng đầu `before` = số dư mở đầu (0 hoặc OPENING) | Ghi dưới khoá + đối soát kiểm chuỗi |
| B4 | Số dư không vượt biên cứng min/max tại mọi điểm commit, kể cả override và đảo ngược | CHECK + mệnh đề WHERE cập nhật |
| B5 | Guard biểu thức đúng tại thời điểm ghi (trừ dòng `guard_override` có quyền+lý do) | Đánh giá dưới khoá |
| B6 | Mỗi biến động gốc bị đảo tối đa một lần; dòng đảo có delta = −delta gốc, cùng đích/trường | Unique index + giao thức đảo (`04`) |
| B7 | Không dòng movement nào bị UPDATE/DELETE sau commit | Quyền DB + trigger + test quét |
| B8 | Mọi biến động thuộc đúng một execution hành động đã commit (trừ OPENING/ADJUSTMENT có actor+lý do) và rollback hành động không để lại dòng nào | Một giao dịch DB cho bước dữ liệu (GĐ2) |
| B9 | Tenant cách ly: đích/nguồn/state/movement cùng tenant; đoán id tenant khác → 404, không rò qua lỗi guard | Mọi truy vấn mang `tenant_id`, kiểm trong giao dịch |
| B10 | Delta scale ≤ scale khai báo, delta ≠ 0, decimal chính xác tuyệt đối (không float ở bất kỳ tầng nào, kể cả browser) | Validator + BigDecimal + CHECK delta≠0 |

## 4. Giao thức ghi chống đua/âm (đường `appendMovement`)

Executor GĐ2 sở hữu giao dịch; recordstore cung cấp nguyên thuỷ ghi biến
động **tham gia giao dịch hiện tại** (không tự mở giao dịch riêng — yêu cầu
giao diện ghi ở `06` §2). Trình tự trong một giao dịch hành động:

1. **Mở rộng + phân giải đích**: chạy các bước đọc/biểu thức để biết toàn bộ
   tập sẽ chạm: bản ghi chứng từ, đích biến động (gồm mọi phần tử forEach),
   cha rollup bị ảnh hưởng. Đích create-or-get: `INSERT ... ON CONFLICT
   (business_key) DO NOTHING` rồi đọc lại — unique index phân xử đua tạo.
2. **Tiền-khoá theo thứ tự chuẩn hoá toàn cục** (chống deadlock theo cấu
   trúc, không dựa retry): (a) hàng `record_instance` sắp theo `id`;
   (b) hàng `record_balance_state` sắp theo `(target_record_id, field_key)`;
   (c) hàng `record_rollup_state` sắp theo `(parent_id, field_key)`.
   `SELECT ... FOR UPDATE` từng nhóm. Mọi đường ghi khác (CRUD, rollup
   maintenance, đảo ngược, sửa đối soát) phải tôn trọng cùng thứ tự nhóm
   này — ghi thành luật kiến trúc, test deadlock ở `05` kiểm chứng.
3. **Chiếm trạng thái**: `transition` có điều kiện
   (`UPDATE ... WHERE status IN (...)`, kiểm rowcount) theo thứ tự bước
   khai báo — đã khoá hàng ở bước 2 nên không thêm rủi ro đua.
4. **Mỗi biến động theo thứ tự bước/ordinal đã sắp**: đọc `balance` từ hàng
   state đã khoá (= `balance_before`), tính `balance_after` bằng BigDecimal,
   kiểm scale/tràn, đánh giá guard trên snapshot đích đã khoá, rồi cập nhật
   **có điều kiện**:
   ```sql
   update record_balance_state
      set balance = balance + :delta, last_movement_seq = :seq,
          version = version + 1, updated_at = clock_timestamp()
    where tenant_id = :t and target_record_id = :id and field_key = :f
      and (min_balance is null or balance + :delta >= min_balance)
      and (max_balance is null or balance + :delta <= max_balance);
   -- rowcount 0 => BALANCE_GUARD_VIOLATED (nêu balance hiện có), rollback
   ```
   Mệnh đề biên trong WHERE là lưới độc lập với khoá: kể cả một đường ghi
   tương lai quên khoá, âm kho vẫn không lọt qua biên cứng. CHECK là lưới
   thứ ba.
5. **Chèn dòng movement** với before/after đã tính; cập nhật gương đích;
   ghi change log + ý định outbox (GĐ4) cùng giao dịch.
6. Commit. Idempotency execution (GĐ2) chèn cùng giao dịch: trùng khoá →
   replay kết quả cũ, không ghi biến động lần hai; unique
   `uq_movement_execution_step` là lưới cuối.

Vì sao không dựa "đọc-kiểm tra-ghi" lạc quan cho số dư: hai phiếu xuất 7+7
trên tồn 10 cùng đọc 10, cùng kiểm tra đạt, cùng ghi → âm. Khoá hàng state
tuần tự hoá đúng điểm tranh chấp (một số dư), các số dư khác nhau vẫn song
song. `row_version` lạc quan chỉ dùng cho sửa từ UI trường thường, không
dùng cho số dư.

**Deadlock còn lại và retry**: tiền-khoá chuẩn hoá loại deadlock giữa các
hành động; CRUD đơn bản ghi chạm rollup cha (khoá con → cha) có thể ngược
thứ tự với hành động tiền-khoá (cha id nhỏ hơn con). Chính sách: giao dịch
store thuần (không hiệu ứng ngoài) được retry tối đa 3 lần khi SQLState
40P01/40001 với jitter, có metric đếm; hành động có idempotency key cũng
retry được trong executor vì chưa commit và chưa phát hiệu ứng ngoài; tuyệt
đối không retry mù sau khi đã gọi hệ ngoài (GĐ4 journal). Tỷ lệ deadlock
trong benchmark phải = 0 ở workload hành động-hành động, >0 ở workload hỗn
hợp phải báo cáo con số, không giấu.

**Mức cách ly**: READ COMMITTED + khoá hàng tường minh là đủ cho bất biến
trên; không cần SERIALIZABLE (chi phí retry toàn cục). Điều kiện tiên quyết
đọc tập hợp (vd assert tổng khớp) phải đọc dưới khoá hàng liên quan hoặc
chấp nhận ngữ nghĩa "đúng tại thời điểm đọc trong giao dịch" ghi rõ trong
hợp đồng bước `assert` của GĐ2.

## 5. Xoá mềm, khôi phục, đổi loại đích

- Xoá mềm bản ghi đích còn bất kỳ số dư ≠ 0 → chặn `BALANCE_NOT_ZERO` nêu
  trường + số dư. Số dư = 0 nhưng còn lịch sử biến động: cho xoá mềm, lịch
  sử giữ nguyên, khôi phục (restore) khôi phục cả khả năng ghi biến động;
  ghi biến động vào bản ghi đã xoá bị chặn (`01` §3.1). Xoá cứng không tồn
  tại trong core.
- Xoá mềm chứng từ nguồn đã sinh biến động mà chưa đảo: chặn theo khai báo
  vòng đời (huỷ = transition + đảo ngược, không phải delete). `deleteRecord`
  trên chứng từ có biến động chưa đảo → `SOURCE_HAS_MOVEMENTS`. Đây là ràng
  buộc GĐ3 đặt lên bước delete của GĐ2.
- Đổi `type_version` của đích (publish version mới): trường biến động giữ
  nguyên tên/scale/biên thì state/movement đi tiếp; bỏ trường biến động khi
  đã có dòng movement → breaking, từ chối publish (lịch sử không được mồ
  côi). Đổi tên trường = bỏ + thêm, cùng luật.
