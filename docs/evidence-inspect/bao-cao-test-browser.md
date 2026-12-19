# Evidence — Inspect batch 19/12 tối (layout + context panel)

Chromium thật (CDP), backend jar local 18081 + Vite 15173, DB tươi,
seed qua Inspect API (test-run Loan Approval + Loan Case), tắt stack
sau test, port sạch. Script `inspect-check.mjs` tự assert: auto-select,
không `_inspectTestRun`/raw stage id, lưới diagram trái + context
phải cùng hàng, viewport ≥500px, `preserveAspectRatio` meet, zoom
130%, menu node, evaluate true, tab waiting/details/timeline, mobile
overflow 0, nhãn EN. **pageerror 0**.

- `01-inspect-shell.png` — vào Inspect tự chọn Loan Case, chi tiết
  hiện ngay, nhãn VI.
- `02-test-set-expected-actual.png` — tab Kết quả kiểm thử riêng,
  Đạt 2✓, Kỳ vọng/Thực tế.
- `03-diagram-context-variables.png` — diagram căn giữa fit-to-view
  trong viewport cố định + minimap, panel ngữ cảnh phải tab Biến
  (type/scope, sửa/xoá, ô biểu thức); hết lệch trái/trống phải.
- `04-evaluate.png` — evaluate `${customerName == 'An'}` = true
  kèm type Boolean.
- `05-zoom-node-menu.png` — zoom 130%, click node Review mở menu
  nhỏ (breakpoint/kích hoạt).
- `06-waiting-events.png` — tab Việc & sự kiện: dòng chờ thật kèm
  nút Kích hoạt riêng.
- `07-details.png` — tab Chi tiết: definition/người bắt đầu/
  identity links, mã kỹ thuật thu gọn.
- `08-mobile-390.png` — mobile 390 xếp dọc diagram trên, context
  dưới, overflow 0, không cắt.
- `09-locale-en.png` — locale EN toàn bộ nhãn Inspect gồm tab
  Jobs & events/Details.

PNG giữ local (snapshot push không nhận binary như các batch trước).
