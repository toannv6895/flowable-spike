# Review Channel/Event so với Flowable Enterprise + thiết kế SQS

Ngày: 15/12/2026. Phạm vi review: branch `channel-event` commit `767b43e`
so với Flowable Enterprise/Work hiện hành (docs công khai
documentation.flowable.com bản reactmodel + bằng chứng bundle demo
15/12 trong `channel-event-plan.md`). Đây là review, chưa sửa code.

## Kết luận ngắn

- Lõi internal/REST + event definition + correlation trên OSS Event
  Registry engine thật đã đúng hướng kiến trúc Enterprise: event model
  tách khỏi channel model, BPMN/CMMN chỉ biết event + mapping,
  latest-version semantics cho channel/event definition.
- Độ sâu parity còn thiếu chủ yếu ở: (1) broker listener thật
  Kafka/RabbitMQ/JMS mới config-only, (2) channel type Enterprise bổ
  sung SQS/SNS/Email/Camel/Custom chưa có, (3) gắn vào Design
  workspace/app + BPMN/CMMN editor, (4) ops Hub/Inspect + đóng gói
  app, (5) pipeline custom + một số flag/advanced option.
- Ước lượng thô: khoảng 40–50% độ sâu EVT Must (EVT-01..05,
  2,8–4,4 PM), khoảng 30% nếu tính cả EVT-06/07. Đây là ước lượng
  review, không phải số đo test.

## Bảng đối chiếu

| Hạng mục | Enterprise | Hiện tại (767b43e) | Gap |
|---|---|---|---|
| Event model | Model riêng trong Design/app, tạo được từ property panel BPMN/CMMN, field name/type, correlation/header/fullPayload/meta, dataDictionary lồng nhau + correlation trên field lồng | CRUD/versioned, 8 type, header/correlation/meta, dataDictionaryKey/useRootScope lưu trữ, editor antd riêng | Thiếu flag `fullPayload`; dataDictionary chưa resolve runtime/correlation lồng; chưa là model trong workspace/app; chưa tạo từ BPMN/CMMN property |
| Channel model | Inbound/outbound, tạo trong Design hoặc từ element, đi cùng app package, deploy tạo/gỡ listener | CRUD/versioned, tab riêng, deploy/undeploy definition, latest-version | Chưa workspace/app/package/publish; chưa tạo từ element; panel chưa vào Design shell branch `dev` |
| Internal | Cờ "send on internal channel" trên send task, không cần channel model | Channel internal inbound/outbound tường minh, chạy thật | Khác UX, không thiếu chức năng lõi |
| REST | Inbound REST channel, endpoint runtime theo channel key | Inbound webhook API key/HMAC + outbound webhook HMAC | Outbound REST là phần thêm của mình; outbound mạng thật chưa verify trong sandbox; endpoint/auth khác Enterprise |
| Kafka | Listener thật, topic pattern, groupId/clientIdPrefix/concurrency, partition/offset output field, custom properties, non-blocking retry + dead letter topic, outbound partition/key provider | Schema/validate/UI + sinh `.channel`, test-connection BLOCKED | Chưa listener/producer thật, chưa retry/DLT/partition-offset/custom props đầy đủ |
| RabbitMQ/JMS | Listener/producer thật, concurrency, destination/selector/exchange/routing | Config-only như Kafka | Chưa runtime thật |
| AWS SQS | Inbound + outbound, queue (expression/URL), max messages, visibility timeout, wait time/long polling, message deletion policy, bật bằng property + region + IAM credentials | Chưa có type `sqs` | Toàn bộ EVT-06 phần SQS |
| AWS SNS | Outbound only, topic ARN, FIFO group/deduplication ID provider, subject provider | Chưa có | Toàn bộ |
| Email | Inbound only, IMAP, tenant detection | Chưa có | Toàn bộ |
| Camel | Inbound/outbound File/FTP/SFTP/SQL/Azure Service Bus (2026.1.0+) | Chưa có | EVT-07 |
| Custom | Inbound/outbound Spring bean adapter | SPI nội bộ qua đăng ký channel type, chưa UI/config bean | Chưa parity bề mặt |
| Pipeline inbound | Deserialization JSON/XML/Custom, event key detection, payload extraction, tenant detection, transformation; tắt default pipeline dùng bean custom; bước custom/filter | JSON/XML, key detection fixed/jsonField/jsonPointer/expression/xpath, tenant detection, payload mapping | Chưa custom format/deserializer/serializer, custom step/filter/transformation bean; XML mới field phẳng |
| BPMN usage | Event registry start, boundary (interrupt/non-interrupt), receive event task/intermediate catch, send event task, send-and-receive task chống race | Seed start + boundary + send delegate, mapping panel độc lập | Thiếu receive/catch đầy đủ, send-and-receive, native send-event task, editor + variable assistant |
| CMMN usage | Case start trên plan model, event listener, send event task, repetition | Seed event listener + correlation | Thiếu case start, send task CMMN, editor |
| Runtime/ops | Listener lifecycle theo deployment, definition queryable, Hub/Inspect, async executor, clustering | Deploy/undeploy/list/audit/dedup cơ bản; async executor đang tắt, job chạy đồng bộ trong test | Chưa app package, pause/resume channel, health/metrics, replay/dead-letter ops, audit dashboard/retention, kiểm chứng cluster |
| Secret/connection | Connection/credentials ở cấu hình server/admin, không nằm trong model | `secret://` + env/property + hash | Chưa secret store production, chưa connection profile theo môi trường |
| Test trong Design | Test connection/send theo từng implementation (mức độ tùy type) | Test publish internal + audit; broker BLOCKED | Chưa test thật broker/SQS |

