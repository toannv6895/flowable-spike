# Browser test model types đợt 1 — 2026-12-18

Chromium thật (puppeteer-core), backend 8080 + frontend preview 5173.
Script: `model-types-check.mjs`. Không dùng cookie demo.

24/24 PASS: Design seed + app list 4 type; tạo mới qua UI + sửa + lưu từng
type (action bot/signal, query template, security matrix sửa
case.view/watcher rồi lưu kiểm chứng qua API, sequence preview
Case-0001 → Loan-0001); Ctrl+K tìm action; Work action menu
Create Loan Case mở form trước, điền + Chạy tạo case thật; page
datatable datasource queryModel hiện dòng loanCase + component
work-action; case detail quick-menu Cancel Case execute; case không
scope form hiện "Chưa gắn form" (fix batch song song, push kèm);
mobile 390 overflow 0; pageerror 0.

Screenshot: 01 action editor, 02 query editor, 03 security matrix,
04 sequence editor, 05 work action form, 06 query datatable +
work-action, 07 case detail, 07b no-form, 08 mobile 390.
(PNG giữ local, không push qua snapshot UTF-8.)
