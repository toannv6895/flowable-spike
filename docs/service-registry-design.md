# Service Registry — System Design, API Contract & Low-Level Design

| Mục | Nội dung |
|---|---|
| Phiên bản tài liệu | 1.0 — 13/12/2026 |
| Phạm vi | Backend Service Registry trên Flowable Open Source 8.0.0 + Spring Boot 4.0.10 + Java 21 |
| Mã nguồn | `flowable-spike`, package `com.example.spike.serviceregistry` |
| Trạng thái | Đã implement và kiểm chứng 14/14 test tự động; đối chiếu backlog SR-01..SR-12 trong `service-registry-status.md` |
| Tài liệu liên quan | `huong-dan-test-service-registry.md`, `flowable-service-registry.postman_collection.json`, `flowable-parity-backlog.md` |

Tài liệu này mô tả **hệ thống như đã implement**, đồng thời ghi rõ điểm nào là stand-in tạm thời và điểm nào là thiết kế đích cho production. Các mục đánh dấu **[Đích]** là thiết kế cần đạt khi đưa vào platform thật; không đánh dấu là hành vi hiện tại của code.

---

# PHẦN 1. SYSTEM DESIGN

## 1.1. Bối cảnh và mục tiêu

Flowable Enterprise cung cấp Service Registry: một lớp trừu tượng cho phép mô hình BPMN/CMMN và form gọi hệ thống ngoài (REST, database, script, bean) thông qua *service definition* có version, thay vì hard-code URL/credential vào từng mô hình. Bản Community/Open Source không có tính năng này; engine chỉ có service task gọi Java delegate hoặc HTTP thô.

Mục tiêu của module này:

1. Tái tạo cơ chế Service Registry ở mức runtime tương đương Enterprise, dựa trên quan sát demo và tài liệu công khai (clean-room), không sao chép mã nguồn hay tài sản độc quyền.
2. Dùng extension point chính thức của engine, **không fork** Flowable OSS.
3. Một custom task duy nhất dùng chung cho BPMN và CMMN.
4. Definition có version và tenant, để instance đang chạy không bị ảnh hưởng khi definition thay đổi.
5. Secret không bao giờ nằm trong definition, log hay response.
6. Cung cấp API để Design editor, form component và Hub tiêu thụ ở các epic sau.

Ngoài phạm vi của module: editor UI trong Design, component form, deploy theo app package, MCP client. Các phần này thuộc epic Design/Form/Hub nhưng API contract ở Phần 2 đã dự trù cho chúng.

## 1.2. Nguyên tắc thiết kế

| # | Nguyên tắc | Hệ quả trong thiết kế |
|---|---|---|
| P1 | Không fork engine | Custom task là Spring bean implement `JavaDelegate` + `PlanItemJavaDelegate`; cấu hình qua extension elements |
| P2 | Definition là dữ liệu, không phải code | Definition lưu JSON trong DB, deploy tạo version mới, runtime resolve theo key/tenant/version |
| P3 | Secret theo tham chiếu | Definition chỉ chứa `secret://name`; giá trị thật resolve lúc chạy qua `SecretResolver` |
| P4 | Mapping là hợp đồng tường minh | Input/output mapping khai báo chính sách missing/null/applyOn, không suy đoán ngầm |
| P5 | Lỗi nghiệp vụ tách khỏi lỗi kỹ thuật | HTTP status map thành BPMN error để boundary event xử lý; lỗi kỹ thuật ném exception có mã |
| P6 | Quan sát được nhưng không rò rỉ | Mọi lần gọi ghi execution log; log không chứa secret, payload cắt ngắn |
| P7 | Chặn lạm dụng từ đầu | SSRF allowlist, SQL chỉ SELECT tham số hóa, script sandbox, phân quyền theo group |

## 1.3. Kiến trúc tổng thể

```mermaid
flowchart LR
    subgraph Clients["Client"]
        DESIGN["Design editor<br/>(epic sau)"]
        FORM["Form components<br/>Service Button / Select / Data Table"]
        HUB["Hub / Ops console"]
        POSTMAN["Postman / API client"]
    end

    subgraph Platform["Platform (Spring Boot)"]
        API["ServiceRegistryController<br/>REST API"]
        TASK["ServiceRegistryTask<br/>BPMN JavaDelegate + CMMN PlanItemJavaDelegate"]
        EXEC["ServiceExecutionService<br/>dispatch theo loại service"]
        REG["ServiceDefinitionService<br/>deploy / resolve / versioning"]
        SEC["SecretResolver"]
        CTX["CurrentUserContext<br/>tenant + groups"]
        IMP["OpenApiImporter"]
    end

    subgraph Engines["Flowable OSS engines"]
        BPMN["BPMN engine"]
        CMMN["CMMN engine"]
        DMN["DMN engine"]
    end

    subgraph Data["Dữ liệu"]
        DB[("PostgreSQL / H2<br/>sr_service_definition<br/>sr_execution_log")]
        VAULT["Secret store<br/>env/property hiện tại<br/>Vault/KMS [Đích]"]
    end

    subgraph External["Hệ thống ngoài"]
        REST["REST APIs"]
        EXTDB[("External DB")]
        OAUTH["OAuth2 token endpoint"]
    end

    DESIGN --> API
    FORM --> API
    HUB --> API
    POSTMAN --> API
    API --> REG
    API --> EXEC
    API --> IMP
    IMP --> REG
    BPMN --> TASK
    CMMN --> TASK
    TASK --> EXEC
    EXEC --> REG
    EXEC --> SEC
    EXEC --> CTX
    REG --> DB
    EXEC --> DB
    SEC --> VAULT
    EXEC --> REST
    EXEC --> EXTDB
    EXEC --> OAUTH
```

## 1.4. Thành phần và trách nhiệm

