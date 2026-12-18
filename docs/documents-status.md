# Documents / Content — status

Batch nền content item + DOC-04/05 + case document config + DOC-09
template/generate + DOC-06 form attachment depth, 2026-12-18.
Nguồn: báo cáo nghiên cứu `documents-research-va-ke-hoach-2026-12-18.md`
(goal files), mục 12 observed-demo (12.11 probe comment attach).
**Chưa xong toàn bộ DOC Must (48–77 pd)** — DOC-08/10/11 còn lại
(+ DOC-12 SharePoint).

## Theo DOC item

| ID | Trạng thái | Ghi chú |
|---|---|---|
| DOC-01 Content store lõi | Done (nền) | Module `content`: `content_item` + `content_definition` (Flyway V3), bytes qua FormFileStorage filesystem/S3, allowlist strict pdf/png/jpg/jpeg + magic bytes [observed], rỗng 400 [own-decision, demo 500], >10.485.760 byte 413, tenant khác 404, audit category CONTENT. Di trú lười: `form_file` → content item cùng id; engine task attachment → content item `legacyId` khi list task. |
| DOC-02 Scope/folder/permission | Done (nền) | Cây Top > Personal/Work [observed], scope folder cmmn/bpmn/task tự sinh, special folder không xoá/rename/move (403), rename/move/copy (copy reset version 1), Download all ZIP phẳng + hậu tố `(2)`, permission `document.view/create/edit/move-or-copy/delete` trong `permissions[]` + enforce API. Root-instance semantics chưa làm. |
| DOC-03 Documents library UI | Partial | Work > Documents nối API mới: breadcrumb, Folders/Flat, sort, upload nhiều file, tạo folder, download all, menu theo permission, drawer preview/metadata/versions. Xoá trong Documents đi qua content delete endpoint (library), không bị `newOnly` của form-files chặn. Tab Documents case/process chưa nối UI riêng (API scope đã có; tab task vẫn shape cũ qua content). |
| DOC-04 Content model Design | Done | Model type `document` trong Design + editor (name, create/edit metadata form picker) [UI inferred/own-decision, demo repository 403]; CRUD versioned `document-models` API, key duy nhất tenant, form key phải tồn tại, xoá mềm + chặn 409 khi đang dùng, revive; seed 3 mặc định giữ nguyên, xoá mặc định không re-seed; app package gồm document model (sau form). Permission Design read/write, tenant khác 404. |
| DOC-05 Metadata runtime | Done | Gắn/đổi content type render metadata form thật bằng form engine (create form khi gắn mới, edit form khi sửa, fallback slot còn lại), required/validation chặn save ở UI, server không validate (khớp observed), gỡ type cảnh báo trước (metadata giữ nguyên), metadata đã lưu hiện lại trong drawer; type không có form vẫn sửa key/value. Lưu `metadataProperties` kèm `type`=definitionId [observed]. Upload kèm metadata ngay lúc upload chưa làm (gắn sau trong drawer). |
| DOC-06 Form Attachment depth | Done (lõi) | Schema file: `multiple/minFiles/maxFiles/validExtensions/maxSize/previewType(none/icon/thumbnail/list/gallery)/autoupload/allowDelete(newOnly/all/none, bool legacy)/has+require+allowedContentModels` (key) [docs + observed demo 12.9; tên field camelCase own-decision]; deploy reject config sai `invalidAttachment`. Upload enforce extension/size/allowed ngay khi có `formKey+componentId`, gắn content type + `metadataProperties` + scope task/case lúc upload; submit validate min/max/tồn tại/quyền/extension/size/content-model (422 problems), multiple = mảng reference, single giữ shape cũ. Delete theo policy + `submitted` flag (Flyway V6). Gallery `contentQuery{scopeType,scopeId,definitionKeys,nameLike,mimeType}` + `previewType/openDocument` qua `GET /api/forms/gallery`. Builder props đầy đủ (chọn loại theo tên), runtime drag-drop/select/paste, progress từng file, preview theo type, xoá theo policy+submitted, modal chọn type + metadata form khi upload, `autoupload:false` chờ submit mới upload. Partial: Work action complete bypass form validation có sẵn (ngoài batch), Flyway V6 chưa validate Postgres thật, PDF thumbnail là inline object (chưa rendition DOC-08), metadata form trong subform row chưa verify riêng. |
| DOC-07 Versioning | Done (nền) | `new-version` multipart `fileContent` [observed], versions list, download version cũ/latest, revert tạo version mới, xoá latest xoá cả chuỗi, UI drawer versions + revert. |
| DOC-08 Rendition/preview | Partial | Preview ảnh/PDF gốc inline trong drawer; thumbnail/PDF rendition convert chưa làm. |
| DOC-09 Template + Generate | Done (lõi) | Template model type `template` trong Design + editor upload/variations country/language [UI inferred/own-decision, demo template-repository 403]; model JSON khớp observed `{templateType,variationContentType,templateVariations}`; CRUD versioned `template-models` (Flyway V5), xoá chặn 409 khi BPMN/CMMN/generated doc tham chiếu, seed clean-room `acceptanceLetter`. Engine thay Aspose [own-decision]: Apache POI XWPF 5.4.1 + Apache PDFBox 3.0.5, đều Apache-2.0, chạy in-process; cú pháp `${path}` + `<<[path]>>` + `{{#if}}` đoạn, biến thiếu fail rõ tên biến (không parity cú pháp LINQ). Generate BPMN+CMMN qua `lifecycleAutomationTask`: chọn template/format word-pdf-text/output variable/document name/country-language, file thật vào folder scope (root-instance/folder-path áp), output variable giữ reference `{id,name,mimeType,scopeType,scopeId,templateKey}` + `generatedDocumentId`; legacy inline `documentTemplate` vẫn render nhưng lưu .txt content item. Partial: PDF layout text-only (không cột/ảnh như Aspose/LibreOffice), chưa PDF/A, chưa PDF form template, chưa Content Item to Update/same-deployment/multi-instance, font PDF cần TTF hệ thống (`spike.documents.pdf-font`) cho tiếng Việt, fallback Helvetica WinAnsi. |
| DOC-10 Search/index | Not-done | Library không search (khớp observed); query API chưa làm. |
| DOC-11 Hub Content Items | Not-done | |
| DOC-12 SharePoint | Not-done | Connector license riêng [docs]. |
| DOC-13 Document events | Not-done | 2026.1, chưa chốt version. |
| DOC-14 ABBYY | Not-done | Ngoài lõi. |
| DOC-15 Hardening own | Partial | Magic bytes + size + permission; virus scan/quota/retention chưa làm [own-decision]. |

