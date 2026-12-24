# GĐ3 — Rollup: định nghĩa, duy trì tăng dần, cha nóng

Neo: kế hoạch §3.2 (`record_rollup_state`, giới hạn khai báo kiểu Salesforce:
một cấp quan hệ, COUNT/SUM/AVG/MIN/MAX, trần trường/loại), §3.5 (vật chất
hoá, cập nhật trong giao dịch nguồn, đối soát báo cáo lệch, cha nóng là rủi
ro tranh khoá phải đo ở GĐ3), nghiệm thu GĐ3 (f).

Phân biệt với computed GĐ1: computed tổng hợp **dòng con của chính bản ghi**
(`sum(lines.amount)`) và tính lại toàn phần khi dòng con đổi. Rollup tổng
hợp **qua quan hệ tới bản ghi khác** (reference ngược, relation n-n, hoặc
dòng con nhưng duy trì delta thay vì quét lại) và là trường của bản ghi cha
được duy trì bởi thay đổi ở bản ghi nguồn. Một nhu cầu chỉ chọn một cơ chế;
validator cấm khai cả computed lẫn rollup trên cùng trường.

## 1. Nguồn rollup và hàm

Ba dạng nguồn, một cấp duy nhất:

| `source.kind` | Quan hệ | Ví dụ generic |
|---|---|---|
| `childCollection` | Dòng con `parent_id` = cha | Tổng giờ của dự án từ dòng chấm công con |
| `inverseReference` | Bản ghi nguồn có reference trỏ về cha | Tổng đã thu của hoá đơn từ phiếu thu; số đơn mở của khách |
| `relation` | `record_relation` n-n | Số thành viên của nhóm; tổng điểm của đội từ thành viên |

Hàm: `count` (đếm nguồn thoả filter), `sum`/`avg`/`min`/`max` trên
`sourceField` số (min/max thêm kiểu ngày). Ngữ nghĩa rỗng khớp đặc tả biểu
thức GĐ1: count/sum rỗng = 0, avg/min/max rỗng = null. AVG scale 10 HALF_UP
như phép chia biểu thức; giá trị gương lưu decimal chuỗi.

## 2. Giới hạn khai báo (validator publish)

- Một cấp: trường nguồn không phải rollup; không rollup của rollup, không
  chuỗi cha-con-cháu. Computed trên cha được **đọc** rollup của chính cha.
- Trường nguồn không phải trường biến động (số dư đổi qua biến động sẽ phải
  kích hoạt rollup của mọi cha liên quan — cascade khó kiểm soát; nhu cầu
  thật "tổng tồn của kho từ số dư từng mã" ghi nhận là ứng viên mở sau khi
  đo, không hứa v1) và không phải computed-qua-reference (không vật chất
  hoá ở nguồn). Computed vật chất hoá cùng bản ghi nguồn thì được, vì
  maintenance thấy giá trị cũ/mới.
- Filter chỉ trên trường bản ghi nguồn + hằng số + `$now` bị cấm (filter
  phụ thuộc thời gian làm đóng góp tự đổi khi đồng hồ chạy mà không có sự
  kiện ghi — muốn "đơn quá hạn" thì trạng thái phải được vật chất hoá bởi
  hành động/lịch GĐ4 rồi filter trên trạng thái).
- ≤8 rollup/loại, ≤4 rollup cùng một nguồn/loại đích (mỗi ghi nguồn phải
  duy trì mọi rollup trỏ tới nó — chi phí ghi nhân lên, trần là governor
  thiết kế). Tự cấp slot promotion cho gương như trường biến động.
- Đổi định nghĩa rollup (hàm/nguồn/filter) khi cha đã có giá trị: breaking,
  từ chối publish ở v1; đường đúng là trường rollup mới + backfill job +
  bỏ trường cũ ở version sau. Backfill rollup mới cho loại đã có dữ liệu:
  job nền theo lô tính từ nguồn dưới khoá từng cha, resumable, đối soát sau
  backfill phải lệch 0 mới cho trường vào sử dụng (trạng thái
  `building|ready` như registry chỉ mục GĐ1; đọc trường chưa ready trả null
  + cờ trạng thái trong API định nghĩa, không trả số sai lặng lẽ).

## 3. `record_rollup_state` và gương

```sql
create table record_rollup_state (
    tenant_id      text not null,
    parent_id      uuid not null,
    parent_type_key text not null,
    field_key      text not null,
    value          numeric(38,10),        -- null với avg/min/max rỗng
    aux_sum        numeric(38,10) not null default 0,  -- cho avg + đối soát sum
    aux_count      bigint not null default 0,          -- số nguồn đóng góp
    version        bigint not null default 1,
    updated_at     timestamptz not null,
    primary key (tenant_id, parent_id, field_key)
);
```

