# Grid full — integrator 2026-12-25

Branch `grid-full-20261225` từ main `3cb91eb9`, merge đủ 5 branch:
arch `be8a48cb`, backend `aecb43ab`, qa `6d3227a8`,
editing `c9915406`, analysis `e306d592`. Chưa merge main.

## Conflict đã giải

- `schema.ts`: union `gridData.editing` + `infiniteScroll`/
  `treeParentField`/`serverAnalysis`.
- `P0GridField.tsx`: union import; bảng sửa ô khi
  `gridData.editing.enabled`, `GridAnalysis` khi không; thêm nút
  **Phân tích** để chuyển qua lại trong cùng component (staged
  editing vẫn hiện ở analysis qua `effectiveRows`).
- Lỗi chéo branch: mất import `selectionFromRows`; fixture test
  QA thiếu `type` cho cột export.

## Wiring frontend ↔ backend thật

Module thuần `formspike/gridServer.ts` (+6 test) dịch contract:

- **serverAnalysis** (mặc định bật khi query máy chủ, tắt bằng
  `gridData.serverAnalysis=false`): groupBy + aggregates
  `{function,field,alias}` + filterTree (builder AND checklist
  Excel thành lá `in`) gửi kèm query-table; dải "Tổng máy chủ
  (toàn tập lọc)" hiện groups/summary trả về.
- **Pivot**: `/grid/pivot` với contract tường minh từ trạng thái
  drawer (tránh race state), hiện bảng máy chủ + tổng chung;
  không có kết quả máy chủ thì pivot client trên dữ liệu đã cấp.
- **Excel header filter**: `/grid/header-values` distinct+count
  toàn tập, fallback distinct client.
- **Tree lazy**: `/grid/tree-children` theo cha; nguồn không phải
  data-object thì fallback query-table lọc eq cha.
- **Export đúng view**: CSV/XLSX qua `/grid/export` (cột hiện đúng
  thứ tự layout, lọc/nhóm/sắp hiện tại), tải blob kèm filename
  máy chủ; lỗi thì fallback CSV client + cảnh báo cho XLSX.
- **Batch save**: diff gom theo dòng kèm `version` + `previous`
  từng ô gọi `/grid/batch-edit`; 409 giữ staged + báo xung đột;
  thiếu version báo rõ, không gửi mù. Nguồn tĩnh không có
  definition thì giữ đường cũ ghi diff vào `batchVariable`.
- **Detail expansion save**: một edit qua `/grid/batch-edit` kèm
  version/previous; không phải nguồn máy chủ thì fill biến như cũ.
- **Master-detail**: khai `masterDetail.detailDefinitionKey` +
  `detailParentField` (designer có ô nhập) thì nạp dòng con thật,
  sửa staged, Lưu qua `/grid/master-detail` một giao dịch.
  Backend vá: master changes rỗng (chỉ sửa detail) không còn bị
  từ chối; `parentField` giữ khoá nghiệp vụ của master thay vì id
  số nội bộ (truy vấn con theo khoá đó vẫn khớp sau lưu).
- **Presence thật**: list toàn definition mỗi 10s (backend mở
  rộng: không `rowId` = mọi holder kèm rowId), heartbeat dòng
  đang sửa mỗi 10s, release khi rời dòng/unmount; badge khoá +
  chặn sửa ô dòng người khác giữ. Adapter mock vẫn cộng thêm.
- **Designer**: bật/tắt sửa ô + cột được sửa, phân tích máy chủ,
  cuộn vô hạn, trường cha cây; master-detail definition/parent.
- **Selection qua trang** ở cả hai bảng (`preserveSelectedRowKeys`
  + `mergePageSelection`); phím mũi tên chỉ đổi focus, Enter mới
  chọn/fill (QA F6); `role=grid` + aria-rowcount.

## Architect / ratchet

Gộp `FormGridController` vào `FormQueryTableController` (cùng họ
query-table) gỡ tăng `form->web` và 1 kernel import. Baseline
exact còn lại + lý do/điều kiện gỡ ở ADR-0012:
`form->audit` 4→6, `form->dataobject` 7→10, cross 1177→1182,
kernel 135→136. Không module/cạnh/cặp hai chiều mới.

## QA F1–F8 retest

| ID | Kết quả |
|---|---|
| F1 formula copy/export | Đóng: guard dùng chung + export CSV máy chủ `'=2+2`, `'+cmd`, `'@mention`, số âm `-5` giữ nguyên (E2E) |
| F2 csvCell thiếu `-` | Đóng: `PageDataService.csvCell` thêm `-`/tab/CR, giữ số âm thật |
| F3 selection qua trang | Đóng ở code cả hai bảng + test `mergePageSelection`; chưa E2E qua trang thật (dữ liệu E2E 6 dòng) |
| F4 paste/undo chưa wiring | Đóng: editing branch wiring + batch save máy chủ E2E; paste/undo theo bằng chứng branch editing, chưa chạy lại paste trong E2E tích hợp |
| F5 server aggregate/masking | Aggregate/group/header/filterTree máy chủ E2E đóng; masking vẫn PARTIAL (`maskedFields` là view config, chưa metadata ABAC field-level) |
| F6 keyboard/WCAG | Mũi tên không còn chọn/fill, role/aria grid; audit screen reader thật vẫn BLOCKED |
| F7 empty/tổng/định dạng số | Tổng ẩn khi rỗng (GridAnalysis); số trong ô vẫn chưa định dạng nghìn — PARTIAL |
| F8 layout khai mà không áp | Đóng: pin/resize/reorder/chooser/view qua GridAnalysis + GridViewState |

## Kiểm chứng

- FE: tsc sạch; vitest grid 75/75 (gridServer 6, gridAnalysis 13,
  gridEditing 11, p0Grid 11, gridEnterprise 34); build PASS.
- BE: `FormGridBackendTest` 12/12, ArchitectureRatchet 3/3,
  DependencyGraph 6/6.
- Chromium desktop 1440×900, backend+FE thật cổng riêng, tenant
  riêng: presence badge người khác, sửa ô → batch bar → Lưu →
  amount 50→75 version 2 đọc lại qua API; grouping máy chủ
  North 345/South 550/Central 400; pivot máy chủ tổng 1.295;
  export XLSX tải thật 3.851 byte; designer toggles; master-detail
  sửa qty dòng con 2→"9" lưu một giao dịch đọc lại qua API;
  pageerror 0. Ảnh ở `~/workspace/grid-full-20261225/integrate/`.

## Partial / carry-over (không gọi đầy đủ)

- Scan backend vẫn `listAll` in-memory, chưa DB pushdown;
  optimistic lock check-trong-giao-dịch, entity chưa JPA
  `@Version`; presence in-memory một node; export cap 10.000 dòng
  đồng bộ; masking field-level chưa có metadata quyền.
- Detail/master input là text: số lưu thành chuỗi ("9") nếu
  detailComponents không ép kiểu — cần editor theo cellType.
- Editing và analysis là hai chế độ chuyển đổi, chưa sửa ô ngay
  trong bảng grouping/pivot; virtual tắt khi grouping.
- Panel-fill: preview form còn khoảng trống dưới bảng (ảnh E2E),
  chưa đạt UI Gate 9; chưa audit screen reader thật; chưa full
  suite backend/frontend trên head cuối ngoài các lát trên.
