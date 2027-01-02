# Documents / Content — status

Batch nền content item + DOC-04/05 + case document config + DOC-09
template/generate + DOC-06 form attachment depth + DOC-08 rendition +
DOC-10 search (backend + frontend), 2026-12-18.
Nguồn: báo cáo nghiên cứu `documents-research-va-ke-hoach-2026-12-18.md`
(goal files), mục 12 observed-demo (12.11 probe comment attach).
**Chưa xong toàn bộ DOC Must (48–77 pd)** — DOC-11 còn lại
(+ DOC-12 SharePoint).

## Theo DOC item

| ID | Trạng thái | Ghi chú |
|---|---|---|
| DOC-01 Content store lõi | Done (nền) | Module `content`: `content_item` + `content_definition` (Flyway V3), bytes qua FormFileStorage filesystem/S3, allowlist strict pdf/png/jpg/jpeg + magic bytes [observed], rỗng 400 [own-decision, demo 500], >10.485.760 byte 413, tenant khác 404, audit category CONTENT. Di trú lười: `form_file` → content item cùng id; engine task attachment → content item `legacyId` khi list task. |
| DOC-02 Scope/folder/permission | Done (nền) | Cây Top > Personal/Work [observed], scope folder cmmn/bpmn/task tự sinh, special folder không xoá/rename/move (403), rename/move/copy (copy reset version 1), Download all ZIP phẳng + hậu tố `(2)`, permission `document.view/create/edit/move-or-copy/delete` trong `permissions[]` + enforce API. Root-instance semantics chưa làm. |
| DOC-03 Documents library UI | Partial | Work > Documents nối API mới: breadcrumb, Folders/Flat, sort, upload nhiều file, tạo folder, download all, menu theo permission, drawer preview/metadata/versions. Xoá trong Documents đi qua content delete endpoint (library), không bị `newOnly` của form-files chặn. Tab Documents case/process chưa nối UI riêng (API scope đã có; tab task vẫn shape cũ qua content). DOC-10 search/filter phẳng + DOC-08 thumbnail trong list đã nối (xem DOC-08/10). |
| DOC-04 Content model Design | Done | Model type `document` trong Design + editor (name, create/edit metadata form picker) [UI inferred/own-decision, demo repository 403]; CRUD versioned `document-models` API, key duy nhất tenant, form key phải tồn tại, xoá mềm + chặn 409 khi đang dùng, revive; seed 3 mặc định giữ nguyên, xoá mặc định không re-seed; app package gồm document model (sau form). Permission Design read/write, tenant khác 404. |
| DOC-05 Metadata runtime | Done | Gắn/đổi content type render metadata form thật bằng form engine (create form khi gắn mới, edit form khi sửa, fallback slot còn lại), required/validation chặn save ở UI, server không validate (khớp observed), gỡ type cảnh báo trước (metadata giữ nguyên), metadata đã lưu hiện lại trong drawer; type không có form vẫn sửa key/value. Lưu `metadataProperties` kèm `type`=definitionId [observed]. Upload kèm metadata ngay lúc upload chưa làm (gắn sau trong drawer). |
| DOC-06 Form Attachment depth | Done (lõi) | Schema file: `multiple/minFiles/maxFiles/validExtensions/maxSize/previewType(none/icon/thumbnail/list/gallery)/autoupload/allowDelete(newOnly/all/none, bool legacy)/has+require+allowedContentModels` (key) [docs + observed demo 12.9; tên field camelCase own-decision]; deploy reject config sai `invalidAttachment`. Upload enforce extension/size/allowed ngay khi có `formKey+componentId`, gắn content type + `metadataProperties` + scope task/case lúc upload; submit validate min/max/tồn tại/quyền/extension/size/content-model (422 problems), multiple = mảng reference, single giữ shape cũ. Delete theo policy + `submitted` flag (Flyway V6). Gallery `contentQuery{scopeType,scopeId,definitionKeys,nameLike,mimeType}` + `previewType/openDocument` qua `GET /api/forms/gallery`. Builder props đầy đủ (chọn loại theo tên), runtime drag-drop/select/paste, progress từng file, preview theo type, xoá theo policy+submitted, modal chọn type + metadata form khi upload, `autoupload:false` chờ submit mới upload. Partial: Work action complete bypass form validation có sẵn (ngoài batch), Flyway V6 chưa validate Postgres thật, metadata form trong subform row chưa verify riêng. Thumbnail/gallery/modal đã dùng rendition DOC-08 (thumbnailUrl/previewUrl, fallback inline gốc rồi icon). |
| DOC-07 Versioning | Done (nền) | `new-version` multipart `fileContent` [observed], versions list, download version cũ/latest, revert tạo version mới, xoá latest xoá cả chuỗi, UI drawer versions + revert. |
| DOC-08 Rendition/preview | Done (backend + frontend) | Generate lười + cache `content_rendition` (Flyway V7, unique tenant+item+kind, bytes FormFileStorage): `GET /api/platform-api/content-items/{id}/thumbnail` PNG ≤320px (ảnh png/jpg/gif resize ImageIO, PDF trang đầu PDFBox, docx/text qua PDF rendition) + `GET .../pdf` (docx POI→PDFBox text-only như DOC-09, text/plain; PDF gốc 404 sạch [observed], không convert được/folder/corrupt 404 `renditionNotAvailable`, không 500). Mỗi version row riêng nên cache theo item id, new-version regenerate, xoá item/chuỗi/folder xoá rendition rows+bytes, cache hit không regenerate. Permission/tenant như download (khác tenant 404, không view 403). Item view thêm `thumbnailUrl/pdfUrl/previewUrl/thumbnailRenditionAvailable/pdfRenditionAvailable` (flag = convert được, generate lười; pdfUrl của PDF gốc = data/latest [observed]). Frontend: drawer embed `previewUrl` (docx/text qua PDF rendition, PDF/ảnh bản gốc; `previewUrl` null hoặc load lỗi → icon + Download), list Documents thumbnail 28px khi có `thumbnailUrl` (404/null → icon mime), gallery + attachment `previewType=thumbnail/gallery` dùng thumbnail rendition thay inline gốc (fallback inline rồi icon), modal mở lớn embed `previewUrl`; reference không mang rendition fields (attachment ref) suy endpoint theo mime convertible, explicit null không suy. Bytes qua blob + identity header, cache object URL theo identity+url trong phiên. Partial: path own-decision (observed là rendition-service), thumbnail PNG thay vì jpeg observed, PDF rendition chưa cho ảnh/xlsx/pptx, convert đồng bộ (chưa async queue), preview trong drawer không tự refresh sau new-version (hành vi cũ). |
| DOC-09 Template + Generate | Done (lõi) | Template model type `template` trong Design + editor upload/variations country/language [UI inferred/own-decision, demo template-repository 403]; model JSON khớp observed `{templateType,variationContentType,templateVariations}`; CRUD versioned `template-models` (Flyway V5), xoá chặn 409 khi BPMN/CMMN/generated doc tham chiếu, seed clean-room `acceptanceLetter`. Engine thay Aspose [own-decision]: Apache POI XWPF 5.4.1 + Apache PDFBox 3.0.5, đều Apache-2.0, chạy in-process; cú pháp `${path}` + `<<[path]>>` + `{{#if}}` đoạn, biến thiếu fail rõ tên biến (không parity cú pháp LINQ). Generate BPMN+CMMN qua `lifecycleAutomationTask`: chọn template/format word-pdf-text/output variable/document name/country-language, file thật vào folder scope (root-instance/folder-path áp), output variable giữ reference `{id,name,mimeType,scopeType,scopeId,templateKey}` + `generatedDocumentId`; legacy inline `documentTemplate` vẫn render nhưng lưu .txt content item. Partial: PDF layout text-only (không cột/ảnh như Aspose/LibreOffice), chưa PDF/A, chưa PDF form template, chưa Content Item to Update/same-deployment/multi-instance, font PDF cần TTF hệ thống (`spike.documents.pdf-font`) cho tiếng Việt, fallback Helvetica WinAnsi. |
| DOC-10 Search/index | Done (backend query + frontend UI) | `POST /api/content-api/query/content-items` [docs] filter nameLike/scopeType/scopeId(+task/process id)/definitionId/definitionKey/mimeType/metadataKey+metadataValue/createdBy/createdFrom-To/modifiedFrom-To, page/size (mặc định 0/50, size clamp 1..200), sort name/createdAt/lastModifiedAt + order asc/desc (mặc định lastModifiedAt desc) → `{items,total,page,size}`. Chỉ file latest mỗi chuỗi, tenant isolation, chỉ item caller view được theo ContentPermissionService hiện tại (Personal của mình + scope + form-origin view), permission filter trước count/paging nên total không lộ. Metadata: LIKE escape trên `metadata_json` text (H2+PG, không JSONB) + verify exact sau parse. Index V7 tenant+name/definition/created/modified (scope có từ V3). Library demo không search riêng (khớp observed) nên search UI là **own-decision**: ô tìm theo tên (debounce) + filter gọn icon (content type/file type mime/scope Personal-Case-Process-Task/ngày modified from-to) trong Work Documents, kết quả phẳng + tổng số + badge scope/content type, sort Name/Date dùng chung, Load more theo page (size 50), xoá filter về cây thư mục (upload/new folder/download-all tắt khi đang search); Ctrl+K (Design) thêm kết quả Document theo tên file (≥2 ký tự, hint scope/type/ngày, không UUID) mở Work > Documents + drawer. Partial: chưa ES index/full-text/reindex (Enterprise cũng không index mặc định từ 3.14), chưa bật/tắt index, filter metadata/createdBy chưa đưa lên UI (API đã có). |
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
- Generate thật bằng POI/PDFBox thay Aspose (DOC-09); preview rendition convert cùng engine đó (DOC-08). Search UI trong Documents library + Ctrl+K document là own-decision (demo library không ô search).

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

