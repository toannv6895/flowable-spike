# GĐ4 lớp chiếu tìm kiếm/lịch sử — trạng thái lát Dev C

Ngày: 2026-12-24. Neo: main `d47bd39`, thiết kế
`core-gd4-design/05-chieu-tim-kiem.md`, QA đối kháng F9–F11
(`core-gd4-qa-gd5-design-20261224/01-qa-doi-khang-gd4.md`).

## Đã xây

- Consumer chiếu theo tenant đọc `record_change_log` +
  `record_movement` (mầm outbox GĐ1, ghi cùng giao dịch với thay
  đổi bản ghi) theo thứ tự seq; dedup inbox `(tenant_id, event_id)`;
  tài liệu bản ghi upsert theo `row_version` (phát lại/chồng lấn an
  toàn), tombstone khi xoá mềm/biến mất, lịch sử thay đổi + biến
  động là tài liệu bất biến theo sự kiện.
- Tìm kiếm toàn văn không dấu/có dấu (chuẩn hoá bỏ dấu tiếng Việt),
  lọc trạng thái/trường allowlist, phân quyền tenant + loại
  (`allowedGroups`/admin) ở truy vấn chiếu kể cả số tổng; trường
  lọc ngoài allowlist cùng một lỗi cho không-tồn-tại/ẩn.
- F9 taint: trường computed/rollup suy diễn từ trường nhạy cảm
  (lan truyền nhiều bước, rollup xuyên loại) bị coi là ẩn; tên
  trường ẩn lọc khỏi `changedFields`; delta biến động trường ẩn
  vắng khỏi chiếu/lịch sử/tổng.
- F10 khử nhạy cảm hồi tố: đọc lọc theo chính sách hiện tại (kể cả
  kiểm lại khớp văn bản/số tổng trước job), job
  `POST /admin/desensitize` quét tài liệu/lịch sử/biến động chiếu
  và ghi audit số lượng. Nguồn audit `record_change_log` giữ nguyên
  (append-only) nhưng mọi bề mặt chiếu/replay đều lọc hiện tại.
- F11 `asOf` liên tục theo tenant: cursor dừng trước sự kiện kẹt,
  đáp ứng kèm `backlogCount`/`oldestBacklogAgeSeconds`/`degraded`;
  quản trị bỏ qua tường minh có audit (`record_projection_skip`,
  rebuild không hồi sinh poison). Lịch sử hợp nhất cửa sổ nóng +
  chiếu khử trùng `movementId`, tổng delta trên tập đã khử trùng.
- Rebuild theo tenant từ PostgreSQL/outbox (xoá chiếu + phát lại),
  audit run; độ trễ chiếu đo p50/p95/max từ mẫu sự kiện→áp.
- Chỉ mục ngoài (Quickwit) là adapter tuỳ chọn
  (`spike.record.projection.external-enabled`, backend
  `local|external`): EC2 chung không có Quickwit nên mặc định chiếu
  cục bộ tương đương trong PostgreSQL; adapter ingest/search có
  `event_id`, predicate tenant/loại bắt buộc, khử trùng đọc theo
  `row_version`, hỏng thì suy giảm có nhãn về bản cục bộ. Tên công
  nghệ không xuất hiện trong API/đáp ứng.
- API: `POST /api/records/projection/search`,
  `GET /api/records/projection/history`,
  `GET /api/records/projection/admin/status`,
  `POST .../admin/rebuild|desensitize|skip-failure` (+6 mappings).

## Kiểm chứng

- PostgreSQL 17 thật (container riêng): `ProjectionPgTest` 4/4
  (consumer/search/phân quyền/taint/dedup replay; poison chặn asOf
  + skip; khử nhạy cảm hồi tố + rebuild; kill-resume lô nhỏ),
  unit taint 3/3, adapter giả lập 1/1.
- Hồi quy module recordstore 81/81 (kèm PG), ArchitectureRatchet +
  DependencyGraph 9/9 (baseline đo lại: apiSurfaceRecordstore
  13/50→14/51, cạnh cũ recordstore→expression 12→13,
  →recordmodel 29→34, crossModuleImports 952→958, kernelImports
  110→111; không cạnh module mới).

## Chưa làm / tồn đọng tuyên bố

- Chưa chạy Quickwit thật (EC2 không có): adapter mới kiểm qua
  transport giả lập; bật thật cần dựng Quickwit + rebuild + đo độ
  trễ/đối soát số tài liệu.
- Nguồn sự kiện là change log/movement, chưa phải `event_outbox`
  GĐ4 (lát outbox song song): đổi nguồn đọc khi hợp đồng đóng băng,
  hợp đồng chiếu giữ nguyên.
- Phân quyền hàng/trường chi tiết là GĐ5: hiện cổng tenant + loại +
  allowlist/taint trường, điểm cắm ở `ProjectionPolicy`.
- Chưa có UI tìm kiếm chiếu; API đã sẵn sàng, nhãn asOf/tồn đọng/
  suy giảm diễn đạt bằng ngôn ngữ nghiệp vụ.
- Tìm kiếm văn bản kiểm lại tối đa 5.000 ứng viên mỗi truy vấn
  (trần tuyên bố); archive cắt cửa sổ nóng chưa làm (lịch sử hợp
  nhất đã khử trùng sẵn cho chồng lấn).
