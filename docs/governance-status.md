# Governance — status

Ngày: 2026-12-19. Batch cuối chương trình Olivia duyệt 2026-12-19.
Head đầu batch xác minh từ sync record: main `e9500f3`, infra
`4e1093c` (không đè). Clean-room: khái niệm theo docs công khai,
không sao chép code/text/asset proprietary.

## Provenance

- Revision diff / deployment approval / app git / custom role:
  **own-decision** (thiết kế theo yêu cầu batch; demo tenant là
  Design+Work, không có bề mặt governance để probe — không dùng
  cookie batch này, không dữ liệu test nào trên demo).
- Snapshot model dùng lại AppPackageService (24 type đã observed ở
  các batch model-types) [observed trước đó].
- Audit category `GOVERNANCE` trong unified audit [own-decision].

## Đã làm (done)

### 1. Revision diff thống nhất 24 model type
- `StructuralDiff`: snapshot owning-module (JSON; BPMN/CMMN/DMN kèm
  XML) flatten path→scalar; phần tử mảng có id/key/name giữ identity
  (`components[id=x].label`, `types[name=Customer].fields[name=email]`),
  XML flatten theo tag+id/name + attribute/text. Kết quả
  added/removed/changed từng trường/element, cap 500 change.
- Revision lưu DB (`gov_revision`, Flyway V14): seq, registryVersion,
  definitionVersion, hash, actor, source. Capture: thủ công, lazy khi
  đọc history/diff mà snapshot đổi, khi submit approval, git commit,
  git restore. Hash trùng thì không tạo revision mới.
- API: `GET/POST /api/design/governance/apps/{app}/models/{type}/{key}/revisions`,
  `GET .../diff?from=&to=`.
- UI: Governance panel tab So version (chọn model/from/to, tag
  +a −r ~c, dòng diff màu), mở từ icon history ở explorer row và
  editor tab bar, hoặc icon shield ở package actions.

### 2. Deployment approval workflow
- Policy per app `approvalRequired` (mặc định tắt = hành vi cũ,
  deploy trực tiếp; có test). Bật: `POST package/deploy` trả 409
  `GOVERNANCE_APPROVAL_REQUIRED`, deploy chỉ chạy sau approve.
- Submit: snapshot toàn app + diff từng model so package DEPLOYED
  gần nhất, lưu cùng request (`APR-<id>`, không UUID thô).
- Approve/reject: người duyệt khác người gửi — tự duyệt/tự reject
  403 `GOVERNANCE_SELF_APPROVAL` (kể cả UI disable + tooltip);
  reject bắt buộc lý do; approve kèm lý do tuỳ chọn rồi deploy thật
  qua AppPackageService, trạng thái DEPLOYED + packageVersion, lỗi
  deploy → FAILED kèm lý do. Màn duyệt xem diff từng model.
- Audit unified category GOVERNANCE: submit/approve/reject/
  self-denied/deployed/deploy-failed/policy.save.

### 3. Git app-level
- Mỗi app một local bare repo thật (git CLI, thư mục
  `spike.governance.git-dir`), commit snapshot
  `models/<type>/<key>.json` + `app.json`, lịch sử, diff commit
  (name-status + patch, truncate 20k), khôi phục từ commit qua
  owning module (deploy snapshot từng model) + capture revision.
- Remote config: URL + branch + base branch + provider +
  `gitSecretRef` dạng `secret://tenant/<name>` hoặc
  `secret://<name>` (plaintext bị reject 400); URL nhúng
  credential bị reject. Https push/pull có credential qua
  askpass khi host:port trong operator allowlist (mục lát 2
  dưới); không secretRef thì push anonymous như cũ, pull
  BLOCKED. Local-path remote chạy thật không credential.
- Dockerfile runtime thêm `git` (apk) để ECS chạy được.

