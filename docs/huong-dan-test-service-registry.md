# Hướng dẫn test Service Registry step by step

Tài liệu này hướng dẫn kiểm chứng phần Service Registry đã implement trên nền Flowable Open Source 8.0.0 + Spring Boot 4.0.10 + Java 21, bằng hai cách: test tự động và test thủ công qua Postman.

File đi kèm:

- `flowable-spike.zip` — mã nguồn (giải nén thành thư mục `flowable-spike`).
- `flowable-service-registry.postman_collection.json` — Postman collection, import trực tiếp vào Postman.
- `service-registry-status.md` — bảng đối chiếu hạng mục SR-01 đến SR-12.

---

## Phần A. Chạy test tự động (5 phút)

### Bước A1. Chuẩn bị

- JDK 21 trở lên: kiểm tra bằng `java -version`.
- Maven 3.9 trở lên: kiểm tra bằng `mvn -version`.
- Giải nén `flowable-spike.zip`, mở terminal tại thư mục `flowable-spike`.

### Bước A2. Chạy toàn bộ test

```bash
mvn test
```

Kết quả mong đợi ở cuối log:

```
Tests run: 14, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

14 test gồm:

| Nhóm | Test | Kiểm chứng |
|---|---|---|
| Spike BPMN/CMMN/DMN (5) | high risk, low risk, error boundary, CMMN, DMN | Custom task dùng chung BPMN + CMMN, mapping missing/null, error mapping |
| Service Registry epic (9) | versioning, bearer + body template, OAuth2, applyOnError, script/bean/database, authorization + validation, OpenAPI import + logs | Toàn bộ backend Service Registry |

Lưu ý: trong test tự động, HTTP được fake ở seam `HttpTransport` vì sandbox của Muse chặn direct TCP từ Java. Trên máy của bạn, test vẫn chạy theo cách này và không cần mạng ngoài ngoài Maven Central để tải dependency lần đầu.

### Bước A3. Chạy riêng một nhóm test (tùy chọn)

```bash
mvn test -Dtest=ServiceRegistrySpikeTest
mvn test -Dtest=ServiceRegistryEpicTest
```

---

## Phần B. Test thủ công qua Postman (15 phút)

Phần này chạy ứng dụng thật, gọi REST thật tới một stub service, và kiểm chứng bằng Postman collection có sẵn assertion.

### Bước B1. Chạy stub external service

Mở terminal thứ nhất trong thư mục `flowable-spike`:

```bash
python3 docs/stub_server.py
```

Kết quả mong đợi: `Stub service listening on http://localhost:18080`.

Stub này đóng vai hệ thống ngoài, có các endpoint:

| Endpoint | Hành vi |
|---|---|
| `GET /customers/C-100` | Khách hàng risk HIGH, có field `nickname: null` |
| `GET /customers/C-200` | Khách hàng risk LOW |
| `GET /customers/search` | Danh sách 2 khách hàng |
| `POST /orders` | Tạo order, trả `ORD-1` |
| `POST /oauth/token` | Trả access token |
| `POST /fail` | Trả 422 kèm lý do |

Stub in ra log mỗi request kèm header Authorization và body, dùng để kiểm chứng ở các bước sau.

### Bước B2. Chạy ứng dụng

Mở terminal thứ hai trong thư mục `flowable-spike`:

```bash
mvn spring-boot:run -Dspring-boot.run.arguments="--sr.secrets.api-token=test-token-123 --sr.secrets.oauth-secret=oauth-secret-456"
```

Hai tham số `sr.secrets.*` là nơi secret thật được cấu hình; service definition chỉ chứa tham chiếu `secret://api-token`. Ứng dụng lắng nghe tại `http://localhost:8080`. Khi log hiện `Started SpikeApplication` là sẵn sàng.

Kiểm tra nhanh bằng trình duyệt hoặc curl:

```bash
curl http://localhost:8080/api/service-registry/definitions
```

