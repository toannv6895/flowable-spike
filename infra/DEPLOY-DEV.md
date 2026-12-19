# Runbook deploy dev lên AWS

Trạng thái: **chưa apply**. Branch nguồn deploy: **`infra`** (chứa code dev
mới nhất + Terraform + app readiness; xem mục đồng bộ trong
`docs/platform-aws-status.md`). Không dùng access key dài hạn: người chạy
tay dùng IAM Identity Center (SSO), CI dùng GitHub Actions OIDC.
Access key từng gửi qua chat phải deactivate/rotate trước khi deploy.

## 0. Điều kiện trước khi bắt đầu

- [ ] Olivia duyệt chi phí ước lượng (mục 8) và sizing dev.
- [ ] Chốt IdP đầu tiên (Cognito sẵn có / IdP khác / tạm dev identity chỉ
      nội bộ) — ảnh hưởng `extra_environment` và redirect URI.
- [ ] AWS account + quyền admin tạm thời qua SSO cho bootstrap.
- [ ] Deactivate/rotate access key đã lộ trong chat.

## 1. Bootstrap (một lần)

```bash
cd infra/terraform/bootstrap
terraform init
terraform plan
terraform apply   # tao S3 state + DynamoDB lock + GitHub OIDC role
terraform output  # tfstate_bucket, tfstate_lock_table, github_actions_role_arn
```

Sau bootstrap, chuyển state của chính bootstrap lên S3 (backend block +
`terraform init -migrate-state`) hoặc lưu file state local an toàn ngoài git.
Điền 3 output vào GitHub Variables: `AWS_DEPLOY_ROLE_ARN`,
`TF_STATE_BUCKET`, `TF_STATE_LOCK_TABLE`. Bật required reviewer cho
GitHub Environment `dev`.

## 2. Chuẩn bị biến dev

```bash
cd ../envs/dev
cp backend.hcl.example backend.hcl          # dien bucket/table tu bootstrap
cp terraform.tfvars.example terraform.tfvars # image_tag, extra_environment
terraform init -backend-config=backend.hcl
terraform plan
```

`backend.hcl` và `terraform.tfvars` đã gitignore, không commit. Secret
(OIDC client secret, SMTP...) không điền vào tfvars: điền vào Secrets
Manager sau apply (output `app_secret_arn`), app đọc qua `secret://aws/...`.

## 3. Duyệt plan + chi phí, rồi apply

Đọc kỹ plan: VPC/NAT, RDS PostgreSQL 17 Single-AZ, ECS Fargate
`desired_count=1`, ALB, S3+CloudFront, ECR, Secrets Manager, CloudWatch
alarm. Chỉ apply khi Olivia duyệt chi phí:

```bash
terraform apply
terraform output app_url   # https://<id>.cloudfront.net
```

Lần apply đầu, ECS service có thể chưa healthy vì ECR chưa có image —
đó là trạng thái chờ bước 4, không phải lỗi hạ tầng.

## 4. Build + push image backend

```bash
ECR_URL=$(terraform output -raw ecr_repository_url)
aws ecr get-login-password --region ap-southeast-1 \
  | docker login --username AWS --password-stdin "${ECR_URL%%/*}"
docker build -t "$ECR_URL:$(git rev-parse --short HEAD)" ../../..
docker push "$ECR_URL:$(git rev-parse --short HEAD)"
# Dat image_tag trong terraform.tfvars = tag vua push, roi:
terraform apply
aws ecs update-service --cluster "$(terraform output -raw ecs_cluster_name)" \
  --service "$(terraform output -raw ecs_service_name)" --force-new-deployment
aws ecs wait services-stable --cluster "$(terraform output -raw ecs_cluster_name)" \
  --services "$(terraform output -raw ecs_service_name)"
```

Hoặc dùng workflow `.github/workflows/deploy-dev.yml` (chạy tay,
`apply=true`, duyệt ở Environment `dev`) làm các bước 3–6 tự động qua OIDC.
Lưu ý: workflow chưa lên GitHub do GitHub App thiếu quyền `workflows`
(403 khi push) — cần cấp quyền hoặc commit tay file này trước.

