# Evidence — UI P0 đợt A/B/C 2026-12-18

Script: `ui-p0-check.mjs` (Chromium thật puppeteer-core, backend jar
local 8080 heap 384m + Vite 5173, tắt stack sau test, port 8080/5173
sạch). Không cookie demo, không push. Jar chạy test là bản copy ở
`/tmp` patch classes `work/` đã compile sẵn (Maven Central bị chặn
TLS trong sandbox nên không rebuild jar được; frontend chạy Vite dev
trên source hiện tại).

Kết quả lượt cuối: **ALL PASS 104/104 check, pageerror 0**
(editor 59, sla 13, work 20, mobile 6, seed 5, pageerror 1).
Vitest full tuần tự sau sửa cuối: **440/440 (45 file)**.

## Editor shell (13 type)

Mở thật qua UI: BPMN, CMMN, DMN, Form, Page, Document, Template,
Action, Query, Security, Sequence, SLA, Service (Document/Template
seed tiền tố `uiP0<suffix>` qua API vì seed không có). Mỗi editor:

- Tên model đúng một lần ở shell header (+ tab), key hiện cạnh tên,
  đúng **một badge `v1`** (version definition; save template lên v2
  toast `Save v2`).
- Không banner thường trực (`.ant-alert`/`[class*=banner]` visible = 0).
- Toast save hiện rồi tự tắt (còn 0 sau 7s).
- Toolbar theo loại: BPMN/CMMN/DMN có Lưu/Lưu definition + Validate +
  Deploy + Lock (`Lock: olivia · hết hạn …`); Form/Page có Preview
  (eye) + Form Settings (gear) + Validate + Deploy, palette 129 nút
  element type, không tràn ngang; SLA có Preview/Validate/Deploy;
  Document/Template/Action/Query/Security/Sequence có Save/Lưu;
  Service có "Sửa (deploy version mới)".
- Screenshot: `01-editor-bpmn.png`, `02-editor-form.png`,
  `03-editor-template.png`, `04-editor-action.png`, `05-editor-sla.png`.

## SLA

- Mở là tab **Editor** đầu tiên và active; 4 tab
  Editor/Dashboard/Instances/Holidays (`06-sla-editor.png`).
- Holidays: calendar test riêng `ui-p0-holidays-<suffix>` nạp 1 ngày,
  toggle "Hằng năm" không giãn row (48px → 48px), thêm ngày + sửa tên
  + Lưu → API xác nhận version 2 có ngày mới; xoá ngày + Lưu → API
  version 3 không còn ngày đó (`07-sla-holidays.png`,
  `08-sla-holidays-saved.png`).
- Instances: 5 instance, UUID không xuất hiện ở phần nhìn thấy, chỉ
  trong `details.sla-tech` đóng (`09-sla-instances.png`).

## Work

- Create New list definition thật từ `GET /api/work/definitions`
  (Customer Onboarding, Loan approval + badge Form, Loan case,
  Loan Event Case/Process, Loan Notifier) + Workspace App page;
  không nhãn sample/mẫu; search "Loan case" lọc đúng 1 item
  (`10-work-create-new.png`).
- Tạo case thật "Loan case" → detail mở ngay, meta gọn
  (Case · olivia · Đang chạy), không nút Abandon/Cancel đứng riêng;
  More Actions có `Abandon case…` (`11-work-case-detail.png`).
- Process "Loan approval" mở start form thật trong modal (10 input),
  điền Người vay/Số tiền/Loại khoản vay/xác nhận, submit "Phê duyệt"
  → modal đóng, process detail mở (`12-work-start-form-modal.png`,
  `13-work-process-detail.png`).
- Task "Review loan application": tab Form đầu + active, form thật
  render (10 input, outcome Phê duyệt/Từ chối), submit → task
  complete, auto-select task tiếp ("Review loan case"), không toast
  lỗi (`14-work-task-form-tab.png`, `15-work-after-task-submit.png`).

## Mobile 390

Work detail, Create New modal, editor header, SLA: `scrollWidth -
clientWidth = 0` cả 4 (`16`–`19-mobile-*.png`).

## Bug phát hiện và đã sửa trong đợt

Sau submit tab Form complete task, auto-select chạy trên list cũ
(refresh chưa về) chọn lại task vừa xong → 2 toast lỗi
"Task … not found". Sửa: `WorkPanel.handleSubmit` loại task vừa
complete khỏi `tasks`/`extraTask` ngay trước refresh;
`TaskDetailPanel` load không toast khi 404 (task đã xong ở nơi khác,
detail sắp tự chuyển). Verify lại: check mới "không toast lỗi sau
submit task" PASS, toàn bộ 104/104 PASS, vitest 440/440.

Các FAIL ở lượt chạy đầu đều là lỗi script (điền form sai field,
reload SLA nhầm nút, selector tabpane antd 6, chọn nhầm task),
không phải bug sản phẩm; đã sửa script.

## Seed / residue

Seed tiền tố `uiP0<suffix>` / `ui-p0-holidays-<suffix>`: holiday
calendar DELETE 204, document/template definition DELETE 204, seed
process terminate qua Hub 200. Residue: design registry model
`uiP0<suffix>Document/Template` không có DELETE API (405) và
case/process tạo qua UI Create New (instance thật) — tất cả nằm
trong H2 in-memory của stack test, mất khi tắt stack. Không đụng
dữ liệu ngoài stack local này.

## Partial còn lại

- Locale (P0 trong báo cáo so sánh) chưa làm theo phạm vi đợt này.
- Toolbar eye/gear/lock chỉ có ở loại editor tương ứng (Form/Page
  eye+gear; BPMN/CMMN/DMN lock); editor phụ chỉ Save/Lưu — đúng
  hiện trạng thiết kế, không phải regression.
- Chưa verify: create model qua UI cho từng type (chỉ seed API
  Document/Template), Abandon thực thi thật (chỉ kiểm vị trí menu),
  overflow từng element type trong builder (chỉ đo trang + palette).
