# Test Channel/Event thật trên AWS dev: SQS + SNS + MSK

Ngày chuẩn bị: 2026-12-17. Trạng thái: **CHƯA apply, CHƯA push, chưa dùng credential nào.**
Olivia đã duyệt phạm vi: test cả 3, xong destroy riêng MSK để tránh phí.

## 0. Base và cảnh báo rebase

- Thư mục này là bản copy `infra/terraform` từ cây `~/workspace/flowable-spike-infra-sync`
  (snapshot cũ, infra 4920543-era), **loại trừ** tfstate/backend.hcl/tfplan.
  Provider cache `.terraform` copy theo (aws 5.100.0; random 3.9.1 tải thêm lúc init).
- Branch `infra` trên GitHub đã tới 2924e4e và một chat khác đang chạy batch UI fix
  sẽ push main/infra. **Khi apply thật: rebase/đối chiếu phần thay đổi dưới đây lên
  infra head mới nhất**, không apply thẳng từ bản copy này.
- Thay đổi so với base (diff đã kiểm): thêm `modules/channel-test/` (3 file);
  sửa `modules/backend/{main,variables,outputs}.tf` (extra_secrets/extra_secret_arns/
  task_role_name); sửa `envs/dev/{main,variables,outputs}.tf` (2 toggle + module +
  outputs); `.terraform.lock.hcl` thêm provider random.
- `terraform fmt -check -recursive` PASS; `terraform init -backend=false` +
  `terraform validate` (envs/dev) **PASS** ngày 2026-12-17. Chưa `plan` được vì
  không có credential/state thật — plan là bước bắt buộc khi có credential.

## 1. BLOCKER code phải sửa trước test MSK (không sửa trong bản chuẩn bị này)

`BrokerConfiguration.kafkaCommonConfig` hardcode JAAS login module:

```java
"org.apache.kafka.common.security.plain.PlainLoginModule required username=... password=...;"
```

`PlainLoginModule` chỉ dùng cho SASL/PLAIN. MSK SASL/SCRAM (SCRAM-SHA-512) cần
`org.apache.kafka.common.security.scram.ScramLoginModule`. Giữ nguyên code hiện tại
thì Kafka client sẽ fail xác thực với MSK dù Terraform/env đúng hết.

Fix đề xuất (batch riêng trên branch đúng, kèm test): chọn login module theo
`saslMechanism` — `SCRAM-*` → ScramLoginModule, `PLAIN` → PlainLoginModule —
và escape `"`/`\` trong username/password khi dựng JAAS. SQS/SNS không bị ảnh hưởng,
test được ngay cả khi chưa fix Kafka.

Điểm code khác đã kiểm chứng:

- SQS/SNS: channel không có `credentialsSecretRef` → AWS SDK default chain → IAM
  task role. Không cần access key. Region: option `region` của channel, không có thì
  `spike.eventregistry.aws.region` (Terraform set `ap-southeast-1` qua env).
- Secret Kafka: `password-secret=secret://msk-password`, `EventSecretResolver` đọc
  env `EVENT_SECRET_MSK_PASSWORD`; Terraform inject qua ECS `secrets`
  (valueFrom `<arn>:password::`), không plain env, không output giá trị.
- Env relaxed-binding Spring Boot: `SPIKE_EVENTREGISTRY_AWS_ENABLED`,
  `SPIKE_EVENTREGISTRY_AWS_REGION`, `SPIKE_EVENTREGISTRY_KAFKA_ENABLED`,
  `SPIKE_EVENTREGISTRY_KAFKA_BOOTSTRAP_SERVERS`,
  `SPIKE_EVENTREGISTRY_KAFKA_SECURITY_PROTOCOL` (=SASL_SSL),
  `SPIKE_EVENTREGISTRY_KAFKA_SASL_MECHANISM` (=SCRAM-SHA-512),
  `SPIKE_EVENTREGISTRY_KAFKA_USERNAME`, `SPIKE_EVENTREGISTRY_KAFKA_PASSWORD_SECRET`.
  (Cần xác nhận thực tế sau redeploy: channel hết CONFIG_ONLY, test-connection OK.)
- KafkaAdmin của app `autoCreate=false` → MSK configuration bật
  `auto.create.topics.enable=true`, `default.replication.factor=2` (2 broker),
  retention 24h. Chỉ hợp lý cho cluster test throwaway.
- SQS dedup: dedupKey = SQS messageId; redelivery cùng messageId → audit DUPLICATE,
  không deliver lại (đã có test fake-seam). `deletionPolicy` mặc định `onSuccess`.
