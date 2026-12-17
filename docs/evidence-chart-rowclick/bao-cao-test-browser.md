# Evidence chart instance-report + click dòng mở detail (2026-12-17)

Backend 8080 + frontend preview 5173, Chromium thật, tạo 2 case mẫu
qua API trước khi chạy `chart-rowclick-check.mjs`.

- Browser: 9/9 PASS, pageerror 0.
  - Dashboard chart "Case theo định nghĩa" hiện loanCaseSample (2),
    chart "Task theo ngày tạo" hiện bucket ngày hiện tại (2) —
    số liệu aggregate server-side trên instance thật.
  - Tab Task: click dòng "Review loan case" mở Drawer detail task
    (assignee/status/definitionKey + biến amount/loanType/applicant).
  - Page Demo validation: click dòng bảng case mở Drawer detail case.
- Canvas overflow matrix (script có sẵn): PASS, pageerror 0,
  dashboard 15 item không tràn ở Fit/100%/900px.
- Screenshot: 01-dashboard-chart.png, 02-row-click-detail.png,
  03-case-row-detail.png (PNG ở local, snapshot push không mang binary).