## 5. Frontend

```bash
cd ../../../frontend && npm ci && npm run build
cd ../infra/terraform/envs/dev
aws s3 sync ../../../frontend/dist "s3://$(terraform output -raw frontend_bucket)" \
  --delete --exclude index.html --cache-control "public,max-age=31536000,immutable"
aws s3 cp ../../../frontend/dist/index.html \
  "s3://$(terraform output -raw frontend_bucket)/index.html" --cache-control no-cache
aws cloudfront create-invalidation \
  --distribution-id "$(terraform output -raw cloudfront_distribution_id)" --paths "/*"
```

## 6. Kiểm tra sau deploy

```bash
APP_URL=$(terraform output -raw app_url)
curl -fsS "$APP_URL/actuator/health"            # {"status":"UP"}
curl -fsS "$APP_URL/actuator/health/readiness"
```

Mở `$APP_URL`: Design/Work load, đăng nhập theo IdP đã chốt, tạo thử
case, upload file form (kiểm tra S3 form-files), xem CloudWatch Logs của
ECS task không có lỗi Flyway/validate. Redirect URI ở IdP phải là
`$APP_URL/api/identity/callback`; tạo lại CloudFront distribution sẽ đổi
endpoint và phải cập nhật lại redirect URI.

## 7. Rollback / destroy

- Rollback app: đặt `image_tag` về tag cũ + `terraform apply`, hoặc
  `aws ecs update-service` với task definition revision cũ; frontend sync
  lại bản build cũ + invalidation. Migration Flyway không tự rollback:
  chỉ thêm migration mới sửa tiếp, không sửa V1 đã apply.
- Destroy dev: `terraform destroy` trong `envs/dev` (RDS dev
  `skip_final_snapshot=true`, deletion protection tắt). Bootstrap
  (state bucket/lock/OIDC role) giữ lại trừ khi bỏ hẳn AWS.

## 8. Chi phí ước lượng dev

Sizing mặc định trong Terraform: Fargate 1 task 1 vCPU/2 GB,
RDS `db.t4g.medium` Single-AZ 20 GB gp3, 1 NAT gateway, 1 ALB,
CloudFront/S3/ECR/CloudWatch/Secrets Manager mức dùng thấp,
region `ap-southeast-1`, 730 giờ/tháng, on-demand, chưa gồm traffic lớn:

| Khoản | Ước lượng USD/tháng |
|---|---:|
| NAT gateway (1) + IPv4 | 42–48 |
| ALB + LCU thấp | 20–28 |
| ECS Fargate 1 vCPU/2 GB | 42–48 |
| RDS db.t4g.medium + 20 GB + backup | 55–75 |
| CloudFront/S3/ECR/logs/secrets/alarm | 5–15 |
| **Tổng** | **~165–215** |

Đây là ước lượng thô theo đơn giá on-demand Singapore tham khảo
2026-12, **phải kiểm chứng bằng AWS Pricing Calculator với account thật
trước khi apply**. Muốn rẻ hơn: hạ RDS xuống `db.t4g.small` và task
0.5 vCPU/1 GB có thể giảm khoảng 40–60 USD/tháng, đổi lại hiệu năng dev
thấp hơn. WAF/SES chưa bật ở dev nên chưa tính.

## 9. Quyết định còn thiếu trước apply

1. IdP đầu tiên: Cognito sẵn có hay IdP khác; redirect URI theo CloudFront
   endpoint sau apply.
2. Ngân sách tháng chấp nhận được + sizing (giữ mặc định hay hạ nhỏ).
3. WAF/SES/SQS-SNS bật ngay dev hay để prod.
4. `spike.customer-service.base-url` đang trỏ stub local
   (`http://localhost:18080`): dịch vụ thật ở đâu, hay tắt tính năng phụ
   thuộc ở dev.