- Async executor đang tắt: event correlation tạo process qua job; khi verify process
  instance có thể phải chờ job chạy (kiểm chứng thực tế trên AWS, ghi lại hành vi).

## 2. Thiết kế Terraform

Module mới `modules/channel-test`, 2 toggle độc lập, **mặc định false cả hai**
(plan với mặc định phải không tạo resource channel-test, không diff env ECS):

- `enable_channel_test=true`:
  - SQS queue `orchestrate-dev-channel-test` (visibility 60s, retention 4 ngày,
    long-poll 5s) + DLQ `-dlq` (retention 14 ngày), redrive `maxReceiveCount=3`.
  - SNS topic cùng tên + subscription sqs vào queue trên, `raw_message_delivery=true`
    (body giữ nguyên JSON event) + queue policy chỉ cho đúng topic gửi.
  - IAM policy gắn ECS task role, least-privilege đúng các call của
    `AwsSdkChannelClient`: sqs Send/Receive/Delete/GetQueueAttributes trên đúng queue,
    sns Publish/GetTopicAttributes trên đúng topic. Riêng `sqs:GetQueueUrl` không có
    resource-level permission nên để `*` (chỉ lookup theo tên; bỏ được nếu channel
    dùng queue URL làm destination).
  - ECS env: `SPIKE_EVENTREGISTRY_AWS_ENABLED=true`, `..._AWS_REGION=ap-southeast-1`.
- `enable_msk=true` (độc lập, bật khi test Kafka):
  - MSK provisioned 2 broker `kafka.t3.small`, private app subnet 2 AZ, storage
    10 GB/broker, Kafka 3.6.0 (xác nhận version hỗ trợ mới nhất ở ap-southeast-1
    trước apply), TLS client-broker + in-cluster, SASL/SCRAM.
  - Security group riêng: ingress 9096 **chỉ** từ ECS task SG.
  - SCRAM secret: KMS customer-managed key (MSK bắt buộc, không dùng key
    aws/secretsmanager), secret tên `AmazonMSK_orchestrate-dev-channel-test`,
    password `random_password` 32 ký tự không special (tránh escape JAAS),
    `aws_msk_scram_secret_association`. Giá trị nằm trong tfstate S3 — cùng mức
    tin cậy với RDS master secret; không ghi ra file/output/log.
  - ECS env Kafka như mục 1 + ECS secret `EVENT_SECRET_MSK_PASSWORD`;
    execution role được thêm quyền đọc đúng secret đó (backend `extra_secret_arns`).
- Outputs: queue URL/ARN, DLQ URL, topic ARN, MSK bootstrap SASL/SCRAM. Không output password.
- Chi phí: SQS/SNS ~0. MSK 2× t3.small ap-southeast-1 ~$0.0578/broker/giờ
  ≈ **$84/tháng + storage nếu để chạy**, ~$2.8/ngày. KMS key ~$1/tháng nếu quên destroy
  (destroy cùng enable_msk; KMS có deletion window 7 ngày).

Backend module: thêm `extra_secrets` (map env→valueFrom) merge vào container
`secrets`, `extra_secret_arns` merge vào execution-role policy, output
`task_role_name`. Không đổi hành vi khi để mặc định rỗng.

## 3. Trình tự apply (khi có credential của Olivia)

1. Rebase thay đổi lên infra head mới nhất (sau batch UI), quét credential trước
   mọi push (quy tắc tuyệt đối), push branch infra nếu Olivia duyệt.
2. Fix ScramLoginModule (mục 1) + build/push image backend mới lên ECR, cập nhật
   `image_tag` — nếu chỉ test SQS/SNS trước thì image hiện tại đủ.
3. `terraform init -backend-config=backend.hcl` (state S3 bootstrap như lần deploy).
4. `terraform plan` với mặc định (cả 2 toggle false): kỳ vọng **no changes** ngoài
   diff do rebase/image_tag. Có diff lạ → dừng, đối chiếu trước.
5. `terraform plan -var enable_channel_test=true -var enable_msk=true`: kiểm tra
   danh sách tạo mới đúng mục 2 (queue, DLQ, topic, subscription, queue policy,
   IAM policy, MSK cluster/config/SG, KMS, secret+version, SCRAM association,
   ECS task definition revision mới + service update). Không resource nào bị
   destroy/replace ngoài task definition. MSK tạo mất ~15–30 phút (ước lượng).
