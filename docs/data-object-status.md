# Data Object epic — trạng thái đối chiếu backlog DO-01..DO-09

Code: ba module mới trong cùng Spring Boot app (modular monolith):
`datadictionary`, `dataobject`, `masterdata`, mỗi module theo lớp
domain/api/application/infrastructure (+ engine cho Data Object task).
Test: **24/24 pass** (14 test Service Registry cũ + 7 test Data Object mới + 3 test HTTP tầng controller `HttpFlowTest`).
Lưu ý Jackson: code tự viết dùng Jackson 3 `tools.jackson` khớp HTTP conversion của Spring Boot 4; trước đây JsonNode Jackson 2 ở biên HTTP gây HTTP 500 cho validate/create instance, đã sửa và retest live 2026-12-13 tối.
Frontend React có thêm ba tab Data Dictionary, Data Objects, Master Data;
`npm run build` thành công.

| ID | Hạng mục | Trạng thái | Ghi chú |
|---|---|---|---|
| DO-01 | Data Dictionary: type cây, object/array/contentItem, constraint, required, label/i18n | Xong phần lõi | Definition versioned theo tenant/key; kind object/array/enum/contentItem/primitive; field required/pattern/labels/order; validate giá trị đệ quy; seed `customerDictionary` |
| DO-02 | Data Object definition + field mapping + identity links + versioning | Xong phần lõi | Definition versioned, dictionaryKey/typeName, fieldMappings, allowedGroups; identity links lưu riêng theo instance |
| DO-03 | Master Data: import JSON, sort/favorite, autocomplete, auto-import | Xong trừ auto-import | Import replace/merge, sort theo sortOrder, favorite ưu tiên trong autocomplete; chưa có lịch auto-import từ nguồn ngoài |
| DO-04 | Service-backed data object qua Service Registry | Xong | Storage SERVICE ủy quyền lookup/search/create/update/delete cho `ServiceExecutionService.executeRaw` theo operation đã cấu hình |
| DO-05 | Runtime API CRUD/search/lookup + phân trang | Xong | `/api/data-objects`: create/get/search (q + filter field + page/size)/update/delete, lookup theo externalId |
| DO-06 | Data Object task BPMN/CMMN | Xong | Bean `dataObjectTask`, extension `do:dataObject` + input/output mapping; test BPMN create + lookup; CMMN dùng cùng delegate |
| DO-07 | Form component Data Object Select/Data Table/Edit | Một phần | Frontend React có bảng instance, tìm kiếm/phân trang, tạo/sửa JSON, lookup, autocomplete master data; chưa phải component trong Form Engine |
| DO-08 | Liên kết instance ↔ process/case bằng reference | Xong phần lõi | Bảng `do_reference_link`, API thêm/liệt kê link theo instance; chưa tự động gắn khi process chạy |
| DO-09 | Import/export + tenant isolation + audit | Một phần | Tenant isolation mọi module, audit log thay đổi instance; export qua API GET definition/collection, chưa có gói import/export zip |

## API mới

- Data Dictionary: `GET/POST/DELETE /api/data-dictionary/definitions[/{key}]`,
  `POST /api/data-dictionary/definitions/{key}/validate/{typeName}` trả `{valid, errors}`.
- Data Object: `GET/POST/DELETE /api/data-objects/definitions[/{key}]`,
  `POST/GET /api/data-objects/definitions/{key}/instances` (search q/filter/page/size),
  `GET/PUT/DELETE /api/data-objects/definitions/{key}/instances/{id}`,
  `GET /api/data-objects/definitions/{key}/lookup?externalId=`,
  `POST/GET /api/data-objects/instances/{id}/links`, `GET /api/data-objects/audit`.
- Master Data: `GET /api/master-data/collections[/{key}]`,
  `POST /api/master-data/import?mode=replace|merge`,
  `GET /api/master-data/collections/{key}/items`,
  `GET /api/master-data/collections/{key}/autocomplete?q=&limit=`,
  `POST /api/master-data/collections/{key}/items/{itemId}/favorite`.

Identity vẫn qua header `X-Tenant`/`X-User`/`X-Groups` stand-in cho OIDC;
lỗi trả `{errorCode, message}` nhất quán với Service Registry.

## Còn thiếu / bước sau

- Auto-import master data theo lịch từ nguồn ngoài; import/export dạng gói.
- Component Data Object/Master Data trong Form Engine thật (builder/renderer).
- Tự động gắn reference link khi process/case tạo hoặc dùng data object;
  identity link theo user/group có phân quyền riêng.
- Validate data dictionary sâu hơn: constraint số (min/max), format date,
  tham chiếu chéo giữa dictionary, version pinning khi validate.
- Search instance hiện lọc trong bộ nhớ theo tenant/definition; quy mô lớn
  cần index (thuộc Reporting/Search epic).
- Editor dictionary/data object dạng form có cấu trúc thay cho JSON editor.