| Thành phần | Trách nhiệm | Không làm |
|---|---|---|
| `ServiceRegistryController` | REST API quản trị/runtime; chuyển header identity thành `CurrentUserContext`; map exception thành HTTP response | Không chứa logic thực thi |
| `ServiceDefinitionService` | Validate definition, deploy tạo version, resolve latest/pinned, list/delete, seed definition mẫu | Không gọi hệ thống ngoài |
| `ServiceExecutionService` | Pipeline thực thi: thu thập input, validate, dispatch theo loại service, mapping output, ghi log | Không biết BPMN/CMMN |
| `ServiceRegistryTask` | Adapter giữa engine và executor; đọc extension elements; chuyển lỗi thành BPMN/CMMN error | Không chứa logic REST/mapping |
| `HttpTransport` | Seam vận chuyển HTTP; bản thật dùng JDK HttpClient, test dùng stub | Không biết auth/mapping |
| `SecretResolver` | Resolve `secret://name` từ property/env | Không lưu secret |
| `CurrentUserContext` | Principal hiện tại (user, tenant, groups) theo ThreadLocal; kiểm tra allowedGroups | Không xác thực danh tính (đó là việc của OIDC [Đích]) |
| `OpenApiImporter` | Chuyển OpenAPI 3 JSON thành service definition | Không deploy trực tiếp, trả definition cho registry |

## 1.5. Luồng chính

### 1.5.1. Deploy definition

```mermaid
sequenceDiagram
    participant C as Client (Design/Postman)
    participant API as Controller
    participant REG as ServiceDefinitionService
    participant DB as sr_service_definition
    C->>API: POST /definitions (definition JSON)
    API->>REG: deploy(definition)
    REG->>REG: validate (key, operations, baseUrl, parameter names)
    REG->>DB: tìm version lớn nhất của (tenant, key)
    REG->>DB: insert bản ghi version = max + 1, definition_json
    REG-->>C: definition kèm version mới
```

Tính chất: deploy không sửa version cũ; mọi version giữ nguyên để instance đang chạy hoặc task ghim version tiếp tục dùng được. Xóa definition xóa mọi version của key trong tenant.

### 1.5.2. Thực thi từ BPMN/CMMN task

```mermaid
sequenceDiagram
    participant E as BPMN/CMMN engine
    participant T as ServiceRegistryTask
    participant X as ServiceExecutionService
    participant R as ServiceDefinitionService
    participant S as Hệ thống ngoài
    participant L as sr_execution_log
    E->>T: execute(execution / planItemInstance)
    T->>T: đọc sr:service, sr:inputMapping, sr:outputMapping, sr:errorMapping
    T->>X: execute(serviceKey, operationKey, version?, mappings, reader, writer)
    X->>R: getRequired(tenant, key, version)
    X->>X: kiểm tra allowedGroups, thu thập + validate input
    X->>S: gọi REST/DB/script/bean/expression
    alt Thành công
        X->>X: output mapping applyOn onSuccess/always
        X->>L: ghi log SUCCESS
        X-->>E: ghi biến qua writer
    alt Lỗi có error mapping
        X->>X: output mapping applyOn onError/always từ payload lỗi
        X->>L: ghi log ERROR
        X-->>T: ServiceRegistryException(errorCode)
        T-->>E: BpmnError / CmmnError(errorCode)
    end

### 1.5.3. Test/preview và form binding

Client gọi `POST /definitions/{key}/operations/{op}/test` với inputs, hoặc `GET .../search` với query params. Controller đặt `CurrentUserContext` từ header, executor chạy cùng pipeline như task nhưng trả JSON thô thay vì mapping vào biến. Đây là đường mà Design test runner và form component Service Model Select/Data Table sẽ dùng; phân quyền group áp dụng như runtime thật.

## 1.6. Mô hình dữ liệu khái niệm

```
ServiceDefinition (key, tenant, version)
  ├─ type: REST | DATABASE | SCRIPT | BEAN | EXPRESSION
  ├─ baseUrl (REST)
  ├─ auth: AuthProfile (type, secretRef, ...)
  ├─ allowedGroups[]
  └─ operations: map<operationKey, OperationDefinition>
        ├─ type: lookup | search | create | update | delete | execute
        ├─ method, pathTemplate, headers, bodyTemplate   (REST)
        ├─ script (SCRIPT) / beanName (BEAN) / sql (DATABASE)
        ├─ inputParameters[]:  ParameterDef(name, type, required, path)
        ├─ outputParameters[]: ParameterDef
        └─ errorParameters[]:  ParameterDef