6. Apply đúng plan đã duyệt. Ghi outputs (queue URL, topic ARN, bootstrap).
7. Chờ ECS rollout COMPLETED, app qua CloudFront load lại, seed data còn nguyên.
   Kiểm tra log backend không lỗi broker/secret resolve.

## 4. Tạo channel và test (API)

Base: `https://d1mlwwhdev50w6.cloudfront.net/api/event-registry`
Header (dev-header mode): `X-User: olivia`, `X-Tenant: default`,
`X-Groups: access-events,access-channels`. Event seed `loanApproved` đã có
(payload: loanId string correlation, approvedBy, amount double, source header).
Dùng loanId duy nhất mỗi lần chạy, ví dụ `L-AWS-<timestamp>`, để audit/correlation
không lẫn dữ liệu cũ. `<QUEUE_URL>`/`<TOPIC_ARN>` lấy từ terraform output.

Tạo + deploy channel = `POST /channels` (deploy ngay khi tạo, như test LocalStack).
Schema đúng `ChannelDefinition`:

```json
{"key":"awsSqsOutbound","name":"awsSqsOutbound","tenantId":"default",
 "direction":"outbound","type":"sqs","eventKey":"loanApproved",
 "destination":"<QUEUE_URL>","format":"json",
 "eventKeyDetectionMode":"fixed","eventKeyDetectionValue":"loanApproved",
 "tenantDetectionMode":"fixed","tenantDetectionValue":"default",
 "payloadMappings":[],"authMode":"none","options":{"region":"ap-southeast-1"}}
```

```json
{"key":"awsSqsInbound","name":"awsSqsInbound","tenantId":"default",
 "direction":"inbound","type":"sqs","eventKey":"loanApproved",
 "destination":"<QUEUE_URL>","format":"json",
 "eventKeyDetectionMode":"fixed","eventKeyDetectionValue":"loanApproved",
 "tenantDetectionMode":"fixed","tenantDetectionValue":"default",
 "payloadMappings":[],"authMode":"none",
 "options":{"region":"ap-southeast-1","pollIntervalMs":"600000",
            "maxMessages":"10","waitTimeSeconds":"5","deletionPolicy":"onSuccess"}}
```

`pollIntervalMs` lớn để chủ động poll bằng API khi test (tránh auto-poll nuốt
message trước khi kiểm tra queue). Sau test, nếu giữ channel thì deploy version
mới với poll interval bình thường hoặc xóa channel test.

```json
{"key":"awsSnsOutbound","name":"awsSnsOutbound","tenantId":"default",
 "direction":"outbound","type":"sns","eventKey":"loanApproved",
 "destination":"<TOPIC_ARN>","format":"json",
 "eventKeyDetectionMode":"fixed","eventKeyDetectionValue":"loanApproved",
 "tenantDetectionMode":"fixed","tenantDetectionValue":"default",
 "payloadMappings":[],"authMode":"none","options":{"region":"ap-southeast-1"}}
```

```json
{"key":"mskLoanInbound","name":"mskLoanInbound","tenantId":"default",
 "direction":"inbound","type":"kafka","eventKey":"loanApproved",
 "destination":"loan-msk-events","format":"json","payloadMappings":[],
 "authMode":"none","options":{"concurrency":"1","recordKeyField":"loanId"}}
{"key":"mskLoanOutbound","name":"mskLoanOutbound","tenantId":"default",
 "direction":"outbound","type":"kafka","eventKey":"loanApproved",
 "destination":"loan-msk-events","format":"json","payloadMappings":[],
 "authMode":"none","options":{"recordKeyField":"loanId"}}
```

(Kafka channel trong test embedded để detection null; nếu validator đòi fixed
thì bổ sung như SQS. Retry/DLT: thêm options `retryAttempts=2`,
`retryTopicSuffix=-retry`, `deadLetterTopicSuffix=-dlt`, `retryBackoffDelay=1000`,
`autoCreateTopics=true` cho inbound nếu test luôn nhánh đó.)

Kịch bản + tiêu chí PASS:

