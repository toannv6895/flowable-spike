# Browser evidence — Workspace App (17/12/2026)

Chromium headless (puppeteer-core), backend thật + frontend production
preview, identity seed `olivia`. 12/12 PASS, pageerror 0.

| # | Screenshot | Kiểm |
|---|---|---|
| 01 | `01-design-workspace-app-settings.png` | Design drawer Workspace App: seed loan, 3 page mount, lưu toast ✓ |
| 02 | `02-work-menu.png` | Work menu trái: Inbox, Favorites, Loan Application → pages |
| 03 | `03-work-page-dashboard.png` | Runtime page dashboard (KPI/chart/list/datatable), hash `#/loan/dashboard` |
| 04 | `04-favorite-homepage.png` | Favorite + homepage đã đặt, Favorites trong menu |
| 05 | `05-page-no-access.png` | Page giới hạn approvers + user viewers: ẩn menu, URL trực tiếp báo không quyền |

Thêm: reload giữ deep-link PASS; Work mở vào homepage PASS.
Stack đã tắt sau test, port 8080/5173 sạch. PNG ở local (snapshot push
không mang binary).