```

Quyết định lưu trữ: definition lưu nguyên khối JSON trong một cột, kèm cột khóa tenant/key/version để truy vấn. Lý do: definition là document có cấu trúc lồng nhau và tiến hóa nhanh theo editor; chuẩn hóa thành nhiều bảng làm deploy/versioning phức tạp mà không thêm giá trị truy vấn. Đánh đổi: không query được bên trong definition bằng SQL; khi cần tìm kiếm theo operation/parameter ở quy mô lớn, bổ sung index phụ [Đích] thay vì đổi mô hình lưu.

## 1.7. Đa tenant và phân quyền

- Mọi definition thuộc một tenant; tenant mặc định là `default` khi không khai báo.
- Resolve luôn theo `(tenant, key)`; definition của tenant này không nhìn thấy từ tenant khác.
- `allowedGroups` rỗng nghĩa là mọi người trong tenant được gọi. Không rỗng: principal phải thuộc ít nhất một group, ngược lại lỗi `SERVICE_FORBIDDEN` (403).
- Thực thi nội bộ từ engine khi chưa có principal được coi là system execution và bỏ qua kiểm tra group; tenant lấy từ context nếu có, không thì `default`. **[Đích]** Khi platform có OIDC và tenant propagation từ instance, principal phải được suy ra từ instance/process tenant thay vì mặc định.

Hiện tại identity đến từ header `X-User`/`X-Tenant`/`X-Groups` — stand-in cho OIDC để kiểm chứng contract. **[Đích]** Thay bằng JWT validation ở tầng platform; contract phân quyền phía sau không đổi.

## 1.8. Bảo mật

| Mối đe dọa | Biện pháp hiện tại | [Đích] production |
|---|---|---|
| Secret rò qua definition/log | Chỉ lưu `secret://name`; log không chứa header/secret; summary cắt 2000 ký tự | Vault/KMS, rotation, audit truy cập secret |
| SSRF qua baseUrl | Allowlist host qua `sr.allowed-hosts`; rỗng = cho phép tất cả (chỉ hợp dev) | Bắt buộc allowlist, chặn IP nội bộ/metadata endpoint, kiểm tra redirect |
| SQL injection / phá dữ liệu | Chỉ cho phép câu lệnh bắt đầu bằng SELECT, tham số đặt tên qua NamedParameterJdbcTemplate | Datasource riêng read-only cho từng service, giới hạn timeout/rows |
| Script RCE | SpEL `SimpleEvaluationContext.forReadOnlyDataBinding`, biến dạng `#name`, không truy cập type/bean | Đánh giá lại nhu cầu script đầy đủ; nếu cần, sandbox riêng + phê duyệt deploy |
| Gọi trái phép | allowedGroups + tenant isolation | OIDC + RBAC/ABAC của platform, audit theo user |
| XML attack | Parser XML tắt DOCTYPE khi đọc response | Giữ nguyên, thêm giới hạn kích thước response |

## 1.9. Quan sát và vận hành

- Mỗi lần thực thi ghi một dòng `sr_execution_log`: tenant, service, operation, version, trạng thái SUCCESS/ERROR, errorCode, thời lượng ms, summary ngắn, thời điểm.
- Ghi log thất bại không được làm hỏng thực thi nghiệp vụ; lỗi log bị nuốt có chủ đích.
- API `GET /logs` trả 100 dòng gần nhất của tenant; `GET /metrics` trả tổng success/error.
- **[Đích]** Metrics Prometheus (latency histogram theo service/operation, error rate), tracing OpenTelemetry với span cho mỗi lần gọi ngoài, cảnh báo theo error rate, retention cho log.

## 1.10. Yêu cầu phi chức năng và giới hạn hiện tại

| Hạng mục | Hiện tại | Ghi chú |
|---|---|---|
| Tính sẵn sàng | Chạy trong cùng JVM với engine (modular monolith) | Tách service khi tải gọi ngoài lớn [Đích] |
| Timeout HTTP | Theo mặc định JDK HttpClient, chưa cấu hình theo operation | Thêm connect/read timeout theo definition [Đích] |
| Retry / circuit breaker | Chưa có | Thuộc hardening; lưu ý retry chỉ an toàn với operation idempotent |
| Kích thước definition | Cột JSON tối đa 100000 ký tự | Đủ cho definition thực tế; tăng khi cần |
| OAuth2 token | Cache trong bộ nhớ theo tokenUrl+clientId | Chưa xử lý hết hạn chủ động; token lỗi sẽ lộ ở lần gọi kế tiếp |
| Async executor | Tắt trong cấu hình spike | Bật lại khi chạy production để job/retry của engine hoạt động |

---

# PHẦN 2. API CONTRACT

## 2.1. Quy ước chung

- Base path: `/api/service-registry`.
- Định dạng: JSON, UTF-8. Request có body đặt `Content-Type: application/json`.
- Identity header (stand-in OIDC, xem 1.7):

| Header | Ý nghĩa | Mặc định |
|---|---|---|
| `X-Tenant` | Tenant của principal | `default` |
| `X-User` | User id, dùng cho audit | `anonymous` |
| `X-Groups` | Danh sách group, phân tách bằng dấu phẩy | rỗng |

- Version trong response là số nguyên tăng dần theo từng `(tenant, key)`, bắt đầu từ 1.
- Trường không khai báo trong definition được bỏ qua khi đọc (forward compatible); client nên gửi đủ trường theo schema ở 2.3.

## 2.2. Định dạng lỗi

Mọi lỗi nghiệp vụ trả cùng một cấu trúc:

```json
{
  "errorCode": "SERVICE_FORBIDDEN",
  "message": "User olivia is not in an allowed group for service restrictedService"
}
```

HTTP status lấy từ lỗi: 400 cho definition/input không hợp lệ, 403 cho phân quyền, 404 cho không tìm thấy, 422/5xx khi hệ thống ngoài trả lỗi tương ứng.

| errorCode | HTTP | Khi nào |
|---|---|---|
| `DEFINITION_INVALID` | 400 | Thiếu key, không có operation, REST thiếu baseUrl, parameter thiếu name |
| `DEFINITION_CORRUPT` | 500 | JSON definition trong DB không đọc được |
| `SERVICE_NOT_FOUND` | 404 | Không có definition theo tenant/key/version |
| `OPERATION_NOT_FOUND` | 404 | Definition không có operation yêu cầu |
| `SERVICE_FORBIDDEN` | 403 | Principal không thuộc allowedGroups |
| `INPUT_REQUIRED` | 400 | Thiếu input parameter bắt buộc |
| `INPUT_TYPE_INVALID` | 400 | Input sai kiểu khai báo |
| `MAPPING_INVALID` | 400 | Output mapping thiếu source/target hoặc policy không hỗ trợ |
| `OUTPUT_MISSING` | 400 | Output bắt buộc vắng mặt và policy là `fail` |
| `SECRET_NOT_FOUND` | 500 | Không resolve được `secret://name` |
| `AUTH_TYPE_UNSUPPORTED` | 400 | Auth type ngoài danh sách hỗ trợ |
| `OAUTH2_TOKEN_FAILED` | 502 | Lấy access token thất bại |
| `SERVICE_HOST_NOT_ALLOWED` | 403 | Host ngoài SSRF allowlist |
| `SERVICE_HTTP_{status}` | theo status | Hệ thống ngoài trả HTTP lỗi và không có error mapping riêng |
| `SERVICE_BAD_RESPONSE` | 502 | Response không parse được JSON/XML |
| `SERVICE_CALL_FAILED` | 502 | Lỗi vận chuyển khi gọi REST |
| `SQL_NOT_ALLOWED` | 400 | Câu SQL không bắt đầu bằng SELECT |
| `BEAN_TYPE_INVALID` | 500 | Bean không implement `ServiceFunction` |
| `SERVICE_TYPE_UNSUPPORTED` | 400 | Loại service ngoài REST/DATABASE/SCRIPT/BEAN/EXPRESSION |
| `OPENAPI_INVALID` | 400 | Tài liệu OpenAPI không parse được hoặc không có operation |

