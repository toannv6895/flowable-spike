# Channel / Event — trạng thái (branch `channel-event`)

Ngày: 15/12/2026. Branch `channel-event` tách từ `main` tại `e398586`.
Schema của mình là nguồn sự thật (như Form/SLA); adapter sinh `.event`/
`.channel` JSON deploy vào **OSS Event Registry engine thật** (đã có sẵn
trong dependency tree của `flowable-spring-boot-starter` 8.0.0, không thêm
dependency). Nghiên cứu demo + plan: `channel-event-plan.md` trong thư mục
parity (editor có trong bundle demo, không có model mẫu, runtime API 404
trên tenant demo, schema content chưa quan sát trực tiếp — clean-room theo
hành vi + docs công khai).

## Bảng EVT-01..07

| ID | Trạng thái | Đã làm | Còn thiếu / gap |
|---|---|---|---|
| EVT-01 Event editor + definition API/versioning | **Done (slice)** | Module `eventregistry`: CRUD + versioned tenant/key, payload fields name/type (string/boolean/integer/long/double/float/json/dataDictionary)/header/correlation/meta, validate problemId, permission `access-events`, tenant isolation 404, deploy/latest-version, sinh + deploy `.event` JSON vào engine, editor antd trong tab Event & Channel, seed `loanApproved`/`loanDisbursed`/`orderPlaced` | Chưa gắn vào Design workspace/app model; dataDictionary field chưa resolve giá trị theo dictionary lúc runtime (chỉ lưu key + map sang `json` cho engine) |
| EVT-02 Channel editor internal/REST + pipeline | **Done (slice), outbound mạng thật BLOCKED trong sandbox** | CRUD/versioned, direction inbound/outbound, pipeline serializer/deserializer JSON/XML, event key detection fixed/jsonField/jsonPointer/expression/xpath, tenant detection, payload extraction mapping, destination; internal channel đăng ký thành channel type thật của engine (converter + processor) nên listener lifecycle theo deployment; REST webhook inbound auth API key (hash hoặc secret) + HMAC-SHA256 qua `secret://`; outbound REST webhook gửi thật bằng `JdkWebhookTransport` + ký HMAC | Sandbox chặn TCP loopback từ Java (evidence: `request timed out` khi gọi local HttpServer 15/12) nên outbound chỉ verify ở transport seam; cần test trên máy Olivia (hướng dẫn kèm). XML mới ở mức parse field phẳng cho webhook |
| EVT-03 Kafka/RabbitMQ/JMS config + secret + test connection | **Partial (config-only)** | Schema + validate + UI cho Kafka (destination topic, groupId, concurrency, clientIdPrefix, secret:// cho SASL), RabbitMQ (queue/exchange/routingKey/concurrency), JMS (destination/selector/concurrency); sinh `.channel` JSON đúng format OSS (rabbit/kafka/jms); test-connection trả `BLOCKED` trung thực, send qua broker channel trả `FAILED` + audit, không fake success | Chưa deploy listener broker thật (không có spring-kafka/JMS adapter + broker trong sandbox); cần máy Olivia/container local để verify nhận/gửi thật và lifecycle consumer |
| EVT-04 BPMN/CMMN mapping UI + runtime binding | **Partial** | Mapping definition versioned (scope bpmnStart/bpmnCatch/bpmnBoundary/bpmnSend/cmmnListener/cmmnStart), mapping hai chiều payload↔variable + correlation expression, panel mapping độc lập + sinh XML snippet; seed BPMN `loanEventProcess` (event registry start + boundary correlation), `loanNotifier` (send task delegate `internalEventTask`), CMMN `loanEventCase` (event listener correlation); test chứng minh publish → process khởi tạo đúng biến, boundary chỉ fire khi correlation khớp, CMMN human task chỉ mở khi khớp, process phát event ra internal channel | Chưa gắn mapping vào BPMN/CMMN editor (editor đầy đủ chưa có — không tuyên bố editor parity); send dùng delegate riêng thay vì native `send-event` task của engine |
| EVT-05 Deploy đóng gói + listener lifecycle + audit/ops | **Partial** | Deploy/undeploy theo definition (xóa definition gỡ engine deployment), latest-version semantics, list definitions đã deploy trong engine (`/runtime/deployed`), test publish nội bộ, audit event instance (RECEIVED/SENT/DUPLICATE/FAILED/REJECTED + correlation + lỗi pipeline), duplicate/idempotency theo dedup key | Chưa đóng gói cùng app package (chưa có app model/deploy), chưa có ops UI trong Hub/Inspect, audit chưa có dashboard/retention |
| EVT-06 AWS SQS/SNS + Email | **Not done** | — | Phase sau theo nhu cầu thật |
| EVT-07 Camel | **Not done** | — | Phase sau |

Form: actionButton có thêm action kind `event` (channelKey/eventKey) —
bấm nút publish payload form hiện tại vào channel nội bộ; builder có editor
cho kind này, backend validator kiểm tra channelKey. Cần quyền
`access-events`.

## Kiến trúc / quyết định kỹ thuật

- Module `com.example.spike.eventregistry` theo pattern SLA/Form:
  `domain` (constants/records), `application` (services/validator/runtime),
  `infrastructure/persistence`, `api`, `engine` (JSON generator, deployer,
  registrar, delegate, seed models). Mỗi class một trách nhiệm, string
  dùng chung vào constants.
- `internal`/`rest` không phải channel type của OSS: đăng ký model class +
  processor với engine (`InternalChannelRegistrar`) để `.channel` JSON
  deploy thật và pipeline chuẩn (deserializer → key/tenant detection →
  payload extraction → transformer) chạy correlation subscription của
  BPMN/CMMN. `EngineConfigurationConfigurer` không áp dụng cho event
  registry engine trong setup Boot này (đã verify bằng test) nên đăng ký
  qua bean khởi tạo sớm, definition services phụ thuộc bean này.
- Channel mang nhiều event: pipeline của channel đã deploy giữ fixed event
  key lúc đăng ký; khi publish event khác (override/webhook detection),
  runtime copy model + tạo pipeline mới với detection đúng event đó.
- Secret chỉ qua `secret://` reference; validator chặn plain secret trong
  options. Giá trị resolve từ `spike.eventregistry.secrets.<name>` hoặc env
  `EVENT_SECRET_<NAME>`; API key còn hỗ trợ hash SHA-256 cấu hình sẵn
  (`spike.eventregistry.secret-hashes.<name>`, demo key trong hướng dẫn).
- Async executor đang tắt: event subscription xử lý qua job; test chạy job
  đồng bộ bằng ManagementService. Khi bật async executor (PLAT), publish
  sẽ bất đồng bộ như Enterprise.

## Kiểm chứng (15/12/2026)

- Backend: `mvn test` **156/156 pass** (14 test mới: runtime 8 — start
  process + mapping biến, boundary correlation khớp/không khớp, CMMN
  listener, send task, duplicate, payload validation, latest-version,
  broker config-only/BLOCKED; HTTP 6 — CRUD/version/validate problemId,
  permission, tenant isolation, webhook API key sai/đúng/duplicate + audit,
  outbound HMAC ở transport seam, mapping snippet + deployed list).
- Frontend: vitest **72/72 pass** (7 test logic mới), `tsc --noEmit` sạch,
  `npm run build` pass (chunk EventRegistryPanel 26,7 kB).
- Browser thật local (Chromium headless, backend 18082, frontend 15173):
  **10 PASS / 0 FAIL** — mở tab, seed list + DEPLOYED, tạo + deploy event
  qua UI, seed channels + CONFIG_ONLY, Kafka test-connection BLOCKED,
  mapping XML snippet, publish internal RECEIVED + audit. Screenshot +
  MANIFEST ở `docs/evidence-channel-event/` (PNG local, snapshot push
  không đẩy được PNG).
- BLOCKED: outbound webhook mạng thật + broker thật trong sandbox (trên).
- Stack test đã dừng, port 18082/15173 sạch; không đụng 8080/5173.

## Bước tiếp theo đề xuất

1. Olivia test tay trên máy thật: outbound webhook tới endpoint local,
   Kafka/RabbitMQ bằng container (hướng dẫn `huong-dan-test-channel-event.md`).
2. Gắn mapping panel vào BPMN/CMMN editor khi Design shell (branch `dev`)
   sẵn sàng; panel hiện tự chứa trong `frontend/src/components/eventregistry/`.
3. Đóng gói event/channel vào app package khi có app model (EVT-05 còn lại).
4. EVT-06/07 theo nhu cầu thật.