### 4. Custom role + app-level permission
- Role tuỳ biến per app: view/edit/deploy/approve/admin (admin gồm
  mọi quyền), gán user/group. **Fail-closed (2026-12-23)**: quyền app
  chỉ đến từ assignment hoặc global admin — app chưa có assignment
  thì không ai khác có quyền gì (không còn hành vi cũ toàn quyền,
  không bypass groups-rỗng/dev-mode). Người tạo/import app thành
  owner-admin tường minh ngay lúc tạo (`appAdmin`, audit
  `app.bootstrap.owner`, idempotent/chống race); app cũ chưa
  assignment được reconciler lúc khởi động seed owner cấu hình
  `spike.governance.legacy-app-owner` (mặc định `group:admin` ở mọi
  profile kể cả dev — dev là profile mặc định nên không có ngoại lệ
  designer-group; muốn tiện ở local phải opt-in tường minh qua env
  `GOVERNANCE_LEGACY_APP_OWNER`, audit `app.bootstrap.legacy-seed`).
  App mặc định materialise qua đăng ký model cũng bootstrap về owner
  cấu hình đó (audit `app.bootstrap.owner` `source=default-app`),
  không bao giờ cho actor đầu tiên chạm vào. Gán role không còn tự phong admin cho
  người gán đầu tiên; xoá/hạ quyền admin cuối cùng bị chặn 409 kể cả
  global admin. List app lọc theo view không ghi audit DENY.
- Enforce API: governance endpoints, listModels theo app (view),
  saveModel (edit), package deploy (deploy), decide (approve),
  role/policy (admin). UI ẩn/disable theo `myPermissions`.
- Tenant khác: app 404; thiếu quyền design toàn cục: 403; thiếu
  quyền app: 403 `GOVERNANCE_FORBIDDEN` + audit DENY.

### Locale/UI
- 50 key `gov.*` VI+EN đủ (i18n test qua), UI ít chữ icon+tab,
  không UUID thô (request `APR-n`, commit hash rút gọn 12).

## Partial / BLOCKED (thẳng)

- **Git remote https BLOCKED/partial**: config seam + push attempt
  không credential; chưa inject secret từ `secret://` vào git
  transport (cần quyết định cơ chế askpass/credential-helper an
  toàn + remote thật để test). Local bare + local-path remote là thật.
- Revision capture tại điểm chạm governance (history/diff/submit/
  commit/restore/thủ công), chưa hook mọi lần save ở owning module —
  version trung gian giữa hai lần capture không có revision riêng
  (definitionVersion trong snapshot cho biết độ nhảy).
- Approval diff khi chưa từng deploy package: mọi model hiện dạng
  added (không baseline) — đúng dữ liệu, nhưng dài; cap 500
  change/model.
- App permission enforce ở bề mặt Design/governance; các API owning
  module riêng (form/service/...) chưa check app role (chỉ gate
  toàn cục như cũ). **Carry-over F-01 (2026-12-23)**: đóng fail-open
  đợt này không khoá các API trực tiếp ngoài governance/design
  (engine deploy, owning-module) — chưa tuyên bố app-lock/SoD hoàn
  chỉnh cho các đường đó.
- Git work clone nằm cạnh bare repo trên đĩa local; ECS ephemeral —
  redeploy/mất task là mất repo local nếu chưa push remote (cần EFS
  hoặc remote thật khi lên production).

## Verify

- Backend targeted `GovernanceTest` 3/3 PASS: diff element+XML,
  revision v1→v2, policy bật chặn deploy 409, tự duyệt 403, bob
  approve→DEPLOYED, reject cần lý do, git commit/history/diff/
  restore, role viewer chặn edit 403, người không assignment chặn
  view 403, global admin qua, tenant khác 404, thiếu quyền 403,
  policy tắt deploy trực tiếp OK.
- Full backend `mvn test`: **492 run / 0 fail / 0 error / 7 skipped**
  (lần đầu 1 fail EditorDepthApiTest do listModels tenant khác trả
  404 thay vì rỗng — đã fix enforce-chỉ-khi-app-tồn-tại, chạy lại
  full sạch). Vitest **469/469** (51 file), `tsc --noEmit` sạch,
  `npm run build` OK.
- Browser Chromium thật: `docs/evidence-governance/` 6 ảnh, mỗi ảnh
  ghi chứng minh gì trong `bao-cao-test-browser.md`; pageerror 0,
  mobile 390 overflow 0. Stack đã dừng sau test.
- Quét credential trên file set push: 0 hit (secret chỉ dạng
  `secret://` reference trong code/test/docs).

## Đề xuất redeploy tổng kết chương trình (không redeploy batch này)

1. Validate Flyway V3–V14 trên Postgres thật (gồm fix timestamp
   audit 2026-12-19 nếu chưa), rồi rebuild image backend (POI/
   PDFBox/font VI + git CLI mới) và frontend.