## 2.3. Schema: ServiceDefinition

| Trường | Kiểu | Bắt buộc | Mô tả |
|---|---|---|---|
| `key` | string | Có | Khóa định danh trong tenant, dùng để tham chiếu từ mô hình |
| `name` | string | Không | Tên hiển thị |
| `type` | enum | Không | `REST` (mặc định), `DATABASE`, `SCRIPT`, `BEAN`, `EXPRESSION` |
| `tenantId` | string | Không | Mặc định `default` |
| `version` | integer | Không | Client gửi 0 hoặc bỏ trống; server gán khi deploy |
| `baseUrl` | string | REST: có | URL gốc, ví dụ `http://localhost:18080` |
| `auth` | AuthProfile | Không | Mặc định không xác thực |
| `allowedGroups` | string[] | Không | Rỗng = mọi người trong tenant |
| `operations` | map | Có | Ít nhất một operation, khóa là operation key |

### AuthProfile

| Trường | Kiểu | Mô tả |
|---|---|---|
| `type` | enum | `NONE`, `BASIC`, `BEARER`, `API_KEY`, `CUSTOM_HEADER`, `OAUTH2` |
| `username` | string | BASIC |
| `secretRef` | string | Tham chiếu secret dạng `secret://name` cho BASIC/BEARER/API_KEY/CUSTOM_HEADER |
| `headerName` | string | API_KEY mặc định `X-Api-Key`; CUSTOM_HEADER bắt buộc khai báo |
| `tokenUrl` | string | OAUTH2 client credentials endpoint |
| `clientId` | string | OAUTH2 |
| `clientSecretRef` | string | OAUTH2, dạng `secret://name` |
| `scope` | string | OAUTH2, tùy chọn |

### OperationDefinition

| Trường | Kiểu | Áp dụng | Mô tả |
|---|---|---|---|
| `key` | string | Tất cả | Khóa operation, trùng khóa trong map |
| `type` | enum | Tất cả | `lookup`, `search`, `create`, `update`, `delete`, `execute` |
| `method` | string | REST | GET/POST/PUT/PATCH/DELETE |
| `pathTemplate` | string | REST | Đường dẫn có placeholder `{param}` và template `{{var}}`/`${var}` |
| `headers` | map | REST | Header tĩnh hoặc template |
| `bodyTemplate` | string | REST | Body template, render `{{var}}`/`${var}` |
| `script` | string | SCRIPT | Biểu thức SpEL, biến dạng `#name` |
| `beanName` | string | BEAN | Tên Spring bean implement `ServiceFunction` |
| `sql` | string | DATABASE | SELECT với tham số đặt tên `:name` |
| `inputParameters` | ParameterDef[] | Tất cả | Schema đầu vào |
| `outputParameters` | ParameterDef[] | Tất cả | Schema đầu ra |
| `errorParameters` | ParameterDef[] | Tất cả | Schema payload lỗi |

### ParameterDef

| Trường | Kiểu | Mô tả |
|---|---|---|
| `name` | string | Tên tham số, bắt buộc |
| `type` | string | `string`, `integer`, `long`, `double`, `decimal`, `float`, `boolean`, `date`, `object`, `array`; tên kiểu khác được coi là data dictionary type và cho qua ở giai đoạn này |
| `required` | boolean | Bắt buộc có giá trị |
| `path` | string | Đường dẫn trong payload, ví dụ `risk.tier` |

## 2.4. Schema: ParameterMapping (dùng trong BPMN/CMMN task)

| Trường | Mô tả |
|---|---|
| `name` | Tên input parameter của operation (input mapping) |
| `variable` | Biến process/case: nguồn của input mapping, đích của output mapping |
| `value` | Giá trị literal cho input mapping, dùng thay cho `variable` |
| `path` | Đường dẫn trong response cho output mapping, hỗ trợ lồng nhau và chỉ số mảng, ví dụ `items[0].id` |
| `missing` | Khi nguồn vắng mặt: `ignore` (mặc định) hoặc `fail` |
| `nullValue` | Khi nguồn là null: `setToNull` (mặc định), `ignore` |
| `applyOn` | `onSuccess` (mặc định), `onError`, `always` — tương ứng `applyMappingConfig` của Enterprise |

## 2.5. Endpoints

### GET /definitions

Danh sách definition mới nhất của mỗi key trong tenant.

```bash
curl -H "X-Tenant: default" http://localhost:8080/api/service-registry/definitions
```

Response `200`: mảng ServiceDefinition.

### GET /definitions/{key}?version={n}

Lấy một definition; bỏ `version` để lấy bản mới nhất. Không tồn tại trả 404 `SERVICE_NOT_FOUND`.

### POST /definitions

Deploy definition, tạo version mới.

