# ADR-0011: DataGrid hai làn adapter, schema nội bộ là nguồn sự thật, không mua suite grid

Ngày: 2026-12-25. Người quyết: architect DataGrid (theo chỉ đạo
tham khảo open-source trước khi tự tạo, 2026-12-25). Trạng thái:
hiệu lực, chờ integrator merge. Hết hạn/xét lại: khi prototype
react-data-grid có kết quả đo, hoặc khi có yêu cầu pivot bán hàng
thật, hoặc 2027-06-25.

Chi tiết, ma trận adopt-vs-build và phân cụm file:
`docs/datagrid-architecture-2026-12-25.md`.

## Bối cảnh

Audit 2026-12-25: ba bề mặt bị gọi chung là grid — GridData
(server, chọn dòng, Ant Design Table), subform grid nhập liệu
(master-detail chứng từ), bảng Report (banded). Độ sâu so
DevExpress/Telerik khoảng 40–50%. Thiếu: cell/batch editing,
master-detail một giao dịch, grouping/tổng, Excel filter/filter
builder, pivot, detail expansion, virtualization đo thật,
ghim/resize/reorder, paste/fill/range, undo/redo, export,
selection qua trang, server aggregate/tree/keyboard/WCAG/row lock.

Logic thuần `gridEnterprise.ts` (paste/coerce/undo/group/layout/
fill/bulk/export) đã có + test nhưng chưa wiring renderer.
`react-querybuilder` 8.29.4 + `@react-querybuilder/antd` đã có
trong `frontend/package.json`. Backend `form` đã phụ thuộc
`recordstore` (có `AggregateQuery`, `RecordQuery.FilterNode`,
`RecordExcelService`, `DataActionExecutor`).

Ràng buộc quyết định: sản phẩm là low-code builder — khách tự
define màn hình. Điều khoản AG Grid Enterprise cấm phân phối
trong "application builder / user interface designer" và định
nghĩa developer là mọi front-end developer của ứng dụng, cộng
deployment license cho customer-facing. Handsontable từ v19
không còn free key, giá theo end user qua sales. MUI X/RevoGrid
Pro để grouping/tree/pivot/range sau paywall theo developer.
Mua suite vì vậy không chỉ là tiền: là rủi ro license low-code
chưa có văn bản ngoại lệ của hãng.

## Quyết định

1. **Không một engine cho mọi bề mặt.** Schema nội bộ
   (`GridDataConfig`, `SubformGridConfig`, `MasterDetailConfig`)
   là nguồn sự thật; mọi thư viện nằm sau adapter, schema không
   chứa prop của thư viện. Tính năng mới khai qua field của
   element hiện có, không tạo builder/surface riêng.
2. **Làn A — GridData/masterDetail (đọc/chọn/phân tích): giữ
   Ant Design Table** (MIT, đã tích hợp theme/locale/virtual/
   tree `children`/expandable). Tự define: `GridViewState` v2,
   query contract v2 (filter tree, group, aggregate, distinct,
   export, selection token) ở module `form`, aggregate/export
   tái dùng `recordstore.api`. Filter builder adopt
   `react-querybuilder` đã cài, nhưng format lưu là `FilterNode`
   nội bộ, không lưu format/SQL của thư viện.
3. **Làn B — subform grid nhập liệu:** P0 wiring logic thuần
   `gridEnterprise.ts` vào renderer hiện tại (paste vùng, fill,
   undo/redo, lỗi tại ô, bulk) — không thêm dependency.
   Song song prototype `react-data-grid` pin đúng
   `7.0.0-beta.64` (MIT, DOM React thật, virtual hàng+cột,
   keyboard, copy/paste/fill, frozen, group/summary, ~24–26 kB
   gzip, peer React ^19.2) sau `EditableGridAdapter`, lazy-load,
   fallback renderer hiện tại. Chỉ adopt khi qua cổng prototype
   (editor popup, keyboard, clipboard, 1.000/10.000 dòng, bundle
   đo thật, a11y). Hỏng cổng → dự phòng TanStack Table v9 +
   Virtual (MIT, headless), không nhảy sang AG Grid.
4. **Pivot/tree không adopt thư viện riêng ở đợt này.** Pivot =
   truy vấn server hai chiều group + measures (mở rộng
   `AggregateQuery`) + render crosstab dùng chung họ bảng
   Report; tree = Ant Design Table `children` + endpoint nạp
   con lười. `react-pivottable`/PivotTable.js loại: client-only,
   bảo trì thưa (release 0.11.1 sau nhiều năm), kéo Plotly/jQuery.
5. **Master-detail một giao dịch** là việc backend tự define:
   batch command ở module `form` (idempotency key +
   expectedVersion, lỗi tại ô/hàng) uỷ quyền ghi cho
   `recordstore` trong một transaction; optimistic lock là mặc
   định, row lock/presence là P2 có lease hết hạn.
6. **Export phía server** qua `RecordExcelService` sẵn có theo
   đúng view (cột/lọc/sắp/group), có cap + audit. Không thêm
   ExcelJS (bản stable cuối 2023, bundle browser lớn) hay
   SheetJS npm (kẹt 0.18.5) vào frontend.

## Hệ quả

- Không chi license, không rủi ro low-code; đổi lại tự chịu
  grouping/filter/aggregate contract và a11y grid pattern —
  phần này là lõi schema/permission của sản phẩm, thư viện nào
  cũng không làm thay được.
- Rủi ro beta của react-data-grid bị khóa bằng pin version,
  adapter một thư mục, contract test, fallback; nâng version là
  lát riêng.
- Nếu sau này mua suite (pivot/OLAP thật), điều kiện tiên quyết
  là văn bản hãng xác nhận mô hình low-code + đếm developer/
  deployment/end-user; ứng viên khi đó: RevoGrid Pro Advanced
  hoặc AG Grid Enterprise, không mặc định.
- Mọi endpoint grid mới: field/operator theo allowlist của
  definition, giá trị bind parameter, permission/mask fail-closed
  như query-table hiện tại; distinct/export không được lộ dữ
  liệu ngoài quyền.
