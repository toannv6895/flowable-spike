# Evidence — Inspect (frontend) 2026-12-19

Chromium thật (CDP), backend jar local 18081 + Vite 15173, tắt
stack sau test. Seed: dữ liệu seed sẵn (Loan Case/Loan Approval/
Customer Case/Customer Onboarding, test set Loan Decision Test);
test-run case tạo qua UI rồi xoá qua Inspect API cleanup.

Kết quả: **7/7 check PASS, pageerror 0**, mobile 390 overflow 0.

- `01-inspect-shell.png` — chứng minh: tab Inspect riêng, list
  Instance + Test run (4 model) + Test set, ít chữ, không UUID.
- `02-test-set-expected-actual.png` — chứng minh: chạy test set
  thật, passed 2✓ 0✗, bảng Kỳ vọng/Thực tế (APPROVE,
  MANUAL_REVIEW).
- `03-case-detail-diagram-tree-variables.png` — chứng minh: test
  run Loan Case từ Design model, diagram highlight stage/activity
  current (Review, Additional checks), execution tree, biến,
  action pause/resume/step job/timer/signal/message/trigger.
- `04-timeline.png` — chứng minh: timeline sự kiện plan item +
  audit Inspect.
- `05-breakpoint-hit.png` — chứng minh: click node current tạo
  breakpoint (chấm đỏ) và hit.
- `06-mobile-390.png` — chứng minh: mobile 390 không tràn ngang.

PNG giữ local, snapshot push không nhận binary như các batch trước.
