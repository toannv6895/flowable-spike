# Styling + variant button — status (2026-12-17)

## Done

- **Variant/size button**: schema `variant`
  (primary|default|danger|dashed|link|text) + `size`
  (small|middle|large) cho 6 button type + nút mở modal; editor tab
  "Hiển thị" chọn variant/size; runtime áp antd `type`/`danger`/`size`
  thật; canvas mock render đúng variant/size (mặc định trắng như
  runtime, hết xanh giả `.mock-button` hard-code). Seed dashboard nút
  "Tạo case khoản vay" để `primary` nên canvas/preview/Work cùng xanh.
- **Styling an toàn**: schema `style?: {background, borderColor,
  textColor, borderWidth (0-8), borderRadius (0-32), align
  (left|center|right), styleClass}` áp cho button/modal trigger, panel,
  tabs, accordion, wizard, subform, heading, label, textDisplay, alert,
  badge, datatable, kpi, chart, scopeDetail, list — cả runtime lẫn
  canvas builder. Màu chỉ hex `#rgb/#rrggbb/#rrggbbaa`; backend
  validator Form + Page (`ComponentStyling` dùng chung) chặn màu lạ,
  field style lạ, variant/size sai hoặc đặt trên component không phải
  button/modal. Renderer sanitize lần nữa, giá trị lạ bị bỏ qua.
  Không CSS/HTML style tùy ý từ definition.
- **Style class định sẵn** (CSS thật `.flw-style-*` trong `styles.css`):
  `card-shadow`, `muted`, `highlight`, `compact`, `bordered`, `rounded`.
  Editor chọn từ select; outcome `styleClass` cũng chỉ chọn danh sách
  này (trước là text tự do không CSS đi kèm — definition cũ chứa class
  lạ vẫn chạy, deploy lại sẽ bị validator chặn cho tới khi đổi sang
  class định sẵn).
- **Editor**: tab "Hiển thị" ít chữ — variant/size, color picker
  nền/viền/chữ (+ xóa từng màu), căn, viền px, bo góc, style class,
  nút xóa style. Chỉ hiện nội dung cho component hỗ trợ style.
- **Theme Workspace App áp thật ở Work**: theme định sẵn
  `default|light|dark|green|purple|orange` (giá trị cũ
  default/light/dark giữ nguyên, lạ -> default ở frontend, backend
  chặn theme lạ khi lưu config). Runtime Work áp biến màu
  accent/menu/header/active theo app đang mở; Design drawer chọn theme
  kèm ô màu preview.
- Tương thích ngược: definition cũ không variant/style chạy nguyên
  (nút trắng mặc định); app package giữ field mới vì definition là
  JSON nguyên vẹn.

## Kiểm chứng

- Frontend: vitest 275/275 (thêm `styling.test.ts` 5 + theme logic 1),
  `tsc --noEmit` sạch, `npm run build` OK.
- Backend: `StylingValidatorTest` 3/3 + `FormOutcomeEditorTest` 3/3
  (mvn offline targeted; chưa chạy lại full suite trong batch này).
- Browser Chromium thật (`docs/evidence-styling/styling-check.mjs`,
  backend + frontend preview): 13/13 PASS, pageerror 0 — canvas nút
  primary xanh khớp preview/Work runtime, danger đỏ, dashed + màu
  nền/viền tùy chỉnh, editor đổi variant mock đổi theo, theme green áp
  menu/header Work, canvas không tràn (scrollWidth = clientWidth).
  Screenshot `01..04*.png` cùng thư mục (PNG local, snapshot không
  mang binary). Stack đã tắt, port 8080/5173 sạch.

## Partial / not done

- Validation regex/custom, event/action cấu hình (confirm, permission
  groups, response mapping, onChange, computed), custom.css tùy ý:
  not done (ngoài scope batch này).
- Style chưa áp cho input thường (text/select/...), link, chart nội
  bộ (chỉ khung), cột datatable (đã có conditional formatting riêng).
- Theme chưa đổi màu antd primary của component bên trong page, chỉ
  menu/header/accent của Workspace App shell.
- Chưa có publish riêng cho config/theme (sửa là sống ngay, như trước).

Validation/event batch tiếp nối 17/12/2026:
`docs/archive/validation-event-status.md`.