```json
{
  "key": "orderService",
  "name": "Order Service",
  "type": "REST",
  "tenantId": "default",
  "version": 0,
  "baseUrl": "http://localhost:18080",
  "auth": { "type": "BEARER", "secretRef": "secret://api-token" },
  "allowedGroups": [],
  "operations": {
    "createOrder": {
      "key": "createOrder",
      "type": "execute",
      "method": "POST",
      "pathTemplate": "/orders",
      "headers": {},
      "bodyTemplate": "{\"customerId\":\"{{customerId}}\",\"amount\":{{amount}}}",
      "inputParameters": [
        { "name": "customerId", "type": "string", "required": true },
        { "name": "amount", "type": "double", "required": true }
      ],
      "outputParameters": [
        { "name": "orderId", "type": "string", "required": false, "path": "orderId" }
      ],
      "errorParameters": []
    }
  }
}
```

Response `200`: definition đã deploy kèm `version` được gán. Definition không hợp lệ trả 400 `DEFINITION_INVALID`.

### DELETE /definitions/{key}

Xóa mọi version của key trong tenant. Response `204` không body.

### POST /definitions/{key}/operations/{operation}/test

Test/preview một operation với inputs cho trước, trả JSON thô của hệ thống ngoài. Áp dụng phân quyền group như runtime.

```json
{ "inputs": { "customerId": "C-100" } }
```

Response `200`: payload JSON. Lỗi từ hệ thống ngoài trả theo bảng mã lỗi ở 2.2.

### GET /definitions/{key}/operations/{operation}/search?{params}

Form-binding search/lookup: query params trở thành inputs. Dành cho Service Model Select/Data Table. Response `200`: payload JSON, thường có dạng `{ "items": [...] }` tùy hệ thống ngoài.

### GET /logs

100 dòng execution log gần nhất của tenant, mới nhất trước. Mỗi dòng gồm `tenantId`, `serviceKey`, `operationKey`, `definitionVersion`, `status`, `errorCode`, `durationMs`, `summary`, `createdAt`.

### GET /metrics

```json
{ "success": 42, "error": 3 }
```

### POST /import/openapi?key={serviceKey}

Body là tài liệu OpenAPI 3 JSON. Server sinh REST definition: `baseUrl` từ `servers[0].url`, mỗi path/method thành một operation với key là `operationId` (thiếu thì sinh từ method + path), parameters thành inputParameters, GET thành operation type `lookup`, method khác thành `execute`. Definition được deploy ngay và trả về kèm version. Tài liệu không hợp lệ trả 400 `OPENAPI_INVALID`.

## 2.6. Contract trong mô hình BPMN/CMMN

Custom task tham chiếu definition qua extension elements namespace `sr`:

```xml
<serviceTask id="lookupCustomer" name="Lookup customer"
             flowable:delegateExpression="${serviceRegistryTask}">
  <extensionElements>
    <sr:service key="customerService" operation="lookupCustomer" version="1"/>
    <sr:inputMapping>
      [{"name":"customerId","variable":"customerId"}]
    </sr:inputMapping>
    <sr:outputMapping>
      [{"path":"risk.tier","variable":"riskTier",
        "missing":"ignore","nullValue":"setToNull","applyOn":"onSuccess"}]
    </sr:outputMapping>
    <sr:errorMapping status="404" errorCode="CUSTOMER_NOT_FOUND"/>
  </extensionElements>
</serviceTask>
```

Quy ước:

- `sr:service/@key`, `@operation` bắt buộc; `@version` tùy chọn để ghim version, bỏ trống là dùng bản mới nhất.
- `sr:inputMapping` và `sr:outputMapping` chứa mảng JSON các ParameterMapping theo schema 2.4.
- `sr:errorMapping` lặp lại được; khi HTTP status khớp, lỗi chuyển thành BPMN/CMMN error với `errorCode` khai báo để boundary event bắt. Không khớp mapping nào thì dùng mã `SERVICE_HTTP_{status}`.
- Trong CMMN, phần tử task là `<task flowable:type="java" flowable:delegateExpression="${serviceRegistryTask}">` với cùng extension elements, vì `<serviceTask>` không thuộc XSD CMMN 1.1 của bản OSS. Editor của chúng ta phải sinh XML dạng này thay vì dạng Enterprise, hành vi runtime tương đương.

---

# PHẦN 3. LOW-LEVEL DESIGN

## 3.1. Cấu trúc package và lớp

```
com.example.spike
├── SpikeApplication
├── FlowableConfig
└── serviceregistry
    ├── domain          ServiceDefinition, ParameterMapping, ErrorMapping,
    │                   ServiceRegistryException, ServiceFunction và constants
    │                   (ErrorCodes, ServiceTypes, AuthTypes, OperationTypes,
    │                   ParameterTypes, MappingPolicies, RegistryDefaults, …)
    ├── api             ServiceRegistryController, TestOperationRequest,
    │                   ServiceRegistryExceptionHandler, ApiPaths, ApiHeaders
    ├── application     ServiceDefinitionService (deploy/resolve/list/delete/seed),
    │                   ServiceExecutionService (pipeline điều phối),
    │                   InputCollector, InputExpressionEvaluator, InputValidator,
    │                   OutputSchemaValidator, OutputMapper, ExecutionLogger,
    │                   DefinitionValidator, OpenApiImporter, CurrentUserContext
    ├── execution       OperationExecutor (strategy) + Rest/Database/Script/Bean/
    │                   ExpressionOperationExecutor, TemplateRenderer,
    │                   JsonPathResolver, PayloadParser, UrlCodec, SsrfGuard,
    │                   AuthApplier, OAuth2TokenProvider, HttpHeaders/HttpMethods
    ├── infrastructure  HttpTransport + JdkHttpTransport, SecretResolver,
    │                   persistence/ (ServiceDefinitionEntity/Repository,
    │                   ExecutionLogEntity/Repository)
    └── engine          ServiceRegistryTask (JavaDelegate + PlanItemJavaDelegate),
                        ExtensionElements
```

