# Channel / Event — trạng thái (branch `channel-event`, tích hợp vào `dev` 16/12/2026)

Ngày: 15/12/2026; cập nhật tích hợp 16/12/2026 (mục cuối). Branch
`channel-event` tách từ `main` tại `e398586`, head `8cd0914`; bản tích hợp
nằm trên branch `dev` (Design shell), branch `channel-event` giữ tham chiếu.
Schema của mình là nguồn sự thật (như Form/SLA); adapter sinh `.event`/
`.channel` JSON deploy vào **OSS Event Registry engine thật** (đã có sẵn
trong dependency tree của `flowable-spring-boot-starter` 8.0.0). Nghiên cứu demo + plan: `channel-event-plan.md` trong thư mục
parity (editor có trong bundle demo, không có model mẫu, runtime API 404
trên tenant demo, schema content chưa quan sát trực tiếp — clean-room theo
hành vi + docs công khai).

## Bảng EVT-01..07

| ID | Trạng thái | Đã làm | Còn thiếu / gap |
|---|---|---|---|
| EVT-01 Event editor + definition API/versioning | **Done (slice)** | Module `eventregistry`: CRUD + versioned tenant/key, payload fields name/type (string/boolean/integer/long/double/float/json/dataDictionary)/header/correlation/meta, validate problemId, permission `access-events`, tenant isolation 404, deploy/latest-version, sinh + deploy `.event` JSON vào engine, editor antd (tab Event & Channel trên branch cũ; nhúng Design shell trên dev), seed `loanApproved`/`loanDisbursed`/`orderPlaced` | Đã gắn Design workspace/app model khi tích hợp vào dev 16/12/2026 (mục cuối); dataDictionary field chưa resolve giá trị theo dictionary lúc runtime (chỉ lưu key + map sang `json` cho engine) |
| EVT-02 Channel editor internal/REST + pipeline | **Done (slice), outbound mạng thật BLOCKED trong sandbox** | CRUD/versioned, direction inbound/outbound, pipeline serializer/deserializer JSON/XML, event key detection fixed/jsonField/jsonPointer/expression/xpath, tenant detection, payload extraction mapping, destination; internal channel đăng ký thành channel type thật của engine (converter + processor) nên listener lifecycle theo deployment; REST webhook inbound auth API key (hash hoặc secret) + HMAC-SHA256 qua `secret://`; outbound REST webhook gửi thật bằng `JdkWebhookTransport` + ký HMAC | Sandbox chặn TCP loopback từ Java (evidence: `request timed out` khi gọi local HttpServer 15/12) nên outbound chỉ verify ở transport seam; cần test trên máy Olivia (hướng dẫn kèm). XML mới ở mức parse field phẳng cho webhook |
| EVT-03 Kafka/RabbitMQ/JMS config + secret + test connection | **Partial (runtime thật, JMS đã chứng minh; Kafka/Rabbit chờ máy có socket/Docker)** | Dùng adapter OSS thật trong `flowable-event-registry-spring` 8.0.0 (Kafka/Rabbit/JMS processor + outbound adapter), không tự viết consumer/producer song song. Dependency mới (Boot quản version): spring-kafka 4.0.9, spring-rabbit 4.0.7, spring-jms 7.0.11, artemis-jakarta-client 2.43.0; test scope spring-kafka-test, artemis-jms-server, Testcontainers RabbitMQ 2.0.5. Bật/tắt từng broker server-side (`spike.eventregistry.kafka|rabbit|jms.enabled=false` mặc định): tắt thì channel `CONFIG_ONLY` + test-connection `BLOCKED` kèm property cần bật, app khởi động không cần broker; bật thì deploy `.channel` vào engine, listener lifecycle theo deploy/undeploy/latest-version (undeploy version cũ trước khi đăng ký version mới vì endpoint keyed theo channel key), outbound qua `sendEventOutbound`, audit SENT/FAILED + RECEIVED (source `broker`, qua EventRegistryEventConsumer có suppression chống double-audit cho internal/webhook). Kafka advanced: topics nhiều topic + topicPattern, groupId mặc định `channelKey-tenant`, clientIdPrefix, concurrency, partition/offset/topic output field, custom properties `custom.*` (chặn plain password), non-blocking retry attempts/retry+DLT suffix/backoff/auto-create topics, outbound record key fixed/field/expression + partition field/round-robin/expression. RabbitMQ: queues nhiều queue, concurrency/exclusive/priority/ackMode/durable, declare queue (admin bean) + exchange direct/topic/fanout + binding khi deploy, publisher confirm CORRELATED + returns (log async). JMS (Artemis): destination, selector, subscription, concurrency; pubSubDomain/durable theo cấu hình server. Test-connection thật: Kafka AdminClient describeCluster, Rabbit mở connection, JMS tạo connection+start, timeout ~5s, OK/FAILED/BLOCKED trung thực. UI: field advanced cấu trúc cho từng broker đồng bộ options JSON, trạng thái DEPLOYED/CONFIG_ONLY/FAILED, test-connection hiện status+detail | Kafka embedded KRaft không start được trong sandbox (evidence dưới) nên retry/DLT + listener Kafka chưa chứng minh end-to-end; RabbitMQ Testcontainers skip vì sandbox không Docker — cả hai cần chạy trên máy Olivia/CI (lệnh trong hướng dẫn). Audit SENT = đã bàn giao adapter; confirm Kafka/Rabbit là async (log), chưa chờ broker ack đồng bộ. Lỗi pipeline inbound trước consumer chưa có audit FAILED riêng (Kafka retry/DLT, Rabbit/JMS redelivery + log). JMS queue/topic trộn lẫn cần tách container factory theo destination type (hiện pubSubDomain toàn cục). Chưa kiểm chứng restart với DB thật/cluster, pause/resume/health/metrics, secret store production |
| EVT-04 BPMN/CMMN mapping UI + runtime binding | **Partial** | Mapping definition versioned (scope bpmnStart/bpmnCatch/bpmnBoundary/bpmnSend/cmmnListener/cmmnStart), mapping hai chiều payload↔variable + correlation expression, panel mapping độc lập + sinh XML snippet; seed BPMN `loanEventProcess` (event registry start + boundary correlation), `loanNotifier` (send task delegate `internalEventTask`), CMMN `loanEventCase` (event listener correlation); test chứng minh publish → process khởi tạo đúng biến, boundary chỉ fire khi correlation khớp, CMMN human task chỉ mở khi khớp, process phát event ra internal channel | Chưa gắn mapping vào BPMN/CMMN editor (editor đầy đủ chưa có — không tuyên bố editor parity); send dùng delegate riêng thay vì native `send-event` task của engine |
| EVT-05 Deploy đóng gói + listener lifecycle + audit/ops | **Partial** | Deploy/undeploy theo definition (xóa definition gỡ engine deployment), latest-version semantics, list definitions đã deploy trong engine (`/runtime/deployed`), test publish nội bộ, audit event instance (RECEIVED/SENT/DUPLICATE/FAILED/REJECTED + correlation + lỗi pipeline), duplicate/idempotency theo dedup key | Chưa đóng gói cùng app package (chưa có app model/deploy), chưa có ops UI trong Hub/Inspect, audit chưa có dashboard/retention |
| EVT-06 AWS SQS/SNS + Email | **Partial (subset chạy thật, dây AWS/mail thật chờ LocalStack/máy thật)** | Type `sqs` inbound poll/outbound, `sns` outbound, `email` IMAP poll/SMTP qua adapter runtime riêng (`EXTERNAL_RUNTIME`, bật bằng `spike.eventregistry.aws|email.enabled`, tắt = `CONFIG_ONLY`/`BLOCKED` trung thực); AWS SDK v2 + endpoint override LocalStack + `credentialsSecretRef=secret://` (hoặc IAM/default chain), FIFO group/dedup, deletionPolicy, audit SENT/RECEIVED/FAILED/DUPLICATE, poll tự động + `POST /runtime/poll`; Email Jakarta Mail, `passwordSecretRef`, body JSON hoặc {subject,body,from}; editor field cấu trúc; validator chặn plain secret/AWS key | Dây thật SQS/SNS chưa chứng minh trong sandbox (không Docker): gate `AwsLocalStackGateTest`; Email dây thật chưa chạy (fake seam + GreenMail compose); chưa pause/resume/health, chưa SNS inbound (Enterprise cũng outbound), Email chưa attachment/IDLE |
| EVT-07 Camel | **Partial (File/SQL chạy thật; FTP/SFTP/Azure config-only)** | Type `camel` + `options.component`; Apache Camel 4.8 File inbound poll/outbound write + SQL inbound poll (onConsume/dedupColumn)/outbound insert chạy thật local (temp dir/H2 test), route lifecycle theo deploy/delete/latest-version, audit, editor component select + fields; FTP/SFTP/Azure Service Bus validate + editor + `CONFIG_ONLY`/`BLOCKED` ghi rõ, không fake runtime | FTP/SFTP/Azure chưa runtime (cần dependency camel-ftp/azure + endpoint thật); Camel chưa error-handler/DLQ riêng, chưa component khác của Enterprise |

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

