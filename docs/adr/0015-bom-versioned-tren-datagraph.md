# ADR-0015 — BOM versioned trên kernel datagraph (lát dọc 2)

Ngày: 2026-12-25. Trạng thái: accepted trong lát BOM
(branch `bom-versioned-20261225`, xếp trên `p0-graph-20261225`
chưa merge main; integrator merge graph trước).

## Bối cảnh

Kernel `datagraph` (ADR-0013) đã có version theo node cha,
effective-date, chống chu trình, explosion, where-used, snapshot.
Lát BOM cần thêm: cạnh có kiểu (cấu thành/bao bì/phụ phẩm), đơn
vị đo + quy đổi (UOM), phế phẩm, và snapshot gắn mã lệnh sản
xuất — đổi version không đổi lệnh cũ. Core phải business-blind:
không khái niệm BOM/lệnh sản xuất trong kernel.

## Tham khảo trước khi tự tạo

Pattern ERPNext/Odoo BOM đã đánh giá ở ADR-0013 (GPL/LGPL, chỉ
tham khảo hành vi, không lấy code): một version = một cấp của
một node cha, published bất biến, explosion resolve version hiệu
lực từng cấp theo ngày, where-used duyệt ngược, chứng từ dùng
thì pin snapshot. Ngữ nghĩa phế phẩm cộng thêm
`gộp = định mức × (1 + %phế)` khớp component scrap của Odoo;
quy đổi UOM theo hệ số về đơn vị gốc của vật tư, thiếu khai báo
thì fail-closed thay vì mặc định 1 ngầm khi hệ số khác 1.

## Quyết định

- Mở rộng cạnh generic trong `datagraph`, không tạo module BOM
  riêng và không đưa thuật ngữ sản xuất vào core:
  `edgeType` (kiểu cạnh, chuỗi khoá tự do của lớp ứng dụng),
  `unit` + `unitFactor` (quy quantity về đơn vị gốc của node
  con, khai ở `attributes.unit`), `lossPercent` (hao hụt cộng
  thêm, [0, 1000]).
  `effectiveQuantity = quantity × factor × unitFactor
  × (1 + lossPercent/100)`, BigDecimal toàn tuyến.
- Cùng node con được nhiều cạnh nếu khác `edgeType`; trùng cả
  con lẫn kiểu bị từ chối. PK cạnh
  `(version_id, child_node_key, edge_type)`.
- Totals explosion cộng theo `node|đơn-vị-gốc`, không cộng lẫn
  UOM. Dòng explosion/where-used mang `edgeType/unit/lossPercent`
  để UI và snapshot tự giải thích.
- Snapshot tra được theo `consumerRef`
  (`GET /api/data-graphs/{graph}/snapshots?consumerRef=`) — mã
  lệnh sản xuất là dữ liệu của lớp ứng dụng; snapshot bất biến,
  kiểm hash khi đọc, version mới không sửa snapshot cũ.
- BOM/lệnh sản xuất chỉ là dữ liệu seed + nhãn UI ("Snapshot
  lệnh", "Mã lệnh"); panel Graph dữ liệu hiện cây 3 tầng kèm
  kiểu cạnh/đơn vị/phế %, where-used chọn node, bảng version
  effective, chốt snapshot theo mã lệnh.

## Hệ quả / giới hạn ghi thẳng

- Chưa có: routing/công đoạn, vật tư thay thế (alternative),
  phantom, cost rollup, MRP netting tồn kho, hiệu lực theo
  số serial/lô. Đây là lát định mức + snapshot, không phải MRP.
- `effectiveTo` bao gồm ngày cuối (semantics sẵn của kernel);
  overlap bị chặn khi publish, gap hiệu lực = node thành lá
  (không fallback version mới nhất).
- Flyway `V68__data_graph.sql` sửa trực tiếp vì nhánh graph
  chưa vào main; khi hợp nhất phải renumber tránh trùng main
  (đã tới V71) và các nhánh P0 song song.
- Kiểm chứng: unit test số chính xác + API thật + Chromium;
  JDBC/PostgreSQL thật chưa chạy trong lát này (runtime dev
  in-memory), DDL khớp cột JDBC theo rà soát tĩnh.