Kết quả mong đợi: JSON chứa `customerService` được seed sẵn, trỏ tới stub ở `http://localhost:18080`.

### Bước B3. Import Postman collection

1. Mở Postman, chọn **Import**, chọn file `flowable-service-registry.postman_collection.json`.
2. Collection **Flowable Service Registry** xuất hiện với 7 thư mục đánh số theo thứ tự chạy.
3. Biến collection đã đặt sẵn: `baseUrl=http://localhost:8080`, `tenant=default`, `user=olivia`, `groups=finance`. Chỉ sửa nếu bạn chạy app ở cổng khác.

Chạy các thư mục theo đúng thứ tự 1 đến 7, vì bước sau phụ thuộc definition đã deploy ở bước trước. Mỗi request đã có assertion trong tab Tests; sau khi Send, kiểm tra tab **Test Results** đều xanh.

### Bước B4. Thư mục 1 — Definitions

1. **List definitions**: thấy `customerService` trong danh sách.
2. **Get customerService**: response có operation `lookupCustomer`, method GET, path `/customers/{customerId}`.
3. **Deploy orderService**: response trả definition với `version` từ 1 trở lên. Đây là service POST có Bearer auth qua secret reference và body template.
4. **Deploy orderService again**: gọi lại cùng request, `version` tăng thêm 1. Đây là kiểm chứng versioning.
5. **Get orderService pinned version 1**: trả đúng version 1 dù đã có version mới hơn.

### Bước B5. Thư mục 2 — Test / Preview operation

Đây là tương đương tính năng test service model trong Design của Enterprise: gọi operation trực tiếp, không cần deploy process.

1. **Test lookupCustomer C-100**: response chứa `"risk": {"tier": "HIGH", ...}` và `"nickname": null`.
2. **Test lookupCustomer C-200**: tier là `LOW`.
3. **Test lookupCustomer unknown**: HTTP 404, body chứa `"errorCode": "SERVICE_HTTP_404"`.
4. **Test createOrder**: response chứa `"orderId": "ORD-1"`. Đồng thời nhìn terminal stub: dòng log `POST /orders` phải có `auth=Bearer test-token-123` và body `{"customerId":"C-100","amount":250}`. Đây là kiểm chứng secret reference và body template.
5. **Test missing required input**: bỏ `amount`, response lỗi `INPUT_REQUIRED`. Đây là kiểm chứng parameter schema validation.
6. **Deploy strictService (output schema)**: definition khai báo output bắt buộc `items` (array) và `total` (integer, path `total`) cho operation search.
7. **Test output schema invalid (502)**: stub chỉ trả `items`, không có `total`, nên response phải là HTTP 502 với `errorCode: OUTPUT_SCHEMA_INVALID`. Đây là kiểm chứng enforce output schema trên đường test/preview.

### Bước B6. Thư mục 3 — Script service

1. **Deploy calcService**: service loại SCRIPT, operation `vat` chứa biểu thức SpEL `{'total': #amount * 1.21}`.
2. **Test vat calculation** với `amount=100`: response `{"total": 121}`.

### Bước B7. Thư mục 4 — Authorization theo group

1. **Deploy restrictedService**: definition có `allowedGroups: ["finance"]`.
2. **Search as finance**: header `X-Groups: finance`, response trả 2 items.
3. **Search as sales**: header `X-Groups: sales`, response HTTP 403 với `errorCode: SERVICE_FORBIDDEN`.

Lưu ý: header `X-User` / `X-Tenant` / `X-Groups` là stand-in cho identity OIDC của platform; khi có Phase 1 platform foundation, các header này sẽ được thay bằng token thật.

### Bước B8. Thư mục 5 — OpenAPI import + form binding

1. **Import OpenAPI as petService**: gửi một OpenAPI 3 JSON tối thiểu, response là service definition đã sinh với operation `searchCustomers`.
2. **Form-binding search petService**: gọi endpoint search mà form component Service Model Select/Data Table sẽ dùng, response trả 2 items.

