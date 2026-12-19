# Platform AWS — trạng thái sửa app + đồng bộ branch (branch `infra`)

Batch: PostgreSQL + Flyway + S3 upload + actuator, theo lựa chọn của Olivia
2026-12-17. Hạ tầng Terraform ở `infra/` (xem `infra/README.md`); tài liệu
này ghi phần code app, cách chạy và bằng chứng test. **Chưa apply AWS.**


## Đồng bộ infra với dev/main (2026-12-17)

- Head trước đồng bộ: `main` `0779317` (= nội dung dev `c08131d`),
  `dev` `1936ced` (thêm styling `24beeec` + validation/event `1936ced`),
  `infra` `1602a53` (từ `c08131d` + Terraform + app readiness).
- Đối chiếu theo path từ mốc chung `c08131d`: dev sửa 51 file, infra sửa
  45 file, **giao nhau 0 file** — không conflict trực tiếp. Cây hợp nhất =
  code dev mới nhất + toàn bộ infra (Terraform, Dockerfile, profile
  postgres/Flyway, S3 storage, actuator, workflow deploy).
- Flyway: styling/validation không thêm entity/cột entity mới; V1 vẫn
  khớp 61 JPA entity + 1 element-collection table, **không cần V2**,
  không sửa V1.
- **Branch nguồn deploy: `infra`** cho tới khi Olivia chốt merge
  `dev`→`main` (styling+validation) và hợp nhất infra vào dev/main.
  Chưa tự merge dev/main trong batch đồng bộ này.
- Runbook deploy dev: `infra/DEPLOY-DEV.md`; CI workflow
  `.github/workflows/deploy-dev.yml` đã soạn (chạy tay, OIDC, không
  secret, duyệt ở GitHub Environment `dev`) nhưng **chưa push được**:
  GitHub App trả 403 khi tạo tree chứa `.github/workflows/*` (thiếu
  quyền workflows). File nằm ở cây local `flowable-spike-infra-sync`,
  cần Olivia cấp quyền workflows cho Muse GitHub App hoặc tự commit
  file này, rồi mới dùng CI deploy.
- Kiểm chứng cây hợp nhất 2026-12-17: full `mvn test` **398 run / 0
  fail / 7 skipped** (gồm fix assertion seed `approvers` trong
  ValidationEventBackendTest — lỗi có sẵn trên dev, cần đồng bộ ngược),
  vitest **312/312**, frontend build OK, `terraform fmt -check` +
  `validate` PASS bootstrap và envs/dev. PostgreSQL thật gated test
  giữ nguyên bằng chứng batch trước (V1 không đổi).
- Chi phí dev ước lượng lại theo sizing mặc định: **~165–215 USD/tháng**
  on-demand `ap-southeast-1` (chi tiết + giả định trong runbook mục 8),
  cao hơn ước lượng 60–120 trước đây vì RDS `db.t4g.medium` + NAT + ALB.
  Kiểm chứng bằng AWS Pricing Calculator trước apply.

## Đã làm

### PostgreSQL + Flyway

- Dependency: PostgreSQL JDBC driver (runtime), `spring-boot-starter-flyway`
  + `flyway-database-postgresql` (version do Spring Boot 4.0.10 parent quản:
  Flyway 11.14.1, driver 42.7.14).
- Profile `postgres` (`application-postgres.properties`): datasource từ
  `SPRING_DATASOURCE_URL/USERNAME/PASSWORD`, `ddl-auto=validate`, Flyway bật,
  dialect PostgreSQL khai rõ. Profile mặc định giữ H2 + Flyway tắt nên
  dev/test cũ không đổi hành vi.
- Migration `db/migration/V1__baseline_app_tables.sql`: **62 bảng** (61 JPA
  entity + 1 element-collection table), 27 index, unique constraint theo
  entity. Sinh từ entity model bằng Hibernate PostgreSQL dialect + naming
  strategy của Spring Boot rồi review tay; cột JSON/XML lớn dùng `text`.
- Bảng engine Flowable (`ACT_*`) **không** nằm trong Flyway: engine tự quản
  bằng `flowable.database-schema-update=true`. Hai chủ schema, không chồng
  chéo. Khi nâng cấp Flowable, engine tự migrate bảng của nó; bảng app đi
  qua migration V2, V3... mới, không sửa V1 đã apply.
