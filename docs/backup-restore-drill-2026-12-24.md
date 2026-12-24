# Backup/restore schema thật — báo cáo diễn tập 2026-12-24

> Đưa vào `docs/` khi tích hợp production 2026-12-24. Runbook: `docs/backup-restore-runbook.md`. Diễn tập chạy trên `main` `4686e1b` (Flyway V34); `main` sau đó đã tiến (core generic GĐ3, migration tới V38 tại `6d48088`) — kết quả dưới đây là bằng chứng cho schema V34, cần diễn tập lại trên schema hiện hành trước khi tuyên bố cho bản mới.

## Kết luận

**PASS** cho logical restore + PITR + attachment đồng bộ mốc + Quickwit rebuild mẫu, trên schema thật migration mới nhất đã merge. **BLOCKED/PARTIAL** còn lại liệt kê cuối báo cáo (RDS native, S3 versioning, relay thật). Không tuyên bố production-ready từ diễn tập này.

- Môi trường: EC2 hiện có `i-06cd4156cc73737eb` (m6i.2xlarge, ap-southeast-1a), container cô lập cổng 18217–18219/17280/18099, thư mục riêng `backup-restore-20261224`. Không tạo tài nguyên cloud mới, không đụng stack chung (app pid 4524 cổng 8080, vite 5173/5174 nguyên trạng trước/sau; đã dọn 18GB dữ liệu diễn tập, còn 5,5MB evidence trên EC2).
- Mã nguồn: `main` `4686e1b`, build jar cô lập 26s, jar chứa 34 migration V1–V34. Tại thời điểm diễn tập các cây V35–V38 chưa merge — không thuộc phạm vi đã kiểm, cần diễn tập lại trên schema sau merge.
- PostgreSQL 17.12, `data_checksums=on`, `wal_level=replica`, `archive_mode=on`, `archive_timeout=60s`.

## Schema thật + dữ liệu quy mô mô phỏng

- App boot profile `postgres` trên DB rỗng: Flyway áp 34/34, `failed=0`, 180 bảng (56 bảng `act_*` của engine + bảng app), health `UP`. Boot fail-closed đúng thiết kế khi thiếu khóa mã hoá session/tenant và cấu hình identity production — các khóa này là điều kiện tiên quyết trong runbook.
- Dữ liệu seed vào bảng thật: `unified_audit` 1.000.001 dòng (793MB), `record_instance` 400.000 (447MB), `act_hi_varinst` 600.000, `record_change_log` 400.000, `act_hi_taskinst` 300.000, `audit_outbox` 200.001, `content_item` 50.000, `form_file` 20.000, `collab_comment_attachment` 2.000 dòng bytea (131.072.000 byte logic). DB 2.014MB (2.112.157.363 byte). Attachment filesystem: 2.001 file × 256KB = 501MB khớp `storage_name` của `form_file`.
- Giới hạn mô phỏng: dữ liệu sinh lặp nên nén tốt bất thường (dump logic chỉ 175MB, bytea toast nén mạnh). Số RTO là cận dưới lạc quan, không ngoại suy tuyến tính lên production thật.

## Backup

| Hạng mục | Kết quả | Thời gian |
|---|---|---|
| Checksum baseline S0 (md5 toàn bảng `record_instance`/`unified_audit`, sum-hash các bảng còn lại) | `record_instance md5=0acc8627…`, `unified_audit md5=1e2195f2…` | 42s |
| Logical `pg_dump -Fc` | 175MB, sha256 `859bc8ef…`, 1.101 entry | 29s |
| Physical `pg_basebackup -Fp -Xs` | 2,1GB, `pg_verifybackup` PASS (2s), manifest sha256 `6d60b60a…` | 24s |
| WAL archive | 315 file, archiver `failed_count=0` | liên tục |

## Logical restore — PASS

- Container PG17 mới, kiểm sha256 dump trước restore (`OK`), `pg_restore -j 4` **66s** (+2s sẵn sàng).
- Checksum sau restore **trùng khớp toàn bộ** baseline S0 (md5 hai bảng lớn, sum-hash, count mọi bảng seed, Flyway 34, 180 bảng); chỉ `db_size` khác (1.979.700.915 byte) do layout vật lý.

## PITR — PASS

