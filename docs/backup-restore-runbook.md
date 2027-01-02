# Runbook backup/restore + PITR (cập nhật 2026-12-24)

Căn cứ: diễn tập schema thật V34, DB 2GB, xem `docs/archive/backup-restore-drill-2026-12-24.md`. Đưa vào `docs/` khi tích hợp production 2026-12-24; `main` đã tiến qua V34 (tới V38 tại `6d48088`) nên phải diễn tập lại trên schema hiện hành trước khi coi runbook đã kiểm cho bản mới.

## Nguyên tắc

- PostgreSQL là nguồn sự thật. Quickwit là projection rebuild được; attachment (form-files) là dữ liệu ngoài DB phải đồng bộ cùng mốc.
- Ba thứ phải khôi phục cùng một mốc thời gian: DB (PITR), attachment (snapshot/version tại mốc), khóa mã hoá (KEK session/tenant từ secret store). Thiếu một thứ là restore chưa xong.
- Không restore đè lên DB đang chạy. Luôn restore sang instance/thư mục mới, kiểm chứng, rồi mới cắt chuyển.
- Mọi backup phải có checksum và được kiểm trước restore: sha256 file dump, `pg_verifybackup` cho base backup, manifest sha256 cho attachment.

## Điều kiện tiên quyết (fail-closed đã kiểm chứng)

App profile `postgres` từ chối boot nếu thiếu:

- `IDENTITY_SESSION_ENCRYPTION_KEY_REF` + `TENANT_SECRET_ENCRYPTION_KEY_REF` dạng `secret://...` (env fallback chỉ dùng ở dev; tên env chứa credential nền tảng bị resolver từ chối — dùng tên env riêng cho KEK khi tham chiếu `secret://env/<TÊN>`).
- Identity production: `SPIKE_IDENTITY_MODE=oidc`, `OIDC_SESSION_COOKIE_SECURE=true`, directory thật (không phải local seed).
- Datasource qua env `SPRING_DATASOURCE_URL/USERNAME/PASSWORD`; mật khẩu không ghi vào file/repo/chat.

## Backup định kỳ

1. Physical: `pg_basebackup -Fp -Xs -c fast` (hoặc snapshot RDS) + WAL archive liên tục (`wal_level=replica`, `archive_mode=on`, `archive_timeout=60s`). Theo dõi `pg_stat_archiver.failed_count` và độ trễ archive — đây là RPO thực tế.
2. Logical: `pg_dump -Fc` theo lịch (bổ trợ, không thay PITR), sha256 ngay sau dump, `pg_restore --list` kiểm đọc được.
3. Attachment: snapshot/versioning thư mục form-files hoặc S3 versioning; sinh manifest sha256 tại mốc snapshot.
4. Ghi lại cùng một bản ghi mốc: thời gian UTC, LSN, vị trí base backup/WAL archive, vị trí snapshot attachment, checksum các file, phiên bản migration (Flyway max).

## Restore logical

1. Kiểm sha256 dump khớp bản ghi mốc; sai là dừng.
2. Tạo DB đích rỗng PostgreSQL 17 (bật `data_checksums` khi initdb nếu đích tự quản).
3. `pg_restore -j 4 --no-owner <dump>`; đo thời gian (diễn tập 2GB: 66s).
4. Kiểm chứng: Flyway max đúng phiên bản, số bảng, count + checksum các bảng lớn (md5 toàn bảng cho `record_instance`/`unified_audit`, sum-hash cho bảng lịch sử/outbox) khớp baseline tại mốc dump.

## PITR

1. Xác định `T_TARGET` (UTC, kèm LSN nếu có) — mốc trước sự cố, sau giao dịch tốt cuối cùng.
2. Copy base backup sang thư mục đích mới; xoá `postmaster.pid`/`postmaster.opts` nếu có; `pg_verifybackup` trước khi dùng.
3. Cấu hình trong `postgresql.auto.conf`:
   - `restore_command = 'cp /archive/%f %p'` (hoặc lệnh lấy WAL từ S3)
   - `recovery_target_time = '<T_TARGET>'`
   - `recovery_target_action = 'promote'`
   - `archive_mode = 'off'` cho instance restore
   - tạo file `recovery.signal`
4. Khởi động, theo dõi log: `starting point-in-time recovery to ...`, `recovery stopping before commit of transaction ...` (giao dịch sau mốc bị loại), `archive recovery complete`, `pg_is_in_recovery() = false`.
5. Kiểm chứng marker/trạng thái tại mốc: dữ liệu ghi trước mốc có mặt, dữ liệu/xoá sau mốc vắng mặt; count + checksum; Flyway max.
6. Boot app trỏ vào DB PITR (đủ KEK + identity như mục tiên quyết), health `UP` mới coi là RTO đạt. Diễn tập: recovery ~3s (WAL ngắn) + boot app ~30s.

## Attachment đồng bộ mốc

1. Restore snapshot attachment tại cùng `T_TARGET` sang thư mục mới; `sha256sum -c` manifest phải PASS toàn bộ.
2. Đối soát DB↔file: mọi `form_file.storage_name` trong phạm vi có file tương ứng; file thừa sau mốc (không có dòng DB tại mốc) loại bỏ/không đưa vào phục vụ. Lưu ý metadata có thể nhiều hơn file vật lý nếu chính sách lưu trữ khác nhau — đối soát theo phạm vi đã định nghĩa, ghi rõ phần thiếu.
3. Trỏ `FORM_FILES_DIR` (hoặc bucket/prefix S3) vào bản restore khi boot app.
4. Comment attachment nằm trong DB (bytea) — tự đồng bộ theo PITR, kiểm count + tổng byte sau restore.

## Quickwit đồng bộ mốc

1. Không restore index cũ lệch mốc. Tạo index `audit-events-v2` mới (strict mapping) hoặc xoá index cũ.
2. Rebuild từ PostgreSQL đã PITR: ưu tiên `POST /api/hub/audit-index/rebuild` theo tenant (payload do mapper sinh, reset outbox SENT/FAILED → PENDING); relay ingest at-least-once, đọc dedupe theo `event_id`.
3. Kiểm chứng: search marker tại mốc có mặt, dữ liệu sau mốc vắng; doc count xấp xỉ số audit tại mốc (trừ trùng lặp at-least-once); KPI chính xác luôn lấy từ PostgreSQL.
4. Diễn tập 2026-12-24 mới chứng minh rebuild mẫu 10.000 doc qua REST; đường relay/rebuild endpoint cần diễn tập riêng trước khi coi là đã kiểm.

## Sau restore

- Ghi biên bản: mốc đích, thời gian từng bước (RTO), checksum trước/sau, kết quả đối soát attachment/Quickwit, phần BLOCKED.
- Bật lại WAL archive cho instance mới, lấy base backup mới ngay sau cắt chuyển (timeline đã đổi sau promote).
- Xoá dữ liệu diễn tập/restore thử, thu hồi credential tạm, kiểm stack chung không bị ảnh hưởng.
- Diễn tập định kỳ; mỗi lần migration lớn merge xong phải diễn tập lại trên schema mới.
