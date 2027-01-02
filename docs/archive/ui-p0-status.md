# UI P0 status — 2026-12-18 (đợt A/B/C, local chưa push)

Phạm vi: banner→toast + gộp header editor + teal (A); SLA 4 tab,
Editor đầu, instances ẩn UUID, holidays picker lưu thật (B); Work
Create New definition thật, start form trong modal, tab Form task
thật, meta gọn, Abandon chỉ trong More Actions (C). Locale chưa làm.

Evidence: `docs/evidence-ui-p0/` — script `ui-p0-check.mjs`,
`bao-cao-test-browser.md`, 19 screenshot PNG. Chromium thật,
**ALL PASS 104/104, pageerror 0**, mobile 390 overflow 0,
vitest full 440/440 sau sửa cuối. Stack test đã tắt, port
8080/5173 sạch. Không push, không cookie demo.

Bug sửa trong đợt verify: sau submit tab Form complete task,
auto-select chọn lại task vừa xong trên list cũ → toast lỗi
"Task … not found" ×2. Đã loại task khỏi list state ngay khi
submit (`WorkPanel`) + không toast 404 ở `TaskDetailPanel` load;
verify lại PASS.

Partial: locale; Abandon mới kiểm vị trí menu chưa thực thi;
create model qua UI từng type chưa verify (Document/Template seed
API); eye/gear/lock theo loại editor (Form/Page eye+gear,
BPMN/CMMN/DMN lock, editor phụ chỉ Save/Lưu).