## Verify DOC-08 + DOC-10 backend 2026-12-18

- Backend: `ContentRenditionSearchTest` 9/9 mới (thumbnail ảnh thật
  resize 800→320 + cache hit row không đổi, thumbnail PDF, PDF rendition
  docx/text đọc lại text thật, PDF gốc pdf-rendition 404, csv/folder/
  corrupt 404, new-version thumbnail khác, xoá chuỗi xoá rendition
  rows+bytes, Personal người khác 403 + tenant khác 404; search
  name/scope/definition id+key/mime/metadata gồm wildcard literal +
  numeric/date/createdBy, phân trang+sort, latest-only, không lộ
  Personal người khác kể cả total, tenant isolation, input sai 400);
  regression `ContentItemApiTest` 7/7, `FormAttachmentDepthTest` 6/6,
  `TemplateGenerateTest` 4/4.
- Chỉ backend + test + status doc; frontend chưa nối rendition/search,
  không push, không cookie, không redeploy AWS.
- Partial: Flyway V7 chưa validate Postgres thật; convert đồng bộ
  in-process (chưa async), PDF rendition chưa ảnh/xlsx/pptx, chưa ES
  index/full-text.

## Verify DOC-08 + DOC-10 frontend 2026-12-18

- Frontend: vitest 378/378 (mới 8 test `logic.test.ts`: null-vs-missing
  rendition fields, thumbnail/preview fallback + suy endpoint theo mime,
  search payload trim/sort/day-bound dates/clamp, normalize kết quả),
  build OK, `tsc` còn đúng 8 lỗi có sẵn ngoài batch. Không sửa backend,
  không push, không cookie.
