# Service Registry — So sánh với Flowable Enterprise (demo)

| Mục | Nội dung |
|---|---|
| Ngày đối chiếu | 13/12/2026 |
| Nguồn bằng chứng Enterprise | Đọc chỉ đọc trên demo.flowable.com bằng session của Olivia, kiểm chứng lại cùng ngày; tài liệu công khai Flowable cho phần demo không lộ |
| Nguồn bằng chứng bản tự làm | Mã nguồn `flowable-spike`, 14/14 test tự động pass sau refactor |
| Phạm vi | Service Registry backend; Design editor và form component thuộc epic khác |

## 1. Bằng chứng thu thập trên demo

Kiểm chứng lại ngày 13/12/2026, chỉ đọc, không tạo/sửa/xóa/deploy dữ liệu:

- Tenant demo lộ hai ứng dụng **Design** và **Work**; không có giao diện Hub riêng.
- 2 workspace, 4 app, 109 model.
- Chỉ có **một service model mẫu**: `testServiceRegistryModel` trong Loan App.
- Quét toàn bộ model BPMN/CMMN/form/page trong các app mẫu: **không model nào tham chiếu tới service model này**. Nghĩa là trên demo mẫu không quan sát được hành vi runtime của Service Registry task hay form binding; phần đó đối chiếu theo tài liệu công khai và cấu trúc model.

Cấu trúc service model mẫu trên demo, nguyên văn các trường quan trọng:

```json
{
  "type": "REST",
  "key": "testServiceRegistryModel",
  "name": "test service registry model",
  "config": { "baseUrl": "https://documentation.flowable.com" },
  "operations": [
    {
      "name": "photo",
      "key": "photo",
      "type": "lookup",
      "inputParameters": [],
      "outputParameters": [
        {
          "displayName": "response",
          "name": "response",
          "type": "string",
          "applyMappingConfig": "onSuccess",
          "missingValueConfig": "ignore",
          "nullValueConfig": "setToNull"
        }
      ],
      "config": {
        "method": "GET",
        "url": "/latest/assets/examples/photos/${loanManager.value}.jpeg"
      }
    }
  ]
}
```

Nhận xét rút ra từ bằng chứng này:

1. Definition gồm type, key, name, `config.baseUrl`, danh sách operations.
2. Operation gồm key, name, type (`lookup`), `config.method`, `config.url` là template chứa biểu thức `${loanManager.value}`.
3. Input parameter khai báo trong operation; mẫu này để trống và lấy biến trực tiếp trong URL template.
4. Output parameter mang theo chính sách mapping: `applyMappingConfig`, `missingValueConfig`, `nullValueConfig`.

## 2. Bảng so sánh tổng thể

Trạng thái: **Giống** = hành vi tương đương và có test kiểm chứng; **Một phần** = có cơ chế nhưng thiếu khía cạnh; **Chưa** = chưa làm.