2. Redeploy AWS một lần cho toàn chương trình (Inspect, locale,
   Tasks T1–T10, model types 3, governance) thay vì từng batch;
   kiểm tra SES gửi thật, SQS/SNS còn bật, endpoint CloudFront
   không đổi để IdP redirect giữ nguyên.
3. Sau redeploy: smoke Design/Work/Hub/Inspect + governance
   (approval bật thử 1 app, git commit) trên AWS; quyết định EFS/
   remote git thật và cơ chế secret injection cho git https.
4. Dọn nợ còn lại theo thứ tự giá trị: hook revision vào save
   owning-module, app-role enforce owning APIs, Hub phase 2 phần
   còn lại, platform/service-registry depth, MCP client.

## QA evidence 19/12 chiều — đã sửa

- Evidence diff cặp version có thay đổi thật v1→v2 (sequence start
  1→1000, actor khác nhau), dropdown version nhãn
  `v{n} · dd/MM HH:mm · actor · nguồn`, không cắt/phân biệt hai phía.
- Diff tóm tắt theo phần tử/trường cho người duyệt trước, chi tiết
  kỹ thuật thu gọn `<details>`; ẩn `tenantId` và trường bookkeeping
  (version/engineDeploymentId/deployedAt/seedHash/…) ở cả hai lớp.
  Approval seed có baseline đã deploy nên diff chỉ 1 mô hình thay đổi
  + đếm mô hình không đổi.
- Roles: một hệ nhãn quyền theo locale (Xem/Sửa/Triển khai/Duyệt/
  Quản trị), subject hiện icon+tên (không `user:alice`), ẩn role key thô.
- Trạng thái duyệt qua i18n (Chờ duyệt…), tab panel không bị reset
  về diff khi parent re-render.
- Mobile 390: modal vừa viewport, tab Vai trò hiện đầy đủ, overflow 0;
  evidence đóng menu, pageerror 0 (`governance-check.mjs`).
- Partial giữ nguyên: git https BLOCKED, revision capture tại điểm
  chạm governance, app-role enforce owning APIs, repo local ephemeral.

## Batch 19/12 tối — comments/approver/overview/git branch+pull

Provenance: khái niệm approval comments, approver user/group,
outstanding/historic, revision comparison overview, git
branch/pull theo docs Enterprise 2026.1 [docs]; triển khai
[own-decision] (demo không có bề mặt governance để probe).
Flyway **V15**: `gov_approval_comment` + `gov_policy.approver_*`.
Không push, không redeploy AWS trong batch này.

### Đã bổ sung
- **Comments** trên deployment request: `GET/POST
  /approvals/{id}/comments` (người gửi + người duyệt thảo luận,
  quyền view của app, body ≤4000, audit `approval.comment`);
  detail kèm `comments[]` + `commentCount`; UI thread + ô gửi
  trong tab Duyệt triển khai.
- **Lọc outstanding/historic**: `GET approvals?scope=
  outstanding|historic|all` (scope lạ 400); UI nút Đang chờ /
  Lịch sử / Tất cả.
- **Approver cấu hình + enforce**: policy `approverUsers[]` /
  `approverGroups[]` (UI nhập CSV, admin lưu); khi đã cấu hình,
  chỉ user/group đó mới decide được — ngoài danh sách 403
  `GOVERNANCE_NOT_APPROVER` + audit deny, chồng thêm quyền
  approve và cấm tự duyệt như cũ. Chưa cấu hình = hành vi cũ.
- **Revision comparison overview**: submit phân loại từng model
  `added|modified|deleted|unchanged` (deleted = có trong package
  đã deploy, không còn trong app; modified chỉ tính thay đổi
  nhìn thấy được, loại trường bookkeeping như diff UI); detail
  kèm `overview{added,modified,deleted,unchanged,models[]}`; UI
  tổng quan chip + danh sách model trước chi tiết diff.
- **Git branch**: `GET /git/branches` (bare repo thật + head rút
  gọn), `POST /git/branches {name,create}` tạo/chuyển nhánh
  (validate tên, checkout work clone, persist policy branch +
  audit `git.branch`); history/status theo nhánh cấu hình; UI
  chip nhánh + tạo nhánh mới.