## Kiểm chứng broker EVT-03 (15/12/2026 tối)

- **JMS chạy thật trong sandbox**: `BrokerJmsEmbeddedTest` 1/1 pass —
  Artemis embedded in-VM (`vm://0`, không socket/Docker): outbound channel
  gửi qua adapter OSS vào queue thật → inbound listener nhận → audit
  `RECEIVED` source `broker` + process `loanEventProcess` khởi tạo đúng
  `loanId` correlation; deploy version mới không duplicate delivery;
  test-connection `OK`.
- **Kafka BLOCKED trong sandbox**: `BrokerKafkaEmbeddedTest` (2 test:
  outbound→topic→inbound correlation/audit; retry topic + DLT khi pipeline
  lỗi) gate bằng `-Dspike.broker.kafka.test=true` để `mvn test` mặc định
  skip. Đã thử bật thật trong sandbox: EmbeddedKafka KRaft
  `Failed to start test Kafka cluster after 3 attempts` (3m13s, RAM/socket
  sandbox) — không fake pass. Dependency kafka-server 4.1.2 đầy đủ qua
  spring-kafka-test; chạy trên máy Olivia/CI bằng lệnh trong hướng dẫn.
- **RabbitMQ skip sạch**: `BrokerRabbitTestcontainersTest` tự skip khi
  không có Docker (`disabledWithoutDocker`), chạy thật trên máy có Docker.