5. Credential: SSO cho người, OIDC cho CI; deactivate/rotate access key
   đã gửi qua chat.
6. Alarm email nhận cảnh báo CloudWatch (`alarm_email`).

## 9. Phục hồi sau khi bị xóa ngoài Terraform (nuke độc lập)

Một service nuke ngoài có thể xóa một phần resource dev lúc ~22h.
Terraform phục hồi được vì state ở S3 còn nguyên: refresh nhận ra
resource đã mất và loại khỏi state, apply tạo lại phần thiếu.
Chạy `infra/recover-dev.sh` (credential qua biến môi trường tiến
trình, không ghi file). Data không giữ nguyên: RDS/bucket tạo lại
rỗng, app seed lại; image ECR + frontend phải đẩy/sync lại;
CloudFront endpoint có thể đổi.

Đã chỉnh để không kẹt khi tạo lại cùng tên: secret app
`recovery_window_in_days=0` (không chờ 7 ngày), bucket/ECR dev
`force_destroy/force_delete=true`, RDS dev không deletion
protection + skip final snapshot.

Giới hạn thật:
- Bootstrap (bucket state + bảng lock, tag `DoNotNuke=true`) phải
  được loại khỏi phạm vi nuke. Mất state thì không phục hồi tự
  động được nữa, chỉ còn import tay từng resource còn sống.
- Resource bị nuke dở dang (vd CloudFront đang disable, RDS đang
  deleting) thì apply có thể phải chờ AWS xóa xong rồi chạy lại
  script; script chạy lại nhiều lần an toàn.
- Resource nuke bỏ sót (orphan không còn trong state) không tự
  bị dọn; nếu trùng tên gây xung đột khi tạo lại, xóa tay orphan
  đó rồi chạy lại script.

## 10. Quickwit (audit/event index)

Kiến trúc: 1 ECS Fargate task `orchestrate-dev-quickwit` (512 CPU /
2048 MiB, private subnet, không public IP) trong cluster hiện có; splits
trên S3 `orchestrate-dev-quickwit-<account_id>/indexes`; metastore là
database `quickwit_metastore` + role `quickwit` trên RDS PostgreSQL hiện
có (không dựng RDS riêng). Backend gọi qua Cloud Map private DNS
`http://quickwit.orchestrate-dev.local:7280`; SG chỉ cho backend ECS vào
7280, Quickwit egress 443 (S3/Docker Hub/ECR/logs qua NAT + S3 gateway
endpoint), 5432 tới DB SG, DNS trong VPC. Không mở gossip 7281 (single
node). PostgreSQL vẫn là source of truth; Quickwit là projection rebuild
được từ audit data. Chi phí thêm ~27 USD/tháng (Fargate 0.5 vCPU/2 GB
chạy 24/7 ở ap-southeast-1; S3/logs/secrets không đáng kể) — cộng vào
bảng mục 8 khi `enable_quickwit=true` (mặc định bật).

Image: lần đầu dùng thẳng Docker Hub `quickwit/quickwit:0.9.3` pin cứng,
pull qua NAT. Module đồng thời tạo ECR repo `orchestrate-dev-quickwit`
(IMMUTABLE) làm đích mirror: `recover-dev.sh` chạy
`crane copy docker.io/quickwit/quickwit:0.9.3 <ecr>:0.9.3` nếu có crane
(lỗi mirror không làm recover fail; thường cần
`aws ecr get-login-password | crane auth login ...` trước). Sau khi
mirror xong, đổi `-var quickwit_image=<ecr>:0.9.3` để bỏ phụ thuộc
Docker Hub (rate limit/availability khi task restart). Container không
có healthcheck (image không chắc có curl/wget, healthcheck fail sẽ loop
task unhealthy); liveness xem qua ECS service + endpoint status của
backend, deployment circuit breaker vẫn rollback bản lỗi. Deploy dùng
min 0% / max 100% để không bao giờ có 2 node cùng metastore — redeploy
có downtime ngắn, relay audit của backend retry/replay.

