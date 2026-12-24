# GĐ3 — Hợp đồng: định nghĩa trường, bước hành động, mã lỗi, API đọc

Neo: kế hoạch §3.4 (hành động canonical), §3.5; spike GĐ0 §0 ba tinh chỉnh
bắt buộc (`forEach` trên `appendMovement`, cổng `when`, `reverseMovementsOf`
+ đích create-or-get) và guard `$balanceBefore/$balanceAfter/$target/$delta`.
Tài liệu này ghi các tinh chỉnh đó thành hợp đồng đóng băng được.

## 1. Định nghĩa trường biến động (recordmodel)

`FieldDef` (recordmodel) thêm thành phần tuỳ chọn `movement` — additive,
JSON cũ thiếu trường này đọc thành null, đúng mẫu mở rộng GĐ1:

```jsonc
"movement": {
  "scale": 3,                    // số chữ số thập phân tối đa của delta/số dư, 0..10, bắt buộc
  "minBalance": "0",             // biên tĩnh dưới, decimal dạng chuỗi, tuỳ chọn
  "maxBalance": null,            // biên tĩnh trên, tuỳ chọn
  "guard": "$balanceAfter >= 0", // biểu thức boolean, tuỳ chọn; thấy $balanceBefore/$balanceAfter/$delta/$target/$input/$currentUser/$now
  "guardMessage": "Còn {balanceBefore}, cần {deltaAbs}",  // mẫu thông điệp, nội suy giá trị thật
  "allowGuardOverride": "balance.override",  // khoá quyền được vượt guard kèm lý do, tuỳ chọn; null = không ai vượt được
  "reversalGuard": "enforce"     // enforce | enforceWithOverride (mặc định enforce)
}
```

Quy tắc validator khi publish (chặn publish, không cảnh báo suông):

- Trường biến động phải là scalar số (`typeRef` decimal/integer), không
  `computedExpression`, không `defaultExpression` khác hằng số mở đầu khai
  tường minh (mặc định số dư ban đầu = 0; mở đầu khác 0 đi qua biến động
  `OPENING`, xem `04` §4 — không lén qua default).
- `scale` bắt buộc; `minBalance ≤ 0 ≤ maxBalance` nếu khai (số dư khởi tạo 0
  phải hợp lệ); guard parse + type-check sạch theo schema loại đích, biến
  `$balanceBefore/$balanceAfter/$delta` kiểu decimal.
- Trần: ≤8 trường biến động/loại (v1; nâng trần bằng số đo, không hứa vô
  hạn). Trường biến động **tự động được cấp slot promotion số** cho gương
  đọc/lọc — tính vào trần 4 slot số/loại của GĐ1 hay không là quyết định mở
  D3-2 ở `06`; mặc định đề xuất: tính vào trần, vượt trần thì publish bị
  chặn nêu trường phải bỏ promotion ở nơi khác, vì gương không có slot thì
  lọc/sắp xếp theo số dư rơi xuống trích JSONB.
- Đổi `scale`/biên/guard khi đã có biến động: **breaking**. V1 từ chối
  publish nếu loại đã có dòng movement và thay đổi thuộc nhóm: giảm scale,
  siết biên, đổi guard. Nới biên/ tăng scale là additive. (Cùng tinh thần
  GĐ1: breaking khi đã có instance thì từ chối, migration tường minh là việc
  sau.) Lý do cứng: hàng `record_balance_state` mang snapshot biên cho CHECK
  (xem `02` §2); đổi biên mà không quét lại mọi số dư hiện có là tạo CHECK
  sai hoặc số dư ngoài biên im lặng.
- Trường biến động là **chỉ-đọc với mọi đường ghi thường**: CRUD create/update
  gửi giá trị cho trường này → bỏ qua như computed hay từ chối? Quyết định:
  **từ chối 400 `MOVEMENT_FIELD_READONLY`** khi client gửi giá trị khác giá
  trị hiện tại/khác 0 lúc tạo, bỏ qua khi gửi trùng giá trị hiện tại (form
  gửi lại toàn bộ bản ghi không được vỡ). Computed GĐ1 chọn bỏ qua im lặng;
  biến động chọn từ chối có tiếng vì client tưởng đã sửa được số dư là lỗi
  nghiệp vụ nguy hiểm hơn lỗi 400. Cần architect chốt (D3-3, `06`).