- `BrokerChannelJsonTest` 4/4: mapping advanced options → `.channel` JSON
  Kafka/Rabbit/JMS + validator (groupId optional, topicPattern, chặn plain
  password trong `custom.*`).
- Toàn bộ backend `mvn test`: **164 run, 161 pass, 3 skipped**
  (2 Kafka gate + 1 Rabbit Docker), 0 fail. Frontend vitest **73/73**,
  `tsc --noEmit` sạch, build pass (EventRegistryPanel chunk 28,93 kB).
- Browser thật local (Chromium headless CDP, backend 18082, frontend
  15173, broker tắt mặc định): **5 PASS / 0 FAIL** — app loads, tab Event &
  Channel seed events, Kafka channel `CONFIG_ONLY`, field advanced Kafka
  hiện (groupId/topicPattern/retry/DLT…), test-connection `BLOCKED` trung
  thực. Screenshot `06-kafka-advanced-blocked.png` (PNG local).
- Stack test đã dừng, port 18082/15173 sạch.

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

1. Olivia chạy trên máy thật: Kafka embedded test (gate property),
   RabbitMQ Testcontainers (Docker), outbound webhook tới endpoint local
   (hướng dẫn `huong-dan-test-channel-event.md`).
2. Gắn mapping panel vào BPMN/CMMN editor khi có editor BPMN/CMMN đầy đủ
   (Design shell đã tích hợp 16/12/2026; Olivia chưa ưu tiên editor này).
3. Đóng gói event/channel vào app package khi có app model (EVT-05 còn lại).
4. EVT-06/07 theo nhu cầu thật.

## Tích hợp vào `dev` / Design shell (16/12/2026)

- Olivia chốt ưu tiên tích hợp trước BPMN/CMMN/DMN editor. Module
  `eventregistry` + seed + test + panel từ `channel-event` (`8cd0914`,
  broker thật Kafka/Rabbit/JMS flags mặc định off) đưa vào bản copy `dev`
  (`0b45aae`); `application.properties` ghép access-events/access-channels
  + broker flags off; form domain/validator giữ actionButton kind `event`
  cùng outcome editor P1 của dev; xung đột App/FormBuilder/schema/styles
  giữ UI dev mới nhất.
- Design registry thêm model type `event` cạnh `channel` (12 type), seed
  model event loanApproved/loanDisbursed/orderPlaced + channel
  loanInternalInbound/loanInternalOutbound/orderWebhookInbound (refKey tới
  definition seed của module này, seed idempotent); tạo model event/
  channel từ Design kèm definition tối thiểu.