- Browser verify để coordinator làm sau. Màn hình cần chụp: (1) Work >
  Documents list có thumbnail ảnh/PDF/docx + icon cho file không convert
  được; (2) drawer docx/text hiện PDF rendition, drawer file không
  preview được hiện icon + Download; (3) search theo tên + filter mở
  (content type/file type/scope/date) + tổng kết quả + Load more, xoá
  filter về cây thư mục; (4) Ctrl+K gõ tên file thấy Document, Enter mở
  Work Documents drawer; (5) form attachment thumbnail/gallery + modal
  docx; (6) mobile 390 Documents search/filter + drawer không tràn.
  Kiểm pageerror 0.

## Verify DOC-08 + DOC-10 browser 2026-12-18

- Chromium thật: `docs/evidence-documents-rendition-search/`
  `rendition-search-check.mjs` 23/23 PASS, pageerror 0, exit 0,
  screenshot 01–05 (PNG local): list Personal thumbnail
  png/pdf/docx/txt load thật (naturalWidth>0) + csv icon fallback,
  drawer docx/txt embed PDF rendition, drawer csv No preview +
  Download, search tên 5 results + filter content type/file type
  còn 1 + xoá filter về cây, Ctrl+K Document mở drawer, mobile 390
  search + drawer overflow 0. Seed: PNG/PDF qua Documents API,
  docx/txt/csv qua form upload (Documents allowlist chỉ
  pdf/png/jpg; zip bị chặn 400), gắn content type cho docx.
- Bug thật bắt qua browser và đã sửa tối thiểu
  (`DocumentsPanel.tsx`): Ctrl+K Document mount mới DocumentsPanel
  thì effect reset identity chạy sau effect openItem nên xoá drawer
  vừa mở; đảo thứ tự hai effect. Harness chạy lại 23/23, vitest
  documents logic 23/23.
- Chưa chụp riêng: form attachment thumbnail/gallery + modal docx
  (mục 5 kế hoạch frontend), Load more (cần >50 kết quả).
- Stack đã tắt sau verify, port sạch. Không push, không cookie,
  không redeploy AWS.

## Cập nhật 2026-12-19: đã redeploy AWS + validate Postgres

- Flyway V3–V7 (trong V1–V10) đã apply + validate trên RDS
  PostgreSQL 17.9 thật, image AWS đã có POI/PDFBox + font DejaVu;
  chi tiết ở `docs/platform-aws-status.md` mục khôi phục 2026-12-19.
  Documents query POST trả 200 sau fix null-Instant 42P18.