Điểm mình đang mạnh hơn/tường minh hơn Enterprise ở một số chỗ:
webhook auth API key/HMAC, audit event instance + dedup, validate
problemId, tenant isolation 404. Không nên bỏ khi merge vào Design
shell.

## Nếu setup SQS thì làm như nào

### Cách Enterprise setup (để đối chiếu UX)

1. Bật ở server: `application.aws-sqs-enabled=true`,
   `flowable.aws.region=<region của queue>`; dependency SQS có sẵn
   trong Work/Engage, tự build Spring Boot thì thêm starter SQS của
   Flowable. Credentials qua IAM (access key/secret hoặc role),
   quyền tối thiểu trên queue.
2. Tạo queue trên AWS, lấy queue URL.
3. Design: tạo channel model outbound, implementation AWS SQS,
   Queue = URL; tạo channel inbound tương tự, pipeline event key
   detection fixed = event key (hoặc jsonField/jsonPointer nếu một
   queue nhiều loại event).
4. BPMN send event task chọn outbound event + mapping + outbound
   channel; CMMN event listener/case start chọn inbound event +
   correlation mapping + inbound channel. Deploy app, listener
   inbound tự chạy.

### Cách triển khai trong codebase của mình (đề xuất)

Không fork engine. Thêm type `sqs` theo đúng pattern internal/rest
đã làm:

1. **Schema/UI:** thêm `sqs` vào `ChannelTypes`, validator, editor.
   `destination` = queue name hoặc URL (hỗ trợ expression như
   Enterprise). Options: `region`, `endpoint` (override cho
   LocalStack/test), `maxMessages` (1–10), `visibilityTimeout`
   (ISO-8601), `waitTime` (long polling), `deletionPolicy`
   (onSuccess/noRedrive/always), `messageGroupIdExpression` +
   `deduplicationIdExpression` cho FIFO, credential chỉ qua
   `secret://` hoặc IAM role mặc định của máy/container, không lưu
   access key trong model.
2. **Adapter runtime:** đăng ký channel model class + processor
   `sqs` với Event Registry engine như `InternalChannelRegistrar`.
   Outbound: `SqsClient.sendMessage` (body = payload đã serialize
   JSON/XML, header field → message attributes, FIFO group/dedup
   id). Inbound: poller long-polling theo channel đã deploy
   (start/stop theo deploy/undeploy/latest-version), mỗi message
   đưa vào pipeline chuẩn (deserializer → key detection → tenant
   detection → payload extraction → correlation), xử lý xong mới
   delete theo deletionPolicy; lỗi thì không delete để visibility
   timeout + redrive/DLQ của queue xử lý, audit FAILED.
3. **Idempotency:** SQS standard là at-least-once, có thể trùng và
   không đảm bảo thứ tự. Dedup key mặc định từ messageId, ưu tiên
   dedup key nghiệp vụ trong payload nếu cấu hình; audit DUPLICATE
   như hiện tại. FIFO queue khi cần thứ tự theo messageGroupId.
4. **Test connection:** gọi GetQueueAttributes thật, trả
   OK/FAILED kèm lỗi AWS, không BLOCKED giả. Test bằng LocalStack
   (endpoint override) trong CI/máy Olivia trước, AWS thật sau;
   sandbox hiện tại chặn mạng nên phần này vẫn cần máy thật.
5. **Ops:** trạng thái listener (running/paused/lastError/
   lastReceivedAt) vào audit/list deployed; pause/resume channel
   không cần undeploy.

Ước lượng riêng SQS inbound+outbound + UI + LocalStack test:
khoảng 0,3–0,5 PM trong EVT-06 (0,6–1,0 PM gồm cả SNS + Email).
SNS outbound dùng chung nền AWS client/credential/region, thêm
topic ARN + FIFO/subject provider, khoảng 0,15–0,25 PM nữa.

## Thứ tự bổ sung đề xuất

1. Merge `channel-event` vào `dev` Design shell (model type
   event/channel trong workspace/app list) trước khi hai branch lệch
   thêm.
