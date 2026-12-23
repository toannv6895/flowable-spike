# P0 residual — runbook vận hành (git governance / secret scope / DNS pinning)

Áp dụng cho branch `p0-residual` (merge E `4fcf040` + F `b8c1e8c` +
G `95e74e8` trên nền main `b6b6c9f`). Property mẫu nằm cuối
`app/src/main/resources/application.properties` (comment, mặc định
fail-closed). Chi tiết secret: `modules/platform/secrets/SECRET-SCOPE.md`;
governance: `docs/governance-status.md`; pinning: `docs/adr/0001-httpclient5-pinned-egress.md`.

## 1. Trước khi bật prod — scan bắt buộc

1. **Secret bindings.** Chạy `modules/platform/secrets/scan-secret-bindings.sql`
   (chỉ đọc) trên DB prod. Mỗi dòng (tenant, purpose, name,
   destination) tạo một binding
   `spike.secrets.bindings.<tenant>.<purpose>.<name>.{ref,destinations}`.
   Dòng `NON_CANONICAL` (`secret://env/...`, `vault/...#field`, tên có
   dấu chấm) phải đổi definition thành `secret://<name>` trước.
   Chưa có binding = tính năng đó dừng ở prod (fail-closed, message
   không phân biệt không-tồn-tại với ngoài-scope). Đổi binding cần
   restart; rotate giá trị ở store có hiệu lực sau TTL cache
   (`spike.secrets.cache-ttl-seconds`, trần 3600s).
2. **Git policy cũ.** Liệt kê policy sẽ BLOCKED sau nâng cấp (không in
   `git_secret_ref` đầy đủ nếu chứa path):

   ```sql
   SELECT tenant_id, workspace_key, app_key, git_remote_url
   FROM gov_policy
   WHERE git_remote_url IS NOT NULL AND git_remote_url <> '';
   ```

   Phân loại thủ công: `http/git/ssh/scp-like` và local-path ngoài
   `<allowed-dir>/<tenantId>/` sẽ BLOCKED lúc push/pull (git không
   spawn, audit DENY); https ở prod cần host trong
   `spike.governance.git-remote-allowed-hosts`. Dữ liệu không tự
   xoá/sửa; save mới các dạng bị cấm trả 400.
3. **Egress allowlist.** Rà `spike.egress.user-defined.allowed-hosts` /
   `spike.egress.operator.allowed-hosts`: exact host[:port], chỉ host
   on-prem thật cần private. Metadata/link-local không bao giờ mở,
   kể cả allowlist. Firewall egress chặn metadata endpoint vẫn là lớp
   bù bắt buộc (xem residual §4).

## 2. Cấu hình

- Git: `spike.governance.git-remote-allowed-hosts` (prod rỗng =
  https push/pull BLOCKED), `spike.governance.git-remote-allowed-dir`
  (rỗng = local-path tắt; path phải dưới `<allowed-dir>/<tenantId>/`),
  `spike.governance.git-local-remote-allow-prod` (mặc định false).
  Https cần auth vẫn BLOCKED trung thực: credential injection chưa
  wired, `gitSecretRef` mới chỉ validate grammar `secret://<name>`.
- Secret: `spike.secrets.tenant-scope.enforce` trống = dev tắt, ngoài
  dev bật; `false` tường minh ngoài dev = startup fail. Binding sai
  cú pháp/purpose/destination/backend env-denylist = startup fail nêu
  tên binding, không nêu giá trị.
- Egress pinning: luôn bật, không có cờ tắt (rollback = revert
  commit). Transport ghim địa chỉ đã qua guard, giữ hostname gốc cho
  SNI/cert/Host, HTTP/1.1, không pool xuyên target, bỏ qua JVM proxy
  properties. Deployment bắt buộc qua proxy: các đường egress này sẽ
  không dùng proxy — cần proxy tự thực thi guard+pin hoặc thiết kế
  riêng trước khi mở lại, không bật lại proxy hệ thống lặng lẽ.

## 3. Hành vi đổi có chủ đích (differential phải thấy đúng các lệch này)

- Git save `http/git/ssh/scp-like`/local-path không allowed-dir:
  2xx → 400; push/pull policy cũ các dạng trên + https ngoài
  allowlist ở prod: chạy được → BLOCKED, git không spawn.
- Secret tenant-authored không binding/sai tenant/sai purpose/sai
  destination ở prod: resolve được → fail-closed, destination không
  nhận request. Validator save chặn `secret://env/...`/path store
  trong definition tenant.
- DNS rebind sang private/metadata: connect được → tới địa chỉ đã
  kiểm hoặc bị chặn; transport đổi cơ chế mất HTTP/2 + pooling.
- JWKS: host không resolve được lúc startup thì startup fail
  (trước đây Nimbus lazy), fail-closed.
- Không được đổi: happy path có binding/allowlist đúng, operator
  secret, inventory endpoint (delta 0).

## 4. Residual có tên — không tuyên bố đã đóng

- **Git https DNS**: git subprocess tự resolve lại, không ghim được;
  host đã allowlist bị chiếm DNS vẫn có thể SSRF nội bộ qua https.
  Kiểm soát bù: allowlist exact host ở prod + egress firewall/proxy
  chặn metadata/private. Ssh host-key + https credential injection
  chưa thiết kế (transport tương ứng BLOCKED).
- **AWS SDK endpoint**: Cognito directory, SQS/SNS external channel —
  SDK tự resolve/connect, chưa pin. (Secret store Vault/AWS/Azure đi
  qua transport đã pin.)
- **Broker/external channel**: Kafka/Rabbit/JMS/Camel — operator
  config, chưa pin.
- **LDAP**: JNDI tự resolve, chưa pin.
- **SMTP/email**: notification SMTP + Jakarta Mail external — chưa pin.
- **Allowlist host trỏ private có chủ đích**: pin đóng TOCTOU
  kiểm↔nối, không đóng host allowlisted do kẻ kiểm soát DNS trỏ
  private trong allowlist; cần allowlist địa chỉ/CIDR hoặc chấp nhận
  rủi ro ghi tại đây.
- **Secret binding operator-config**: chưa API/UI/rotate tự phục vụ;
  tenant không tự đăng ký secret được. Scan SQL chưa chạy trên DB
  thật tại thời điểm merge — phải chạy ở §1 trước prod.
- **PinnedHttpSender trùng 5 bản** (web/engineshared/eventregistry/
  secrets/audit, ratchet cấm cạnh dùng chung): giữ giống hệt bằng
  kỷ luật review; trích xuất dùng chung cần ADR đổi luật module.

## 5. Cổng trước khi merge vào main

1. Differential hai baseline: `b6b6c9f` ↔ cây sau merge (chỉ lệch §3)
   và freeze `32044a2e` ↔ cây sau merge (chỉ lệch P0 + merge sau P0 +
   §3), corpus trước sweep hoặc DB tươi giữa lớp, inventory delta 0,
   sweep wrong-group diff 0 và fail-open mới 0.
2. Full suite so registry mốc, không đỏ mới ngoài danh sách đã biết;
   test P0 app-level còn BLOCKED ở checkpoint phải có kết quả.
3. `tools/arch/arch-gate` xanh; quét credential toàn diff trước push.
4. QA đối kháng assurance (secret/egress/git) đóng hoặc carry-over có
   tên + mức rủi ro.
5. Scan §1 đã chạy trên dữ liệu thật của môi trường đích và binding/
   allowlist đã tạo trước khi bật prod.