- Fix tương thích PostgreSQL thật phát hiện khi test: SLA timer mode
  migration dùng `Instant.MAX` làm bound query — tràn `timestamptz` của
  PostgreSQL (H2 không lộ). Đã đổi sang query theo status.

### S3 upload

- `FormFileStorage` (interface) + `FilesystemFormFileStorage` (mặc định,
  hành vi cũ nguyên vẹn) + `S3FormFileStorage` (AWS SDK s3).
  Chọn bằng `spike.form.files.storage` / env `FORM_FILES_STORAGE=s3`;
  bucket `FORM_FILES_S3_BUCKET` (Terraform bơm), prefix
  `FORM_FILES_S3_PREFIX` (mặc định `form-files`), region
  `FORM_FILES_S3_REGION`/`AWS_REGION`, endpoint override
  `FORM_FILES_S3_ENDPOINT` cho LocalStack/test.
- Credential theo default chain — trên ECS là IAM task role, không key
  trong config. Thiếu bucket khi storage=s3 thì app fail fast lúc boot.
- `FormFileService`/API upload/list/download/delete giữ nguyên contract;
  download stream bytes thay vì trả path đĩa.

### Actuator

- `spring-boot-starter-actuator`, chỉ expose `health,info`,
  `show-details=never`, bật liveness/readiness probes.
- `/actuator/health` và `/actuator/health/**` nằm trong OIDC public-paths
  (cả default trong code lẫn `application.properties`) cho ALB/ECS check;
  dev-header mode vốn permitAll.

### Terraform đồng bộ

- Backend task env thêm `SPRING_PROFILES_ACTIVE=postgres`,
  `FORM_FILES_STORAGE=s3`; bỏ `FORM_FILES_DIR`; mặc định `jpa_ddl_auto`
  đổi `update` → `validate`. `terraform fmt` + `validate` PASS cho
  `envs/dev` và `bootstrap`.

## Env vars (ECS task)

| Biến | Nguồn |
|---|---|
| `SPRING_PROFILES_ACTIVE=postgres` | Terraform |
| `SPRING_DATASOURCE_URL` | Terraform (RDS endpoint, `sslmode=require`) |
| `SPRING_DATASOURCE_USERNAME/PASSWORD` | ECS secret từ RDS-managed Secrets Manager |
| `FORM_FILES_STORAGE=s3`, `FORM_FILES_S3_BUCKET` | Terraform |
| `AWS_REGION`, `AWS_SECRETS_ENABLED=true` | Terraform |

## Chạy profile postgres ở local

```bash
# PostgreSQL 17 bất kỳ (docker/local), tạo database trống rồi:
SPRING_PROFILES_ACTIVE=postgres \
SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/orchestrate \
SPRING_DATASOURCE_USERNAME=postgres \
SPRING_DATASOURCE_PASSWORD=... \
mvn spring-boot:run
```

Test nghiệm thu PostgreSQL thật (gated, suite thường tự skip):

```bash
SPIKE_POSTGRES_TEST_URL=jdbc:postgresql://localhost:5432/orchestrate_test \
SPIKE_POSTGRES_TEST_USERNAME=postgres \
SPIKE_POSTGRES_TEST_PASSWORD=... \
mvn -Dtest=PostgresProfileTest test
```

## Bằng chứng test

- PostgreSQL **thật 17.12** trong sandbox (binaries zonky, chạy user
  `nobody`, JDBC qua unix socket vì sandbox chặn Java→localhost TCP):
  `PostgresProfileTest` boot profile `postgres` hai lần trên cùng DB —
  Flyway apply V1, Hibernate validate, bảng Flowable `act_re_procdef` có,
  health UP, restart không trùng seed, marker row còn nguyên,
  `flyway_schema_history` đúng 1 dòng success.
- `PlatformAwsTest` (MockMvc): health/readiness/liveness UP,
  `/actuator/env|beans` 404, OIDC public-paths chứa health probes.
- `S3FormFileStorageTest`: fake S3Client seam — prefix/bucket/round-trip/
  missing/delete. **S3 thật chưa test** (chưa apply hạ tầng): BLOCKED tới
  khi có bucket thật hoặc LocalStack trên máy Olivia/CI.
