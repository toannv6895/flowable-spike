# ADR-0013 — Graph dữ liệu generic versioned/explosion (module `datagraph`)

Ngày: 2026-12-25. Trạng thái: accepted trong cụm P0 graph
(branch `p0-graph-20261225`, base `aff10cad`).

## Bối cảnh

Core generic chưa có graph dữ liệu: BPMN/CMMN là graph quy trình,
recordstore là bản ghi phẳng + relation một cấp. Template ERP/CRM/HR
đều cần cấu trúc nhiều cấp versioned (cấu thành, cây tổ chức, danh mục
cha-con, where-used) mà không hard-code khái niệm nghiệp vụ vào core.

## Tham khảo open-source / best practice (trước khi tự tạo)

| Nguồn | License | Đánh giá |
|---|---|---|
| JGraphT (jgrapht.org) | LGPL-2.1 hoặc EPL-2.0 (dual) | Mạnh về thuật toán graph, maintenance tốt, nhưng bundle lớn, license copyleft cần rà soát phân phối, và không có semantics quantity theo đường đi / effective-date / tenant. Adopt kéo dependency + hàng import-artifact + bề mặt API lạ cho một DFS có cap. |
| Guava Graph/Traverser | Apache-2.0 | Traverser còn `@Beta`, chỉ duyệt node (mất multiplicity theo đường, quantity/factor), thêm dependency toàn cục. |
| ERPNext/Odoo BOM (pattern, không lấy code) | GPL/LGPL (chỉ tham khảo hành vi) | Pattern chín: một version = một cấp của một node cha; published bất biến, sửa = version mới; explosion resolve version hiệu lực từng cấp theo ngày; where-used duyệt ngược; đơn hàng pin version đã dùng (snapshot). |
| PostgreSQL recursive CTE + `CYCLE` (PG14+) | PostgreSQL License | Tốt cho traversal trong DB, nhưng H2 dev/test không tương thích, quantity tích lũy theo đường + masking/ABAC từng node khó diễn đạt trong SQL, và cap node/độ sâu phải ép thêm. Giữ làm phương án tối ưu sau qua adapter repository. |
| Ant Design Tree/TreeSelect (đã có trong bundle) | MIT | Adopt cho picker/tree view: virtual scroll, checkable, search sẵn; không thêm bundle. |

## Quyết định adopt-vs-build

- **Adopt pattern** ERPNext/Odoo: version theo từng node cha, published
  bất biến, effective-from/to, resolve từng cấp khi explosion,
  where-used ngược, snapshot pin khi dùng.
- **Adopt UI** antd Tree/TreeSelect đã có; mở rộng element `treeSelect`
  hiện hữu bằng binding `dataGraph` thay vì thêm element type mới
  (tránh phình catalog/palette/icon gate, đúng hướng field-first).
- **Tự tạo lõi nhỏ** (lý do: semantics quantity/factor theo đường đi,
  cycle fail-closed, cap chống DoS, masking tenant/ABAC không có trong
  thư viện graph thuần): DFS iterative explicit-stack trong
  `datagraph.domain`, không recursion (chống stack overflow graph sâu),
  BigDecimal cho quantity.
- Module platform mới `datagraph` (nhóm Dữ liệu) qua
  `tools/arch/new-module`; cạnh mới `datagraph->kernel/security/audit`
  qua api phẳng. `datagraph` tham gia AuditTrail PORT_CONSUMERS
  (tiền lệ report 2026-12-25) và API-surface tripwire từ đầu.
- Persistence: JDBC thuần profile `postgres` (Flyway V68), in-memory
  thật cho profile dev/H2 (không stub giả; ghi rõ không bền).
  Attributes lưu text JSON, không JSONB cast để SQL chạy cả H2/PG.

## Hệ quả / giới hạn ghi thẳng

- Explosion nạp toàn graph của tenant (cap node/version/edge) rồi duyệt
  trong bộ nhớ; graph rất lớn cần recursive-CTE adapter sau.
- Overlap effective-range của version published cùng node cha bị từ
  chối khi publish (fail-closed), không tự cắt khoảng.
- Node nhạy cảm (`sensitivity=restricted`) bị mask label/attributes
  trừ khi actor có quyền sensitive; where-used/explosion vẫn giữ cấu
  trúc nhưng không lộ nội dung.