Mỗi class một nhiệm vụ: pipeline `ServiceExecutionService` chỉ điều phối,
thu thập/đánh giá expression/validate input, enforce output schema, map output
và ghi log là các class riêng; thêm loại service mới bằng cách đăng ký thêm
một implementation của `OperationExecutor`.

Mọi model trao đổi là Java record bất biến; Jackson bỏ qua trường lạ khi deserialize để definition cũ/mới tương thích lẫn nhau.

## 3.2. Lược đồ cơ sở dữ liệu

```sql
CREATE TABLE sr_service_definition (
    id              BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    tenant_id       VARCHAR(255) NOT NULL,
    service_key     VARCHAR(255) NOT NULL,
    version         INTEGER      NOT NULL,
    definition_json VARCHAR(100000) NOT NULL,
    deployed_at     TIMESTAMP    NOT NULL,
    CONSTRAINT uk_sr_definition UNIQUE (tenant_id, service_key, version)
);

CREATE TABLE sr_execution_log (
    id                 BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    tenant_id          VARCHAR(255),
    service_key        VARCHAR(255),
    operation_key      VARCHAR(255),
    definition_version INTEGER,
    status             VARCHAR(255),   -- SUCCESS | ERROR
    error_code         VARCHAR(255),
    duration_ms        BIGINT,
    summary            VARCHAR(2000),
    created_at         TIMESTAMP
);
```

Hiện tại Hibernate tự tạo schema (`ddl-auto=update`) trên H2 in-memory dùng chung datasource với engine. **[Đích]** PostgreSQL + migration bằng Flyway/Liquibase, index bổ sung cho `sr_execution_log(tenant_id, created_at)`.

Truy vấn repository:

- Definition mới nhất: `findFirstByTenantIdAndServiceKeyOrderByVersionDesc`.
- Definition ghim version: `findByTenantIdAndServiceKeyAndVersion`.
- Danh sách: lấy mọi bản ghi của tenant rồi rút gọn còn version lớn nhất cho mỗi key ở tầng ứng dụng. **[Đích]** Đẩy xuống SQL khi số version lớn.
- Log: `findTop100ByTenantIdOrderByCreatedAtDesc`, đếm theo trạng thái cho metrics.

## 3.3. Thuật toán deploy và resolve

```
deploy(definition):
    validate(definition)                       # 3.4
    tenant = definition.effectiveTenant()
    nextVersion = max(version của (tenant, key)) + 1, hoặc 1 nếu chưa có
    versioned = definition.withVersion(nextVersion)
    insert entity(tenant, key, nextVersion, toJson(versioned))
    return versioned                           # @Transactional

getRequired(tenant, key, version?):
    entity = version != null ? tìm đúng version : tìm version lớn nhất
    nếu không có: ném SERVICE_NOT_FOUND (404)
    return fromJson(entity.definitionJson)     # lỗi parse -> DEFINITION_CORRUPT (500)
```

Lưu ý đồng thời: hai deploy song song cùng key có thể tính trùng `nextVersion`; unique constraint sẽ chặn một trong hai và transaction rollback. **[Đích]** Khóa theo key hoặc retry khi vi phạm unique constraint.

Seed: khi khởi tạo, nếu tenant `default` chưa có `customerService` thì deploy bản mẫu trỏ tới `spike.customer-service.base-url`. Seed chỉ chạy khi vắng mặt nên không ghi đè definition người dùng đã sửa.

## 3.4. Validate definition

- `key` không trống.
- `operations` không rỗng.
- Type REST phải có `baseUrl`.
- Mọi input parameter phải có `name`.
- Vi phạm: `DEFINITION_INVALID` (400) kèm thông điệp cụ thể.

Validate sâu hơn (template hợp lệ, auth đủ trường, SQL parse được) hiện để lúc thực thi mới lộ lỗi. **[Đích]** Validate tại deploy để Design editor báo lỗi sớm.

## 3.5. Pipeline thực thi

```
execute(serviceKey, operationKey, version, inputMappings, outputMappings, errorMappings, reader, writer):
    inputs = {}
    for mapping in inputMappings:
        value = mapping.value ?? reader.get(mapping.variable)
        if value != null: inputs[mapping.name] = value
    payload = run(serviceKey, operationKey, version, inputs, errorMappings,
                  onError = errorPayload -> applyOutputMappings(outputMappings, errorPayload, success=false, writer))
    applyOutputMappings(outputMappings, payload, success=true, writer)

run(...):
    start = now()
    definition = registry.getRequired(tenant, serviceKey, version)
    operation = definition.operations[operationKey] hoặc OPERATION_NOT_FOUND
    userContext.checkAllowed(definition)       # SERVICE_FORBIDDEN
    validateInputs(operation, inputs)          # INPUT_REQUIRED / INPUT_TYPE_INVALID
    try:
        payload = dispatch(definition, operation, inputs)
        log(SUCCESS); return payload
    catch ServiceRegistryException e:
        onError(e.payload)                     # mapping applyOn onError/always chạy trước khi ném
        log(ERROR, e.errorCode); throw e
```

`executeRaw` dùng cùng `run` nhưng inputs đến trực tiếp từ API và payload trả nguyên cho client; đây là điểm dùng chung của test/preview và form binding.

### Validate input

Với mỗi input parameter khai báo: nếu `required` và giá trị vắng mặt hoặc null thì `INPUT_REQUIRED`. Kiểm tra kiểu theo bảng: string chấp nhận mọi giá trị (chuyển chuỗi khi render), integer/long/double/decimal/float phải là Number hoặc chuỗi parse được, boolean phải là Boolean hoặc `"true"/"false"`, date phải parse được ISO, object phải là Map, array phải là Collection/mảng. Tên kiểu không thuộc danh sách được coi là data dictionary type và cho qua, chờ module Data Dictionary kiểm tra sâu.

