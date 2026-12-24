# GĐ1 promotion50 — ngưỡng đăng ký TRƯỚC khi chạy (QA đối kháng)

Đăng ký: 2026-12-24 ~07:30 ICT, trước mọi lần chạy promotion50 trong
vòng đóng blocked này. Nền: main `4686e1b` (GĐ1 + GĐ2 lát 1), máy đo
EC2 m6i.2xlarge 8 vCPU/30 GiB ap-southeast-1, PostgreSQL 17 docker
`shared_buffers=1GB, work_mem=64MB` (khớp gate2), app cổng riêng
18081+, DB/container riêng, không đụng stack UI Gate 8080/5173.
Ngưỡng không sửa sau khi thấy số; trượt ngưỡng = FAIL ghi nguyên,
sửa gốc rồi chạy lại toàn bộ, không nới ngưỡng.

## Ngưỡng cứng (verdict script)

| Chỉ số | Ngưỡng |
|---|---|
| Slot mismatch (promoted ready, mọi loại/tenant đo) | = 0 |
| Chỉ mục INVALID toàn DB | = 0 |
| Registry `pending`/`failed` sau trần chờ | = 0 / 0 |
| Chỉ mục sắp xếp promoted thiếu (2/hàng promoted ready + unique) | = 0 |
| List p95 loại nóng (branch=HN, sort amount desc, limit 50) | < 300 ms |
| List p95 kênh tràn slot (channel biểu thức) | < 300 ms |
| Count p95 (query limit 1, totalCount, branch=HN) | < 300 ms |
| Predicate mẫu p95 (branch=HN AND status=OPEN) | < 300 ms; total khớp SQL; leak trang = 0 |
| Aggregate p95 (groupBy branch, COUNT + SUM amount, loại nóng) | < 1.000 ms |
| Aggregate API p95 / aggregate SQL vật lý tương đương p95 | ≤ 2,0× |
| Write p95 (100 create API sau promotion, 50 loại) | ≤ 3,0× baseline 1 loại cùng máy/DB tươi/cùng hình dạng loại nóng 200k |
| Loại 51 vượt trần NUM=4 | lỗi rõ ≥ 400 khi chạm registry |

Phương pháp p95: 3 vòng × 50 mẫu, lấy p95 xấu nhất (như script gốc);
write 100 mẫu một vòng. Baseline chạy trước trên DB tươi riêng
(1 loại, 200k dòng nóng, promotion ready xong mới ghi), truyền qua
`QA_P50_WRITE_BASELINE_MS`; thiếu baseline thì verdict FAIL
(không tự cho qua).

## Số báo cáo bắt buộc (không ngưỡng cứng, đầu vào quyết định)

`registry_seconds` (kích hoạt → hết pending/failed), số + kích thước
chỉ mục `record_instance`, kích thước toàn bảng, registry theo
kind/slot/status, write/list/count/aggregate/predicate p95 tuyệt đối,
tỉ lệ write so baseline, aggregate so vật lý. Các số này là đầu vào
quyết partial-index + ngân sách chỉ mục G6.3 trước pilot nhiều loại;
PASS ngưỡng trên không tự đóng trần 50 loại cho pilot.

## Ca đối kháng bổ sung (cùng vòng, DB riêng)

1. Ghi API đồng thời lúc backfill: seed 200k dòng slot NULL, kích
   hoạt registry, trong lúc pending ghi/cập nhật qua API song song;
   sau ready: mismatch = 0, không mất dòng ghi đồng thời, total khớp.
2. Tenant thứ hai nóng: cùng typeKey, 200k dòng, promotion riêng;
   list/count tenant 2 đúng total, không rò tenant 1, p95 < 300 ms.
3. Kill worker giữa CREATE INDEX: giết cứng tiến trình app khi
   `pg_stat_progress_create_index` đang chạy (hoặc INVALID còn sót),
   khởi động lại; worker tự dọn INVALID, registry về ready,
   INVALID cuối = 0, không cần DBA tay.
4. Demote/đổi tên trường: publish version mới bỏ indexed/aggregatable
   (demote) và đổi tên trường promoted; ghi/truy vấn sau đó đúng,
   mismatch = 0, slot/index hành vi ghi rõ (đóng băng hay giải phóng),
   trường mới không bị chặn oan bởi slot chết — nếu bị chặn là finding.
5. http_probe `--expect-ready` rerun trên head hiện tại + ca
   transition GĐ2 lát 1 qua HTTP/PG thật: happy, sai trạng thái
   nguồn, rowVersion cũ, guard false, cạnh không khai, tenant chéo,
   race hai luồng cùng rowVersion đúng một thắng.

## Ngoài phạm vi đóng bằng đo

D1 (ngữ nghĩa biểu thức), D2 (telemetry/tắt API cũ), D3
(row-predicate ép thật — predicate ở đây chỉ đo hình dạng), D4 vẫn
chờ quyết định (`gd1-decision-pending.md`). Dù mọi ngưỡng PASS,
GĐ1 tổng giữ PARTIAL tường minh tới khi D1–D4 chốt.