- Full `mvn test` (H2 mặc định): **385 run / 0 fail / 7 skip**, BUILD
  SUCCESS. Baseline dev gần nhất 380/0/6; +5 run là test mới của batch
  (PlatformAwsTest 3 + S3FormFileStorageTest 1 + PostgresProfileTest 1),
  +1 skip là PostgresProfileTest khi không có env PostgreSQL.

## Partial / BLOCKED / còn lại trước apply

- **BLOCKED**: S3 thật, RDS thật, ECS/ALB health check thật — chờ
  `terraform apply` dev (bootstrap → plan → duyệt chi phí → apply), build
  image ECR, sync frontend S3/CloudFront. Chưa làm trong batch này.
- Poller nhiều instance (SLA/identity sync claim ở DB) chưa kiểm chứng
  scale-out: giữ `desired_count=1` như Terraform hiện tại.
- Identity prod: `SPIKE_IDENTITY_MODE=oidc` + issuer/client/redirect URI
  theo CloudFront endpoint + cookie secure — chờ chốt IdP.
- `spike.customer-service.base-url` vẫn trỏ stub local; broker/SMTP theo
  môi trường khi bật.
- H2 vẫn nằm trong runtime image (profile mặc định); profile postgres
  không dùng nó. Gỡ hẳn H2 khi bỏ dev profile.

## Khôi phục + redeploy 2026-12-19 (nuke lần 2)

- Trạng thái: **ĐÃ KHÔI PHỤC + REDEPLOY**, app sống tại
  https://d1mlwwhdev50w6.cloudfront.net (CloudFront giữ nguyên).
  Plan `enable_channel_test=true, enable_msk=false`: **43 create /
  5 change / 0 destroy**; apply **43 added / 4 changed / 0 destroyed**
  (không cần `state rm`: refresh tự nhận resource đã mất; state
  bucket/lock, SES, IAM roles, S3 frontend/form-files, CloudFront và
  RDS parameter group còn nguyên). Sizing giữ nguyên (Fargate
  1 vCPU/2 GB desired 1, RDS `db.t4g.medium` Single-AZ 20 GB, 1 NAT,
  1 ALB; ước lượng ~165–215 USD/tháng), MSK không tạo (0 cluster),
  SQS/SNS channel-test tạo lại.
- Image cuối: `redeploy-20261219k` (digest
  `sha256:944ba3ba973ca0cdcccde7501e0cc2b1de9849cd24d40a277a7bfc92baefd100`),
  đóng từ JDK 21 local + jar trên nền rỗng bằng crane như lần trước,
  kèm glibc/`/bin/sh`/`wget`, font DejaVuSans (+Bold) và
  LiberationSans tại `/usr/share/fonts/truetype/...` cho PDF tiếng
  Việt; jar chứa POI 5.4.1 + PDFBox 3.0.5. Lưu ý đóng image tay:
  thư mục rootfs phải 755 (2770 làm user 1000 không đọc được
  `libjli.so`), tag ECR immutable nên mỗi mutate là một tag mới.
  ECS deployment **COMPLETED**, container + ALB target **healthy**,
  frontend sync 61 file (xoá 110 asset cũ) + invalidation Completed.
- Flyway **fresh-install validate trên RDS PostgreSQL 17.9 thật**:
  log boot đầu `Successfully applied 10 migrations ... now at version
  v10`; truy vấn trực tiếp (one-off ECS task trong VPC, đã deregister
  task definition sau khi chạy) cho `flyway_schema_history` đủ
  V1–V10 `success=true`, 140 bảng public, 396 index, các bảng
  V2–V10 chính tồn tại, cột `created_at/updated_at` là
  `timestamp with time zone`, cột JSON là `text`. Đây là validate
  **fresh-install**; DB cũ đã bị nuke nên **không có upgrade-path
  test từ DB cũ**.
