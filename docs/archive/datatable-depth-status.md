# Datatable depth — trạng thái

Ngày: 17/12/2026. Branch `dev` (sau hợp nhất Page/Form `82eb170`).
Áp cho datatable dùng chung Form+Page; giữ nguyên binding
`$temp`/parameters, pagination/sort/multi-sort, export CSV, polling.

## Done

- **Column configuration runtime** [observed-demo: configurable-columns]:
  nút icon cấu hình cột, bật/tắt cột kể cả cột `hidden` khai sẵn, lên/xuống
  đổi thứ tự, reset mặc định; lưu backend theo user + tenant + scope
  (page/form key) + component (`/api/table-preferences/{scope}/{component}`,
  bảng `table_preference`), reload còn giữ.
- **Favorite view theo user**: lưu cột + sort + keyword + column filters
  thành view có tên, áp lại/xoá (tối đa 20, cùng persistence trên).
- **Cell definition**: text/badge (map giá trị→màu)/link/userId (tên từ
  directory, fallback id)/localDate (format cấu hình)/number/currency/
  boolean/custom template an toàn `{{ $item.field }}` render text thuần,
  không eval/HTML. Editor cấu hình cell type/format/mapping/template,
  align, width, hidden, filterable, sortable trong settings cột.
- **Conditional formatting**: rule field/operator
  (eq/neq/contains/gt/lt/empty/notEmpty)/value, áp cột hoặc cả dòng
  (color/background/badgeColor), editor thêm/sửa/xoá, backend validate
  operator + style charset.
- **Group-by**: `groupBy` + `groupLabels`; server trả `groups`
  [{value,count}] đếm trên toàn bộ rows đã lọc và stable-sort theo nhóm,
  client render header nhóm + đếm trong trang hiện tại [own: header theo
  trang, count là tổng server].
- **Expandable row**: `expandableFields` panel chi tiết +
  `expandableWhen` (`field=value` hoặc `field` có giá trị).
- **Selectable**: single/multiple, output selection vào
  `selectionVariable` (biến form / `$temp` trên page), `showTotal`
  hiển thị tổng số dòng.
- **Runtime polish**: no-data message cấu hình, refresh button,
  pageSize/pageSizeOptions, infinite-scroll tùy chọn (tải thêm),
  width/min/max/alignment, column filter từng cột (`f_<field>` contains
  phía server, bổ sung keyword; export CSV cũng áp column filter).
- **Editor**: section datatable trong tab Datasource (group/select/
  expandable/no-data/page size/total/infinite/refresh/rules) + cột mở
  rộng; schema tương thích ngược, datatable cũ chạy nguyên.
- **Canvas Design**: giảm tràn/clip ngang khi component rộng
  (tabs/container) — đính chính 17/12 tối: claim "không tràn" lúc đó chưa
  đúng, tabs/subform vẫn bị đẩy ra rìa phải; root cause + fix thật +
  ma trận kiểm chứng ở `docs/evidence-canvas-overflow/`.
- **Seed dashboard**: slaTable có cột ẩn mặc định (timezone/calendar),
  badge conditional + rule nền dòng, group-by slaType, expandable,
  selectable multiple → `selectedSla`, column filter, total/refresh.
  Lưu ý seed chỉ áp khi chưa có definition (DB cũ giữ bản cũ).
- Sửa bug normalize strip field cột mới (hidden/filterable/cellType mở
  rộng…) khiến column config không thấy cột ẩn.

## Partial / not done

- Inline edit / CRUD trong bảng (data object table Enterprise có
  create/edit/delete form) — ngoài scope batch này, **not done**.
- Cell stencil lồng đầy đủ kiểu Enterprise (panel bọc cell, custom HTML
  badge): mới có custom template text + badge mapping, không HTML thô
  [own: an toàn hơn, kém linh hoạt hơn].
- Group header chỉ trong trang hiện tại (count tổng từ server); nhóm
  vắt qua trang sẽ lặp header ở trang sau.
- Favorite chưa lưu pageSize/group state; column filter là text
  contains, chưa select theo giá trị distinct.
- Chart ngữ nghĩa báo cáo instance, scopeDetail click dòng → detail,
  theme Workspace App: vẫn partial như trước.

## Kiểm chứng

- Backend `DatatableDepthTest` 3/3 (preference per-user/tenant + invalid,
  group metadata + column filter, validator cell/rule/group/selectable).
  Full mvn: **380 run / 0 fail / 6 skipped** (lượt full đầu SamlIdentityTest
  lỗi `keytool` không có trong PATH của shell chạy test, chạy lại đúng
  PATH: 17/17 PASS).
- Frontend `datatable.test.ts` 5/5; full vitest **266/266**,
  `tsc --noEmit` sạch, `npm run build` OK.
- Browser Chromium thật (backend + frontend preview, identity olivia):
  **13/13 PASS, pageerror 0** — group header/badge/total, cột ẩn,
  column config bật cột + reload còn giữ, favorite lưu, selectable,
  expandable, Design editor mở + canvas không tràn ngang + settings
  datatable. Screenshot `docs/evidence-datatable-depth/01..06*.png` +
  `bao-cao-test-browser.md` (PNG local, snapshot không mang binary).
  Stack đã tắt, port 8080/5173 sạch.