Hàng state sinh lúc tạo cha (mọi rollup của loại), giá trị rỗng theo hàm.
Gương vào `data`/slot của cha cùng giao dịch, `row_version` cha tăng khi
giá trị rollup đổi (cùng lý do trường biến động ở `02` §2) — hệ quả phải đo:
cha nóng bị sửa version liên tục, client sửa cha bằng khoá lạc quan sẽ 409
thường xuyên. Giảm nhẹ đã cân nhắc và **không** chọn ở v1: không tăng
row_version cho thay đổi chỉ-rollup (phá bất biến "version đổi iff data
đổi", client ghi đè gương cũ). Nếu benchmark/UX thật cho thấy 409 là vấn đề
lớn, quyết định lại bằng số đo khiếu nại, không đoán trước.

## 4. Duy trì tăng dần trong giao dịch nguồn

Mọi đường ghi bản ghi nguồn đi qua một cổng duy nhất trong recordstore
(create/update/delete/restore/reparent/đổi reference/liên kết relation) —
maintenance nằm ở cổng đó, không nằm ở từng adapter, để CRUD vòng qua
hành động vẫn đúng rollup. Trong cùng giao dịch với ghi nguồn:

1. Xác định đóng góp cũ và mới của nguồn cho từng rollup liên quan:
   `(parentId, includedByFilter, sourceValue)` trước và sau ghi. Đổi cha
   (reparent/đổi reference/gỡ relation) = rút đóng góp ở cha cũ + thêm ở
   cha mới, cả hai trong một giao dịch.
2. Khoá hàng rollup_state của các cha liên quan theo thứ tự chuẩn hoá
   (`02` §4 bước 2c; trong CRUD đơn lẻ, khoá sau hàng nguồn — deadlock hỗn
   hợp xử lý bằng retry có giới hạn đã ghi ở `02`).
3. Áp delta theo hàm:
   - **COUNT**: `aux_count += (mới?1:0) − (cũ?1:0)`; `value = aux_count`.
   - **SUM**: `aux_sum += đóngGópMới − đóngGópCũ`; `value = aux_sum`.
     Nguồn bị xoá mềm/rời filter = đóng góp mới 0. Giá trị nguồn null =
     không đóng góp vào sum/avg/min/max nhưng vẫn đếm vào count nếu thoả
     filter (ngữ nghĩa null của biểu thức: sum bỏ qua null — chốt tại đây
     và đưa vào corpus test, không để hai tầng hiểu khác nhau).
   - **AVG**: duy trì `aux_sum` + `aux_count` (chỉ đếm nguồn có giá trị
     không null); `value = aux_count=0 ? null : aux_sum/aux_count`.
   - **MIN/MAX**: thêm/cập nhật tăng cực trị thì so sánh O(1); rút nguồn
     đang giữ cực trị hoặc giảm giá trị cực trị → **quét lại tập nguồn của
     cha đó** bằng truy vấn có chỉ mục (reference/parent + filter biên dịch
     được xuống SQL trong tập con GĐ1; filter không biên dịch được thì nạp
     ứng viên theo chỉ mục quan hệ rồi lọc ở app, trần governor số nguồn/cha
     mặc định 10.000 — vượt trần là lỗi rõ khi ghi, không tính một phần).
     Quét lại chạy dưới khoá state của cha nên không đua với ghi nguồn khác
     của cùng cha.
4. Cập nhật gương cha nếu `value` đổi; ghi change log cho cha với
   `changed_fields` chứa trường rollup (audit thấy số tổng đổi vì nguồn
   nào: payload kèm `sourceRecordId` gây thay đổi).

Chi phí ghi nguồn = O(số rollup trỏ tới loại nguồn), không phụ thuộc số anh
em cùng cha — trừ ca MIN/MAX mất cực trị. Đây là cải thiện có chủ đích so
với computed cha GĐ1 (quét lại dòng con mỗi lần ghi); benchmark `05` so hai
đường trên cùng workload cha nóng.

## 5. Cha nóng: rủi ro và đường thoát

Mọi ghi nguồn cùng cha tuần tự hoá trên hàng rollup_state + hàng cha (gương).
Cha có 100k dòng con và 50 luồng ghi đồng thời là ca nghiệm thu (f) phải đo,
không suy luận. Giảm thiểu trong v1: giao dịch ngắn (delta O(1), không gọi
ngoài, không quét lại trừ MIN/MAX), khoá chỉ hàng state+cha, không khoá
toàn bộ anh em.

Đường thoát nếu số đo trượt cổng (thiết kế sẵn, không xây trước):

- **Đếm phân mảnh cho COUNT/SUM**: state tách `bucket` 0..N−1 theo hash id
  nguồn; ghi chạm một bucket, đọc cộng N bucket (gương không còn một hàng —
  phải đổi đường đọc thành cộng khi đọc hoặc job gộp định kỳ; đánh đổi
  đọc-sau-ghi lấy thông lượng ghi). Chỉ mở cho trường khai
  `consistency: sharded` tường minh.
- **Eventual có nhãn**: rollup cập nhật qua outbox GĐ4, UI/API lộ
  `asOfSeq`; chỉ cho rollup báo cáo, cấm cho rollup dùng trong guard/assert
  (validator kiểm tra tĩnh: trường eventual không được xuất hiện trong guard
  biến động/điều kiện chặn). V1 không xây; ghi để không ai lén làm eventual
  im lặng khi cha nóng chậm.

## 6. Rollup và các cơ chế khác

- **Guard/assert đọc rollup**: đọc giá trị gương dưới khoá hàng cha khi
  hành động tiền-khoá cha; nếu hành động vừa ghi nguồn vừa assert trên
  rollup cha trong cùng giao dịch, maintenance đã áp delta trong giao dịch
  nên assert thấy giá trị mới — thứ tự bước khai báo quyết định, trace phải
  hiện giá trị rollup tại thời điểm assert.
- **Xoá mềm cha** còn nguồn sống: theo `onDelete` của reference/relation
  (mặc định block như GĐ1); rollup không tự cascade xoá nguồn.
- **Đối soát rollup**: tính lại từ nguồn so state+gương, tự sửa dưới khoá
  kèm finding (`04` §6). Lệch rollup không bao giờ sửa bằng cách sửa nguồn.