## Case document config + comment attach (2026-12-18)

- `Documents only on root instance` + `Folder path for uploaded content
  items` [docs] trong panel Case của CMMN editor (mặc định tắt/rỗng =
  hành vi cũ), lưu `caseProps` + XML sr:reference round-trip. Áp cho:
  scope-folder view, upload vào scope folder, task document add/list
  (root hiện ở task con), form upload khi có `taskId`/`caseInstanceId`.
  Form upload không scope vẫn Personal như cũ.
- Comment attach: probe demo 12.11 — comment text-only (multipart 415,
  `attachments[]` bị bỏ qua, không sub-endpoint, bundle chỉ gửi
  `{content}`). Không invent tính năng; config sẽ áp qua
  DocumentScopePolicy nếu làm own-decision sau.

## Own-decision đã chọn (4 quyết định chưa chốt không chặn batch)

- Version mục tiêu = hành vi observed trên demo 2026-12-18.
- Allowlist strict chỉ áp Documents API; adapter form/task giữ allowlist
  cấu hình hiện tại (txt/docx…) để không vỡ form hiện có, nhưng
  magic-mismatch pdf/png/jpg bị chặn, rỗng 400, quá size 413.
- Di trú đảo ngược được: giữ `form_file`/engine attachment gốc, migrate
  lười sang content item cùng id/legacyId, không xoá nguồn.