| # | Bước | PASS khi |
|---|---|---|
| 1 | `POST /channels/{key}/test-connection` cho SQS/SNS/Kafka inbound | `status=OK` (SQS trả queue ARN, SNS topic ARN, Kafka describeCluster OK). BLOCKED = flags/env chưa ăn; FAILED = IAM/SG/auth |
| 2 | SQS outbound: `POST /runtime/send {"channelKey":"awsSqsOutbound","payload":{"loanId":"L-AWS-1","approvedBy":"olivia","amount":9000}}` | response SENT; message thấy trong queue (AWS console/CLI receive, hoặc bước 3 poll ra); audit SENT |
| 3 | SQS inbound: `POST /runtime/poll {"channelKey":"awsSqsInbound"}` | status OK, received ≥1; `GET /runtime/audit?eventKey=loanApproved` có RECEIVED source `sqs` chứa loanId; message bị xóa khỏi queue (onSuccess) |
| 4 | Correlation: kiểm tra process `loanEventProcess` instance có variable loanId = L-AWS-1 (Work UI/API runtime) | đúng 1 instance; ghi nhận độ trễ do async job nếu có |
| 5 | Dedup: gửi lại cùng message (send lại cùng payload không đủ — dedup theo messageId; dùng CLI send 2 lần cùng nội dung thì messageId khác. Muốn chứng minh DUPLICATE thật: tạm set deletionPolicy=never ở version channel test riêng, poll 2 lần sau visibility timeout) | lần 2 audit DUPLICATE, không tạo thêm process. Nếu không làm được gọn thì ghi PARTIAL, đã có fake-seam test |
| 6 | SNS outbound: `POST /runtime/send` channel awsSnsOutbound, loanId L-AWS-2 | SENT; message tới queue qua subscription (raw body = JSON event); poll inbound ra RECEIVED chứa L-AWS-2; audit SENT+RECEIVED |
| 7 | Kafka/MSK: test-connection OK; send qua mskLoanOutbound loanId L-AWS-3 | SENT; audit RECEIVED source `broker` chứa L-AWS-3 trong ~60s; process loanEventProcess đúng 1 instance |
| 8 | Kafka retry/DLT (tùy chọn): publish raw invalid JSON vào topic bằng CLI trong VPC/ECS exec nếu có đường; ngoài VPC không vào được MSK | message vào `loan-msk-events-dlt`. Không có đường publish raw thì ghi BLOCKED/PARTIAL trung thực |
| 9 | DLQ SQS (tùy chọn): gửi message JSON hỏng vào queue bằng CLI, poll với deletionPolicy onSuccess | message không bị xóa, sau 3 receive vào DLQ; kiểm tra DLQ depth =1 rồi purge DLQ. Cần credential CLI của Olivia |

Mỗi bước lưu evidence: request/response, audit rows, screenshot Work nếu qua UI,
pageerror count nếu browser test. PASS/FAIL/BLOCKED tách riêng, không gộp.

## 5. Destroy MSK + xác nhận hết phí

1. Xóa/disable channel Kafka test trong app trước (tránh listener retry spam log
   sau khi cluster mất), hoặc chấp nhận log lỗi tới lần redeploy kế.
2. `terraform plan -var enable_channel_test=true -var enable_msk=false`:
   kỳ vọng destroy đúng MSK cluster/config/SG/KMS/secret/association + ECS task
   definition revision bỏ env/secret Kafka. **Không** đụng queue/topic/RDS/ECS service.
3. Apply, chờ ECS rollout xong, app vẫn sống, SQS/SNS channel vẫn test-connection OK.
4. Xác nhận: `aws kafka list-clusters` không còn cluster; console Billing/Cost
   Explorer hôm sau không còn dòng MSK broker-hours (KMS key pending deletion 7 ngày,
   phí ~$1/tháng tỉ lệ theo ngày). Ghi ngày giờ destroy vào báo cáo.
5. SQS/SNS giữ lại (gần như 0 phí) hay tắt luôn `enable_channel_test=false`:
   hỏi Olivia; mặc định đề xuất tắt cả hai sau khi test xong để dev sạch,
   bật lại chỉ 1 apply.

## 6. Rollback khi lỗi

- Apply lỗi giữa chừng: chạy lại plan, đối chiếu state; MSK tạo dở thì chờ ACTIVE
  hoặc destroy bằng enable_msk=false. Không sửa state tay trừ khi plan chứng minh kẹt.
- ECS rollout fail (env/secret sai): service giữ task cũ nếu deployment circuit
  breaker/rollback hoạt động — kiểm chứng thực tế; sửa env rồi apply lại, hoặc
  tắt toggle để về task definition trước.
- Channel test gây process/audit rác: xóa channel definition qua API
  (`DELETE /channels/{key}`), dữ liệu test nhận diện bằng loanId prefix `L-AWS-`.
- Mọi rollback đều qua plan trước, không destroy tay trên console (lệch state).

## 7. Còn chờ Olivia / chưa chắc chắn

1. **Credential AWS** (transient như lần deploy, không lưu, rotate sau — hoặc SSO):
   chưa có thì không plan/apply/test/destroy được gì. Đây là chặn chính.
