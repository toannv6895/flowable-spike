# CI/CD local/EC2 — thay GitHub Actions

Pipeline một script, chạy giống nhau trên laptop và EC2, fail-closed:
cổng đỏ thì dừng, không đóng gói, không deploy. Không dùng GitHub
Actions (quyết định của chủ dự án); `tools/arch/arch-gate` trong cây
nguồn vẫn là cổng chống drift kiến trúc, pipeline này bọc nó cùng các
cổng còn lại thành một vòng có đo thời gian + manifest.

## Chạy

Trên EC2 (SSM-only, clone đúng SHA từ GitHub bằng deploy key của máy):

```bash
python3 ci/ec2-run.py --sha <full-or-prefix-sha> --tier release
# tier release = cổng phát hành (dưới đây); module = vòng thường
# cần boto3; bằng chứng tải về evidence/ec2-run/
```

Local (snapshot thư mục, ghi tree hash thay SHA):

```bash
SRC_MODE=dir SRC_DIR=../flowable-refactor WORK_DIR=$PWD/pipeline-work \
  bash ci/pipeline.sh
```

Deploy/rollback tay trên máy staging:

```bash
ci/deploy-staging.sh deploy <bundle.tgz> <release-id>
ci/deploy-staging.sh rollback [release-id]   # mặc định: bản trước
ci/deploy-staging.sh status
```

## Stages (mỗi stage: log riêng + thời gian trong manifest.json)

| # | Stage | Cổng |
|---|---|---|
| 1 | preflight | Java 21, Maven, Node, đĩa/RAM/load; flock heavy-job (một build nặng tại một thời điểm trên máy chia sẻ) |
| 2 | source | git: clone + checkout SHA ghim, verify HEAD khớp; dir: snapshot + tree sha256 |
| 3 | credential-scan | fail-closed, không in giá trị; xem mục dưới |
| 4 | arch-index | `tools/arch/check-index --check` |
| 5 | module-tests / full-tests | tier `module`: test của các module có test riêng (`-am`); tier `full`/`release`: toàn bộ `mvn test` + tổng hợp surefire |
| 6 | report-gate | seeded benchmark 21 mutation + lint trace oracle FLATTEN/NATIVE/DYNAMICJASPER (`tools/report-gate`, 19 rule RG-*) |
| 8 | arch-gate | ratchet + DependencyGraphTest + check-index (script của cây nguồn) |
| 8 | backend-package | `mvn -pl app -am package -DskipTests` |
| 9 | frontend-build / frontend-tests | `npm ci` + `vite build`; vitest + ratchet baseline |
| 10 | artifact + artifact-verify | bundle tgz: `app.jar` + `frontend/dist` + `release.json` + `SHA256SUMS`, kèm `.sha256` sidecar; verify giải nén kiểm cả hai checksum + nội dung bắt buộc |
| 11 | deploy-staging | symlink release, health `/actuator/health`, tự rollback nếu health fail |
| 12 | rollback-drill | (tuỳ chọn) deploy bản thứ hai rồi rollback về bản đầu, verify health |

Exit code: `0` PASS, `1` cổng FAIL, `2` BLOCKED (môi trường).
`manifest.json` + `logs/summary.tsv` là bằng chứng của mỗi vòng.

## Credential scan

`ci/credential-scan.py`: rule hình dạng độ chính xác cao (AWS key,
private key có body base64, GitHub/GitLab/Slack/Google/OpenAI token,
JWT, URL chứa credential, Bearer dài, file `.env`/`*.pem`/`*.key`),
cộng rule assignment tổng quát cho giá trị dài không phải placeholder.
Không bao giờ in giá trị khớp — chỉ `path:line:RULE`.

Không tính là finding (đã kiểm chứng trên cây thật): tham chiếu
`secret://…` (mẫu đúng — giá trị nằm trong vault), Terraform resource
reference (`password = random_password.x[0].result`), AWS docs example
key, PEM header lắp lúc runtime từ keypair sinh trong test, URL
fixture loopback/example. Allowlist (`ci/credential-allowlist.tsv`)
chỉ cho fixture đã review, ghi lý do từng dòng; rule AWS/private-key/
GitHub-token không allowlist được.

## Staging

`ci/deploy-staging.sh`: layout `releases/<id>/`, `current` symlink,
`previous` ghi bản trước; backend cổng 18181, static frontend 18182 (đổi được; cổng bận bởi process lạ = BLOCKED, không health-check nhầm app của cụm khác),
**chỉ bind 127.0.0.1** — identity mặc định của app là dev-header
stand-in, staging không được public cho tới khi auth thật là mặc định.
Health gate 150s; deploy fail tự khôi phục bản trước. Rollback là đổi
symlink + restart + health, không rebuild.

