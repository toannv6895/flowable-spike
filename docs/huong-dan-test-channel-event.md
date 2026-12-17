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
`loanWebhookOutbound`, `orderKafkaInbound` (CONFIG_ONLY khi Kafka chưa bật); mappings
`loanStartMapping`, `loanBoundaryMapping`, `loanSendMapping`,
`loanCaseListenerMapping`; process `loanEventProcess`, `loanNotifier`;
case `loanEventCase`.

## Kịch bản UI

1. **Events**: chọn `loanApproved` xem fields (loanId correlation), bấm
   *Xem .event JSON*. Tạo mới một event, thêm field, *Validate*, *Deploy
   version mới* — danh sách hiện version + `DEPLOYED`.
2. **Channels**: chọn `orderKafkaInbound` — editor hiện field advanced
   Kafka (groupId, topic pattern, retry/DLT…). Bấm *Test connection* —
   khi broker chưa bật, kết quả `BLOCKED` kèm property cần bật là đúng kỳ
   vọng. *Xem .channel JSON* để thấy format Kafka của OSS.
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

## Broker thật Kafka/RabbitMQ/JMS (EVT-03)

Broker mặc định **tắt**; channel broker giữ `CONFIG_ONLY`, test-connection
trả `BLOCKED`. Bật từng broker bằng property server-side (credential chỉ
qua `secret://` resolve từ `spike.eventregistry.secrets.<name>` hoặc env
`EVENT_SECRET_<NAME>`, không ghi plain vào model):

```bash
# Kafka (broker local: docker compose -f docs/docker-compose.brokers.yml up -d kafka)
mvn spring-boot:run -Dspring-boot.run.arguments="\
  --spike.eventregistry.kafka.enabled=true \
  --spike.eventregistry.kafka.bootstrap-servers=localhost:9092"
# SASL nếu cần: --spike.eventregistry.kafka.security-protocol=SASL_SSL
#   --spike.eventregistry.kafka.sasl-mechanism=PLAIN
#   --spike.eventregistry.kafka.username=<user>
#   --spike.eventregistry.kafka.password-secret=secret://kafka-password
#   + env EVENT_SECRET_KAFKA_PASSWORD=<giá trị>

# RabbitMQ (docker compose ... up -d rabbitmq)
#   --spike.eventregistry.rabbit.enabled=true
#   --spike.eventregistry.rabbit.host=localhost --spike.eventregistry.rabbit.port=5672
#   --spike.eventregistry.rabbit.username=guest
#   --spike.eventregistry.rabbit.password-secret=secret://rabbit-password
#   + env EVENT_SECRET_RABBIT_PASSWORD=<giá trị>

# JMS Artemis (docker compose ... up -d artemis)
#   --spike.eventregistry.jms.enabled=true
#   --spike.eventregistry.jms.broker-url=tcp://localhost:61616
#   --spike.eventregistry.jms.username=artemis
#   --spike.eventregistry.jms.password-secret=secret://jms-password
#   Topic thay vì queue: --spike.eventregistry.jms.pub-sub-domain=true
```

Sau khi bật + restart: deploy lại channel broker (UI *Deploy version
mới*) để trạng thái thành `DEPLOYED` và listener chạy; *Test connection*
trả `OK`/`FAILED` thật. Gửi thử: tab *Test publish & Audit* → Mode
*Send (outbound)* chọn channel outbound broker; audit có `SENT`, channel
inbound cùng destination nhận lại sẽ có audit `RECEIVED` source `broker`
và process/case correlation chạy như internal.

Kafka advanced trong editor/options: `topicPattern`, `groupId` (trống =
`channelKey-tenant`), `clientIdPrefix`, `concurrency`,
`partitionOutputName`/`offsetOutputName`, `custom.<kafka-property>`,
`retryAttempts` + `retryTopicSuffix` + `deadLetterTopicSuffix` +
`retryBackoffDelay` + `autoCreateTopics=true`; outbound
`recordKeyField`/`recordKeyFixed`, `partitionField`/`partitionRoundRobin`.
RabbitMQ: `exchange`/`exchangeType`/`routingKey`/`declareQueue` (outbound),
`concurrency`/`exclusive`/`priority`/`ackMode` (inbound). JMS: `selector`,
`subscription` (durable, cần pub-sub-domain), `concurrency`.

### Test tự động broker

