# Documents / Content — status

Batch nền content item, 2026-12-18. Nguồn: báo cáo nghiên cứu
`documents-research-va-ke-hoach-2026-12-18.md` (goal files), mục 12
observed-demo. Đây là batch nền, **chưa xong toàn bộ DOC Must
(48–77 pd)**.

## Theo DOC item

| ID | Trạng thái | Ghi chú |
|---|---|---|
| DOC-01 Content store lõi | Done (nền) | Module `content`: `content_item` + `content_definition` (Flyway V3), bytes qua FormFileStorage filesystem/S3, allowlist strict pdf/png/jpg/jpeg + magic bytes [observed], rỗng 400 [own-decision, demo 500], >10.485.760 byte 413, tenant khác 404, audit category CONTENT. Di trú lười: `form_file` → content item cùng id; engine task attachment → content item `legacyId` khi list task. |
| DOC-02 Scope/folder/permission | Done (nền) | Cây Top > Personal/Work [observed], scope folder cmmn/bpmn/task tự sinh, special folder không xoá/rename/move (403), rename/move/copy (copy reset version 1), Download all ZIP phẳng + hậu tố `(2)`, permission `document.view/create/edit/move-or-copy/delete` trong `permissions[]` + enforce API. Root-instance semantics chưa làm. |
| DOC-03 Documents library UI | Partial | Work > Documents nối API mới: breadcrumb, Folders/Flat, sort, upload nhiều file, tạo folder, download all, menu theo permission, drawer preview/metadata/versions. Tab Documents case/process chưa nối UI riêng (API scope đã có; tab task vẫn shape cũ qua content). |
| DOC-04 Content model Design | Not-done | Chỉ seed 3 definition mặc định contract/general/policy + document-definitions API (global + theo scope). Editor/model type document chưa làm. |
| DOC-05 Metadata runtime | Partial | Gắn/gỡ content type `PUT {definitionId}`, lưu/đọc metadata `attachments[].metadataProperties` kèm `type`=definitionId [observed], UI sửa key/value + chọn type. Server không validate theo form model (khớp observed); required/metadata form chưa có (chờ DOC-04). |
| DOC-06 Form Attachment depth | Partial | Form file ghi/đọc qua content item (parent Personal của actor), submit fileId giữ nguyên; lỗ xoá file người khác đã sửa (non-owner 403). Multi-file/min-max/accept enforce server/gallery query chưa làm. |
| DOC-07 Versioning | Done (nền) | `new-version` multipart `fileContent` [observed], versions list, download version cũ/latest, revert tạo version mới, xoá latest xoá cả chuỗi, UI drawer versions + revert. |
| DOC-08 Rendition/preview | Partial | Preview ảnh/PDF gốc inline trong drawer; thumbnail/PDF rendition convert chưa làm. |
| DOC-09 Template + Generate | Not-done | Chưa đụng; GenerateDocument vẫn biến text inline. |
| DOC-10 Search/index | Not-done | Library không search (khớp observed); query API chưa làm. |
| DOC-11 Hub Content Items | Not-done | |
| DOC-12 SharePoint | Not-done | Connector license riêng [docs]. |
| DOC-13 Document events | Not-done | 2026.1, chưa chốt version. |
| DOC-14 ABBYY | Not-done | Ngoài lõi. |
| DOC-15 Hardening own | Partial | Magic bytes + size + permission; virus scan/quota/retention chưa làm [own-decision]. |

## Own-decision đã chọn (4 quyết định chưa chốt không chặn batch)

- Version mục tiêu = hành vi observed trên demo 2026-12-18.
- Allowlist strict chỉ áp Documents API; adapter form/task giữ allowlist
  cấu hình hiện tại (txt/docx…) để không vỡ form hiện có, nhưng
  magic-mismatch pdf/png/jpg bị chặn, rỗng 400, quá size 413.
- Di trú đảo ngược được: giữ `form_file`/engine attachment gốc, migrate
  lười sang content item cùng id/legacyId, không xoá nguồn.
- Form-origin file nằm Personal của người upload; người cùng tenant
  view-only, chỉ creator/system xoá được.
- Chưa Aspose/generate thật, chưa convert preview (batch sau).

## Verify 2026-12-18

- Backend: `ContentItemApiTest` 7/7; regression `FormBackendBatchTest`
  7/7, `FormWorkPageTest` 10/10, `WorkTasksDepthTest` 1/1.
- Frontend: vitest documents logic + work 24/24; `npm run build` OK;
  `tsc --noEmit` còn 8 lỗi có sẵn ngoài phạm vi batch.
- Browser Chromium thật: `docs/evidence-documents/` 5/5 PASS,
  pageerror 0, mobile 390 overflow 0, screenshot 01–04.
- Chưa chạy Postgres profile thật (V3 khớp entity, chưa validate PG17).
- Stack đã tắt sau verify. Không redeploy AWS.
