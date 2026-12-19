# Hạ tầng AWS cho Orchestrate Studio (flowable-spike)

Tài liệu này chốt tech stack và kiến trúc deploy lên AWS, đồng thời mô tả
code Terraform trong thư mục `infra/terraform/`. Trạng thái: **branch `infra` là nguồn deploy, đã đồng bộ code dev mới
nhất (styling + validation/event) ngày 2026-12-17, chưa apply lên AWS**.
Runbook: `infra/DEPLOY-DEV.md`.

## 1. Hiện trạng ứng dụng (căn cứ chọn stack)

- Backend: **một monolith Spring Boot 4.0.10 / Java 21 / Flowable OSS 8.0.0**,
  đóng gói thành 1 jar, chạy 1 process, nghe cổng 8080, API dưới `/api/**`.
  Không có microservice, không WebSocket/SSE.
- Frontend: **SPA React 19 + Vite + antd**, build ra static files, gọi API
  bằng đường dẫn tương đối `/api/...` (không hard-code host). Vì vậy frontend
  và API nên đứng sau **cùng một domain** để khỏi CORS và để cookie phiên
  BFF (OIDC Authorization Code + PKCE, session server-side) hoạt động tự nhiên.
- Database hiện tại: **H2 in-memory**, `spring.jpa.hibernate.ddl-auto=update`,
  chưa có PostgreSQL driver, chưa có Flyway. Đây là việc phải sửa ở code app
  trước khi deploy thật (mục 6).
- File upload của form: bytes đang lưu **trên filesystem local**
  (`spike.form.files.directory`, mặc định `./data/form-files`), metadata ở DB.
  Container là ephemeral nên phải chuyển sang object storage (mục 6).
- Tác vụ nền trong process: SLA timer poller (`@Scheduled` 1 giây), identity
  directory sync, dọn session. Session store đã có chế độ JDBC dùng chung DB
  nên nhiều instance dùng chung phiên được; nhưng các poller cần kiểm chứng
  cơ chế khóa/claim ở DB trước khi chạy >1 instance (mục 6).
- Identity: đã có OIDC (preset generic/Entra/Keycloak/Okta/WSO2/Cognito) và
  SAML; secret đọc qua `secret://` với backend AWS Secrets Manager đã có sẵn
  trong code (`spike.secrets.aws.*`).
- Channel/Event: Kafka/Rabbit/JMS/SQS/SNS/Email/Camel đều **tắt mặc định**,
  bật theo nhu cầu. Không cần dựng broker riêng ngay từ đầu.
- Chưa có: Dockerfile, actuator health endpoint (đường dẫn `/actuator/health`
  đã được khai trong public-paths nhưng chưa có dependency actuator),
  PostgreSQL/Flyway, CI/CD.

## 2. Tech stack AWS đã chọn

| Hạng mục | Chọn | Lý do |
|---|---|---|
| Region | `ap-southeast-1` (Singapore) | Gần Việt Nam nhất, đủ dịch vụ, Cognito test hiện tại cũng ở region này |
| Compute backend | **ECS Fargate** | 1 monolith, không cần Kubernetes; không tốn phí control plane như EKS, không phải vận hành node, scale theo task, tích hợp sẵn ALB/CloudWatch/IAM role |
| Load balancer | Application Load Balancer | Health check, rolling deploy, chỉ nhận traffic từ CloudFront |
| Database | **RDS PostgreSQL 17** | Flowable + JPA chạy tốt trên PostgreSQL; Multi-AZ cho prod, Single-AZ cho dev để tiết kiệm |
| Frontend | **S3 (private) + CloudFront (OAC)** | Static hosting rẻ, CDN toàn cầu, HTTPS sẵn; CloudFront route `/api/*` về ALB nên cùng domain |
| Container registry | ECR | Private, scan image khi push, lifecycle dọn image cũ |
| Object storage file upload | S3 bucket riêng | Thay filesystem local; versioning + mã hóa, truy cập bằng IAM task role |
| Secret | Secrets Manager | DB master password do RDS tự quản + rotate; secret app (OIDC client secret, SMTP...) đọc qua `secret://aws/...` sẵn trong code |
| Mạng | VPC 2 AZ: public (ALB, NAT) / private app (ECS) / private DB (RDS) | Backend và DB không có IP public; security group chỉ mở đúng luồng CloudFront → ALB → ECS → RDS |
| DNS + TLS | Không Route 53/domain riêng | Dùng trực tiếp CloudFront endpoint mặc định (`https://<id>.cloudfront.net`) với cert mặc định của CloudFront |
| Bảo vệ biên | AWS WAF | Gắn CloudFront (managed rules + rate limit) khi lên prod |
| Log/metric/alarm | CloudWatch Logs + Container Insights + Alarm → SNS | Đủ cho giai đoạn này; OpenTelemetry/X-Ray để giai đoạn sau |
| Email thông báo | SES (SMTP) | Module notification đã hỗ trợ SMTP; SES rẻ và không cần server mail |
| Hàng đợi/sự kiện (khi bật Channel) | SQS/SNS native | Code đã có adapter SQS/SNS; không dựng MSK/RabbitMQ riêng trừ khi khách yêu cầu broker của họ |
| Identity | OIDC IdP hiện có (Cognito là một lựa chọn) | Không khóa vào Cognito; preset đã hỗ trợ nhiều IdP |
| IaC | **Terraform** (state S3 + khóa DynamoDB) | Theo yêu cầu; module hóa theo trách nhiệm |
| CI/CD | GitHub Actions + **OIDC vào AWS IAM role** | Không lưu access key dài hạn trong GitHub; build/test → push ECR → terraform plan/apply có duyệt → deploy ECS + sync S3/CloudFront |