- Editor nhúng shell mở đúng tab/definition theo refKey, tab model/
  breadcrumb/Ctrl+K dùng chung, dirty dot theo draft; identity mặc định
  + localStorage cũ của olivia bổ sung access-events/access-channels.
  Panel áp chuẩn icon gọn chữ (tab icon, Hint tooltip, LocaleSelect,
  icon button tạo/xóa/refresh, Deploy/Validate/Publish chữ ngắn + icon).
- Kiểm chứng trên dev sau ghép: mvn 177 run / 174 pass / 3 skipped
  (Kafka gate BLOCKED sandbox, Rabbit skip không Docker, JMS embedded
  pass), vitest 83/83, tsc sạch, build pass, browser thật 9 PASS / 0 FAIL
  evidence `docs/evidence-design/38..41`. Stack dừng, port sạch.
- Partial không đổi: EVT-04 mapping chưa gắn BPMN/CMMN editor, EVT-05 chưa
  app package/Hub ops, EVT-06/07 chưa làm. Không đụng main/form/
  channel-event khi push dev.


## Channel partial EVT-03/06/07 (16/12/2026, bản copy `flowable-spike-channel-work`, base dev `36bf132`, local-only, chưa push)

- **Kafka BLOCKED (thử lại)**: `BrokerKafkaEmbeddedTest` gate
  `-Dspike.broker.kafka.test=true` chạy lại trong sandbox 16/12 (heap
  1536m): vẫn `Failed to start test Kafka cluster after 3 attempts`
  (controller caught-up fatal error), 3m53 — không fake pass. Lệnh
  CI/máy Olivia giữ nguyên trong hướng dẫn; docker-compose có Kafka.
- **RabbitMQ**: RabbitMQ thật vẫn chờ Docker (`BrokerRabbitTestcontainersTest`
  skip sạch). Bổ sung chứng minh AMQP 0-9-1 embedded bằng Qpid Broker-J
  9.2.0 (`BrokerRabbitQpidEmbeddedTest`, gate
  `-Dspike.broker.rabbit.qpid.test=true`): **1/1 PASS trong sandbox** —
  outbound exchange/routing -> inbound queue -> audit RECEIVED source
  `broker` + process correlation. Đây **không phải RabbitMQ**; chỉ chứng
  minh adapter Spring AMQP/OSS nói AMQP 0-9-1 end-to-end. JMS embedded
  giữ nguyên PASS.
- **SQS/SNS/Email (EVT-06)**: như bảng trên. Test fake seam
  (`AwsEmailChannelTest` 3/3: SQS out->in poll+delete+duplicate, SNS out,
  Email out + inbound JSON/plain), validator 5/5, disabled-state 1/1
  (`CONFIG_ONLY`/`BLOCKED`/FAILED kèm property). LocalStack gate test
  viết sẵn, skip mặc định; compose thêm `localstack` + `greenmail`.
- **Camel (EVT-07)**: `CamelChannelTest` 3/3 thật local — File outbound
  ghi file + inbound poll file, SQL outbound insert + inbound poll H2
  (onConsume), FTP config-only BLOCKED/FAILED trung thực.
- Runtime inbound external đi qua pipeline engine + audit/dedup như
  webhook/broker; sửa fallback pipeline cho event không có internal
  channel (SQS/Email/Camel inbound vẫn correlation được).
- Dependency mới (curl vào m2 local, mvn offline): AWS SDK v2 2.29.52
  (sqs/sns/url-connection-client, exclude apache/netty client), Jakarta
  Mail API 2.1.5 + Angus 2.0.5, Camel 4.8.0 (core-engine/core-languages/
  file/sql), Qpid 9.2.0 test-scope.
- Kiểm chứng: backend full `mvn test` **257 run / 252 pass / 5 skipped**
  (Kafka gate 2, Rabbit Docker 1, Qpid gate 1, LocalStack gate 1),
  0 fail; Qpid gate riêng 1/1 PASS; Kafka gate riêng BLOCKED như trên.
  Frontend vitest **206/206**, `tsc --noEmit` sạch, `vite build` pass.
  Chưa browser-test batch UI này (editor field mới chỉ verify bằng
  vitest/tsc/build). Stack không chạy, port sạch.
- Partial còn lại: Kafka/RabbitMQ thật (máy Olivia/CI), SQS/SNS dây thật
  (LocalStack/AWS), Email dây thật (GreenMail/máy thật), Camel
  FTP/SFTP/Azure runtime, pause/resume/health/metrics, app package/Hub
  ops (EVT-05), mapping gắn BPMN/CMMN editor (EVT-04).
