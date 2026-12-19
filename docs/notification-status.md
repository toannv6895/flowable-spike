# Notification — trạng thái hợp nhất (16/12/2026)

Một module, một queue, một cấu hình SMTP cho toàn platform. Trước đây có hai
bản song song: dev có queue/approval/automation nhưng gửi qua
`spike.notification.smtp-enabled` + `spring.mail.*`; nhánh sla có SMTP thật
`spike.notification.mail.*` + `secret://` nhưng gửi thẳng, không queue, và
SLA ở dev chỉ ghi audit. Nay hợp nhất trong dev copy như sau.

## Thiết kế

- **Namespace SMTP duy nhất: `spike.notification.mail.*`** (chuẩn của nhánh
  sla): `enabled, host, port, from, username-secret, password-secret,
  starttls, ssl, local-host` (+ timeouts trong code). Credential chỉ nhận
  `secret://name`, resolve từ `spike.notification.secrets.<name>` hoặc env
  `NOTIFICATION_SECRET_<NAME>`; giá trị plain bị từ chối, secret không vào
  log/audit (detail lỗi được scrub). Đã bỏ hẳn `smtp-enabled`,
  `spike.notification.from` và `spring.mail.*` — không còn JavaMailSender
  bean từ Boot autoconfig; `SmtpEmailSender` tự dựng `JavaMailSenderImpl`.
  Key ngoài mail duy nhất còn lại: `spike.notification.approval-base-url`.
- **Layout layered của dev giữ nguyên**, phần sla xếp vào đúng tầng:
  - `notification/domain`: `EmailMessage`, `EmailSendResult` (+ statuses,
    defaults, error codes cũ).
  - `notification/application`: `EmailSender` (port), `NotificationProperties`
    (mail lồng nhau + `approvalBaseUrl`), `NotificationService` (queue),
    `ApprovalLinkService`, `LifecycleAutomationTask`.
  - `notification/infrastructure`: `SmtpEmailSender`,
    `NotificationSecretResolver`, `NotificationConfiguration` (bean
    `EmailSender` duy nhất), `persistence/` (queue + approval link).
- **Queue chung** (`notification_email_queue`): Lifecycle automation
  (source `lifecycleAutomationTask`, render template `${var}`), SLA email
  action (source `sla`, body đã render bởi SLA executor nên queue nguyên
  văn qua `enqueueRendered`, không render lần hai), API test-send
  (source `api-test`) đều ghi row trước rồi gửi qua cùng `EmailSender`.
  Mapping kết quả trung thực: `SENT` → row SENT; mail tắt (mặc định
  `enabled=false`) → row nghỉ ở QUEUED, nhìn thấy được, không mất;
  lỗi cấu hình/secret/SMTP → row FAILED kèm detail đã scrub. Enqueue không
  throw vì lỗi SMTP nên case step/SLA action không phụ thuộc mail server.
- **SLA**: `SlaEmailNotificationSender` thay `AuditNotificationSender`
  (audit-only, đã xóa local — lưu ý snapshot push không xóa được file trên
  GitHub, cần xóa tay ở repo nếu file đã từng được push). Audit SLA vẫn ghi
  `EMAIL_SENT`/`EMAIL_QUEUED`/`EMAIL_FAILED`, detail kèm `queueId` để tra
  row trong queue (`GET /api/notifications/emails`). Queue row có thêm cột
  `cc_addresses`, `body_type` (html/text) để SLA không mất cc/định dạng;
  `EmailView` API trả thêm hai field này (additive).
- Khác biệt hành vi so với dev cũ: bật mail mà thiếu `from`/`host` giờ là
  FAILED rõ ràng (chuẩn sla), không còn fallback `no-reply@example.com` /
  `spring.mail.username`. SLA không có người nhận: vẫn có queue row FAILED
  + audit `EMAIL_FAILED` (trước đây chỉ audit).

## Chưa làm

- Retry tự động cho row FAILED/QUEUED khi SMTP bật lại (hiện gửi một lần
  lúc enqueue; row nghỉ QUEUED cần vận hành xử lý).
- Template email dùng chung, đính kèm, bounce/webhook.
- Chứng minh SMTP với server thật ngoài sandbox (socket Java localhost bị
  chặn dữ liệu trong sandbox; test hội thoại SMTP tự skip, chạy ở máy
  dev/CI).

## Test (16/12/2026, offline)

`LifecycleAutomationTest` 7 + `SlaEmailNotificationSenderTest` 1 +
`SmtpEmailSenderTest` 7 = 15 run, 0 fail, 1 skipped (SMTP socket BLOCKED
sandbox), BUILD SUCCESS; `test-compile` toàn suite PASS.

## Amazon SES sender (19/12/2026)

- Terraform module `infra/terraform/modules/ses-mail`: SES email identity
  `tona6895@gmail.com` (ap-southeast-1), IAM user chỉ
  `ses:SendEmail`/`ses:SendRawEmail` trên identity đó, SMTP credentials
  trong Secrets Manager, backend nhận `NOTIFICATION_MAIL_*` +
  `secret://smtp-username`/`secret://smtp-password` qua ECS secret
  injection. Không credential plaintext trong repo.
- SES đang ở sandbox (chưa production access): chỉ gửi được tới địa chỉ
  đã verified. Identity cần chủ hộp thư bấm link xác minh Amazon gửi tới
  trước khi gửi thật được; production access là bước riêng.