- **Git pull**: `POST /git/pull` — local-path và https có
  credential pull thật (fetch + merge --ff-only + push bare +
  restore model qua owning module, trạng thái
  PULLED/UP_TO_DATE/CONFLICT/NOT_CONFIGURED/BLOCKED, audit
  `git.pull`); ssh vẫn bị chối transport.

### Partial còn lại
- Pull non-fast-forward là CONFLICT, chưa có merge/PR UI,
  stash/revert riêng. Approver
  chưa có workspace-level policy tách app-level. Revision capture
  tại điểm chạm governance, app-role enforce owning APIs, repo
  local ephemeral như cũ.

### Verify batch này
- Backend `GovernanceTest`+`InspectBackendTest`: **6/6 PASS**
  (thêm comments 2 người + body rỗng 400, scope
  outstanding/historic/bogus, approver chặn carol 403 + bob
  deploy, overview added, branch tạo/chuyển/404/400, pull
  local-path PULLED + model đổi tên thật + UP_TO_DATE, https
  BLOCKED). `mvn test-compile` sạch.
- Vitest **474/474**, `tsc --noEmit` sạch, `npm run build` OK.
- Chromium thật + backend thật (18081/15173, DB tươi, tắt stack
  sau test, port sạch): `governance-check.mjs` assert overview
  (1 modified/33 unchanged khớp diff hiển thị), Thảo luận (2),
  approver bob/release-managers, lọc Đang chờ, nhánh
  feature/evidence + nút pull, mobile overflow 0; **pageerror
  0**. Ảnh `docs/evidence-governance/` 01–06 (xem
  `bao-cao-test-browser.md` từng ảnh).

## P0 residual 2026-12-23 — git governance fail-closed (cụm E)

- Remote chỉ còn hai transport: `https://` và local-path dưới
  `<spike.governance.git-remote-allowed-dir>/<tenantId>/` khi
  operator bật tường minh (mặc định rỗng = tắt; production cần thêm
  `spike.governance.git-local-remote-allow-prod=true`).
  `http/git/ssh/scp-like`, `scheme::` (`ext::`, `fd::`),
  `file://`, userinfo/query/fragment trong URL, host bắt đầu
  `-` bị chối lúc save (400) và policy cũ chứa chúng bị
  BLOCKED + audit DENY lúc push/pull, không spawn git.
- Https egress kiểm lúc push/pull (resolve-all + phân loại địa
  chỉ): metadata/link-local luôn chặn kể cả allowlist; địa chỉ
  non-public cần host trong
  `spike.governance.git-remote-allowed-hosts` (exact host[:port],
  host-only = cổng 443); production (`prod` hoặc `postgres`
  không `dev`) mọi host https phải có trong allowlist. Lát B
  (2026-12-24): host resolve đúng một lần, mọi địa chỉ qua
  phân loại AddressScope rồi đóng băng vào pin single-use TTL
  120 giây, truyền cho git qua `http.curloptResolve` (reset
  entry thừa kế trước) nên libcurl chỉ nối tới địa chỉ đã
  kiểm, không resolve lại — rebinding giữa kiểm và nối không
  còn đáp án thứ hai; URL giữ hostname nên SNI/chứng chỉ
  (`http.sslVerify=true` ép) và askpass vẫn buộc theo
  hostname. Host ngoài allowlist/metadata chặn trước DNS và
  trước secret; redirect không bao giờ follow; config repo
  chứa `http.*`/`https.*`/`credential.*` bị chặn; env proxy
  bị scrub. (Credential injection đã wired ở lát 2 dưới, với
  allowlist mọi profile.)
- Tiến trình git: một runner duy nhất, argv không shell,
  `protocol.allow=never` (+https, file chỉ khi local đã
  validate/origin nội bộ, ext/fd/ssh/git/http never), credential
  helper/hooks/fsmonitor/pager/ssh-command/proxy bị vô hiệu,
  hook repo đích local không chạy
  (`--receive-pack/--upload-pack` hooksPath rỗng), env scrub
  `GIT_*` + `*_proxy` + `SSL_CERT_FILE/DIR`, HOME riêng, không
  system/global config, config repo chứa
  `insteadOf`/include/gitProxy/`http.*`/`https.*`/
  `credential.*` bị chặn, https remote không có DNS pin bị
  chặn trước spawn, timeout thật + output cap 64 KiB, stdin
  đóng.
