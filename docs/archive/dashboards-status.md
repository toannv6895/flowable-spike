# Dashboards tùy biến — trạng thái 2026-12-18

## Demo Enterprise observed (cookie __2, Olivia cho phép ghi/test)
- `GET /work/platform-api/dashboards` → 200 `[]` (tenant demo chưa có dashboard).
- `POST /work/platform-api/dashboards` → 403: user demo không có quyền tạo,
  nên không tạo/dọn được dashboard test trên demo; không sửa dữ liệu mẫu.
- `GET /work/platform-api/reports` → 6 report: case-instance-count,
  case-instances, heat-map, human-tasks, process-instance-count,
  process-instances (category work). Đây là thư viện Reports, batch riêng.
- Bundle Work có nhãn dashboard/component: table dashboard component,
  pie/bar chart visual elements, switch/delete dashboard [observed-bundle].
  Không thấy favorites endpoint (`/favorites` 404).

## Local đã làm
- Module `dashboard`: entity theo tenant+owner, Flyway V2, API
  `/api/dashboards` CRUD + duplicate + widget data.
- Widget KPI/chart/datatable/list, nguồn cases/processes/tasks/slaDefinitions,
  group-by (labelField), filter trường=giá trị, span 3–12 lưới 12 cột,
  favorite dashboard + widget, chia sẻ theo group (xem; chỉ owner sửa/xoá),
  tenant khác/không được chia sẻ → 404, non-owner sửa → 403.
- Widget data tái dùng PageDataService (aggregate server-side, keyword,
  multi-sort, column filter) — lọc/sort/chọn cột ở datatable widget,
  refresh từng widget/toàn dashboard.
- UI trong Work (DashboardsPanel), dashboard mặc định Workspace App giữ nguyên.
- Provenance: dashboard/component là [observed-demo/bundle]; schema widget,
  favorites, chia sẻ group là [own] mở rộng.

## Kiểm chứng
- Backend DashboardApiTest 1/1; vitest 327/327; build OK.
- Browser Chromium 6/6 PASS, pageerror 0, mobile 390 overflow 0.
  Evidence: docs/evidence-dashboards/ (PNG local, snapshot không mang binary).

## Partial
- Kéo-thả/resize trực tiếp chưa có (span chọn trong drawer, thứ tự theo thêm).
- Favorites chưa hiện ở Design Home (mới ★ trong Work + sort đầu danh sách).
- Chia sẻ group chỉ xem, chưa có quyền sửa chung; chưa mount dashboard vào
  Workspace App menu riêng.
- Chưa redeploy AWS.
