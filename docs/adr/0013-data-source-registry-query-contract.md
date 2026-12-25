# ADR-0013 — Data Source registry và query contract dùng chung

Ngày: 2026-12-25. Trạng thái: quyết định kiến trúc cho đội P0
Data Source registry/query contract, triển khai trên branch
`datasource-registry-20261225`, chưa merge main. Mốc đối chiếu:
`origin/main` `aff10cad`.

## 1. Vấn đề

Cùng một nhu cầu "chọn nguồn dữ liệu, chọn trường, lọc, sắp xếp,
phân trang, tổng hợp, kiểm quyền, che trường nhạy cảm" đang được
giải rời ở bốn bề mặt:

| Bề mặt | Hiện có | Thiếu |
|---|---|---|
| Form | `form.api.DatasourceTypes` + `FormDatasourceService` (813 dòng): static/masterData/serviceRegistry/dataObject/dictionary/record | Không có catalog/describe thống nhất; filter là `parameters` tự do; không aggregate; masking theo nguồn tự lo |
| Page | `PAGE_VALUES` thêm query/tasks/cases/processes/queryModel; `page.api.WorkDatasourcePort` trả map thô | Task/Case/Process không khai trường/capability; không filter/sort/page phía server theo contract |
| Report | `report.api.ReportDatasetContract` (RECORD_TYPE/GRID_VIEW/SAVED_QUERY/DATA_OBJECT) + `ReportDatasetResolver` (1.268 dòng) | Chỉ nguồn báo cáo; catalog riêng; không dùng lại được cho Grid/Form |
| Grid | `recordstore.api.RecordQuery` (filter AST + sort + keyset) + `AggregateQuery` (groupBy 1 trường) | Chỉ Record Type; nguồn hệ thống/API/file không vào được cùng contract |

Nguồn phải phủ: hệ thống Case/Task/Process/User/Org/Document/
Audit; custom Record Type/Data Object/Dictionary/API/file
(master data đi kèm vì Form đang dùng). Consumer: Grid, Page,
Report, Form.

## 2. Tham khảo open-source (adopt-vs-build)

Truy cập 2026-12-25.

| Ứng viên | License | Được gì | Thiếu / rủi ro | Kết luận |
|---|---|---|---|---|
| Appsmith (appsmithorg/appsmith) | Apache-2.0 (CE) | Datasource + query module tái dùng, table server-side pagination/filter, 25+ connector | Là cả platform low-code; query là SQL/JS tự do bind widget, không có field allowlist/permission/masking theo trường; nhúng vào modular monolith Java là thay sản phẩm | **Tham khảo mô hình** datasource→query→widget; không adopt code |
| Budibase | GPLv3 | Connector abstraction CRUD/filter/pagination/aggregate đơn giản, schema import | Copyleft; connector giới hạn aggregate/transaction; Node/Svelte | Không adopt; tham khảo connector SPI |
| ToolJet | AGPLv3 | Datasource/query tương tự Appsmith | Copyleft mạnh, cả platform | Không adopt |
| Hasura GraphQL Engine v2 | Apache-2.0 | Permission row+column khai báo, filter/sort/page/aggregate sinh SQL, session variable từ JWT | Engine Haskell riêng, chỉ dữ liệu SQL, permission model riêng song song RBAC/ABAC hiện có, không phủ Case/Task/API/file phi SQL | **Adopt mô hình** permission = boolean filter + column list, aggregate cần quyền riêng; không adopt engine |
| Directus | Source-available (BSL/MSCL, chuyển GPL sau 4 năm) | REST/GraphQL từ schema, permission tới trường, filter/sort/aggregate | Không phải OSI open-source; Node; competing-use restriction | Không adopt; tham khảo field-level permission |
| PostgREST | MIT | REST từ PostgreSQL schema, RLS ở DB | Chỉ PostgreSQL, auth gắn DB role, không phủ nguồn phi SQL/custom | Không adopt |
| Cube Core | Apache-2.0 backend, MIT client | Semantic layer: measures/dimensions/joins/access policy khai một nơi, query REST/GraphQL/SQL, pre-aggregation | Chỉ SQL warehouse/app DB; thêm service Rust/TS + Cube Store; measures/dimensions là mô hình analytics, không phải operational Case/Task/Form lookup | **Adopt mô hình** descriptor khai trường + measure; không adopt runtime ở P0 |
| Apache Calcite | Apache-2.0, Java | SQL parser/validator/optimizer, adapter pushdown cho nguồn dị chủng | Adapter + optimizer rule là engineering lớn; bề mặt SQL tự do trái nguyên tắc allowlist; không có permission/masking/tenant | Không adopt P0; đường thoát nếu sau này cần federated SQL/join xuyên nguồn |
| RSQL/FIQL + rsql-jpa-specification | MIT | Filter string gọn, dịch sang JPA Specification/QueryDSL, hỗ trợ Spring Boot 4 từ 7.x | Chỉ JPA entity; selector tự do phải tự chặn allowlist; không aggregate/masking; thêm ngôn ngữ string song song FilterNode AST đã có | Không adopt; giữ FilterNode AST JSON làm format duy nhất |
| AG Grid SSRM | Enterprise thương mại | Contract getRows: start/end, filterModel, sortModel, rowGroupCols, valueCols, groupKeys | License cấm application builder (đã loại ở ADR-0011) | **Adopt hình dạng contract** (filter/sort/group/aggregate trong một request), không adopt thư viện |
| react-querybuilder (đã cài) | MIT | Filter builder UI nested AND/OR, compat AntD | Format thư viện không được thành format lưu | Adopt UI sau adapter sang FilterNode (ADR-0011) |

