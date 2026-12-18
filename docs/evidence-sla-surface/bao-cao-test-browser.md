# Evidence — SLA bề mặt 2026-12-18

Script: `sla-surface-check.mjs` (seed qua API thật + Chromium thật,
backend jar local 8080 + Vite 5173, tắt stack sau test, port sạch).

Seed: holiday calendar `vn-holidays` (CSV import) + sample process
(`applicant=SlaSeed`, task mang `sla:reference loanApplicationSLA`) +
sample case. Definition evidence tạo/sửa/deploy qua UI rồi DELETE;
process/case terminate qua Hub API; holiday calendar DELETE.

Kết quả: **ALL PASS (58 check), pageerror 0**, mobile 390 overflow 0.
(Các lần chạy trước FAIL do selector script — click ancestor ở Design
Home, antd Select cần click chuột thật, antd 6 đổi class selection —
đã sửa script, không sửa code sản phẩm.)

- API: task indicator `status=atRisk`, `definitionKey=loanApplicationSLA`,
  `minutesRemaining=239` (due 4h); preview xác định Mon 2026-12-21
  08:00 ICT, calendar `standard`, reaction 1h → 09:00 ICT, completion
  8h → 16:00 ICT, `problems=[]`.
- Design SLA editor: đủ 6 tab Definition/Initialization/Assignment/
  Escalation/Completion/Suspension + JSON phụ. **Provenance:** 5 tab
  đầu khớp observed demo bundle/docs; tab Suspension là
  PRD/own-decision (demo chỉ render 5 tab, Suspension là i18n tồn dư —
  không tuyên bố demo parity cho tab này).
- Sửa definition qua UI: key riêng `slaSurfaceEvidence<suffix>`,
  completion due 4h → 8h, calendar preset `standard` → `extended`;
  Preview hiện Reaction/Completion due + `working_week/extended`;
  JSON tab phản ánh đúng 3 thay đổi; Validate "Hợp lệ."; Deploy
  "Đã deploy … v1." và API xác nhận `completionDueDateValue=8`,
  `businessCalendarValue=extended`.
- Work Tasks: chip `SLA 3h 59m` (atRisk) trên list card + khối SLA
  trong detail (`loanApplicationSLA v1`, Completion due, timezone).
  Indicator là docs/own-decision (demo chưa quan sát inbox).
- Filter/sort SLA: filter `atRisk` giữ task, `breached` rỗng list,
  `all` khôi phục; sort `SLA due` giữ chip đầu list. Filter áp cả
  Work items (case/process seed không có SLA scope-level:
  `atRisk`=0 item, `none`≥1 item).
- BPMN editor: chọn user task "Review application" → SLA picker hiện
  `loanApplicationSLA · Loan Application SLA`.
- Mobile 390 (Work Tasks): không tràn ngang trang (overflow 0).
- Dọn seed: DELETE definition evidence + holiday calendar 204,
  terminate process/case qua Hub API 200.

Screenshot: `01-sla-editor-definition-preview.png`,
`02-sla-editor-escalation.png`, `03-sla-editor-suspension.png`,
`04-sla-editor-json.png`, `05-work-task-sla-chip-detail.png`,
`06-work-sla-filter-sort.png`, `07-bpmn-sla-picker.png`,
`08-mobile-390.png` (PNG giữ local, snapshot push không nhận binary
như các batch trước).
