# Thiết kế GĐ3 core generic — rollup + biến động chỉ-ghi-thêm + đảo ngược + đối soát

Ngày: 2026-12-24. Trạng thái: **thiết kế trước, song song** — chưa giao xây dựng,
không sửa cây `flowable-core-generic`, không push. Neo: kế hoạch core generic
2026-12-23 §1.2, §3.2, §3.4, §3.5, §4 GĐ3, §8; spike hành động GĐ0
(`gd0-action.md`); spike lưu trữ GĐ0 (`gd0-storage.md`); design GĐ1
(`gd1-design.md`) và schema thật Flyway V29 trên cây core.

Phạm vi GĐ3 theo kế hoạch: ràng buộc reference/duy nhất/chéo trường đầy đủ
(phần này chỉ chạm ở điểm giao với biến động/rollup trong tài liệu này),
`record_movement` + `record_rollup_state`, trường biến động không sửa trực
tiếp, đảo ngược, đối soát nền + báo cáo lệch, bước `appendMovement`, số dư
vật chất hoá + cập nhật nguyên tử có điều kiện + CHECK DB, chống âm/đua.
Ngoài phạm vi: lô/serial/định giá nghiệp vụ, kế toán bút toán kép, kỳ khoá
sổ, phân bổ có thứ tự (allocation — ứng viên nguyên thuỷ thứ 8 theo GĐ0,
không đưa vào GĐ3), phân quyền hàng/trường (GĐ5, chỉ ghi điểm cắm).

## 0. Kết luận trước

Bốn cơ chế dùng chung một nguyên tắc: **mỗi trường số có đúng một nguồn sự
thật duy nhất**, và nguồn đó được validator ép khi publish:

| Loại trường | Nguồn sự thật | Ai được ghi | Vật chất hoá ở đâu |
|---|---|---|---|
| Thường (scalar) | Giá trị trong `data` JSONB | CRUD/hành động | `data` + slot promotion nếu khai |
| Computed (GĐ1) | Biểu thức trên chính bản ghi + dòng con | Server tính lại khi ghi | `data` (đã có) |
| **Biến động (movement)** | **Tổng các dòng `record_movement`** | Chỉ bước `appendMovement` / đảo ngược | `record_balance_state` + gương trong `data`/slot |
| **Rollup** | **Tập bản ghi nguồn liên quan** | Hệ thống duy trì khi nguồn đổi | `record_rollup_state` + gương trong `data`/slot |