## 2. Định nghĩa trường rollup

`FieldDef` thêm thành phần tuỳ chọn `rollup` (chi tiết ngữ nghĩa ở `03`):

```jsonc
"rollup": {
  "source": { "kind": "inverseReference",   // childCollection | inverseReference | relation
              "sourceTypeKey": "payment",
              "referenceField": "invoiceRef" },  // hoặc childField / relationKey tuỳ kind
  "function": "sum",          // count | sum | avg | min | max
  "sourceField": "amount",    // bỏ trống với count
  "filter": "$source.status == 'POSTED'",  // biểu thức boolean trên bản ghi nguồn, tuỳ chọn
  "scale": 2
}
```

Validator: một cấp quan hệ duy nhất; trường nguồn không phải rollup/biến
động/computed-qua-reference; filter chỉ thấy trường của bản ghi nguồn (không
thấy trường cha — cha đổi không được làm sai đóng góp của mọi con, xem `03`
§2); ≤8 trường rollup/loại; tự cấp slot promotion như trường biến động;
chỉ-đọc với ghi thường (`ROLLUP_FIELD_READONLY`, cùng chính sách §1).

## 3. Bước `appendMovement`

Dạng khai báo trong định nghĩa hành động (JSON diff được, builder GĐ6 sinh
đúng dạng này):

```jsonc
{
  "step": "appendMovement",
  "target": { "by": "reference", "field": "stockRef" },
  // hoặc { "by": "key", "typeKey": "leaveBalance",
  //        "businessKey": "$record.employeeCode + ':' + $record.leaveType + ':' + $record.period",
  //        "onMissing": "create", "createFields": { ... } }
  // hoặc { "by": "self" }  // số dư nằm trên chính chứng từ, vd paidAmount của hoá đơn
  "deltas": { "onHand": "-$line.qty" },     // map trường -> biểu thức delta; đa trường nguyên tử (GĐ0 §4.3)
  "forEach": "lines",                        // tuỳ chọn, một cấp, chỉ trên appendMovement
  "when": "$record.total > 0",               // cổng boolean một biểu thức, không else/lồng
  "reason": "$input.reason",                 // tuỳ chọn; bắt buộc nếu guardOverride dùng tới
  "guardOverride": false                     // chỉ true khi định nghĩa hành động khai + actor có quyền ở §1
}
```

Ngữ nghĩa đóng băng:

1. **Đích**: `self` / `reference` một cấp / `key` theo business_key trong
   cùng tenant+loại. `onMissing: create` = create-or-get: chèn bản ghi đích
   (trường khởi tạo từ `createFields`, số dư 0) với unique business_key làm
   trọng tài đua; thua đua thì đọc lại hàng thắng. `onMissing: fail` (mặc
   định) → `MOVEMENT_TARGET_NOT_FOUND`. Đích đã xoá mềm → coi như không tồn
   tại (404 thống nhất theo tenant), trừ khi hành động khai tường minh
   `allowDeletedTarget` — mặc định cấm, vì ghi biến động vào bản ghi đã xoá
   là đường rò audit.
2. **Delta**: biểu thức decimal, đánh giá theo `$record/$input/$line`
   (phần tử forEach) / `$target` sau phân giải đích. Delta = 0 → **từ chối
   `MOVEMENT_DELTA_ZERO`** (biến động 0 là nhiễu audit; ngoại lệ duy nhất là
   không có — muốn ghi dấu vết thì dùng audit/sự kiện). Scale vượt khai báo
   → `MOVEMENT_SCALE_EXCEEDED`, **không làm tròn ngầm**. Nhiều trường trong
   một bước: mọi delta + guard của mọi trường kiểm xong mới ghi bất kỳ dòng
   nào; một trường hỏng → rollback toàn bộ giao dịch hành động.
