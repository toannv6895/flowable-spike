# Validation + Event/Action — trạng thái (17/12/2026)

Batch sau styling (`dev` `24beeec`). Parity nhãn: Enterprise có
custom-validations/default-value/events trong commonAttributes
[observed-demo]; thiết kế chi tiết dưới đây là own-decision.

## Done

- **Validation schema** `validations[]`: pattern (regex full-match như
  HTML pattern), min/max, minLength/maxLength, email, url,
  custom (cây điều kiện hoặc chuỗi biểu thức đọc `value`), message
  vi/en tùy chỉnh. Editor tab Validation thêm/sửa/xoá rule.
- **Backend deploy validator** (Form+Page): regex biên dịch được,
  ≤200 ký tự, chặn nested quantifier kiểu `(a+)+`/`(.*)*` (ReDoS cơ
  bản), rule hợp lệ theo type, cross-check min≤max.
- **Runtime client**: validate blur/change, message đúng locale,
  validationPanel hiện lỗi, wizard từng bước áp rule mới. Trên Page,
  action gọi API (service/event/createInstance/userEvent) bị chặn khi
  field invalid — validate chạy trước cả confirm dialog, hiện lỗi +
  scroll/focus field đầu, không gọi API.
- **Server submit**: áp lại toàn bộ rule (pattern input >10000 ký tự
  bị chặn không chạy regex), message tùy chỉnh, `ignoreValidation`
  bỏ qua như cũ.
- **Default value biểu thức** `defaultValue` (literal hoặc `{{expr}}`,
  đơn lẻ giữ kiểu), chỉ điền khi chưa có giá trị task/initialData.
- **Computed field** `computed`: biểu thức an toàn tự cập nhật,
  read-only runtime; server tính lại và ghi đè giá trị client khi
  submit, lỗi tính → 422 `computedFailed` (outcome ignoreValidation
  thì bỏ biến).
- **Biểu thức an toàn** dùng chung frontend/backend, không eval:
  số/chuỗi/so sánh/logic/ternary, biến/`$temp`/`$currentUser`/`$route`,
  hàm len/upper/lower/coalesce/round/abs/min/max; chặn
  constructor/__proto__/gán/hàm lạ, giới hạn độ dài/độ sâu.
- **Confirm dialog** title/message vi/en có resolve `{{biến}}`.
- **Permission groups** cho button: ẩn nút phía client; server kiểm
  lại qua `componentRef` trên create-instance/user-event/event
  publish+send/service-registry (403 `componentPermissionDenied`,
  ref sai 400, không tìm thấy definition/component fail-closed 403).
- **Response mapping** kết quả service/event/createInstance ghi vào
  biến/$temp theo đường dẫn an toàn (`data.items[0].name`).
- **Chuỗi actions[]** tuần tự assign/script/service/event/
  createInstance/navigation, dừng khi lỗi; script gán biểu thức đọc
  biến khác; tương thích ngược button một action cũ; navigationUrl
  có ô editor.
- **onChange** cho input: assign/reload datasource component đích/
  service/event, guard độ sâu 5 + chống tự đệ quy.
- **Seed** page `validationEventDemoPage` mount Workspace App `loan`
  url `validation-event` (mount chỉ khi config seed chưa tồn tại;
  page seed-if-absent nên DB cũ cũng có page, cần mount tay nếu
  config cũ). Demo: regex `^LN-[0-9]{4}$`, email, min/max, custom
  bội số 3, default phí 1%, computed tổng, onChange assign+reload,
  button confirm+permission `approvers`+responseMapping.

## Kiểm chứng

- Backend targeted: ValidationEventBackendTest 10/10; tổng targeted
  liên quan 100/100 (styling/outcome/form parity/page/workspace-app/
  event/form http/scope). Full `mvn test` chưa chạy lại (RAM căng,
  chat infra song song).
- Frontend vitest **312/312** (37 test mới expression/validation/
  actions), tsc sạch, build OK.
- Browser Chromium thật **24/24 PASS, pageerror 0**
  (`docs/evidence-validation-event/`): regex sai hiện message vi +
  action bị chặn không confirm, computed 10.000.000+100.000 →
  đổi principal tổng cập nhật, custom kỳ hạn, onChange label,
  confirm hủy/chạy, response mapping hiện case id, Design canvas
  không tràn. Stack đã tắt, port sạch.

## Partial / not done

- Không có `componentRef` thì server không enforce permission
  (tương thích ngược; client bỏ ref là bypass — enforce cứng cần
  quyết định riêng). System identity không header bypass như
  `access-forms`.
- Singular `action` cũ script tự do vẫn deploy (test cũ khóa);
  chỉ `actions[]/onChange[]` bắt script an toàn. expressionButton
  giữ literal-only.
- Computed/default/onChange chỉ cấp phẳng, chưa trong dòng subform.
- onChange không debounce (gõ từng ký tự có thể gọi service/event
  nhiều lần nếu cấu hình vậy).
- Response mapping cấp từng action sửa qua JSON (editor cấp component);
  custom condition dạng object sửa qua JSON.
- onLoad, custom.css/JS tùy ý: not done (ngoài scope).
- ServiceButton gọi service thật vẫn sandbox-BLOCKED như trước.
