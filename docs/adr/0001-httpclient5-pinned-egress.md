# ADR-0001: Apache HttpClient 5 làm transport egress ghim địa chỉ DNS

Ngày: 2026-12-23. Người quyết: dev cụm G (P0 residual), theo thiết kế
`2026-12-23-p0-residual/design.md` §5.1 phương án (A) và chỉ đạo thi
công "ưu tiên thư viện đã có trong dependency tree có DNS seam;
không thêm dependency mới nếu chưa chứng minh cần".
Trạng thái: hiệu lực.

## Bối cảnh

DNS rebinding (DL-P0-08, adversarial R-05): `EgressGuard` resolve +
phân loại địa chỉ, nhưng transport JDK `java.net.http` resolve lại
lúc connect; địa chỉ đã kiểm bị vứt đi. JDK `HttpClient` (Java 21)
không có API công khai cho custom DNS resolver/connect-address, và
thay host trong URI bằng IP phá SNI, hostname verification và Host.

Đã kiểm dependency tree hiện tại trên main `b6b6c9f` (S0 cụm G):
không có OkHttp, Apache HttpClient 4/5 hay thư viện HTTP nào có DNS
seam trong pom trực tiếp lẫn `dependency:tree` của app. Các đường
đã có đều không có seam: JDK `java.net.http`, AWS SDK
`url-connection-client` (HttpURLConnection), Spring `RestTemplate`
mặc định. Vì vậy dependency mới là cần thiết để pin thật; phương án
socket + HTTP parser tự viết (design §5.1 B) đặt parser/TLS tự chế
đúng bề mặt nhạy cảm nhất (smuggling, chunked, ALPN) và phá luật
kernel không-I/O, nên bị loại.

## Quyết định

Thêm Apache HttpClient 5 (`org.apache.httpcomponents.client5:
httpclient5` + `org.apache.httpcomponents.core5:httpcore5` khai
trực tiếp ở module thật sự import: web, engineshared,
eventregistry, secrets, audit; identity đi qua `web.api`
HttpTransport pinned). Dùng seam `DnsResolver` trả đúng tập địa
chỉ guard đã kiểm; hostname gốc giữ cho SNI, hostname verification
(`DefaultHostnameVerifier`) và Host. Redirect không follow, không
proxy (bỏ qua JVM proxy system properties), không retry tự động,
không nén nội dung, client một kết nối dùng một lần cho mỗi send
(không pool dùng chung xuyên target/tenant/policy).

Version không pin riêng: Spring Boot parent 4.0.10 quản lý
httpclient5 5.5.2 / httpcore5 5.3.6 qua BOM, cùng nhịp nâng cấp
với toàn bộ Spring stack. License Apache-2.0 (cả hai artifact).
Transitive compile: httpcore5, httpcore5-h2, slf4j-api (đã có);
conscrypt là optional, không kéo vào. Không thêm repository,
không shade, không fork.

Hàng `tools/arch/import-artifact.tsv` cho `org.apache.hc.client5`
và `org.apache.hc.core5` đi cùng diff này; pom module sinh lại
bằng `tools/arch/generate-poms.py --place`, không sửa tay.

## Hệ quả

- Địa chỉ đã kiểm là địa chỉ đã nối cho các transport HTTP đã nối
  (SR REST/OAuth2, webhook probe/send, modeling, OIDC
  discovery/token/userinfo/introspection/revoke + JWKS Nimbus,
  directory, secret store, Quickwit). Đường ngoài HTTP transport
  (AWS SDK endpoint, broker/Camel, LDAP, SMTP, git subprocess)
  vẫn là residual có tên, không tuyên bố đã pin.
- Mất connection pooling xuyên request và HTTP/2 ở các transport
  này (HTTP/1.1, client dùng một lần): đổi hành vi có chủ đích,
  ghi differential; hiệu năng đổi lấy cô lập pool theo target.
- Deployment bắt buộc qua proxy sẽ không còn dùng được các đường
  egress này (proxy bị bỏ qua tường minh, fail-closed): cần quyết
  định riêng + thiết kế proxy thực thi guard/pin trước khi mở lại.
- `PinnedHttpSender` trùng lặp theo module (ratchet cấm cạnh về
  web từ core/secrets/audit, kernel không I/O): giữ các bản hành
  vi giống hệt nhau; trích xuất dùng chung cần ADR đổi luật module.