### Vì sao không EKS

EKS hợp khi có nhiều microservice, cần hệ sinh thái Kubernetes (Helm, service
mesh, operator) hoặc đội đã quen k8s. Dự án này là 1 monolith + 1 SPA: EKS
thêm phí control plane, node group, ingress controller, cert-manager,
external-secrets... mà không đổi lại giá trị tương xứng. Nếu sau này tách
service (vd Inspect/Search, worker riêng), ECS vẫn chạy thêm service được;
chỉ cân nhắc EKS khi thật sự cần Kubernetes.

### Không dựng ở giai đoạn này

- ElastiCache/Redis: session đã dùng JDBC store dùng chung DB.
- MSK/RabbitMQ: broker của Channel/Event tắt mặc định; khi cần ưu tiên SQS/SNS.
- OpenSearch: để dành cho Inspect/Search khi làm epic đó.
- API Gateway: ALB + CloudFront đã đủ cho API nội bộ sau đăng nhập.

## 3. Kiến trúc

```text
Người dùng
   │ HTTPS
   ▼
CloudFront ──────────────┬─ /* (static) ──► S3 frontend (private, OAC)
   │                     └─ /api/* ──────► ALB (public subnet, chỉ nhận từ CloudFront)
   │                                            │
   │                                            ▼
   │                                     ECS Fargate service (private subnet)
   │                                       Spring Boot + Flowable
   │                                            │
   │                          ┌─────────────────┼──────────────────┐
   │                          ▼                 ▼                  ▼
   │                    RDS PostgreSQL    S3 form-files    Secrets Manager
   │                    (private DB)      (upload)         (secret app + DB)
   ▼
CloudFront endpoint mặc định (HTTPS) · WAF (prod) · CloudWatch (log/alarm)
GitHub Actions ──OIDC──► IAM role ──► ECR / Terraform apply / ECS deploy
```

Điểm đáng chú ý:

- CloudFront là cửa duy nhất: ALB chỉ chấp nhận kết nối từ dải IP
  origin-facing của CloudFront (managed prefix list), người dùng không gọi
  thẳng ALB được.
- `/api/*` qua CloudFront tắt cache, forward cookie + header (trừ Host) để
  phiên BFF và Authorization hoạt động; static thì cache dài hạn, `index.html`
  không cache.
- SPA fallback bằng CloudFront Function: đường dẫn không có đuôi file và
  không bắt đầu `/api/` được rewrite về `/index.html` (không dùng custom
  error response vì nó sẽ nuốt cả lỗi 404 của API).

## 4. Môi trường và chi phí ước lượng

Hai môi trường dùng chung module, khác biến số:

| | dev | prod |
|---|---|---|
| ECS task | 1 task, 1 vCPU / 2 GB | ≥2 task, autoscaling CPU/mem |
| RDS | Single-AZ, instance nhỏ (Graviton) | Multi-AZ, backup dài hơn, deletion protection |
| NAT gateway | 1 | 1 mỗi AZ |
| WAF | tắt | bật |
| Endpoint | CloudFront endpoint mặc định | CloudFront endpoint mặc định |

Chi phí **ước lượng thô** (chưa gồm traffic lớn, cần kiểm chứng bằng AWS
Pricing Calculator trước khi apply): dev khoảng **165–215 USD/tháng** theo
sizing mặc định hiện tại (bảng chi tiết ở `DEPLOY-DEV.md` mục 8), prod
nhỏ khoảng **250–450 USD/tháng**. Khoản cố định đáng kể nhất là NAT gateway,
ALB và RDS Multi-AZ; Fargate/S3/CloudFront theo dùng thực tế.

## 5. Cấu trúc Terraform