```bash
# JMS embedded in-VM (không Docker/socket) — chạy ngay, kể cả sandbox:
mvn test -Dtest=BrokerJmsEmbeddedTest

# Kafka embedded KRaft (không Docker, cần socket localhost + RAM):
mvn test -Dtest=BrokerKafkaEmbeddedTest -Dspike.broker.kafka.test=true

# RabbitMQ Testcontainers (cần Docker, tự skip khi không có):
mvn test -Dtest=BrokerRabbitTestcontainersTest
```

CloudAMQP (Little Lemur free) chỉ hợp smoke test tay RabbitMQ khi chưa có
Docker: lấy host/port/user/password từ console, đặt password qua env
`EVENT_SECRET_RABBIT_PASSWORD`, virtual-host theo tài khoản. Không dùng
broker online cho CI thường xuyên.

## EVT-06/07: SQS/SNS, Email, Camel (File/SQL)

Bật server-side rồi restart, deploy lại channel để trạng thái thành
`EXTERNAL_RUNTIME` (tắt = `CONFIG_ONLY`, test-connection/poll `BLOCKED`
kèm property cần bật, outbound audit `FAILED` — không fake SENT):

```bash
# AWS SQS/SNS (LocalStack: docker compose -f docs/docker-compose.brokers.yml up -d localstack)
#   --spike.eventregistry.aws.enabled=true
#   --spike.eventregistry.aws.region=us-east-1
#   --spike.eventregistry.aws.endpoint=http://localhost:4566   # LocalStack; bỏ khi AWS thật
# Channel options: region, endpoint (override theo channel),
#   credentialsSecretRef=secret://aws-... (giá trị accessKeyId:secretAccessKey[:token]
#   qua spike.eventregistry.secrets.<name> / EVENT_SECRET_<NAME>; trống = IAM role/default chain),
#   SQS inbound: maxMessages, waitTimeSeconds, visibilityTimeoutSeconds,
#   deletionPolicy=onSuccess|always|never, pollIntervalMs; FIFO: messageGroupId.
#   Destination SQS = queue name hoặc queue URL; SNS = topic ARN (outbound only),
#   options.subject.
# Poll tay: POST /api/event-registry/runtime/poll {"channelKey":"..."}
# (inbound SQS/Email cũng tự poll theo pollIntervalMs, mặc định 10s).

# Email (GreenMail local: docker compose ... up -d greenmail, IMAP 3143/SMTP 3025)
#   --spike.eventregistry.email.enabled=true
# Channel options: host, port, username, passwordSecretRef=secret://...,
#   ssl, startTls; outbound destination = to, options.from/subject;
#   inbound destination = folder (INBOX), onlyUnseen, markSeen,
#   deleteAfterFetch, maxMessages, pollIntervalMs.
# Body JSON -> payload event; body text -> payload {subject, body, from}.

# Camel File/SQL (FTP/SFTP/Azure Service Bus = config-only, BLOCKED trung thực)
#   --spike.eventregistry.camel.enabled=true
# Channel options.component=file|sql|ftp|sftp|azureServiceBus.
#   file: destination = thư mục; inbound pollIntervalMs/noop/includePattern,
#         outbound fileName template {eventKey}/{channelKey}/{timestamp}.
#   sql:  destination = bảng, jdbcUrl, jdbcUsername,
#         jdbcPasswordSecretRef=secret://..., inbound sqlQuery + onConsume
#         + dedupColumn, outbound sqlStatement với :#payloadJson / :#<field>.
```

Test tự động EVT-06/07:

```bash
# Validator + fake seam SQS/SNS/Email + Camel File/SQL thật (temp dir/H2)
# + trạng thái disabled BLOCKED — chạy ngay trong sandbox:
mvn test -Dtest=ExternalChannelValidatorTest,AwsEmailChannelTest,CamelChannelTest,ExternalChannelDisabledTest

# SQS/SNS dây thật qua LocalStack (cần Docker):
docker compose -f docs/docker-compose.brokers.yml up -d localstack
mvn test -Dtest=AwsLocalStackGateTest -Dspike.aws.localstack.test=true

# Rabbit channel qua AMQP 0-9-1 embedded (Qpid Broker-J, KHÔNG phải
# RabbitMQ; chứng minh adapter/listener/producer AMQP end-to-end):
mvn test -Dtest=BrokerRabbitQpidEmbeddedTest -Dspike.broker.rabbit.qpid.test=true
```

## Postman

Import `docs/flowable-channel-event.postman_collection.json`, biến
`baseUrl` mặc định `http://localhost:8080`.