- Branch validate mọi điểm lưu/đọc (kể cả `HEAD`/`refs/`);
  refspec luôn `HEAD:refs/heads/<branch>`. `gitSecretRef` một
  grammar `SecretRefs`: `secret://tenant/<name>` hoặc
  `secret://<name>` không dấu chấm (không `env/`/path store).
  API view redact
  userinfo/query của remote legacy.
- Verify: `GovernanceP0RegressionTest` 11/11, app
  `GovernanceTest` 4/4 trên EC2 (nền main `b6b6c9f`).

## Git PR/multi-env lát 2 2026-12-24 (design đóng băng, own-decision)

- **Credential https (2a)**: chỉ cấp khi remote https validated
  + egress + host:port nằm trong
  `spike.governance.git-remote-allowed-hosts` (mọi profile),
  kiểm trước khi spawn git và trước khi resolve secret.
  Resolve qua `secrets.api.BoundSecretPort`, context
  `tenant(tenant, GOVERNANCE_GIT, https://host:port)`;
  `secret://tenant/<name>` đọc tenant store đúng tenant
  (fingerprint `tenant:<version>`), `secret://<name>` qua
  operator binding khớp destination. Token vào git chỉ qua
  askpass script 0700 không chứa token + env tiến trình con,
  script chỉ trả lời prompt đúng host/path
  (`credential.useHttpPath=true`, username `x-access-token`),
  `http.followRedirects=false`, output scrub chuỗi token.
  Không secretRef: push anonymous giữ hành vi cũ, pull
  BLOCKED. Claim lock `gov_git_claim` theo
  tenant|workspace|app cho commit/push/pull/restore/PR-create/
  promote, trùng live claim = 409, hết hạn reclaim nguyên tử.
- **PR GitHub tối thiểu (2b)**: `GET/POST
  /apps/{appKey}/git/pull-requests`, `GET .../{number}`, đọc
  live từ provider, **không bảng PR**, không merge endpoint.
  Provider `GITHUB` (khác, kể cả `GITLAB`, 400 unsupported;
  chưa cấu hình list trả `NOT_CONFIGURED`). API host
  (`api.github.com` hoặc GHES `<host>/api/v3`) phải có entry
  exact trong cùng operator allowlist, egress OPERATOR +
  pinned `HttpTransport`, token Bearer resolve sau egress,
  body lỗi provider không echo (chỉ status +
  `GOVERNANCE_PROVIDER_FAILED`). Create idempotent: đã có PR
  open cùng head/base trả `existed:true` 200, tạo mới 201,
  `pushFirst` push trước qua đường push thường. Audit
  `git.pr.create` SUCCESS+FAILURE.
- **Multi-env (2c)**: `gov_app_environment` registry trong
  cùng deployment (remote/branch/base/provider/secretRef/
  approval/production/version optimistic), `PUT/GET/DELETE
  /apps/{appKey}/environments[/{envKey}]`, production ép
  `approvalRequired=true` ở server. `push`/`pull`/PR nhận
  `env` tuỳ chọn: có env đọc env row, không có đọc policy
  legacy, không đồng bộ hai chiều. Promote
  `POST .../environments/{envKey}/promote {commit,reason}`
  restore snapshot từ commit vào deployment này dưới approval
  gate của env (env approval-required = 409, đi approval flow
  hiện có), ghi `gov_promotion`
  SUCCESS/PARTIAL/FAILED + snapshot hash + audit. Xuyên
  instance/DB đi qua PR merge + pull ở instance đích, không
  fake deploy xuyên DB. Migration `V44` (đánh số lại khi hợp nhất: V38 core GD3, V39-V42 core GD4, V43 OAuth registry).
- **Lệch hợp đồng ghi rõ**: contract commit integrator
  (`BoundSecretPort` + ADR-0004 + PORT_CONSUMERS/baseline)
  chưa có trên branch lúc mở lát nên lát 2 mang contract +
  impl tối thiểu + ADR/baseline/pom; integrator đối chiếu
  một bản duy nhất khi hợp nhất lát 1. Claim TTL 300s
  (timeout git + biên) là chi tiết own-decision.