- Ba lỗi Postgres thật bắt được và đã sửa trong đợt này:
  1. 12 cột `timestamp` trần ở V5/V8/V10 → `timestamp(6) with time
     zone` (sửa in-place trước lần boot đầu, khi V3–V10 chưa từng
     apply trên Postgres nên không vỡ checksum).
  2. `@Lob` ở 6 entity definition (template/action/query/
     dashboardComponent/notification/decisionService) +
     `permission_mappings_json` → `columnDefinition = "text"`
     (Hibernate validate expect `oid` cho `@Lob`, cột thật là `text`).
  3. Documents query: null `Instant` trong JPQL `(:from is null or
     ...)` bị Postgres từ chối 42P18 → bound sentinel
     0001/9999, bỏ `is null` cho 4 cột thời gian.
- Smoke qua endpoint công khai (identity seed olivia): `/` 200,
  identity/me, design/models, work definitions/tasks/cases/processes,
  documents definitions/models/folder-items + POST
  content-api/query/content-items, reports + report detail,
  search/index/status + search/work, hub overview/instances/jobs/
  deployments/indexes/content-items, template/action/decision-service/
  notification models, dashboards, sla/definitions,
  service-registry/definitions, workspace-apps đều **200**.
  `/actuator/health` không route qua CloudFront (chỉ `/api/*` về ALB);
  health bằng chứng là ECS container HEALTHY + ALB target healthy.
- SES: identity `tona6895@gmail.com` đã **verified (Success)** trong
  lúc redeploy; env mail nối qua module `ses-mail` (secret:// + ECS
  secret). Account vẫn sandbox (quota 200/24h, 1/s) nên chỉ gửi được
  tới identity đã verify cho tới khi được cấp production access.
  Đợt này không gửi mail test thật.

## Redeploy tổng kết 2026-12-19 tối

- Push gộp Inspect/Governance: reconcile lên main `2d65292` (audit/event
  gap A-F của chat song song), regression backend 10/10 + vitest 491/491
  + build PASS, quét credential 0 hit; landed main `83eb1f9`, infra
  `25dcdba` (28 file).
- Snapshot RDS `orchestrate-dev-pre-v11-v18-202612191327` available
  trước migration. Flyway trên RDS PostgreSQL 17.9 thật: áp V11→V18
  theo thứ tự (V15 governance comments/approvers, V16 audit outbox,
  V17 scoped business audit, V18 history/decision/housekeeping),
  `Successfully applied 8 migrations, now at version v18`, app profile
  postgres khởi động + Hibernate validate PASS.
- Image `redeploy-20261219-total1` (digest
  `sha256:da3db00cca07db2d03546ca3186997b94ef6236d7f6f8f43ea1e57d75371f87a`):
  layer append jar toàn chương trình (POI/PDFBox) + git CLI
  (usr/bin/git + git-core + libpcre2/libz) lên image JDK/font cũ.
  Terraform plan chỉ thay task definition; apply xong ECS rev 17
  PRIMARY COMPLETED, container HEALTHY, ALB target healthy.
  Frontend sync 63 file, xoá 56 asset cũ, CloudFront invalidation
  Completed. Endpoint giữ nguyên
  https://d1mlwwhdev50w6.cloudfront.net.
- Smoke API công khai (identity olivia, quyền đầy đủ): Design models,
  Work definitions/tasks, Reports, Hub overview/instances/indexes,
  Inspect instances, SLA definitions, Documents query, search index
  status đều 200. Audit index reachable, rebuild tenant default
  scanned/queued 0 (lịch sử trống), search chuyển sang index thật
  không degraded và thấy audit row mới; docCount tăng dần qua relay.
- SES: test-send thật tới tona6895@gmail.com, queue id 4 status SENT
  (sandbox, chỉ địa chỉ verified). Notification model seed
  loanTaskNotification resolve recipient ra user id `olivia` không
  phải email nên SES từ chối 501 — partial recipient resolution.
- Partial: audit/app-log ingest thỉnh thoảng timeout
  `commit=wait_for` trên task index 512 CPU, relay tự retry/reschedule
  (outbox pending dao động 0-1, không failed); git repo local trên ECS
  ephemeral, git https remote vẫn BLOCKED chưa inject secret;
  screenshot browser trực tiếp CloudFront BLOCKED do proxy sandbox
  (ERR_TUNNEL_CONNECTION_FAILED), evidence UI lấy từ browser local
  cùng code + smoke API AWS.