- Form-origin file nằm Personal của người upload; người cùng tenant
  view-only, chỉ creator/system xoá được.
- Generate thật bằng POI/PDFBox thay Aspose (DOC-09); chưa convert preview rendition (DOC-08).

## Verify DOC-04/05 + config 2026-12-18

- Backend: `DocumentModelApiTest` 3/3, `DocumentScopeConfigTest` 1/1;
  regression `ContentItemApiTest` 7/7, `DesignHttpTest` 5/5,
  `FormBackendBatchTest` 7/7, `FormWorkPageTest` 10/10,
  `WorkTasksDepthTest` 1/1.
- Frontend: vitest 348/348, build OK, `tsc` còn 8 lỗi có sẵn ngoài batch.
- Browser Chromium thật: `docs/evidence-documents-model/` 8/8 + 5/5 PASS,
  pageerror 0, mobile 390 overflow 0, screenshot 01–05 (PNG local).
- Chưa validate Flyway V4 trên Postgres thật; child-case root redirect
  test ở mức task-of-case (chưa case con qua caseTask thật).
- Stack đã tắt sau verify. Không redeploy AWS.

## Verify batch nền 2026-12-18

- Backend: `ContentItemApiTest` 7/7; regression `FormBackendBatchTest`
  7/7, `FormWorkPageTest` 10/10, `WorkTasksDepthTest` 1/1.
- Frontend: vitest documents logic + work 24/24; `npm run build` OK;
  `tsc --noEmit` còn 8 lỗi có sẵn ngoài phạm vi batch.
- Browser Chromium thật: `docs/evidence-documents/` 5/5 PASS,
  pageerror 0, mobile 390 overflow 0, screenshot 01–04.
- Chưa chạy Postgres profile thật (V3 khớp entity, chưa validate PG17).
- Stack đã tắt sau verify. Không redeploy AWS.

## Verify DOC-09 2026-12-18

- Backend: `TemplateGenerateTest` 4/4 (CRUD/variations/permission/tenant
  404, docx+PDF+text đọc lại nội dung thật gồm tiếng Việt trong PDF,
  variation vi, biến thiếu fail, xoá chặn 409, BPMN sinh PDF + CMMN
  sinh docx vào scope folder), `LifecycleAutomationTest` 7/7;
  regression content/design/form/work 27/27.
- Frontend: vitest 351/351, build OK, tsc còn 8 lỗi có sẵn ngoài batch.
- Browser Chromium thật: `docs/evidence-documents-generate/` 7/7 PASS,
  pageerror 0, mobile 390 overflow 0, screenshot 01–04 (PNG local):
  template editor seed, process sinh PDF, Documents Flat thấy file,
  drawer mở.
- Chưa validate Flyway V5 trên Postgres thật. Stack đã tắt sau verify.
  Không redeploy AWS; image AWS cần build lại mới có POI/PDFBox + font.

## Verify DOC-06 2026-12-18

- Backend (worker trước): `FormAttachmentDepthTest` 6/6 mới,
  regression 104/104. Frontend batch này không sửa backend.
- Frontend: vitest 370/370 (mới `attachment.test.ts` 19 test
  config/validation/payload/delete/gallery-query), build OK,
  `tsc` còn 8 lỗi có sẵn ngoài batch.
- Browser Chromium thật: `docs/evidence-documents-attachment/`
  `attachment-check.mjs` 14/14 + `attachment-autoupload-check.mjs`
  7/7 PASS, pageerror 0, mobile 390 overflow 0, screenshot 01–05
  (PNG local): builder multi+require, runtime upload, metadata modal,
  gallery, mobile.
- Partial còn lại: DOC-08 rendition/thumbnail convert, DOC-10 search,
  DOC-11 Hub, DOC-12 SharePoint not-done; Flyway V6 chưa validate
  Postgres thật; Work action complete bypass form validation có sẵn.
- Stack đã tắt sau verify, port sạch. Không redeploy AWS, không cookie.
