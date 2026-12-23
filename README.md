# Flowable Phase 0 Spike

Mục tiêu: chứng minh kiến trúc lõi trước khi đầu tư full parity.

> **Tra cứu module:** [`modules/README.md`](modules/README.md) là điểm vào duy nhất — index 38 module Maven (`modules/{kernel,core,platform,surface}/<module>` + `app/`), luật tầng, lệnh build một module và `arch-gate`. Luật kiến trúc sống ở [`docs/architect-rules.md`](docs/architect-rules.md); công cụ ở [`tools/arch/README.md`](tools/arch/README.md).

## Phạm vi spike

1. Nhúng Flowable Open Source 8.0.0 (BPMN + CMMN + DMN) vào Spring Boot 4.0, Java 21, H2.
2. Xây Service Registry tối thiểu: service definition/operation định nghĩa một lần, REST executor, input/output parameter mapping với chính sách missing/null, error mapping theo HTTP status.
3. Custom Service Registry task dùng chung cho BPMN (`JavaDelegate`) và CMMN (`PlanItemJavaDelegate`), cấu hình qua extension elements `sr:service`, `sr:inputMapping`, `sr:outputMapping`, `sr:errorMapping` — không fork engine.
4. DMN decision table chạy độc lập.

## Kịch bản kiểm chứng (test tự động)

- BPMN `customerOnboarding`: lookup khách hàng qua Service Registry task; risk HIGH -> manual review, risk LOW -> auto approve và kết thúc, HTTP 404 -> BPMN error `CUSTOMER_NOT_FOUND` bắt bởi boundary event -> task sửa dữ liệu.
- CMMN `customerCase`: cùng một Service Registry task trong case, entry criterion mở human task review sau khi lookup hoàn thành.
- DMN `riskDecision`: HIGH -> MANUAL_REVIEW.
- Mapping: biến lồng nhau `risk.tier`, JSON null với `nullValue=setToNull`, field thiếu với `missing=ignore`.

## Chạy

```bash
mvn test
```

Yêu cầu JDK 21+ và Maven 3.9+. Test tự khởi động stub HTTP server cho customer service, không cần dịch vụ ngoài.

## Giới hạn của spike ban đầu (đã được mở rộng ở mục Service Registry epic bên dưới)

- Registry lưu in-memory, chưa có persistence/versioning/tenant/auth/secret.
- REST executor chỉ GET không body, chưa có auth profile, retry, circuit breaker, execution log.
- Chưa có Design palette/properties panel; extension element viết tay trong XML.
- H2 in-memory, async executor tắt.

Các giới hạn trên tương ứng backlog SR-01..SR-12, PLAT-01..PLAT-12 trong `flowable-parity-backlog.md`.

## Kết quả spike (13/12/2026)

`mvn test`: **5/5 test pass** — BPMN high/low risk, BPMN error boundary, CMMN cùng task, DMN decision.

Phát hiện kỹ thuật quan trọng:

1. **CMMN service task trong OSS không phải phần tử `<serviceTask>`** (đó là mở rộng Enterprise, không có trong XSD CMMN 1.1 và converter OSS không nhận). Cách đúng trong OSS: `<task flowable:type="java" flowable:delegateExpression="...">`. Delegate implement `PlanItemJavaDelegate` chạy tốt, extension elements đọc được qua `planItemDefinition.getExtensionElements()`.
2. **DMN namespace** phải là DMN 1.3 (`https://www.omg.org/spec/DMN/20191111/MODEL/`); namespace DMN 1.1 cũ bị XSD validation từ chối. Autodeploy DMN từ `decisions/` không tự nhận trong cấu hình mặc định của spike nên test deploy qua `DmnRepositoryService`.
3. **Extension elements tùy biến** (`sr:service`, mapping JSON) qua được cả BPMN lẫn CMMN parser mà không cần fork engine hay parse handler riêng — đủ cho custom task palette ở Phase 3, parse handler chỉ cần khi muốn validate lúc deploy.
4. Môi trường chạy spike chặn direct TCP từ Java nên HTTP được fake ở seam `HttpTransport` trong test; executor/mapping/task là code thật. Chạy ngoài sandbox, `JdkHttpTransport` dùng HttpClient thật.

## Service Registry epic (13/12/2026)