### Bước B9. Thư mục 6 — Logs & metrics

1. **Execution logs**: danh sách các lần gọi ở các bước trên, gồm cả SUCCESS và ERROR, có service key, operation, version, thời lượng. Kiểm tra không có secret nào xuất hiện trong log.
2. **Metrics**: `success` lớn hơn 0, `error` đếm các lần gọi lỗi như C-404 và sales bị 403.

### Bước B10. Thư mục 7 — Cleanup

Chạy 5 request DELETE để xóa các definition đã tạo trong lúc test (gồm cả `strictService`). `customerService` seed sẵn được giữ lại. Sau đó dừng ứng dụng và stub bằng Ctrl+C ở hai terminal.

---

## Phần C. Kiểm chứng BPMN/CMMN task bằng mắt

Phần này không có REST endpoint riêng trong bản hiện tại; cách kiểm chứng là đọc model và test tự động:

1. Mở `src/main/resources/processes/customer-onboarding.bpmn20.xml`: service task có `flowable:delegateExpression="${serviceRegistryTask}"` và extension elements `sr:service`, `sr:inputMapping`, `sr:outputMapping`, `sr:errorMapping`. Boundary error event bắt mã `CUSTOMER_NOT_FOUND`.
2. Mở `src/main/resources/cmmn/customer-case.cmmn`: cùng delegate trong CMMN, nhưng phần tử là `<task flowable:type="java">` vì `<serviceTask>` không thuộc XSD CMMN 1.1 của bản OSS.
3. Chạy `mvn test -Dtest=ServiceRegistrySpikeTest` để xem 5 kịch bản BPMN/CMMN/DMN pass.
4. **Expression input mapping** chỉ áp dụng ở mapping của task BPMN/CMMN (test/preview nhận inputs trực tiếp nên không có bước Postman riêng). Dạng khai báo trong `sr:inputMapping`: `[{"name":"customerId","expression":"${customer.id}"},{"name":"label","expression":"customer.firstName + ' ' + customer.lastName"}]`. Kiểm chứng tự động: test `expressionInputMappingUsesNestedVariablesAndConcatenation` trong `ServiceRegistryEpicTest`.

---

## Xử lý sự cố thường gặp

| Hiện tượng | Nguyên nhân và cách xử lý |
|---|---|
| `mvn test` lỗi tải dependency | Máy chưa có mạng tới Maven Central hoặc proxy chặn Java. Kiểm tra proxy của Maven trong `~/.m2/settings.xml`. |
| Postman báo connection refused ở cổng 8080 | Ứng dụng chưa chạy xong hoặc cổng bị chiếm. Đợi log `Started SpikeApplication`, hoặc đổi cổng bằng `--server.port=8081` và sửa biến `baseUrl`. |
| Test createOrder trả lỗi secret | Chưa truyền `sr.secrets.api-token` khi chạy app ở bước B2. Dừng app và chạy lại đúng lệnh. |
| Lookup trả 404 cho C-100 | Stub chưa chạy ở cổng 18080, hoặc `customerService` đang trỏ base URL khác. Kiểm tra terminal stub và request Get customerService. |
| Version không tăng khi deploy lại | Đang xem definition của tenant khác. Kiểm tra header `X-Tenant` và biến `tenant` trong collection. |
| Search as sales không bị 403 | Header `X-Groups` bị sửa thành finance. Request này cố ý đặt `sales` để kiểm chứng chặn quyền. |

---

## Phạm vi chưa kiểm chứng được bằng tài liệu này

- Editor Service Registry trong Design và deploy theo app package: thuộc Design epic, chưa implement.
- Component form Service Button/Select/Data Table: backend API đã có, UI chờ Form Engine.
- Multipart/gzip, retry/circuit breaker, transient output variable, MCP client.
- Vault/KMS và OIDC thật thay cho env secret và header identity stand-in.