Nguồn: Appsmith query modules
<https://docs.appsmith.com/packages/tutorial/query-module>;
Hasura permission rules
<https://hasura.io/docs/1.0/graphql/core/auth/authorization/permission-rules.html>;
Cube <https://cloudparts.dev/technologies/cube/>;
Calcite <https://cloudparts.dev/technologies/calcite/>;
RSQL <https://github.com/perplexhub/rsql-jpa-specification>;
AG Grid SSRM
<https://www.ag-grid.com/archive/29.1.0/javascript-data-grid/server-side-model-datasource/>;
Directus license <https://enrai.web.id/blog/directus-headless-cms-api>.

Kết luận adopt-vs-build: không thư viện nào adopt nguyên trạng
được — phần cơ học khó ở đây không phải parser/optimizer mà là
ngữ nghĩa sản phẩm: tenant, RBAC/ABAC hiện có, field
sensitivity/masking, nguồn phi SQL (Case/Task/API/file), và
contract phải sống trong modular monolith Java. Adopt mô hình
(Hasura permission, Cube descriptor/measure, AG Grid request
shape, Appsmith datasource→query→consumer), tự define lõi
registry/contract/engine, tái dùng `RecordQuery` pushdown sẵn
có cho Record Type thay vì viết lại.

## 3. Quyết định kiến trúc

Module platform mới `datasource` (nhóm Dữ liệu, nội dung &
truy vấn), chỉ phụ thuộc `kernel` + `web`:

- `datasource.api`: contract thuần — descriptor (nguồn, trường,
  kiểu, capability, permission, masking), `FilterNode` AST,
  sort, page (offset + cursor), aggregate (groupBy + measures),
  actor tường minh (tenant/user/groups, fail-closed khi rỗng),
  SPI `DataSourceProvider` và `DataSourcePermissionGate`.
- `datasource.application`: registry gom provider bean,
  validate allowlist (trường/operator theo kiểu/capability),
  kiểm quyền nguồn + trường, masking, engine
  filter/sort/page/aggregate cho provider dạng rows có cap quét
  tường minh (vượt cap là lỗi rõ, không cắt lặng).