- Mốc: ghi marker A (audit + outbox `evt-marker-a` + record `BK-MARKER-A` + `form_file ff-marker-a` + file) rồi chụp mốc `T_TARGET=2026-12-24 03:17:04.786550+00`, LSN `1/39028BC0`, switch WAL, archive thành công.
- Sau mốc: marker B tương tự, xoá 1.000 record `BK-1..BK-1000`, xoá `form_file ff-1` + file `ff-1.pdf`. Nguồn còn 399.002 record, cả hai marker.
- Restore: copy base backup + `recovery_target_time=T_TARGET`, `recovery_target_action=promote`, replay từ archive. Log: `recovery stopping before commit of transaction 936, time 2026-12-24 03:17:12.01157+00` (giao dịch marker B bị loại đúng), `archive recovery complete`. Recovery ~3s (WAL giữa base backup và mốc chỉ gồm marker — replay thật dài hơn khi khoảng cách backup–mốc lớn).
- Kiểm chứng DB PITR: marker chỉ còn `MARKER-A`; record 400.001 (A=1, B=0, 1.000 dòng bị xoá sau mốc còn đủ); audit 1.000.002; outbox A=1/B=0; `form_file` 20.001 (ff-1 còn, marker-a còn, marker-b không); Flyway 34; checksum các bảng không đổi trùng S0.
- App boot trên DB PITR + thư mục attachment đã restore: health `UP` sau ~30s, Flyway `Current version of schema "public": 34`. RTO PITR tới app sẵn sàng ≈ 33s ở quy mô 2GB trong điều kiện diễn tập.

## Attachment đồng bộ mốc — PASS (filesystem)

- Snapshot thư mục form-files tại đúng `T_TARGET`: 2.001 file, 501MB, manifest sha256 2.001 dòng (sha256 manifest `77f46330…`).
- Sau mốc file `ff-1.pdf` bị xoá, `ff-marker-b.pdf` được thêm ở nguồn. Restore từ snapshot: `sha256sum -c` PASS 2.001/2.001, `ff-1.pdf` + `ff-marker-a.pdf` có mặt, `ff-marker-b.pdf` vắng — khớp trạng thái `form_file` của DB PITR tại cùng mốc.

## Quickwit đồng bộ mốc — PASS mẫu rebuild, PARTIAL đường relay

- Quickwit 0.9.3 cô lập (image kéo về EC2 hiện có, đã xoá sau diễn tập), index `audit-events-v2` strict mapping theo tài liệu dự án.
- Rebuild từ DB PITR: export 10.000 doc audit mới nhất (gồm marker A, không có B) → ingest `num_ingested_docs=10000, num_rejected_docs=0`. Search: `resource_id:MARKER-A` = 1 hit, `MARKER-B` = 0, `action:DRILL_MARKER` = 1, `tenant_id:tenant-0` = 2.001.
- PARTIAL: rebuild mô phỏng qua REST export, chưa qua relay/rebuild endpoint của app (payload outbox seed là tổng hợp, relay tắt trong diễn tập). Outbox tại mốc PITR đúng (A pending, B vắng) nên đường relay có cơ sở, nhưng chưa chứng minh end-to-end. Chưa rebuild toàn bộ 1M audit, chỉ mẫu 10.000.

## BLOCKED / chưa chứng minh

1. **RDS native PITR/snapshot**: diễn tập là PostgreSQL tự quản; chưa kiểm restore snapshot + PITR của RDS đích, thời gian restore RDS, parameter group, mã hoá KMS.
2. **Attachment S3**: production dùng S3 (`FORM_FILES_STORAGE=s3`); chưa kiểm S3 versioning/Object Lock đồng bộ mốc với DB, chỉ chứng minh filesystem + manifest.
3. **Quickwit relay/rebuild endpoint thật** và rebuild toàn bộ lịch sử theo tenant (mẫu 10.000/1.000.002).
4. **Khóa mã hoá**: session/tenant KEK phải khôi phục từ secret store riêng; mất KEK thì dữ liệu mã hoá không đọc được dù DB restore đúng. Chưa diễn tập mất/rotate KEK.
5. **Quy mô thật**: 2GB dữ liệu lặp, WAL replay ngắn, cùng máy NVMe. Chưa đo restore qua mạng, DB hàng chục GB, archive trên S3.
6. Migration V35–V38 (chưa merge tại thời điểm diễn tập; đã vào `main` sau đó) — chưa thuộc schema đã kiểm.

## Việc tiếp theo đề xuất

- Diễn tập RDS snapshot/PITR trên instance đích khi có phê duyệt chi phí, kèm S3 versioning cho form-files và đối soát DB↔S3 tại mốc.
- Bật relay Quickwit thật trên DB restore với payload do mapper sinh (qua rebuild endpoint), đo thời gian rebuild 1M audit.
- Runbook kèm theo đã đưa vào repo tại `docs/backup-restore-runbook.md` (tích hợp production 2026-12-24); lập lịch diễn tập định kỳ và cảnh báo archive lag/`failed_count`.