| # | Hạng mục | Flowable Enterprise (demo/tài liệu) | Bản tự làm | Trạng thái |
|---|---|---|---|---|
| 1 | Service definition: key/name/type/baseUrl | Có, trong Design app | Có, qua REST API + DB | Giống |
| 2 | Operation: key/type/method/url template | Có, mẫu lookup GET | Có, lookup/search/create/update/delete/execute, mọi HTTP method | Giống |
| 3 | Input parameter schema | Khai báo trong operation | name/type/required/path, validate trước khi gọi | Giống |
| 4 | Input mapping từ biến | Biểu thức biến trong URL template | Mapping biến/literal/expression, đưa vào path/query/header/body | Giống |
| 5 | Output parameter schema | Khai báo kèm chính sách mapping | Khai báo và **enforce** required/kiểu trên response | Giống |
| 6 | Output mapping missing/null/applyOn | `missingValueConfig`/`nullValueConfig`/`applyMappingConfig` | `missing`/`nullValue`/`applyOn` onSuccess/onError/always | Giống |
| 7 | Error mapping theo HTTP status | Có theo tài liệu | `sr:errorMapping` thành BPMN/CMMN error | Giống |
| 8 | Custom task BPMN | Service Registry task trong palette | Delegate + extension elements | Giống hành vi, khác cách cấu hình |
| 9 | Custom task CMMN | Phần tử service task riêng của Enterprise | `<task flowable:type="java">` do XSD OSS | Giống hành vi, khác XML |
| 10 | Versioning definition | Revision trong Design, deploy theo app | Version số nguyên theo tenant/key, ghim version được | Một phần: chưa deploy theo app package |
| 11 | Đa tenant | Tenant của platform | Tenant trên definition + resolve theo tenant | Giống ở mức module |
| 12 | Auth: basic/bearer/API key/OAuth2 | Auth profile + secret store | Đủ loại, secret qua `secret://` | Giống cơ chế; secret store thật chưa |
| 13 | Loại service database/script/bean | Có theo tài liệu | Đủ, script SpEL sandbox, DB chỉ SELECT | Giống cơ chế; script hẹp hơn |
| 14 | Test/preview operation | Trong Design editor | API test endpoint | Một phần: chưa có UI |
| 15 | Form binding select/table/button | Component trong form engine | API search sẵn sàng | Một phần: chưa có component |
| 16 | Execution log/metrics | Hub/Inspect | Log DB + API logs/metrics | Một phần: chưa dashboard |
| 17 | Phân quyền theo group | Quyền platform + Hub | allowedGroups trên definition | Một phần: identity header stand-in |
| 18 | Import OpenAPI | Có theo tài liệu | Import OpenAPI 3 JSON cơ bản | Một phần: chưa `$ref`/security schemes |
| 19 | Editor UI trong Design | Palette, properties panel, revision | Chưa có | Chưa |
| 20 | Deploy theo app package `{id,key}` | App là đơn vị deploy | Deploy definition độc lập qua API | Chưa |
| 21 | Multipart/gzip, retry, circuit breaker | Có ở mức vận hành | Chưa có | Chưa |
| 22 | Transient output variable | Có theo tài liệu | Chưa có | Chưa |
| 23 | MCP service client | Tính năng mới của Enterprise | Chưa có | Chưa |
| 24 | Data dictionary type validate sâu | Type system dùng chung | Tên kiểu cho qua, chưa validate cấu trúc | Chưa, chờ Data Object epic |

## 3. API input/output từng hạng mục

### 3.1. Definition

| Khía cạnh | Enterprise demo | Bản tự làm |
|---|---|---|
| Input khi tạo | Form editor: key, name, type, baseUrl, operations | `POST /api/service-registry/definitions` với JSON definition |
| Output | Model lưu trong app, có revision | Definition JSON kèm `version` được gán |
| Đọc lại | Mở trong Design | `GET /definitions`, `GET /definitions/{key}?version=n` |
| Xóa | Xóa model trong app | `DELETE /definitions/{key}` xóa mọi version trong tenant |

### 3.2. Operation và input

| Khía cạnh | Enterprise demo | Bản tự làm |
|---|---|---|
| Khai báo input | `inputParameters` trong operation | `inputParameters`: name/type/required/path |
| Gán giá trị | Biểu thức `${loanManager.value}` trong URL | Input mapping `name` + `variable`, hoặc `value` literal, hoặc `expression` như `${customer.id}`, `customer.firstName + ' ' + customer.lastName` |
| Đưa vào request | URL template | Path placeholder `{param}`, query tự động cho GET/DELETE, template `{{var}}` trong header/body |
| Validate | Theo schema khai báo | Required + kiểu cơ bản; thiếu/sai trả `INPUT_REQUIRED`/`INPUT_TYPE_INVALID` |

### 3.3. Output và mapping