3. **`forEach`**: lặp hữu hạn trên quan hệ dòng con một cấp, không biến tích
   luỹ, trần governor (mặc định 200 phần tử/bước, chốt theo ngân sách wedge).
   Phần tử được **sắp theo khoá đích chuẩn hoá** trước khi khoá/ghi để chống
   deadlock và để thứ tự `balance_before/after` xác định. Hai dòng cùng đích
   + cùng trường trong một bước: **không gộp** — ghi hai dòng biến động riêng
   (audit theo dòng chứng từ), guard chạy tuần tự trên số dư đã cập nhật
   trong giao dịch (đúng ca 6+6 trên tồn 10 của GĐ0). Gộp là tối ưu hoá sau
   nếu benchmark đòi, và phải giữ nguyên ngữ nghĩa guard tuần tự.
4. **Guard**: đánh giá dưới khoá hàng số dư (giao thức ở `02` §4), thấy
   `$balanceBefore` (số dư hiện tại đã khoá), `$delta`, `$balanceAfter =
   before + delta`, `$target` (snapshot bản ghi đích đã khoá). Guard sai →
   rollback toàn bộ, mã `BALANCE_GUARD_VIOLATED`, thông điệp nội suy từ
   `guardMessage`. Biên tĩnh min/max kiểm thêm ở tầng SQL/CHECK kể cả khi
   guard biểu thức không khai — hai lớp độc lập.
5. **Vượt guard (override)**: chỉ khi cả ba điều kiện: định nghĩa trường
   khai `allowGuardOverride`, actor có quyền đó, bước khai
   `guardOverride: true` + `reason` không rỗng. Dòng biến động ghi
   `guard_override = true` + lý do + actor. Override không vượt được biên
   tĩnh ở CHECK nếu biên đó khai là cứng — phân biệt: `minBalance/maxBalance`
   là **biên cứng không override được**; muốn cho phép âm có kiểm soát thì
   không khai `minBalance`, chỉ khai guard biểu thức + override. Đây là điểm
   người thiết kế phải hiểu, builder phải nói rõ bằng câu nghiệp vụ.
6. **Thứ tự bước**: quy tắc GĐ0 giữ nguyên — `transition` chiếm trạng thái
   trước, hiệu ứng biến động sau, trong cùng một giao dịch. Executor không
   tự sắp xếp lại bước; validator hành động cảnh báo khi `appendMovement`
   đứng trước `transition` trên cùng chứng từ (duyệt lần hai sẽ chạm lỗi tồn
   thay vì lỗi trạng thái).
7. **Kết quả bước**: executor trả về trong trace/`$step` (nếu GĐ2 có biến
   kết quả bước): danh sách `{targetId, field, delta, balanceBefore,
   balanceAfter, movementId}`. Đây là điều kiện để gán số chứng từ tuần tự
   bằng biến động trên bản ghi đếm (GĐ0 §4.4) — ghi là yêu cầu giao diện
   GĐ2 ở `06`, không tự hứa ở GĐ3 nếu GĐ2 chưa có `$step`.

## 4. Bước `reverseMovementsOf`

```jsonc
{ "step": "reverseMovementsOf",
  "source": "self",              // chứng từ nguồn của các biến động gốc
  "when": "$record.status == 'APPROVED'" }
```

Ngữ nghĩa đầy đủ ở `04` §1–§3. Tóm tắt hợp đồng: đảo mọi biến động `NORMAL`
chưa bị đảo của chứng từ nguồn, thứ tự ngược `seq`, delta phủ định, liên kết
`reversal_of`; không có biến động nào để đảo → `NOTHING_TO_REVERSE` (trừ khi
khai `allowEmpty: true`); đã đảo hết → `ALREADY_REVERSED`; guard áp cho biến
động đảo theo `reversalGuard` của trường.

