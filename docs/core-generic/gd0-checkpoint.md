# GĐ0 core generic — checkpoint đóng băng 2026-12-23 21:30 ICT

Phạm vi luật: core generic trung tính nghiệp vụ; ERP mini/ngày phép/công nợ/miền lạ chỉ là miền nghiệm thu nguyên thuỷ, không khái niệm kho/tiền/kế toán trong core (§1.2).

## Verdict GĐ0: QUA cổng giết, khuyến nghị mở GĐ1 (chưa mở, chờ Toàn duyệt)

| Hạng mục | Kết quả | Báo cáo |
|---|---|---|
| Lưu trữ | JSONB bảng chung giữ (D2 nhánh C2), promotion trường aggregate/join nóng bắt buộc, safe-cast expression index bắt buộc, trigram trường searchable. Danh sách p95 0,126ms (cổng <300), aggregate 46,1 vs 26,6ms, join dòng 60,6 vs 29,0 (2,1×), ghi 50 client 9.007 tps, đĩa 2,18× không movement, ghi 0,69× vật lý | gd0-storage.md |
| Hành động khai báo | ĐẠT 3/3 miền, 18/18 test, không vòng lặp tự do. Ba tinh chỉnh bắt buộc GĐ2/GĐ3: forEach một cấp, cổng when+$target, reverseMovementsOf. Allocation có thứ tự là ranh giới ngoài GĐ2/GĐ3 | gd0-action.md |
| Editor dictionary/master-data | PASS không tái hiện gap lưu trên stack EC2; nguyên nhân qf85ii khả thi payload sai kiểu + script không assert. Nợ builder GĐ6: panel không gắn model vừa tạo | gd0-editor-scale.md |
| Biểu thức | Tự chế AST một đặc tả + corpus chung; loại CEL/JSONLogic. Corpus 394 ca: tự chế 394/394, CEL Java 324, CEL JS 314, hiện tại 198, JSONLogic 104. CEL lệch decimal 34/92 và null 19/38 cả hai phía | gd0-expression.md |

## D1–D9 giả định/khuyến nghị
D1 chương trình theo cổng; D2 JSONB+promotion (số đo trên); D3 mọi ghi qua hành động canonical; D4 movement append-only; D5 fail-closed dữ liệu; D6 PostgreSQL thật dev/test; D7 package giữ com.example.spike, module phẳng architect rules; D8 wedge = miền nghiệm thu generic (ERP mini ngang ngày phép/công nợ), người thiết kế thật còn cần Toàn chỉ định cho cổng GĐ6; D9 ngân sách: 100k bản ghi/loại nóng, 1M movement, 50 đồng thời, p95 list <300ms benchmark 1M.

## Ước tính chốt lại
Giữ nguyên kế hoạch: GĐ1 18–26 pw, toàn chương trình 100–151 pw. GĐ0 không phát hiện lý do tăng; promotion/trigram/safe-cast nằm trong GĐ1.

## Tồn đọng / tách push
Spike mã vứt đi ở ~/workspace/core-generic-spike/ tách rõ, không merge/push nguyên trạng. Phần chuẩn bị push: tài liệu báo cáo GĐ0 này. Chưa push, chờ duyệt. Retest editor trên đúng main <1 giờ khi có stack. Race hành động là nghiệm thu GĐ3 trên DB thật.
