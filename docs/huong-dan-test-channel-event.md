# Hướng dẫn test tay Channel / Event

## Chạy local

```bash
# Backend (cổng mặc định 8080; đổi cổng bằng --server.port nếu cần)
mvn spring-boot:run
# Frontend (proxy /api -> http://localhost:8080, đổi bằng VITE_API_TARGET)
cd frontend && npm install && npm run dev
```

Mở frontend, identity mặc định `olivia` / tenant `default` đã có groups
`access-events,access-channels` (nếu identity cũ lưu trong localStorage
thiếu hai group này, thêm tay vào ô GROUPS). Vào tab **Event & Channel**.

Seed sẵn: events `loanApproved`, `loanDisbursed`, `orderPlaced`; channels
`loanInternalInbound`, `loanInternalOutbound`, `orderWebhookInbound`,
`loanWebhookOutbound`, `orderKafkaInbound` (config-only); mappings
`loanStartMapping`, `loanBoundaryMapping`, `loanSendMapping`,
`loanCaseListenerMapping`; process `loanEventProcess`, `loanNotifier`;
case `loanEventCase`.

## Kịch bản UI

1. **Events**: chọn `loanApproved` xem fields (loanId correlation), bấm
   *Xem .event JSON*. Tạo mới một event, thêm field, *Validate*, *Deploy
   version mới* — danh sách hiện version + `DEPLOYED`.
2. **Channels**: chọn `orderKafkaInbound`, bấm *Test connection* — kết quả
   `BLOCKED` (chưa có broker thật) là đúng kỳ vọng hiện tại. *Xem .channel
   JSON* để thấy format Kafka của OSS.
3. **Mapping BPMN/CMMN**: chọn `loanBoundaryMapping`, *Xem XML snippet*.
4. **Test publish & Audit**: giữ channel `loanInternalInbound`, event
   `loanApproved`, payload mẫu, bấm *Publish event* — kết quả `RECEIVED`,
   audit có dòng mới. Publish lại với cùng Dedup key — kết quả `DUPLICATE`.
   Process `loanEventProcess` được khởi tạo (kiểm tra ở tab Work sau khi
   async job chạy; nếu async executor tắt, instance xuất hiện khi job được
   thực thi).

## API nhanh (curl)

```bash
H='-H "X-User: olivia" -H "X-Tenant: default" -H "X-Groups: access-events,access-channels"'
curl -s http://localhost:8080/api/event-registry/events -H 'X-Groups: access-events'
curl -s http://localhost:8080/api/event-registry/runtime/deployed -H 'X-Groups: access-events'
curl -s -X POST http://localhost:8080/api/event-registry/runtime/publish \
  -H 'Content-Type: application/json' -H 'X-Groups: access-events' \
  -d '{"channelKey":"loanInternalInbound","eventKey":"loanApproved",
       "payload":{"loanId":"L-100","approvedBy":"olivia","amount":5000}}'
curl -s 'http://localhost:8080/api/event-registry/runtime/audit?eventKey=loanApproved' \
  -H 'X-Groups: access-events'
```

## Webhook inbound (API key demo)

Channel seed `orderWebhookInbound` dùng `secret://order-webhook-key`, server
chỉ lưu hash SHA-256 của demo key `demo-order-key` (chỉ cho demo local —
đổi/xóa ngoài demo):

```bash
# Sai key -> 401 + audit REJECTED
curl -s -X POST http://localhost:8080/api/event-registry/webhooks/orderWebhookInbound \
  -H 'Content-Type: application/json' -H 'X-Api-Key: wrong' \
  -d '{"eventKey":"orderPlaced","orderId":"O-1","customerId":"C-1","total":42}'
# Đúng key -> RECEIVED
curl -s -X POST http://localhost:8080/api/event-registry/webhooks/orderWebhookInbound \
  -H 'Content-Type: application/json' -H 'X-Api-Key: demo-order-key' \
  -H 'X-Dedup-Key: order-O-1' \
  -d '{"eventKey":"orderPlaced","orderId":"O-1","customerId":"C-1","total":42}'
```

## Outbound webhook thật (cần máy Olivia — sandbox chặn)

1. Chạy một HTTP listener local, vd `python3 -m http.server 18099` không đủ
   (chỉ GET); dùng `nc -l 18099` hoặc webhook.site để xem request.
2. Đặt secret ký HMAC: env `EVENT_SECRET_LOAN_WEBHOOK_SIGNING=<giá trị>`
   (channel seed tham chiếu `secret://loan-webhook-signing`), hoặc sửa
   channel trong UI sang `secret://` của bạn và URL đích của bạn.
3. Tab *Test publish & Audit* → Mode *Send (outbound)* → channel
   `loanWebhookOutbound` → *Send event*. Kiểm tra listener nhận JSON
   `{eventKey, channelKey, tenantId, payload}` + header `X-Signature`
   (HMAC-SHA256 hex của body).

## Broker thật (chưa hỗ trợ runtime)

Kafka/RabbitMQ/JMS hiện mới config + sinh `.channel` JSON
(`CONFIG_ONLY`). Test connection trả `BLOCKED` là trung thực, không phải
lỗi cấu hình. Phần adapter/listener thật là việc còn lại của EVT-03.

## Postman

Import `docs/flowable-channel-event.postman_collection.json`, biến
`baseUrl` mặc định `http://localhost:8080`.
