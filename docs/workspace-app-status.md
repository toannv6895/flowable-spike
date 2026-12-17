# Workspace App — trạng thái

Ngày: 17/12/2026. Branch `dev`. Page mounting vào Work: Design app cấu
hình thành Workspace App (tương đương FlowApp của Flowable Enterprise
trong tài liệu parity đối chiếu; tên sản phẩm là **Workspace App**).
Đây chỉ là mounting — không phải parity toàn phần Page Builder (palette
60 component dùng chung Form engine, container/action/subform, bind
`$temp` vẫn chưa có; xem báo cáo so sánh Page Builder 17/12).

## Done

- **Backend module `workspaceapp`** (domain/api/application/
  infrastructure, string vào constants):
  - Config theo Design app, unique tenant+app và tenant+urlSegment:
    `enabled, urlSegment, icon, theme, order, usersAccess,
    groupsAccess, pages[] {pageKey, urlSegment, label {vi,en}, order,
    accessPermissions}`. Validate: url grammar
    `[a-z0-9][a-z0-9-]{0,63}`, url app trùng trong tenant → 409, url
    page trùng trong app → 409, page mount trùng → 400, pageKey phải
    tồn tại là page model hoặc page definition trong tenant → 400.
    `GET/PUT /api/design/apps/{appKey}/workspace-app` (quyền
    read/write như Design; app không có config đọc ra disabled).
  - Runtime `GET /api/workspace-apps`: chỉ app enabled user thấy được
    (access rỗng = mọi user trong tenant [observed-demo]; có list thì
    user được nêu tên hoặc chung group), page lọc theo
    `accessPermissions`, app không còn page thấy được thì ẩn; kèm
    favorites + homepage của user. Sort theo order.
  - `GET /api/workspace-apps/{appUrl}/pages/{pageUrl}`: definition
    bản deploy mới nhất; url lạ/disabled/khác tenant → 404, biết url
    nhưng không quyền → 403 (app và page hai lớp [observed-demo];
    hành vi chặn URL là own-decision vì demo access đều rỗng).
  - Page data/export (`GET /api/pages/{key}/data[/export.csv]`): thêm
    đường runtime — user xem được page qua Workspace App thì không
    cần `access-forms`; không quyền page vẫn 403. Endpoint definition
    phía Design giữ nguyên `access-forms`.
  - Favorite theo user + homepage theo user
    (`POST .../pages/{pageUrl}/favorite`, `PUT|DELETE
    /api/workspace-apps/homepage`); favorite/homepage chỉ đặt được
    trên page user thấy được; favorite mất quyền bị ẩn khỏi list.
  - Seed idempotent: app `loanApp` → Workspace App `loan` (icon
    appstore, order 10) mount `operationsDashboard` (`dashboard`, 10),
    `slaDefinitionsPage` (`sla`, 20), `loanCasePage` (`loan-case`,
    30), access rỗng. Seed thêm 2 page model operationsDashboard/
    loanCasePage vào Design registry. Không ghi đè config đã có.
  - App package: snapshot config vào manifest khi deploy, rollback
    khôi phục config của package đích (package cũ không có snapshot
    thì gỡ mounting); status view hiện `workspaceApp`.
- **Design UI**: nút icon Workspace App cạnh app package + Overview,
  drawer cấu hình (switch on/off, URL/icon/theme/order, users/groups,
  danh sách page mount: thêm từ page model, sửa url/label vi-en/
  order/groups, lên/xuống, gỡ, lưu). Ít chữ, icon + tooltip.
- **Work UI**: menu trái Inbox + Favorites + Workspace App cấp 1 →
  page sub-menu theo order, bấm app mở page đầu; hash route
  `#/<appUrl>/<pageUrl>` deep-link + reload giữ page, mở thẳng vào
  Work; render page runtime thật (blocks + data API), combobox vi/en
  áp cho page; nút favorite + set/clear homepage; Work mở vào
  homepage nếu đã set và còn thấy được; page không quyền không hiện
  menu, mở URL trực tiếp báo gọn 403/404 + nút về Inbox.

## Partial / not done

- Theme đã áp thật ở Work runtime (17/12, xem `styling-status.md`):
  default/light/dark/green/purple/orange, accent/menu/header theo app.
  Icon là bộ icon cố định, chưa upload icon.
- Chưa có publish riêng: sửa config là sống ngay (Enterprise publish
  qua app deployment [docs]); app package snapshot/rollback là bước
  gần nhất hiện có.
- Favorite/homepage chưa có trang quản lý riêng ngoài menu + nút trên
  page. Chưa kéo-thả sắp xếp page trong Design (lên/xuống + order).
- Page runtime đã hợp nhất với Form engine (17/12, xem
  `page-form-unify-status.md`): palette page 60 component, container/
  action/subform, bind `$temp`/`$currentUser`/`$route`. Detail/scope
  nối một phần (`scopeDetail` + scopeId), datatable depth còn partial.
- Engage/mobile page: chưa quan sát được trên demo (tenant chỉ Work),
  không tuyên bố parity.

## Kiểm chứng

- Backend `WorkspaceAppHttpTest` 6 test: seed, validate/409/400,
  permission app/page/user, tenant 404, disabled, page data không
  `access-forms`, favorite/homepage theo user, app package
  snapshot/rollback config.
- Frontend `workspaceapp/logic.test.ts` 6 test: hash route, sort
  menu, label locale, homepage visibility, slug.
- Full suite 17/12: `mvn test` 374 run / 0 fail / 6 skipped
  (WorkspaceAppHttpTest 6/6), vitest 256/256 (24 file, logic
  Workspace App 6/6), `tsc --noEmit` sạch, `npm run build` OK.
- Browser thật (Chromium headless, backend + frontend preview,
  identity seed): 12/12 PASS, pageerror 0 — Design drawer + lưu,
  Work menu, runtime dashboard, favorite/homepage, reload deep-link,
  Work mở homepage, chặn quyền 403 + ẩn menu. Screenshot đánh số
  `docs/evidence-workspace-app/01..05*.png` + `bao-cao-test-browser.md`
  (PNG ở local vì snapshot push không mang binary). Stack đã tắt,
  port 8080/5173 sạch sau test.
- Lưu ý chạy backend trong sandbox: `mvn package`/`spring-boot:run`
  thiếu plugin trong cache offline và Maven Central qua proxy lỗi
  trustAnchors, nên backend evidence chạy bằng `java -cp
  target/classes:<jars ~/.m2>`; trên máy Olivia dùng
  `mvn spring-boot:run` bình thường.
