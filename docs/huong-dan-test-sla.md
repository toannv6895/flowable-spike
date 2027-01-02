# Hướng dẫn test SLA module (thủ công + Postman)

Ngày: 15/12/2026 · PRD: `sla-prd.md` v1.1 · Trạng thái: `docs/archive/sla-status.md`

## 1. Chạy test tự động trước

Yêu cầu JDK 21+ và Maven 3.9+.

```bash
mvn test
```

Kỳ vọng: **59 test pass, 0 failure** (24 test cũ + 35 test SLA: calendar 19,
runtime 9, HTTP 7). Test HTTP gồm ca tenant isolation cho instance:
tenant khác gọi start-progress/suspend/resume/audit-events đều nhận 404.

## 2. Chạy backend + frontend

Terminal 1 (backend, cổng 8080):

```bash
mvn spring-boot:run
```

Terminal 2 (frontend, cổng 5173, proxy `/api` sang 8080):

```bash
cd frontend
npm install
npm run dev
```

Mở http://localhost:5173, đặt thanh identity: **Tenant `default`**,
**User `olivia`**, **Groups `access-slas`**. Thiếu group `access-slas`
thì tab SLA báo lỗi `SLA_FORBIDDEN` — đó là hành vi đúng, thử bỏ group
để kiểm chứng rồi thêm lại.

Lưu ý: dữ liệu nằm trong H2 in-memory, restart backend là mất definition/
instance đã tạo (seed `loanApplicationSLA` được tạo lại).

## 3. Kiểm tra trên tab SLA

1. **Definitions**: thấy seed `loanApplicationSLA` v1, completion 4 hour,
   calendar `24_7` (giống mẫu trên demo Flowable).
2. **Validate**: editor đang chứa definition mẫu (working_week/standard,
   reaction 1h, escalation priority trước due 1h). Bấm **Validate** →
   "Definition hợp lệ."
3. **Validate lỗi**: đổi `"slaType": "all"` thành `"slaType": "both"` rồi
   Validate → hiện problem `invalidSlaType`. Đổi lại `"all"`.
4. **Deploy**: bấm **Deploy (version mới)** → notice báo version mới của
   `loanApplicationSLA` (v2), danh sách cập nhật. Đây là version mới thật,
   không ghi đè v1; instance đang chạy (nếu có) giữ snapshot version cũ.
5. **Holiday calendar**: giữ key `vn-holidays`, bấm **Import CSV** với CSV
   mẫu → calendar xuất hiện với 2 ngày lễ (Tết lặp hằng năm + nửa ngày
   24/12/2026). Import lại lần nữa → version tăng.
6. **Instances**: trên bản chạy mới bảng này trống. Instance chỉ sinh ra
   khi một user task BPMN / human task CMMN / case / process có extension
   element `<sla:reference key="..."/>` được tạo — hiện chưa có Work UI
   hay API deploy process để tạo tay từ giao diện; phần runtime (dueDate =
   create + 4h, reaction, escalation, suspend/resume, case/process scope)
   đã được kiểm chứng bằng `SlaRuntimeTest`. Khi có instance, các nút
   Start progress / Suspend / Resume trên bảng này gọi thẳng API ở mục 4.

## 4. Kiểm tra bằng Postman / curl

Import `docs/flowable-sla.postman_collection.json`. Biến mặc định:
`baseUrl=http://localhost:8080`, `tenant=default`, `user=olivia`,
`groups=access-slas`, `slaKey=manualTestSla`, `instanceId=1`
(đổi `instanceId` theo instance thật khi có).

Thứ tự gợi ý và kỳ vọng:

| Request | Kỳ vọng |
|---|---|
| List definitions | 200, có `loanApplicationSLA` |
| Get seed definition | 200, completion `4` `hour`, calendar `24_7` |
| Validate valid definition | `validationStatus: "valid"`, `validations: []` |
| Validate invalid definition | `validationStatus: "error"`, có `invalidSlaType` |
| Deploy manualTestSla | 200, `version` tăng mỗi lần gọi |
| List versions | đủ các version đã deploy, mới nhất trước/sau theo thứ tự API trả |
| Import holiday CSV | 200, `holidays` có 2 mục, `offStart: "12:00"` ở mục nửa ngày |
| Get holiday calendar | 200, khớp dữ liệu vừa import |
| List instances / audit instances | 200 (rỗng trên bản chạy mới) |
| Start progress / Suspend / Resume | 200 với instance thật cùng tenant; 404 nếu `instanceId` thuộc tenant khác hoặc không tồn tại |
| Audit events | 200 với instance cùng tenant; 404 với tenant khác |
| Cross-tenant get definition | 404 (tenant `other` không thấy definition của `default`) |
| Forbidden without access-slas | 403 `SLA_FORBIDDEN` |

Ví dụ curl tương đương:

```bash
curl -H "X-User: olivia" -H "X-Tenant: default" -H "X-Groups: access-slas" \
  http://localhost:8080/api/sla/definitions
```

## 5. Giới hạn đã biết (không phải lỗi khi test)

- Timer chạy trên bảng `sla_timer` + poller 1 giây sau interface
  `SlaTimerScheduler`, chưa phải Flowable job executor.
- Email action ghi audit `EMAIL_QUEUED`, chưa gửi SMTP thật.
- `sendconversationmessage` ghi audit `SKIPPED_NOT_IMPLEMENTED`.
- Editor là JSON + validate, chưa phải editor 6 tab của Design.
- Chưa có Work inbox indicator/countdown và dashboard SLA.
- Đổi holiday calendar không tính lại due date instance đang chạy
  (quyết định PRD đã duyệt).
