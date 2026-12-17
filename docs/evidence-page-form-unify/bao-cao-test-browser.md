# Browser evidence — hợp nhất Page/Form (17/12/2026)

Chromium headless (puppeteer-core), backend thật + frontend production
preview, identity seed `olivia`. 12/12 PASS, pageerror 0.

| # | Screenshot | Kiểm |
|---|---|---|
| 01 | `01-work-dashboard-unified.png` | Work `#/loan/dashboard`: heading `{{$currentUser.id}}` resolve, filter radio/text, KPI, subform, tabs, datatable |
| 02 | `02-work-filter-bound.png` | Đổi filter radio `slaType=completion`, datatable reload giữ dòng SLA |
| 03 | `03-work-keyword-filter.png` | Gõ keyword `$temp` không khớp, datatable rỗng |
| 04 | `04-work-create-case.png` | Bấm "Tạo case khoản vay" trên page, tạo case thành công |
| 05 | `05-design-page-editor.png` | Design mở page model bằng FormBuilder, palette page (có Bảng dữ liệu/KPI, không User event) |
| 06 | `06-design-add-container.png` | Thêm container Panel từ palette vào page |

Stack đã tắt sau test, port 8080/5173 sạch. PNG ở local vì snapshot
push không mang binary.