## 5. Mã lỗi (vocabulary ổn định, thông điệp tiếng Việt có con số)

| Mã | HTTP | Khi nào | Chi tiết cấu trúc kèm theo |
|---|---|---|---|
| `BALANCE_GUARD_VIOLATED` | 422 | Guard biểu thức sai hoặc chạm biên tĩnh | `field, balanceBefore, delta, balanceAfter, minBalance, maxBalance` (lọc theo quyền trường, xem dưới) |
| `MOVEMENT_DELTA_ZERO` | 422 | Delta = 0 | `field` |
| `MOVEMENT_SCALE_EXCEEDED` | 422 | Delta vượt scale khai báo | `field, scale, delta` |
| `MOVEMENT_TARGET_NOT_FOUND` | 404 | Đích không tồn tại/khác tenant/đã xoá mềm | không lộ id tenant khác |
| `MOVEMENT_FIELD_READONLY` | 400 | Ghi thường chạm trường biến động | `field` |
| `ROLLUP_FIELD_READONLY` | 400 | Ghi thường chạm trường rollup | `field` |
| `ALREADY_REVERSED` | 409 | Đảo tập đã đảo / đảo dòng đã có đảo ngược | `sourceRecordId` |
| `NOTHING_TO_REVERSE` | 422 | Nguồn không có biến động gốc nào | `sourceRecordId` |
| `REVERSAL_OF_REVERSAL` | 422 | Cố đảo một dòng đảo ngược | `movementId` |
| `GUARD_OVERRIDE_FORBIDDEN` | 403 | Override khi thiếu quyền/không khai/lý do rỗng | `field` |
| `GOVERNOR_LIMIT` | 422 | Vượt trần forEach/số biến động/bản ghi ghi | trần + số thực tế |

Lọc chi tiết theo quyền: `balanceBefore` là dữ liệu. Actor không có quyền
đọc trường số dư (GĐ5) nhận thông điệp chung "Không đủ số dư để thực hiện"
không kèm con số — cùng nguyên tắc "số tổng cũng là dữ liệu" của kế hoạch
§3.6. Trước GĐ5, quyền mức loại GĐ1 là cổng duy nhất; ghi rõ đây là điểm
cắm, không tuyên bố đã đóng.

## 6. API đọc (bề mặt tối thiểu GĐ3, builder là GĐ6)

- `GET /api/records/{typeKey}/instances/{id}/movements?field=&cursor=&limit=`
  — lịch sử biến động của một đích, sắp `seq` giảm dần, keyset cursor;
  mỗi dòng: delta/balanceBefore/balanceAfter (decimal chuỗi), kind,
  sourceRecord (id + typeKey + businessKey nếu có quyền đọc loại nguồn),
  actionKey, actor, reason, guardOverride, reversalOf/reversedBy (suy ra
  từ index, không cột lưu), createdAt. Quyền đọc = quyền đọc loại đích;
  trường `sensitive` ẩn theo GĐ5 sau này.
- `GET /api/records/{typeKey}/instances/{id}/rollups/{field}/sources?cursor=`
  — giải thích rollup: danh sách bản ghi nguồn đang đóng góp + giá trị đóng
  góp từng dòng + tổng đối chiếu. Đây là yêu cầu "số này từ đâu ra" của
  người dùng thật; không có nó rollup là hộp đen. Trần phân trang + chỉ đọc
  loại nguồn actor có quyền; nguồn không có quyền → trả tổng nhưng ẩn dòng,
  ghi rõ `sourcesHidden: n` (không rò qua đếm chi tiết).
- Đối soát vận hành: `GET /api/records/reconciliation/runs`,
  `GET .../runs/{id}/findings` — chỉ admin tenant; chạy tay
  `POST .../runs` (theo tenant+loại+trường) có idempotency key. Console đầy
  đủ là GĐ4/GĐ6; GĐ3 chỉ API + báo cáo.

Decimal ở mọi API trên là **chuỗi JSON**, khớp quyết định GĐ1.