2. Fix ScramLoginModule + image mới cho MSK (mục 1) — cần batch code riêng,
   không nằm trong bản chuẩn bị Terraform này.
3. Rebase lên infra head mới nhất sau batch UI + quét credential trước push.
4. Chưa chắc chắn, kiểm chứng khi apply: Kafka version 3.6.0 còn được MSK
   ap-southeast-1 hỗ trợ; thời gian tạo MSK; relaxed-binding env ăn thật;
   hành vi async job cho correlation; SCRAM association với secret recovery_window=0;
   plan mặc định có thật sự no-diff sau rebase hay không.
5. Quyết định sau test: giữ hay tắt SQS/SNS test resources; channel test trong app
   giữ làm seed demo hay xóa.

## 8. Kết quả thực tế 2026-12-17/18

- 2026-12-17 tối: plan mặc định "No changes" (AWS khỏe, không cần recover).
  Apply tạo SQS/DLQ/SNS/IAM/KMS/secret; MSK fail lần đầu vì Kafka 3.6.0 không
  còn hỗ trợ broker standard ở ap-southeast-1 → đổi **3.8.x**, MSK tạo xong
  (~25 phút). ECS task mới không lên: execution role thiếu `kms:Decrypt`
  (đã fix Terraform `extra_kms_key_arns`), sau đó jar trong image quyền 0600
  root vs user 1000. Olivia đổi thứ tự: SQS/SNS trước, MSK sau.
- Đêm 2026-12-17/18: **nuke ngoài xóa gần như toàn bộ dev** (ECR, ECS, RDS,
  SQS, SNS, MSK, VPC/network, ALB, secrets, bảng lock DynamoDB). Còn lại S3
  buckets (gồm tfstate), CloudFront, frontend/form-files, IAM roles và RDS
  parameter group. Bài học: tag DoNotNuke không bảo vệ được DynamoDB lock
  table; cân nhắc S3 native lockfile (cần Terraform 1.11+, máy đang 1.9.8).
- Recover 2026-12-18: tạo lại lock table từ bootstrap; Terraform provider lỗi
  EOF khi refresh resource EC2 đã bị xóa → gỡ 60 resource đã mất khỏi state,
  import lại IAM roles + parameter group còn sót, plan 50 tạo/2 sửa/0 destroy,
  apply dựng lại toàn bộ (RDS seed lại từ đầu, CloudFront endpoint giữ nguyên).
- Image: registry ngoài (Docker Hub/Public ECR) timeout từ máy Muse, base ECR
  cũ bị nuke → đóng image từ JDK 21 local + jar 0644 trên nền rỗng
  (`crane append --oci-empty-base` + mutate entrypoint/user/workdir), kèm
  glibc libs, /bin/sh, wget cho healthcheck và thư mục /tmp 1777.
  Tag chạy thật: `channel-test-20261217k`. ECS rollout COMPLETED, frontend sync.
- **SQS PASS** (2026-12-18): test-connection OK; send SENT, queue depth 1;
  poll RECEIVED source `sqs`, depth về 0 (deletionPolicy onSuccess).
- **SNS PASS**: test-connection OK; send SENT, message qua subscription raw
  vào queue depth 1; poll RECEIVED source `sqs`, depth về 0.
- **Correlation PASS**: đúng 2 instance `loanEventProcess` tương ứng 2 loanId
  test, startTime khớp audit RECEIVED.
- **MSK: chưa test** — cluster bị nuke trước khi test, phí MSK đã dừng.
  Tạo lại cần ~25 phút + chi phí ~$2.8/ngày; chờ Olivia quyết định.
- Dedup/DLQ: chưa test thật (PARTIAL, đã có fake-seam test).
- **MSK PASS + đã destroy** (2026-12-18): không có cluster có sẵn trong
  account nên tạo mới (Kafka 3.8.x, SASL/SCRAM); apply bị ngắt do runtime
  restart, cluster vẫn CREATING → chờ ACTIVE, force-unlock state, import
  cluster, apply nốt SCRAM association + ECS env. Test: test-connection OK
  cả inbound/outbound, send SENT, audit RECEIVED source `broker` trong ~2s,
  thêm đúng 1 `loanEventProcess`. Sau test xóa channel Kafka, apply
  `enable_msk=false`: destroy 9 (cluster/config/SG/KMS/secret/association/
  password + task definition cũ), xác nhận `list-clusters` rỗng, app vẫn
  sống, SQS test-connection vẫn OK. KMS key pending deletion 7 ngày.