```text
infra/
  README.md                  <- tài liệu này
  .gitignore                 <- chặn tfstate/tfvars/.env khỏi git
  .env.example               <- tên biến môi trường, không chứa giá trị thật
  terraform/
    bootstrap/               <- chạy 1 lần: bucket state + bảng khóa + GitHub OIDC role
    modules/
      network/               <- VPC, subnet 2 AZ, IGW, NAT, route, S3 endpoint
      database/              <- RDS PostgreSQL, subnet group, security group
      backend/               <- ECR, ECS cluster/service/task, ALB, IAM role,
      │                         Secrets Manager, S3 form-files, log, alarm
      frontend/              <- S3 + CloudFront + OAC + SPA rewrite function
      channel-test/          <- SQS/SNS/MSK test Channel/Event (tắt mặc định)
      ses-mail/              <- SES SMTP sender cho notification
      quickwit/              <- Quickwit audit index: ECS Fargate single-node,
      │                         splits S3, metastore trên RDS hiện có,
      │                         Cloud Map private DNS, bootstrap task
    envs/
      dev/                   <- ghép module cho môi trường dev
      (prod/ thêm khi chốt sizing)
  recover-dev.sh             <- phục hồi sau nuke + mirror/bootstrap Quickwit
  quickwit-bootstrap.py      <- chạy one-off task tạo role/db metastore (boto3)
Dockerfile                   <- multi-stage build backend (ở gốc repo)
.dockerignore
```

Nguyên tắc: mỗi module một trách nhiệm; secret không nằm trong code/tfvars
(DB password do RDS quản trong Secrets Manager, secret app tạo rỗng rồi điền
ngoài Terraform); biến số môi trường nằm ở `envs/<env>/terraform.tfvars`
(file này bị gitignore, chỉ commit `terraform.tfvars.example`).

## 6. Việc phải sửa ở code app trước khi deploy thật

Đã làm (chi tiết + bằng chứng test: `docs/platform-aws-status.md`):

1. ~~**PostgreSQL**~~: driver + profile `postgres` (datasource từ env,
   Terraform bơm `SPRING_PROFILES_ACTIVE=postgres`); mặc định vẫn H2 cho dev/test.
2. ~~**Migration**~~: Flyway baseline V1 cho toàn bộ bảng app,
   `ddl-auto=validate` ở profile postgres; bảng engine Flowable vẫn do
   `database-schema-update` của engine quản, không chồng chéo.
3. ~~**File upload → S3**~~: `FormFileStorage` hai implementation
   filesystem/S3, chọn bằng `FORM_FILES_STORAGE=s3` (Terraform đã bơm),
   credential theo IAM task role.
4. ~~**Health endpoint**~~: actuator chỉ expose health/info,
   `/actuator/health` + readiness/liveness không cần auth.

Còn lại:
5. **Poller nhiều instance**: kiểm chứng SLA poller/identity sync có claim
   an toàn ở DB không; trước khi chắc chắn, giữ `desired_count = 1`.
6. **Identity prod**: bật `SPIKE_IDENTITY_MODE=oidc`, khai issuer/client,
   redirect URI theo CloudFront endpoint, `OIDC_SESSION_COOKIE_SECURE=true`.
   Lưu ý: tạo lại distribution sẽ đổi endpoint, phải cập nhật redirect URI ở IdP.
   Không dùng `dev-header` ngoài local.
7. **Cấu hình qua env**: `spike.customer-service.base-url` (stub local),
   broker, SMTP/SES... chuyển hết sang biến môi trường theo môi trường.

## 7. Credential và cách chạy Terraform

- **Không commit access key** vào git, `.env` hay tfvars. `.env` chỉ dùng ở
  máy cá nhân và đã bị gitignore; repo chỉ có `.env.example` chứa tên biến.
- Cách khuyến nghị: **IAM Identity Center (SSO)** cho người chạy tay
  (`aws configure sso`, credential ngắn hạn) và **GitHub Actions OIDC** cho
  CI/CD (bootstrap tạo role, không cần access key trong GitHub).
- Access key dài hạn đã gửi qua chat nên được **deactivate/rotate** sau khi
  chuyển sang SSO/OIDC; key từng lộ trong lịch sử chat không nên dùng lâu dài
  cho hạ tầng.
- Thứ tự chạy: `bootstrap/` (1 lần, state local rồi chuyển state lên S3) →
  điền `envs/dev/terraform.tfvars` từ file example → `terraform plan` xem kỹ
  → `apply` khi đã duyệt chi phí. Chưa apply trong đợt dựng đầu tiên này.

## 8. Quyết định còn chờ chốt

1. IdP cho bản deploy đầu: Cognito sẵn có hay IdP khác.
2. Sizing prod và ngân sách tháng chấp nhận được.
3. Có bật WAF/SES/SQS-SNS ngay từ dev không, hay để prod.