Đã mở rộng từ spike thành backend Service Registry: persistence/versioning/tenant,
parameter schema + validation, REST đầy đủ method/header/body/XML, auth
basic/bearer/API key/OAuth2 qua secret reference, database/script/bean/expression
service, expression input mapping (biến lồng nhau, nối/tính toán trong sandbox
SpEL read-only), enforce output schema (`OUTPUT_SCHEMA_INVALID`), mapping
applyOn, execution log/metrics, group authorization, SSRF allowlist, API quản
trị + test/preview + form-binding search + import OpenAPI.

Cấu trúc production theo lớp trách nhiệm: `domain`, `api`, `application`,
`execution`, `infrastructure`, `engine`; mỗi class một nhiệm vụ, dispatch theo
loại service bằng strategy `OperationExecutor`, string dùng chung gom vào
constants/enum (`ErrorCodes`, `ServiceTypes`, `AuthTypes`, `MappingPolicies`, …).

Test: **14/14 pass** sau refactor, API contract giữ nguyên. Đối chiếu từng hạng
mục SR-01..SR-12 trong `service-registry-status.md` ở thư mục deliverable;
hướng dẫn kiểm chứng ở `docs/huong-dan-test-service-registry.md`.

## Frontend React (13/12/2026)

Thư mục `frontend/` chứa giao diện React + TypeScript + Vite cho Service
Registry: danh sách/chi tiết definition, editor deploy version mới, test
operation, logs/metrics, import OpenAPI. Chạy `npm install && npm run dev`
trong `frontend/` sau khi backend chạy ở cổng 8080; Vite proxy `/api`.
`npm run build` đã kiểm chứng thành công.

## Data Object epic (13/12/2026)

Ba module mới trong cùng ứng dụng: `datadictionary` (type system versioned +
validate giá trị), `dataobject` (definition/instance CRUD/search/lookup,
service-backed qua Service Registry, reference links, audit, task BPMN/CMMN
`dataObjectTask`), `masterdata` (import replace/merge, sort/favorite,
autocomplete). Frontend có thêm tab Data Dictionary, Data Objects và
Master Data. Test: 24/24 pass (gồm 3 test HTTP tầng controller); đối chiếu DO-01..DO-09 trong
`docs/data-object-status.md`.

## SLA epic (15/12/2026)

Module `sla` trong modular monolith theo PRD v1.1 (SLA-01..09): business
calendar 6 preset gồm Sunday + holiday calendar, definition versioned +
validate problemId, runtime task/case/process qua `<sla:reference>`,
reaction/start-progress, escalation 8 action, suspend/resume, audit cơ bản,
tab SLA trong React. Timer hiện chạy trên bảng `sla_timer` sau interface
`SlaTimerScheduler` (chưa phải Flowable job executor), email ghi audit
`EMAIL_QUEUED` chưa gửi SMTP thật. Test: 52/52 pass; chi tiết ở
`docs/sla-status.md`, hướng dẫn test tay + Postman ở
`docs/huong-dan-test-sla.md` và `docs/flowable-sla.postman_collection.json`.

## Channel / Event epic (15/12/2026, tích hợp vào `dev` 16/12/2026)

Module `eventregistry` (EVT-01..05 vertical slice): event/channel definition
versioned theo tenant/key + validate problemId + permission
`access-events`/`access-channels`, adapter sinh `.event`/`.channel` JSON
deploy vào OSS Event Registry engine thật (internal/rest đăng ký thành
channel type của engine), REST webhook inbound auth API key/HMAC qua
`secret://`, outbound REST webhook, Kafka/RabbitMQ/JMS runtime thật qua
adapter OSS (bật từng broker bằng `spike.eventregistry.*.enabled`, mặc định
tắt thì `CONFIG_ONLY` + test-connection `BLOCKED` trung thực; JMS embedded
đã chứng minh trong sandbox, Kafka/Rabbit chờ máy có socket/Docker),
mapping BPMN/CMMN độc lập + seed process/case chạy correlation thật, audit
event instance + dedup/idempotency, actionButton form publish event nội bộ.
Từ 16/12/2026 module này nằm trong Design shell trên branch `dev`: model
type `event`/`channel` trong registry (seed loanApproved/loanDisbursed/
orderPlaced + loanInternalInbound/Outbound/orderWebhookInbound), editor
nhúng shell mở đúng definition, tab model/breadcrumb/Ctrl+K dùng chung,
panel theo chuẩn icon gọn chữ. Chi tiết done/partial/blocked:
`docs/channel-event-status.md` + `docs/design-shell-status.md`; test tay:
`docs/huong-dan-test-channel-event.md`; Postman:
`docs/flowable-channel-event.postman_collection.json`.