Bootstrap metastore (tạo role + database, idempotent, đồng bộ password
theo secret `/orchestrate-dev/quickwit-metastore`): backend image mới tự
bootstrap khi start (`QUICKWIT_METASTORE_BOOTSTRAP_ENABLED=true`), nhưng
image backend đang chạy có thể chưa có code đó, nên có one-off ECS task
`orchestrate-dev-quickwit-bootstrap` (postgres:17-alpine, chạy bằng SG
backend). Chạy bằng boto3, không cần AWS CLI:

```bash
python3 infra/quickwit-bootstrap.py --region ap-southeast-1
# in exit code + log tail; chay lai nhieu lan an toan
```

Thứ tự lần đầu: apply Terraform (tạo service + secret + bucket) → chạy
bootstrap → Quickwit task kết nối được metastore (trước bootstrap task
sẽ restart-loop vì database chưa tồn tại, ECS tự retry) → redeploy
backend với env `QUICKWIT_*` (Terraform đã merge vào task definition;
đổi env tạo revision mới, service backend redeploy theo) → relay tự tạo
index, nạp audit cũ bằng `POST /api/hub/audit-index/rebuild`.

**Lưu ý apply**: không có `terraform.tfvars`, mọi apply phải truyền
`-var image_tag=<tag backend đang chạy, hiện redeploy-20261219k>`
`-var enable_channel_test=true`, nếu không plan sẽ kéo backend về tag
`latest` và destroy SQS/SNS channel-test. `recover-dev.sh` đã truyền sẵn
(override bằng env `IMAGE_TAG`/`ENABLE_CHANNEL_TEST`).

Verify sau deploy:

1. Bootstrap task exit code 0, log có `quickwit metastore bootstrap ok`.
2. ECS service `orchestrate-dev-quickwit` stable 1/1, log group
   `/ecs/orchestrate-dev-quickwit` không có lỗi metastore/S3 lặp lại.
3. Endpoint status Quickwit của backend (Hub) báo healthy/connected;
   tạo thử một audit event rồi search thấy qua UI/API.
4. `terraform output quickwit_url quickwit_bucket quickwit_service_name`.

Phục hồi 3 mức:

- **Task chết / bị kill**: ECS tự start task mới; data trên S3 + metastore
  RDS còn nguyên, không cần làm gì. Nếu image Docker Hub pull fail (rate
  limit), mirror ECR rồi đổi `quickwit_image` như trên.
- **Service/bucket/secret bị xóa ngoài Terraform**: chạy
  `infra/recover-dev.sh` — refresh + apply tạo lại, mirror ECR nếu có
  crane, chạy bootstrap. Bucket có tag `DoNotNuke=true` để giảm rủi ro
  bị nuke (khác pattern dev thường; chỉ là giảm rủi ro, không dựa vào
  nó) và `force_destroy=true` vì index rebuild được: bucket tạo lại
  rỗng thì relay tạo lại index + `POST /api/hub/audit-index/rebuild`
  nạp lại từ PostgreSQL. Secret tạo lại với password mới; bootstrap đồng
  bộ password role theo secret mới, backend nhận password mới qua ECS
  secret ở lần redeploy kế tiếp.
- **Nuke toàn bộ (kể cả RDS)**: recover như mục 9; RDS tạo lại rỗng,
  metastore bootstrap tạo lại role/database, audit data gốc mất theo RDS
  nên index chỉ có dữ liệu từ thời điểm phục hồi. State bucket vẫn phải
  nằm ngoài phạm vi nuke như mục 9.

Tắt Quickwit: `-var enable_quickwit=false` + apply — xóa toàn bộ resource
Quickwit và không merge env/secret nào vào backend (app mặc định
disabled). Password metastore do `random_password` sinh nên nằm trong
Terraform state (S3 backend), cùng mức tin cậy với secret MSK SCRAM;
chỉ inject vào ECS task qua Secrets Manager, không ghi file/output.
