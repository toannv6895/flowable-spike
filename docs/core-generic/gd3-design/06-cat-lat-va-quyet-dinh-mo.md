# GĐ3 — Cắt lát thi công, yêu cầu đặt lên GĐ2, quyết định mở

Ước tính giữ nguyên kế hoạch GĐ3: **16–24 pw** (code 9–13, QA 4–6, UI 1–2,
migration 1–2, đóng gói 1), 5–7 tuần đội 4 FTE. Thiết kế này không rút được
ước tính: phần khó là giao thức khoá/đua trên DB thật và QA đối kháng, không
phải số dòng code. Điều kiện dừng của kế hoạch giữ nguyên: wedge thật cần kế
toán hơn core generic → dừng ở GĐ3 bán wedge hẹp.

## 1. Cắt lát (cụm file rời, một integrator, hợp đồng đóng băng trước)

| Lát | Nội dung | Phụ thuộc |
|---|---|---|
| S0 integrator | Migration khung (3 bảng + run/finding + trigger), hợp đồng api recordmodel/recordstore đóng băng, ADR quyết định D3-1 | GĐ2 executor có giao diện §2 |
| A định nghĩa | `FieldDef.movement/rollup`, validator, compatibility breaking, slot promotion cho gương | S0 |
| B biến động lõi | Giao thức ghi §4 (`02`), guard/biên/override, gương, change log, API lịch sử | S0, A (api) |
| C đảo ngược | `reverseMovementsOf/reverseMovement`, chính sách guard đảo, mẫu huỷ 3 miền | B |
| D rollup | State + maintenance delta 5 hàm, MIN/MAX quét lại, backfill, API sources | S0, A (api); song song B/C được vì cụm file rời, chung cổng ghi store phải qua integrator |
| E đối soát | Job snapshot/lô/watermark, finding, sửa lệch hai đường, API vận hành, migration OPENING | B, D |
| F QA đối kháng | Ma trận `05` §3, property oracle, benchmark W1–W11, 3 miền + miền lạ | S0; nghiệm thu từng lát, không chờ cuối |

Thứ tự merge: S0 → A → B → C → E, D song song B/C merge trước E. Mỗi merge:
arch-gate xanh, test module chạm, differential API cũ khi chạm recordmodel/
recordstore api. Ràng buộc reference/duy nhất/chéo trường đầy đủ của GĐ3
(phần kế hoạch ngoài tài liệu này) cắt lát riêng, chỉ giao nhau ở validator
A và cổng ghi store — integrator giữ hai điểm đó.

## 2. Yêu cầu giao diện đặt lên executor GĐ2 (điều kiện thi công)

Thiết kế GĐ3 đứng trên các khả năng sau của GĐ2; thiếu điểm nào thì lát B/C
không bắt đầu được, phải bổ sung ở GĐ2 thay vì vá trong GĐ3:

1. **Tham gia giao dịch**: nguyên thuỷ recordstore (ghi biến động, maintenance
   rollup) chạy trong giao dịch executor mở, không tự commit. Executor sở
   hữu commit/rollback + idempotency execution chèn cùng giao dịch.
2. **Tiền-khoá**: executor cho phép bước khai báo tập hàng sẽ chạm sau khi
   mở rộng forEach/phân giải đích, và khoá theo thứ tự chuẩn hoá `02` §4
   trước khi thực thi bước ghi đầu tiên. Nếu executor GĐ2 chỉ khoá lười theo
   bước, T-RACE-03 sẽ deadlock — phải sửa ở executor, không retry che giấu.
3. **Bước mới đăng ký được**: `appendMovement`, `reverseMovementsOf` là loại
   bước trong allowlist kiểm tĩnh, với `forEach`/`when` đúng giới hạn GĐ0
   (một cấp, không tích luỹ, không else/lồng) và governor đếm số biến động.
4. **Trace + kết quả bước**: trace ghi before/after từng biến động; `$step`
   chứa kết quả bước nếu muốn mở ca số chứng từ tuần tự (GĐ0 §4.4) — không
   bắt buộc cho cổng GĐ3, ghi là mong muốn có thứ tự ưu tiên thấp hơn 1–3.
5. **Dry-run**: chạy toàn bộ trong giao dịch rollback, dự báo tập biến động/
   đảo ngược; không tiêu idempotency key; gắn nhãn "theo dữ liệu lúc xem
   trước".
6. **Quyền hai lớp**: quyền gọi hành động + phạm vi dữ liệu được chạm kiểm
   tĩnh khi publish (đích biến động phải nằm trong `scope.touch`) và động
   từng đích lúc chạy; tham số đầu vào không mở rộng phạm vi.

## 3. Quyết định còn mở (cần chốt trước lát tương ứng)

| # | Quyết định | Đề xuất của thiết kế này | Chặn lát |
|---|---|---|---|
| D3-1 | Số dư vật chất hoá ở `record_balance_state` + gương, thay vì chỉ slot trên bản ghi đích | Chấp nhận; benchmark A/B W11 kiểm chứng lại | S0 |
| D3-2 | Slot promotion cho gương movement/rollup tính vào trần 4 slot số/loại GĐ1 hay cấp trần riêng | Tính vào trần; vượt thì chặn publish nêu trường | A |
| D3-3 | CRUD gửi giá trị trường movement/rollup: từ chối 400 hay bỏ qua như computed | Từ chối khi khác giá trị hiện tại, bỏ qua khi trùng | B/D |
| D3-4 | Trần governor: forEach 200, nguồn/cha cho MIN/MAX 10.000, movement/rollup 8/loại | Số đề xuất, chốt theo ngân sách wedge | A/B |
| D3-5 | `row_version` cha/đích tăng khi rollup/số dư đổi (409 cho client sửa lạc quan) | Tăng; đo khiếu nại/409 ở benchmark UX trước khi đổi | B/D |
| D3-6 | Lịch đối soát mặc định + ngưỡng sự cố tự sửa rollup | Hằng đêm + chạy tay; ngưỡng ở `04` §6.3 | E |
| D3-7 | Vai DB tách INSERT-only cho movement ở môi trường thật (dev một vai dựa trigger) | Tách vai ở staging/production, trigger mọi nơi | S0 |
| D3-8 | Rollup trên trường biến động của nguồn (tổng số dư) và rollup hai cấp | Cấm v1, ứng viên mở bằng nhu cầu wedge thật + đo cascade | — (sau GĐ3) |

## 4. Rủi ro chính

- **Cha nóng/đích nóng** là rủi ro hiệu năng số một và chỉ số đo W5/W3 mới
  kết luận được; đường thoát phân mảnh/eventual đã thiết kế ở `03` §5 nhưng
  xây trước khi đo là lãng phí và phá đọc-sau-ghi.
- **Gương lệch** là lớp lỗi mới do nhân bản số dư ra ba nơi; đối soát ba
  chiều + test cố ý làm lệch là điều kiện đóng, không phải việc sau.
- **Executor GĐ2 chưa có tiền-khoá/tham gia giao dịch** thì GĐ3 trượt theo
  GĐ2; §2 là danh sách kiểm tra sớm, rẻ hơn phát hiện lúc lát B.
- **Người thiết kế hiểu sai biên cứng vs guard override** (`01` §3.5) dẫn
  tới cấu hình cho phép âm ngoài ý muốn; builder GĐ6 phải diễn đạt bằng câu
  nghiệp vụ và validator cảnh báo khi khai override mà không khai biên cứng
  trên trường số dư tiền/số lượng — cảnh báo, không chặn, vì phép/dư nợ có
  ca âm hợp lệ có kiểm soát.
