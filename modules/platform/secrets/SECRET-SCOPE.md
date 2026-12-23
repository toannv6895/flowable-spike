# Secret scope (P0 residual) — vận hành & migration

Definition/policy giữ nguyên cú pháp `secret://<name>`
(name: `[A-Za-z0-9][A-Za-z0-9_-]*`). Tenant không còn khai được
`secret://env/...`, `secret://vault/<path>#field`, legacy name có
dấu chấm hay bất kỳ path store nào: backend do operator đăng ký
qua binding, gắn đúng tenant + purpose + destination.

## Binding

```properties
spike.secrets.bindings.<tenant>.<purpose>.<name>.ref=secret://vault/tenants/<tenant>/svc/payments#apiKey
spike.secrets.bindings.<tenant>.<purpose>.<name>.destinations=https://api.example.com:443,https://backup.example.com
```

- `<purpose>` viết kebab-case: `service-auth`, `service-oauth2`,
  `channel-inbound`, `channel-outbound`, `channel-external`,
  `identity-oidc`, `governance-git`.
- `destinations`: exact scheme+host+port, không wildcard, không
  userinfo/query/fragment, không metadata host. Port bỏ trống =
  port mặc định của scheme. `channel-inbound` bắt buộc để trống.
- Destination theo consumer: SR auth = URL cuối sau render;
  OAuth2 client secret = token/exchange URL; webhook outbound =
  `options.url`; external = endpoint AWS (hoặc
  `https://sqs|sns.<region>.amazonaws.com:443`), host/port SMTP/IMAP
  (`smtp://`, `smtps://`, `imap://`, `imaps://`), JDBC
  (`postgresql://host:5432`, `mysql://host:3306`, ...); OIDC =
  token endpoint thật sau discovery.
- Backend `ref` vẫn qua env-denylist/store-prefix: backend
  `secret://env/<tên credential nền tảng>` bị chối ngay lúc
  startup kể cả trong binding. Binding sai cú pháp/purpose/
  destination = startup fail, nêu tên binding, không nêu giá trị.
- Không binding / sai tenant / sai purpose / destination ngoài
  binding: fail-closed, message không phân biệt "không tồn tại"
  với "ngoài scope", không echo raw ref. Log chỉ ghi
  tenant/purpose/destination-host/name/reason-code.
- Cache key gồm origin+tenant+purpose+destination+backend ref,
  TTL `spike.secrets.cache-ttl-seconds` (trần 3600s), trần 1024
  entry, hết hạn bị evict. Đổi binding = đổi property + restart
  (cache bắt đầu rỗng); rotate giá trị ở store có hiệu lực sau
  TTL hoặc `invalidateAll`.

## Enforce theo profile

`spike.secrets.tenant-scope.enforce` trống = dev tắt, ngoài dev
bật. Dev tắt: tenant ref chưa có binding resolve theo namespace
legacy cũ + warn một lần mỗi (tenant,purpose,name); binding đã
đăng ký vẫn được enforce cả ở dev (sai destination là chặn).
`enforce=false` tường minh ngoài dev = startup fail.

## Migration trước khi bật prod

1. Chạy `scan-secret-bindings.sql` (chỉ đọc) trên DB prod, lấy
   danh sách (tenant, purpose suy từ loại definition, name,
   destination khai trong definition). Script không in giá trị
   secret; ref không canonical (`env/`, `vault/`, `#field`, dấu
   chấm) được đánh dấu `NON_CANONICAL` — phải đổi tên trong
   definition thành `secret://<name>` trước.
2. Mỗi dòng tạo một binding. Secret dùng chung xuyên tenant phải
   tách binding từng tenant (có thể cùng backend ref nếu operator
   chủ đích; destinations vẫn riêng từng tenant).
3. Webhook inbound dùng hash (`spike.eventregistry.secret-hashes.*`):
   ở scope enforced, hash chỉ được honoured khi có binding
   `channel-inbound` cho đúng tenant/name (destinations trống).
4. Kiểm tra destination thật lúc runtime có thể khác baseUrl lúc
   save (template/discovery) — binding theo host sẽ thật sự nhận
   secret.
5. Chưa có binding = tính năng đó dừng ở prod (fail-closed), không
   tự sửa dữ liệu. Operator config (directory/SMTP/broker/SAML/
   session/sync) không cần binding.