Giới hạn hiện tại (nói thẳng): staging dùng H2 in-memory mặc định của
app — chứng minh được artifact chạy + health + rollback, chưa chứng
minh migration/dữ liệu PostgreSQL. Deploy production (ECS/ALB/RDS
theo `infra/terraform`) chưa nằm trong pipeline này; bundle + checksum
là đầu vào cho bước đó khi được giao.

## Tier test + cổng release

`module` là cổng vòng thường (nhanh). `full` chạy toàn bộ `mvn test`.
`release` là **cổng phát hành** và không hạ cấp được: ép full suite +
frontend build/test strict + arch-index + arch-gate + credential-scan +
artifact + artifact-verify checksum + deploy staging + rollback drill.
Đặt `FRONTEND_TESTS=0`/`DEPLOY=0`/`ROLLBACK_DRILL=0` cùng
`TEST_TIER=release` = BLOCKED (exit 2), không âm thầm bỏ qua; thiếu
frontend hoặc Node cũng chặn. Suite đỏ thì báo FAIL trung thực,
không tự hạ tier.

Frontend: baseline known-red đã xoá sạch 2026-12-24 (đo 942/942 xanh
trên main `2962998`; 8 dòng cũ từ `b6b6c9f` đã xanh lại). Tier thường
dùng ratchet `ci/frontend-known-failures.txt` (đỏ mới = FAIL); tier
release dùng `--strict`: bất kỳ test đỏ nào, hoặc baseline cũ còn sót,
đều FAIL. Không tắt test để xanh.

## Máy chia sẻ

EC2 dùng chung nhiều cụm: pipeline lấy flock `/tmp/flowable-heavy.lock`
(chờ tối đa `LOCK_WAIT_SEC`, mặc định 1800s) và Maven `-T 4`
(`MVN_THREADS`) thay vì `1C` để không chiếm cả máy. Thời gian stage
chịu ảnh hưởng load của cụm khác — preflight ghi load vào log để đọc
số cho đúng. Cổng staging mặc định 18181/18182 (18081/18082 trên EC2 chung đã bị cụm khác chiếm — đo thật 2026-12-23, health UP giả); `ec2-run.py` dùng staging riêng `~/ci-release-staging` cổng 18191/18192 để không đụng stack chung 8080/5173; deploy gate chặn khi cổng bận bởi process không phải của staging.
Temp S3 bucket của `ec2-run.py` bị xoá cuối vòng; presigned URL không
in ra log. App staging chạy nền phải đóng fd flock (`9>&-` trong
`deploy-staging.sh`) — daemon thừa hưởng fd sẽ giữ heavy-lock vĩnh
viễn và chặn mọi vòng pipeline sau (đo thật 2026-12-24).

## Trạng thái cổng release 2026-12-24 — FAIL, carry-over (không che)

Vòng `TEST_TIER=release` thật đầu tiên (nền `2962998`, commit CI
`2df34e0`, EC2 chung load cao) **FAIL fail-closed** ở stage
full-tests: 1.809 test, **1 failure, 2 error, 5 skipped**. Chưa có
vòng release PASS; không tuyên bố cổng release đã đạt. Ba test đỏ:

1. `Wave4RegressionTest.documentsReadableAfterCompleteAndSearchableByName`
   — đỏ cả khi chạy đơn độc (search total=0 sau attach, nghi race
   index async/test không chờ poll, chưa loại trừ regression search).
2. `ModelingEngineLimitsTest.multipleCatchOrMessageAndTimerBothProceed`
   — xanh khi chạy riêng (nghi timer/signal race dưới load).
3. `HubBackendTest.contentAdminIndexRebuildAndIdentity`
   — xanh khi chạy riêng (nghi ô nhiễm trạng thái trong full suite).

Việc còn lại: xử lý/chứng minh ba test trên khi load thấp (poll index
có timeout, cách ly trạng thái Hub, timer race), rồi chạy lại trọn
vòng `TEST_TIER=release`. Tier `module` + rollback drill đã PASS
13/13 ở `eca2c6e` (frontend 942/942, artifact-verify, deploy staging
cô lập, rollback) — đó là bằng chứng stage sau cổng full, **không**
thay cho vòng release PASS. Hai allowlist credential demo trong
`ci/credential-allowlist.tsv` phải xoá trước phát hành thật.