## 3.6. Thực thi REST

```
executeRest(definition, operation, inputs):
    path = operation.pathTemplate
    for (name, value) in inputs:
        path = path.replace("{" + name + "}", urlEncode(value))
    path = renderTemplate(path, inputs)        # {{var}} và ${var}
    url = definition.baseUrl + path
    if method là GET/DELETE:
        thêm query param cho input đã khai báo nhưng không xuất hiện trong pathTemplate
    checkAllowedHost(url)                      # SSRF allowlist
    headers = render từng header template
    applyAuth(headers, definition.auth)        # 3.7
    body = renderTemplate(operation.bodyTemplate, inputs)
    response = transport.send(method, url, headers, body)
    payload = parseBody(response.body)         # JSON, hoặc XML -> JSON, rỗng -> {}
    if response.status >= 400:
        errorCode = errorMappings khớp status ? mã khai báo : "SERVICE_HTTP_" + status
        ném ServiceRegistryException(errorCode, status, message, payload)
    return payload
```

Chi tiết đáng chú ý:

- Placeholder `{param}` trong path được URL-encode; template `{{var}}`/`${var}` render nguyên văn, phù hợp cho body JSON và header.
- Biến template không có giá trị render thành chuỗi rỗng.
- Response XML chuyển thành JSON theo cấu trúc phần tử/thuộc tính; DOCTYPE bị tắt để chống XXE.
- `HttpTransport` là seam duy nhất chạm mạng; thay implementation không ảnh hưởng logic phía trên.

## 3.7. Xác thực và secret

| Auth type | Cách áp dụng |
|---|---|
| NONE | Không thêm header |
| BASIC | `Authorization: Basic base64(username:secret)` |
| BEARER | `Authorization: Bearer {secret}` |
| API_KEY | Header `headerName` hoặc `X-Api-Key`, giá trị là secret |
| CUSTOM_HEADER | Header `headerName` bắt buộc, giá trị là secret |
| OAUTH2 | POST form `grant_type=client_credentials` tới `tokenUrl` với clientId/clientSecret/scope, lấy `access_token`, đặt Bearer |

`SecretResolver.resolve("secret://api-token")` tra theo thứ tự: property `sr.secrets.api-token`, rồi biến môi trường `SR_SECRET_API_TOKEN`. Không tìm thấy ném `SECRET_NOT_FOUND`. Giá trị không có tiền tố `secret://` được coi là literal để tiện dev, nhưng definition production không nên chứa literal. **[Đích]** Bắt buộc secret reference và resolve qua Vault/KMS.

OAuth2 token cache trong `ConcurrentHashMap` theo khóa `tokenUrl|clientId`. Chưa đọc `expires_in`; **[Đích]** lưu thời điểm hết hạn và refresh trước hạn, đồng thời retry một lần khi nhận 401.

## 3.8. Các loại service còn lại

- **DATABASE**: kiểm tra SQL sau khi trim bắt đầu bằng `SELECT` (không phân biệt hoa thường), ngược lại `SQL_NOT_ALLOWED`. Chạy `NamedParameterJdbcTemplate.queryForList(sql, inputs)`. Tên cột chuẩn hóa về chữ thường. Payload gồm `rows` (mảng kết quả), `count`, và các trường của dòng đầu tiên được trộn lên cấp cao nhất để mapping đơn giản. Dùng chung datasource của platform hiện tại; **[Đích]** datasource riêng theo service.
- **SCRIPT**: SpEL với `SimpleEvaluationContext.forReadOnlyDataBinding()`, inputs đặt thành biến `#name` và root object. Kết quả Map chuyển thành JSON; kết quả đơn lẻ bọc thành `{ "result": value }`. Ngữ cảnh read-only ngăn gọi method tùy ý và truy cập type.
- **BEAN**: tra Spring bean theo `beanName`, kiểm tra implement `ServiceFunction` (`Map execute(operationKey, inputs)`), ngược lại `BEAN_TYPE_INVALID`.
- **EXPRESSION**: render `bodyTemplate` theo inputs, trả `{ "result": rendered }`.

## 3.9. Output mapping

```
applyOutputMappings(mappings, payload, success, writer):
    for mapping in mappings:
        if not mapping.appliesOn(success): continue
        node = resolvePath(payload, mapping.path)   # a.b, items[0].id
        if node vắng mặt:
            missingValue = ignore -> bỏ qua | setToNull -> writer(target, null) | fail -> OUTPUT_MISSING
        else if node là null:
            nullValue = setToNull -> writer(target, null) | ignore -> bỏ qua
        else:
            writer(target, toJavaValue(node))
```

`appliesOn`: `onSuccess` chỉ khi thành công, `onError` chỉ khi lỗi, `always` cả hai; giá trị trống coi như `onSuccess`. `toJavaValue` chuyển JSON scalar thành String/Number/Boolean, object thành Map, array thành List, để biến process/case dùng được ngay trong biểu thức gateway.

Mapping khi lỗi chạy với payload lỗi **trước khi** exception được ném lên engine, nên boundary event vẫn thấy biến đã map, ví dụ `failureReason` từ response 422.

## 3.10. Adapter BPMN/CMMN

`ServiceRegistryTask` implement cả hai interface delegate:

- BPMN: đọc extension elements từ `execution.getCurrentFlowElement().getExtensionElements()`, reader/writer là `execution.getVariable/setVariable`.
- CMMN: đọc từ `planItemInstance.getPlanItemDefinition().getExtensionElements()`, chuẩn hóa về cùng cấu trúc map, reader/writer là biến của case instance.
- Parse `sr:service` lấy key/operation/version; hai mapping là JSON array deserialize thành `ParameterMapping`; mỗi `sr:errorMapping` thành một `ErrorMapping(status, errorCode)`.
- Thiếu `sr:service` ném `SERVICE_NOT_CONFIGURED`.
- `ServiceRegistryException` được chuyển thành `BpmnError` trong BPMN và `CmmnError` trong CMMN với cùng errorCode, để boundary event/sentry bắt được.

