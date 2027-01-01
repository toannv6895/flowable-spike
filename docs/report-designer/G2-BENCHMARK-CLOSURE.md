# G2 geometry benchmark — đóng (Q8, 2027-01-01)

Trạng thái cuối: PASS-machine 9/16 trên fg2 `803f6bd2`, recall/CER
16/16; FAIL geometry case 02/03/04/06/08/12/15 + color case 04.
Toàn đã bỏ G2 tối 31/12/2026 ở 9/16 và chuyển capacity sang việc
còn lại — G2 không còn mục tiêu 16/16 đang chạy, đóng benchmark này
không phải PASS.

Lý do: audit full-frame cho thấy 0/9 reference PASS là full-frame
thật (corpus mixed-frame crop/viewer), case 15 full-frame thật FAIL
product. Evidence/scorer/ngưỡng GATE-V4 còn trong workspace
report-teamG2-round4-20261229 và branch g2batch-d-20261231.

Điều kiện mở lại (cần chốt mới): corpus 16/16 mẫu thật bên ngoài
full-frame, ngưỡng khai trước giữ GATE-V4, blind recreation qua
designer thật, agent chấm tách agent dựng, denominator đủ 16/16
mới kết luận. Không tự tạo mẫu thay thế.