- `datasource.http`: `GET /api/data-sources`,
  `GET /api/data-sources/{id}`,
  `POST /api/data-sources/{id}/query`,
  `POST /api/data-sources/{id}/aggregate`.

Provider nằm ở module sở hữu dữ liệu, phụ thuộc
`datasource.api` (dependency inversion): `work` (Case/Task/
Process), `identity`/`org` (User/Org), `content`
(Document/file), `audit` (Audit), `recordstore` (Record Type,
pushdown qua `RecordStore.query/aggregate`), `dataobject`,
`datadictionary`, `masterdata`, `serviceregistry` (API).
Consumer Grid/Page/Report/Form phụ thuộc contract, không phụ
thuộc provider.

Lý do không đặt vào `query`/`form` như ADR-0011 §4: ADR-0011
chốt grid query ở `form` và ghi rõ "nếu sau này grid query
dùng ngoài form/page, trích port sang `query` bằng ADR riêng".
Phạm vi lần này đúng điều kiện đó và rộng hơn: provider ở
`audit`/`identity`/`org` mà `security` phụ thuộc vào chúng,
`query` lại phụ thuộc `form`→`identity`/`audit` — đặt contract
ở `query` tạo vòng Maven. Module thấp chỉ phụ thuộc
kernel+web là cách duy nhất giữ DAG khi cả provider lẫn
consumer cùng phụ thuộc contract. `datasource` không phụ
thuộc `security` (tránh vòng qua audit/identity/org);
permission gate là SPI, `security` cung cấp bean dùng
`RbacAccess.decide`, không có bean thì fail-closed với nguồn
có `requiredPermission` trừ group `admin` legacy.

## 4. Quy tắc an toàn (không thương lượng)

1. Actor rỗng tenant/user bị từ chối; không actor hệ thống
   ngầm.
2. Trường ngoài descriptor, operator không hợp kiểu/capability,
   sort/group/aggregate trên trường không khai: lỗi nêu trường,
   không bỏ qua lặng.
3. Trường nhạy cảm/masked: cấm filter/sort/group/measure/
   distinct (oracle dò giá trị, cùng nguyên tắc
   `recordstore.api.FieldAccess`); giá trị trả về đã che ở
   server trừ khi actor có quyền unmask của trường/nguồn.
4. Nguồn actor không có quyền: vắng trong catalog, describe/
   query trả 403/404 không lộ tồn tại qua lỗi khác nhau theo
   bề mặt (catalog ẩn; truy cập trực tiếp 403 có audit deny ở
   lớp gate khi security bean hiện diện).
5. Page size cap theo descriptor và trần cứng; quét rows cap
   tường minh; aggregate tính trên toàn tập lọc, không phải
   một trang.
6. API/file provider không nhận URL/SQL/credential từ request;
   chỉ tham chiếu definition đã đăng ký (service/operation,
   document/folder) như ReportDatasetContract đã chốt.
7. Không raw UUID/error code/HTTP status trong UI; toast đã
   sanitize, empty state trung tính.

## 5. Consumer wiring (thứ tự)

1. Contract + registry + HTTP + provider hệ thống/custom.
2. Frontend: picker nguồn/trường + preview dùng catalog API,
   gắn vào property editor của Grid element (field hiện có,
   không builder riêng) và dùng lại được cho Page/Report/Form.
3. Form/Page/Report chuyển dần sang contract ở lát sau; P0
   không phá datasource cũ (definition cũ chạy nguyên), chỉ
   thêm đường mới và ghi carry-over.

## 6. Carry-over nói thẳng

- Pushdown thật chỉ Record Type (RecordStore) ở P0; nguồn
  rows có cap quét — nguồn lớn cần pushdown riêng từng provider
  (Case/Task theo Flowable query, Audit theo AuditSearch
  filter) ở lát sau, không tuyên bố đã pushdown.
- Join xuyên nguồn, pivot hai chiều, distinct endpoint, export
  theo view: ngoài P0 (ADR-0011 C5).
- Saved query/GRID_VIEW của Report chưa thành provider ở P0.
