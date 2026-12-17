# Browser evidence — styling + variant button (17/12/2026)

Script `styling-check.mjs` (Chromium thật, backend 8080 + frontend
preview 5173): seed `stylingDemoPage` qua API, đặt theme loanApp =
green rồi khôi phục, đo computed style + overflow DOM.

Kết quả 13/13 PASS, pageerror 0:

- Canvas Design nút "Tạo case khoản vay" mock primary nền
  `rgb(22,119,255)` khớp preview runtime và Work runtime (trước đây
  canvas xanh giả, runtime trắng).
- Mock danger đỏ `rgb(255,77,79)`, dashed + nền tùy chỉnh
  `rgb(246,255,237)`; heading/panel/alert style hiện cả canvas lẫn
  preview phía dưới.
- Editor tab Hiển thị: variant đọc đúng primary, đổi sang danger thì
  mock đổi class/màu ngay.
- Work theme green: `data-wa-theme=green`, accent `#389e0d` áp
  menu/header; nút primary vẫn xanh antd.
- Canvas không tràn: dashboard + styling demo scrollWidth =
  clientWidth = 662, 0 item vượt canvas.

Screenshot: `01-design-dashboard-primary.png`,
`02-design-styling-canvas.png`, `03-design-style-tab.png`,
`04-work-theme-green.png` (PNG local, snapshot push không mang binary).
Stack đã tắt, port 8080/5173 sạch.