| Khía cạnh | Enterprise demo | Bản tự làm |
|---|---|---|
| Khai báo output | `outputParameters` kèm chính sách mapping trên từng parameter | `outputParameters` cho schema; chính sách nằm trên output mapping |
| Map về biến | Theo cấu hình trong task | Output mapping `path` (lồng nhau, chỉ số mảng) → `variable` |
| Thiếu giá trị | `missingValueConfig: ignore` | `missing: ignore` hoặc `fail` |
| Giá trị null | `nullValueConfig: setToNull` | `nullValue: setToNull` hoặc `ignore` |
| Thời điểm áp dụng | `applyMappingConfig: onSuccess` | `applyOn: onSuccess/onError/always`; mapping khi lỗi chạy trước khi ném error |
| Enforce schema | Theo khai báo | Required/kiểu kiểm tra trên response, vi phạm trả `OUTPUT_SCHEMA_INVALID` |

Khác biệt thiết kế đáng chú ý: Enterprise gắn chính sách mapping vào output parameter trong definition; bản tự làm gắn chính sách vào output mapping tại nơi sử dụng (task). Hệ quả: cùng một operation dùng ở nhiều task có thể map khác nhau, linh hoạt hơn, nhưng editor sau này phải trình bày chính sách ở properties của task thay vì của service model.

### 3.4. Error

| Khía cạnh | Enterprise | Bản tự làm |
|---|---|---|
| HTTP lỗi | Map thành error của process/case | `sr:errorMapping status→errorCode`, boundary event/sentry bắt |
| Không khai báo mapping | Lỗi kỹ thuật tại task | Mã `SERVICE_HTTP_{status}` |
| Payload lỗi | Map được qua output parameter | Map qua output mapping `applyOn: onError/always` |

### 3.5. Auth và secret

| Loại | Enterprise | Bản tự làm |
|---|---|---|
| Basic/Bearer/API key/custom header | Auth profile | Đủ, qua `secret://name` |
| OAuth2 client credentials | Có | Có, cache token trong bộ nhớ |
| Nơi lưu secret | Secret store của platform | Property/env hiện tại; Vault/KMS là bước production |

### 3.6. Test/preview, form binding, vận hành

| API | Enterprise | Bản tự làm |
|---|---|---|
| Test operation | Nút test trong Design | `POST /definitions/{key}/operations/{op}/test` body `{"inputs":{...}}`, trả JSON thô |
| Form search/lookup | Component gọi runtime | `GET /definitions/{key}/operations/{op}/search?params`, trả JSON thô |
| Execution log | Hub/Inspect | `GET /logs` 100 dòng gần nhất theo tenant, không chứa secret |
| Metrics | Dashboard | `GET /metrics` trả `{success, error}` |
| Import OpenAPI | Trong Design | `POST /import/openapi?key=...` body OpenAPI 3 JSON, deploy ngay |

### 3.7. Lỗi API

Mọi lỗi trả `{errorCode, message}` với HTTP status tương ứng. Danh sách 24 mã lỗi nằm trong tài liệu design, mục API Contract. Điểm tương đương Enterprise: phân biệt lỗi cấu hình, lỗi phân quyền, lỗi input, lỗi hệ thống ngoài và lỗi schema đầu ra bằng mã riêng thay vì một lỗi chung.

## 4. Kết luận

Phần lõi runtime của Service Registry đã tương đương những gì quan sát được trên demo và tài liệu: definition/operation, input/output schema và mapping đủ chính sách, expression input, error mapping, auth/secret reference, các loại service, versioning/tenant, test/preview và form-binding API, log/metrics, OpenAPI import. Toàn bộ được kiểm chứng bằng 14 test tự động.

Khoảng trống còn lại nằm chủ yếu ngoài runtime: editor trong Design, deploy theo app package, component form, dashboard vận hành, identity/secret store production, và các tính năng vận hành nâng cao như multipart/retry/transient/MCP. Đây là các hạng mục thuộc epic Design, Form, Hub và Hardening trong backlog, không phải thiếu sót của cơ chế Service Registry tự thân.