Giới hạn đã biết: lỗi không có error mapping vẫn chuyển thành error của engine với mã `SERVICE_HTTP_{status}`; mô hình không khai báo boundary event cho mã đó sẽ làm instance lỗi tại task, đúng kỳ vọng vận hành.

## 3.11. Import OpenAPI

```
importDefinition(key, openApiJson):
    root = parse JSON, lỗi -> OPENAPI_INVALID
    baseUrl = root.servers[0].url
    for (path, methods) in root.paths:
        for (method, op) in methods, method thuộc GET/POST/PUT/PATCH/DELETE:
            operationKey = op.operationId hoặc sinh từ method + path
            inputs = op.parameters -> ParameterDef(name, schema.type hoặc string, required)
            type = GET ? lookup : execute
    không có operation nào -> OPENAPI_INVALID
    return definition REST, auth NONE, tenant default
```

Chưa xử lý: `$ref`, requestBody schema, security schemes, servers nhiều môi trường. **[Đích]** Bổ sung khi Design editor cần import thực tế.

## 3.12. Cấu hình

| Property | Mặc định | Ý nghĩa |
|---|---|---|
| `spring.datasource.*` | H2 in-memory | Datasource dùng chung engine + registry |
| `flowable.database-schema-update` | `true` | Engine tự tạo schema |
| `flowable.async-executor-activate` | `false` | Tắt async executor trong spike |
| `spike.customer-service.base-url` | `http://localhost:18080` | Base URL của definition seed |
| `sr.allowed-hosts` | rỗng | Danh sách host REST được phép, phân tách dấu phẩy; rỗng = cho phép tất cả |
| `sr.secrets.{name}` | — | Giá trị secret cho `secret://{name}`; hoặc env `SR_SECRET_{NAME}` |

## 3.13. Quyết định kiến trúc (ADR tóm tắt)

| # | Quyết định | Lý do | Đánh đổi |
|---|---|---|---|
| ADR-1 | Không fork engine, dùng delegate + extension elements | Nâng cấp Flowable OSS không phải rebase | Editor phải sinh XML riêng cho CMMN |
| ADR-2 | Definition lưu JSON document kèm cột khóa | Versioning đơn giản, schema tiến hóa tự do | Không query sâu trong definition bằng SQL |
| ADR-3 | Dispatch theo loại service bằng strategy `OperationExecutor` | Pipeline validate/mapping/log dùng chung, mỗi loại service một class | Thêm loại mới phải đăng ký thêm implementation |
| ADR-4 | Script bằng SpEL sandbox thay vì Groovy/JS | Giảm bề mặt RCE, không thêm dependency | Kém biểu cảm hơn script Enterprise |
| ADR-5 | Database service chỉ SELECT | Chặn phá dữ liệu qua definition | Không hỗ trợ stored procedure/ghi dữ liệu |
| ADR-6 | Identity header stand-in cho OIDC | Kiểm chứng contract phân quyền sớm | Phải thay trước production, không dùng header thật |
| ADR-7 | HTTP qua seam `HttpTransport` | Test không cần mạng, thay client dễ | Thêm một lớp trừu tượng nhỏ |

## 3.14. Khoảng trống và lộ trình

| Khoảng trống | Thuộc hạng mục | Ưu tiên |
|---|---|---|
| Editor Design + deploy theo app package `{id,key}` | DES-12, DES-04/05 | Cao, mở khóa trải nghiệm đầy đủ |
| Component form Service Button/Select/Data Table | FORM-10/14 | Cao, API đã sẵn |
| OIDC thật + tenant propagation từ instance | PLAT-03/05 | Cao trước production |
| Vault/KMS + bắt buộc secret reference | PLAT-06 | Cao trước production |
| Multipart/gzip, timeout theo operation, retry/circuit breaker | SR-03, hardening | Trung bình |
| Transient output variable | SR-05 | Trung bình |
| Validate sâu tại deploy, OpenAPI `$ref`/security | SR-10/12 | Trung bình |
| MCP service client | SR-12 (Could) | Thấp |
| Metrics Prometheus/tracing/retention log | Hardening | Trung bình |

## 3.15. Truy vết yêu cầu

| Backlog | Mục thiết kế | Kiểm chứng |
|---|---|---|
| SR-01 versioning/tenant | 1.5.1, 3.2, 3.3 | `deployCreatesNewVersionAndPinnedVersionResolves` |
| SR-02 parameter schema | 2.3, 3.5 | `groupAuthorizationAndInputValidation` |
| SR-03 REST executor | 3.6 | `bearerAuthUsesSecretReferenceAndPostBodyTemplate` |
| SR-04 auth/secret | 3.7 | bearer + `oauth2ClientCredentialsFetchesToken` |
| SR-05 mapping policies | 2.4, 3.9 | `applyOnErrorMappingRunsBeforeErrorIsThrown`, spike tests |
| SR-06 script/bean/expression | 3.8 | `scriptBeanAndDatabaseServices` |
| SR-07 database service | 3.8 | `scriptBeanAndDatabaseServices` |
| SR-08 task BPMN+CMMN | 2.6, 3.10 | 5 spike tests |
| SR-09 form binding | 1.5.3, 2.5 search | Postman thư mục 5 |
| SR-10 test/preview | 1.5.3, 2.5 test | `openApiImportAndControllerTestEndpointAndLogs` |
| SR-11 log/metrics/authorization | 1.7, 1.9, 3.5 | authorization test + Postman thư mục 4, 6 |
| SR-12 OpenAPI import | 3.11 | `openApiImportAndControllerTestEndpointAndLogs` |