Một trường không thể vừa là biến động vừa là rollup/computed/thường. Đây là
chốt cho vết mở ở spike GĐ0 §5 ("số dư có guard phải một nguồn sự thật là
biến động, rollup chỉ hiển thị/báo cáo và đối soát chéo — cần chốt trong hợp
đồng GĐ3 để không hai cơ chế cùng ghi một trường"): đối soát chéo giữa hai
cơ chế là **hai trường riêng** (vd `paidAmount` biến động và
`paidAmountCheck` rollup `sum(payments)`) cộng một `assert` đối chiếu, không
phải một trường hai nguồn ghi.

Năm quyết định thiết kế chính (chi tiết + lý do ở từng file):

1. **Số dư vật chất hoá ở bảng riêng `record_balance_state`**, gương vào
   `data` JSONB + slot promotion trong cùng giao dịch để đọc/lọc/sắp xếp đi
   đường GĐ1 đã có. Đối soát kiểm ba chiều: tổng biến động = balance_state =
   gương. Lý do không để số dư chỉ ở slot: trần 4 slot số/loại, CHECK biên
   theo từng trường không diễn đạt được trên slot dùng chung, và cập nhật có
   điều kiện trên JSONB phải trích-cast từng lần ghi. (Kế hoạch §3.2 nói "số
   dư vật chất hoá trên bản ghi đích (cột/trường số thật)" — bảng state 1-1
   theo (đích, trường) + gương trong bản ghi là hiện thực hoá của câu đó,
   không phải đổi hướng; ghi nhận là quyết định thi công cần architect duyệt.)
2. **Chống âm/đua bằng khoá hàng + cập nhật có điều kiện + CHECK**, ba lớp:
   executor tiền-khoá mọi hàng sẽ chạm theo thứ tự chuẩn hoá; guard biểu thức
   đánh giá dưới khoá; biên tĩnh (min/max khai báo) nằm cả trong mệnh đề
   `WHERE` của `UPDATE` lẫn CHECK trên hàng balance_state. Đọc-kiểm tra-ghi
   không khoá bị cấm tường minh.
3. **Đảo ngược không sửa dòng gốc**: không cột `reversed_by` cập nhật ngược
   (phá chỉ-ghi-thêm). Chống đảo hai lần bằng **unique index một phần trên
   `reversal_of`** — DB là trọng tài, không dựa kiểm tra tầng ứng dụng.
4. **Rollup duy trì tăng dần (delta) trong giao dịch nguồn** cho
   COUNT/SUM/AVG (AVG giữ aux sum+count); MIN/MAX quét lại tập nguồn chỉ khi
   cực trị bị mất. Đồng bộ, không eventual ở v1 — đọc-sau-ghi phải đúng.
   Cha nóng là rủi ro tranh khoá phải đo (nghiệm thu GĐ3 (f)); đường thoát
   đếm phân mảnh (sharded counter) chỉ cho COUNT/SUM ghi ở phụ lục, không
   xây trước khi số đo đòi.
5. **Đối soát không tự sửa số dư im lặng**: lệch biến động luôn là sự cố
   (decimal chính xác, ngưỡng = 0), người vận hành chọn một trong hai đường
   sửa có audit (tin biến động → đặt lại state/gương; tin số dư → ghi biến
   động điều chỉnh). Rollup được tự sửa dưới khoá kèm finding + audit, vì
   nguồn sự thật của rollup tính lại được toàn phần.

## 1. Bản đồ tài liệu

| File | Nội dung |
|---|---|
| `01-hop-dong.md` | Hợp đồng định nghĩa trường biến động/rollup, bước `appendMovement`/`reverseMovementsOf`, mã lỗi, API đọc lịch sử |
| `02-schema-va-bat-bien.md` | Bảng movement/balance_state, DDL phác thảo, bất biến, giao thức khoá chống đua/âm, tính bất biến chỉ-ghi-thêm |
| `03-rollup.md` | Định nghĩa rollup, duy trì delta, MIN/MAX, cha nóng, giới hạn khai báo |
| `04-dao-nguoc-va-doi-soat.md` | Ngữ nghĩa đảo ngược, guard khi đảo, đối soát nền, sửa lệch, biến động mở đầu/migration |
| `05-benchmark-va-ma-tran-test.md` | Kế hoạch benchmark + cổng số, ma trận test ánh xạ nghiệm thu GĐ3 (a)–(f) |
| `06-cat-lat-va-quyet-dinh-mo.md` | Cắt lát thi công, yêu cầu giao diện đặt lên executor GĐ2, quyết định còn mở |

## 2. Thước đo generic áp cho thiết kế này

Mọi cơ chế phải giải thích được không cần kho/tiền/phép, và chỉ ra hai nhu
cầu khác miền (kế hoạch §1.2). Kiểm chứng chéo giữ nguyên từ GĐ0:

- Biến động + guard: tồn theo (mã hàng, kho) `sau ≥ 0`; phép theo (nhân
  viên, loại, kỳ) `sau ≥ 0`; dư nợ `sau ≤ hạn mức`; sách còn theo (đầu sách,
  chi nhánh) `sau ≥ 0`.
- Rollup: tổng tiền đơn từ dòng con (nhưng lưu ý: tổng dòng con của chính
  chứng từ đã là computed GĐ1 — rollup là tổng hợp **qua quan hệ/reference
  ngược**, vd tổng đã thu từ các phiếu thu trỏ về hoá đơn, số đơn đang mở của
  khách, tổng giờ công của dự án từ các bản ghi chấm công).
- Đảo ngược: huỷ phiếu hoàn tồn, huỷ đơn hoàn phép, huỷ phiếu thu hoàn dư
  nợ, huỷ đặt phòng hoàn phòng trống.
- Đối soát: cả bốn miền trên đều cần chứng minh vật chất hoá = nguồn.

Giới hạn diễn đạt đã biết, không hứa ngầm: phân bổ FIFO/FEFO, biến động theo
lô hết hạn, số dư tại thời điểm quá khứ theo ngày hiệu lực có tính lại chuỗi
(xem `04` §5), rollup hai cấp, rollup trên trường biến động của bản ghi
nguồn (cấm ở v1, xem `03` §2).
