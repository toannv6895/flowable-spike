# Báo cáo test browser — editor depth (2026-12-19)

Chromium thật (puppeteer-core), backend jar local :8080, frontend
`vite preview` :5173, identity olivia/tenant default, locale VI.
Script: `editor-depth-check.mjs` — dữ liệu test tự tạo
`depthLetter/depthQuery/depthAction` trong stack local.
Kết quả: **ALL PASS** (22 check), pageerror 0, mobile 390
overflow 0, tenant khác template inspect 404, work user star 403.

| Ảnh | Chứng minh |
|---|---|
| `01-explorer-overview.png` | App overview 7 tab kèm count + bảng explorer (loại/trạng thái Đã sửa/version/người sửa/cập nhật, sao/khóa) |
| `02-explorer-starred.png` | Sao Depth Letter xong tab Đã sao chỉ còn model đó |
| `03-explorer-locked.png` | Khóa Depth Query xong tab Đã khóa hiện model + người khóa olivia |
| `04-template-blocks.png` | Blocks heading/đoạn/bullet/bảng sửa được, panel biến + mock Olivia, issues thiếu mock còn lại |
| `05-template-preview.png` | Preview text có mock Olivia + iframe PDF thật |
| `06-query-builder.png` | Builder điều kiện businessStatus=tham số status, variables.amount ≥ 0, sort startTime giảm |
| `07-query-aggregations.png` | Aggregation byBusinessStatus terms + total count |
| `08-query-test-run.png` | Chạy thử ra kết quả + bucket aggregation |
| `09-action-general.png` | Action tab Chung: bot/signal/form/scope/channel/icon/confirmation picker |
| `10-action-mapping.png` | Mapped types/subTypes/states/subStates/nhóm quyền/identity link picker có giá trị |
| `11-action-config-i18n.png` | Config hàng khóa/giá trị + labels VI/EN |
| `12-mobile-390.png` | Explorer ở 390px, overflow 0 |
