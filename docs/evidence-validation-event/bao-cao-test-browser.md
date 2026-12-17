# Browser evidence — validation + event/action (17/12/2026)

Script `validation-event-check.mjs` (Chromium thật, backend 8080 +
frontend preview 5173), mở seed page `#/loan/validation-event`.

Kết quả **24/24 PASS, pageerror 0**:

- Default principal 10000000, phí mặc định biểu thức 100000,
  computed tổng 10100000.
- Nhập mã `ABC`: message regex vi "Mã khoản vay phải có dạng
  LN-1234", onChange gán nhãn "Mã: ABC"; bấm Tạo case bị chặn,
  không hiện confirm, không tạo case.
- Đổi principal 20000000: computed tổng cập nhật 20100000.
- Kỳ hạn 10: custom message bội số 3; kỳ hạn 12: onChange nhãn
  "Dài hạn".
- Mã `LN-1234`: confirm dialog resolve đúng mã, Hủy giữ nguyên;
  Đồng ý tạo case thật, response mapping hiện `createdCaseId`
  trên page, datatable reload thấy case.
- Design canvas page demo không tràn (scrollWidth = clientWidth).

Screenshot: `01-validation-regex-error.png`, `02-confirm-dialog.png`,
`03-response-mapping.png`, `04-design-validation-event.png`
(PNG local, snapshot push không mang binary).
Stack đã tắt, port 8080/5173 sạch.
