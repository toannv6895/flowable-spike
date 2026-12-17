# Browser evidence — datatable depth (17/12/2026)

Chromium headless (puppeteer-core), backend thật + frontend production
preview, identity seed `olivia`. 13/13 PASS, pageerror 0.

| # | Screenshot | Kiểm |
|---|---|---|
| 01 | `01-work-datatable-group-badge.png` | Work dashboard: group header `completion (1)`, badge, tổng, cột ẩn không hiện, conditional nền dòng |
| 02 | `02-column-config.png` | Mở cấu hình cột, bật cột ẩn Múi giờ |
| 03 | `03-favorite.png` | Lưu favorite view "View SLA" |
| 04 | `04-select-expand.png` | Chọn dòng + mở expandable detail |
| 05 | `05-design-page-editor.png` | Design page editor, canvas tabs/container không tràn ngang |
| 06 | `06-design-datatable-settings.png` | Settings datatable: group/selectable/conditional rules |

Column config reload còn giữ đã kiểm trong script (backend preference).
Stack đã tắt sau test, port 8080/5173 sạch. PNG ở local vì snapshot
push không mang binary.
