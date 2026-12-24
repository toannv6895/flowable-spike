# RBAC matrix — backend (2026-12-24, branch rbac-matrix-20261224)

Nhãn: own-decision trên nền RBAC lát 1/2 + feature-centric
(main `5933eded`); permission Hub là chuỗi đang enforce
[observed trong code], còn lại own-decision. Chưa phải parity
claim. Frontend ma trận là lát riêng dùng chung cây, backend
không đụng frontend.

## Đã xây (module `security`, không module/dependency mới)

- **Đọc ma trận một lượt** `GET /api/rbac/matrix?module=&feature=&q=&sensitiveOnly=&effect=`
  (cấp đọc): hàng = permission, feature = khoá bỏ segment
  action cuối, action = segment cuối; ô role
  allow/deny/none kèm published/draft effect, wildcard,
  locked, nguồn pattern, số gán, yêu cầu duyệt đang chờ; ô
  group/user chỉ ô có đường gán còn hạn, effect hiệu lực
  (deny tenant thắng allow), directEffect, via role keys, hạn
  gần nhất; kèm cột role/group/user, danh sách feature/action
  và gán chủ thể đang chờ duyệt. Tenant luôn từ danh tính.
- **Ghi theo ô** `POST /api/rbac/matrix/cells` (cấp quản trị,
  step-up khi chạm nhạy cảm): tối đa 200 ô/lô, mỗi ô đúng một
  role hoặc một chủ thể (user/group), effect allow/deny/none.
  Kiểm tra mọi hàng trước khi áp, một transaction cả lô, đi
  qua đúng đường feature-centric từng hàng — không engine hay
  bảng grant thứ hai. 200 áp hết, 202 có phần chờ duyệt.
- **Chủ thể deny trực tiếp**: `subjectChanges[].effect=deny`
  (hoặc ô subject deny) gán vào role quản lý
  `featdeny-<slug>` đúng một grant deny chính xác scope
  tenant; allow qua `feat-<slug>` như cũ; none gỡ cả hai.
  Deny/none là thu hẹp quyền nên áp ngay.
- **Duyệt hai người kín cho cấp allow nhạy cảm**: luôn qua
  publish/duyệt hai người kể cả khi role quản lý đã publish
  (trước đây lần cấp sau áp ngay một người). Gán chờ lưu bền
  ở `rbac_pending_subject_grant` (migration V61, integrator
  đánh lại số nếu main tiến) theo approval; người thứ hai
  duyệt thì tự gán (`applied`), từ chối/hết hạn/draft đổi
  không gán (`rejected`/`expired`/`superseded`), chủ thể
  trùng người duyệt/người yêu cầu hoặc xung đột SoD lúc áp
  thì `blocked` kèm audit. `GET /api/rbac/pending-subject-grants?status=`
  (cấp quản trị) liệt kê theo tenant.
- **JWT claims mapping**: `GET /api/rbac/claims-mapping` ghi
  hợp đồng (groups+roles gộp một tập authority, so khớp chuỗi
  chính xác với subject group của assignment trong tenant của
  phiên, tenant không lấy từ body). `POST /api/rbac/preview/claims`
  mô phỏng claims groups/roles của một user, đối chiếu
  membership chuẩn: authority chỉ có trong claim bị loại khỏi
  quyết định hiệu lực và cảnh báo, `rawClaimsDecision` cho
  thấy chênh lệch nếu tin nguyên chuỗi claim; bypass legacy
  hiện rõ. Preview cũ (group chuẩn server resolve) giữ nguyên.
- **Sửa lỗ nhạy cảm 4 segment**: permission Hub 4 segment có
  action delete/export/... (vd `hub:instance:work:delete`)
  nay là nhạy cảm như khoá 3 segment — trước đây lọt khỏi
  step-up/duyệt hai người.
- **Audit**: ghi ô ma trận (`rbac-permission.matrix-change`),
  tạo/áp/chặn gán chờ duyệt, đọc ma trận và preview claims
  (`rbac-role.view`) vào audit thống nhất, nhạy cảm, cùng
  transaction với thao tác ghi.

## Kiểm chứng

Xem báo cáo branch: test module security (ma trận/tenant/
claims/duyệt hai người trên H2 thật), app compile, arch-gate
trên main mới nhất, quét credential trước push. PG17 thật cô
lập: V58+V59+V61 áp sạch, luồng pending grant của ma trận
xanh; qua đó sửa bug PG có sẵn ở `insertPublishApproval`
(RETURN_GENERATED_KEYS trả mọi cột trên PG, publish nhạy cảm
vỡ — H2 không bắt được).

## Carry-over (ghi rõ)

- Đường enforce thật vẫn tin authority từ phiên/JWT đã qua
  IdentityClaimMapper (kèm đồng bộ membership); giao canonical
  mới áp ở preview claims, chưa đổi decide/enforce — đổi
  enforce cần chu kỳ shadow riêng vì group legacy
  (`access-hub`...) có thể ngoài canonical.
- Ô ma trận ở scope tenant; grant/gán scope hẹp hiện trong
  provenance (via/detailedEffect) nhưng chưa sửa được theo ô.
- Group picker phía UI phải dùng danh mục canonical như
  assign/decide (residual feature-centric cũ, phía frontend).
- `RbacEnforcePgTest.seedGateAndShadowOnPostgres` đỏ sẵn trên
  main sạch (kỳ vọng seed 9 role/persona cũ, system roles đã
  mở rộng ở lát perm-hide; test bị skip khi không có
  PG_TEST_URL nên không ai thấy). Lát này sửa kỳ vọng số role
  theo `RbacSystemRoles.roles().size()`, assertion persona
  tiếp theo vẫn lệch — thuộc lát perm-hide/gate, chưa sửa ở
  đây.