2. Broker thật Kafka trước (listener + retry/DLT), RabbitMQ/JMS sau,
   vì đây là Must EVT-03 và là nền cho SQS poller lifecycle.
3. SQS inbound/outbound + SNS outbound (EVT-06 phần AWS), test
   LocalStack trên máy Olivia.
4. BPMN/CMMN editor mapping + receive/send-and-receive/case start
   khi editor sẵn sàng (EVT-04 còn lại).
5. App package + Hub ops (EVT-05 còn lại); Email/Camel/Custom theo
   nhu cầu thật.

## Test broker không cần cài đặt broker thật (bổ sung 15/12/2026)

Sandbox Muse hiện tại không có Docker và RAM chặt, nên thứ tự ưu tiên:

| Broker | Cách gọn nhất | Cần Docker/cài đặt? | Ghi chú |
|---|---|---|---|
| Kafka | `spring-kafka-test` `@EmbeddedKafka` (KRaft, broker thật trong JVM test, port ngẫu nhiên) | Không, chỉ dependency test scope | Vẫn mở socket localhost nên cần spike kiểm chứng trong sandbox (Java loopback từng bị chặn với webhook); chắc chắn chạy trên máy Olivia/CI. Test retry topic/DLT, partition/offset, topic pattern được |
| JMS | ActiveMQ Artemis `EmbeddedJMS` với in-VM acceptor (`vm://`), hoặc ActiveMQ Classic embedded `vm://localhost` | Không | Không qua socket nên khả năng chạy trong sandbox cao nhất; đủ test queue/topic/selector/DLQ |
| RabbitMQ | Testcontainers `rabbitmq:*-alpine` hoặc Docker 1 container trên máy Olivia; online: CloudAMQP Little Lemur free (shared, 1M msg/tháng, 20 connection) | Docker hoặc tài khoản online | RabbitMQ là Erlang, không có embedded Java tương đương. LavinMQ 1 binary AMQP-compatible nhưng không phải RabbitMQ, chỉ để smoke test AMQP |
| SQS/SNS | LocalStack (Docker) hoặc moto server (pip) / ElasticMQ (jar) | Docker/pip/jar | Endpoint override trong schema channel; test FIFO/visibility/redrive cần LocalStack hoặc AWS thật |
| Tất cả | Testcontainers trên máy Olivia/CI: Kafka, RabbitMQ, ActiveMQ, LocalStack tự start/stop theo test | Chỉ cần Docker | Cách chuẩn nhất cho integration test broker thật; không chạy được trong sandbox Muse hiện tại |

Không khuyến nghị broker online cho CI thường xuyên: credential phải
quản lý như secret, độ trễ/flaky, giới hạn free tier, dữ liệu test đi
ra ngoài. Online chỉ hợp smoke test tay khi chưa có Docker.

## Cập nhật EVT-03 broker thật (15/12/2026 tối, sau review trên)

Bảng đối chiếu ở trên là trạng thái tại `767b43e`; các gap sau đã đóng
hoặc thu hẹp, phần còn lại giữ nguyên:

- **Kafka**: đã có listener/producer thật qua adapter OSS
  (`flowable-event-registry-spring`), topic pattern, groupId mặc định
  `channelKey-tenant`, clientIdPrefix/concurrency, partition/offset/topic
  output field, custom properties (chặn plain password), non-blocking
  retry + DLT suffix + backoff + auto-create topics, outbound record
  key/partition provider. **Chưa chứng minh end-to-end**: EmbeddedKafka
  KRaft không start được trong sandbox (`Failed to start test Kafka
  cluster after 3 attempts`); test đã viết + gate property, chờ máy
  Olivia/CI. Audit SENT chưa chờ broker ack đồng bộ (confirm async/log).
- **RabbitMQ**: listener/producer thật, declare queue/exchange/binding,
  publisher confirm/return async log. **Chưa chạy thật**: Testcontainers
  skip vì sandbox không Docker; chờ máy có Docker.
- **JMS**: runtime thật (Artemis) và **đã chứng minh trong sandbox**
  bằng embedded in-VM: outbound→queue→inbound→correlation/audit/process,
  latest-version không duplicate. Còn partial: queue/topic trộn lẫn
  (pubSubDomain toàn cục), durable subscription theo cấu hình server.
- **Test connection**: thật cho cả ba broker khi bật (AdminClient /
  connection), `BLOCKED` kèm property khi tắt.
- Gap còn nguyên: SQS/SNS/Email/Camel/Custom UI, Design workspace/app
  package, BPMN/CMMN editor + receive/send-and-receive/case start,
  pipeline custom, pause/resume/health/metrics/replay, audit
  dashboard/retention, async executor/cluster, secret store production,
  audit FAILED cho lỗi pipeline inbound trước consumer.