- Verify: `GitPrMultiEnvTest` 9/9 (token-leak probe fake git
  ghi argv + in token, allowlist chặn trước resolve/spawn,
  anonymous push, pull https credentialed fetch+restore qua
  wrapper rewrite local, PR existed/live, API host ngoài
  allowlist chặn trước resolve, env version/production/
  promote, claim conflict), `GovernanceP0RegressionTest`
  17/17, `BoundSecretResolverTest` + `TenantSecretStoreTest`
  xanh, app `GovernanceTest` 6/6, `arch-gate` PASS. Chưa có
  local HTTPS fixture server thật (pull/push https chứng minh
  bằng fake git + askpass, không TLS thật) và chưa QA
  assurance 3 QA — cổng đóng đợt còn nợ hai mục này.

- **Multi-env xuyên instance/DB, kênh direct (lát D,
  2026-12-24, own-decision; demo Hub 404)**: supersede một
  phần D9 — thêm kênh direct API bên cạnh kênh git PR, không
  xoá kênh git. Env registry mở rộng nullable
  `targetBaseUrl/targetSecretRef/inboundEnabled/
  inboundSecretRef` (mặc định tắt, secret chỉ reference).
  Gói v1 canonical JSON `{type,key,refKey,snapshot,modelHash}`
  + `snapshotHash` cùng chuẩn approval + `packageHash`
  SHA-256 canonical toàn manifest (trừ chính field hash) bọc
  mọi trường định danh; cap 500 model/4MB. Xác thực hai lớp:
  Bearer secret bound exact destination (purpose
  `GOVERNANCE_PROMOTION`) + HMAC-SHA256
  timestamp.idempotencyKey.packageHash cửa sổ 5 phút, đích
  verify bằng purpose `GOVERNANCE_PROMOTION_INBOUND`
  (không destination, mẫu CHANNEL_INBOUND), constant-time,
  sai bất kỳ = 401 generic + audit DENY, không oracle
  tenant/env. Host đích phải exact host:port trong operator
  allowlist `spike.governance.promotion-allowed-hosts`
  (rỗng = tắt fail-closed), https bắt buộc trừ khi operator
  bật `promotion-allow-http`, egress guard + DNS pin trước
  khi resolve secret, không redirect. Idempotency hai phía:
  nguồn lưu nguyên gói trên `gov_promotion` (channel DIRECT)
  để retry cùng key gửi byte-identical; đích unique
  (tenant, idempotency_key) trong `gov_promotion_inbound`,
  cùng key cùng hash trả kết quả đã lưu, khác hash 409.
  Approval production hai phía: nguồn chỉ gửi khi có approval
  APPROVED/DEPLOYED khớp snapshotHash (approve() cũ vẫn deploy
  tại nguồn, lát này chỉ đọc trạng thái duyệt để gate); đích
  env approval-required/production giữ PENDING_APPROVAL,
  operator đích approve/reject (chống self-approval theo actor
  nguồn; giới hạn: actor nguồn là chuỗi danh tính instance
  khác, chỉ so khớp cùng tenant/user naming). Apply chụp
  pre-state từng model (ABSENT nếu chưa có) rồi deploy qua
  owning module như git restore, trạng thái
  APPLIED/PARTIAL/FAILED trung thực; rollback deploy lại
  pre-state, model gói tạo mới không có API xoá an toàn nên
  báo ROLLBACK_PARTIAL liệt kê đúng model, không tuyên bố
  rollback sạch; rollback idempotent. Đích không tin tenant
  trong gói: phải khớp env registry đang bật inbound. Audit
  hai phía `environment.promote.direct.*` /
  `environment.promote.inbound.*`, không secret/token/URL
  userinfo. API +6 mappings (638): promote-direct, inbound
  machine (public-path, tự auth), inbound list/approve/
  reject/rollback. UI tab Môi trường trong GovernancePanel
  (form env, promote, lịch sử, gói đến) VI/EN. Migration V49 (renumbered from V48 at integrator merge; V48 is oauth token revocation)
  (V46 đã có trên main mới hơn lúc kiểm va chạm; kiểm lại số
  khi hợp nhất). Verify: CrossInstancePromotionTest 9/9
  (replay/tamper/SSRF-allowlist/secret-leak/tenant/approval/
  rollback), governance 35/35, secrets 24/24, frontend
  955/955 + build, arch-gate PASS (baseline đo lại exact).
  Hai instance/DB thật + screenshot: xem báo cáo lát D.
