# ADR-0006: ContentIndexRefreshPort và bpmn là consumer của SrReferenceKeys

Ngày: 2026-12-24. Người quyết: dev backend lát 2 đội parity ledger
(giao 2026-12-24, audit `ledger-audit.md` mục W2-GEN-5 và
INT-REV-RUNTIME-6). Trạng thái: hiệu lực.

## Bối cảnh

W2-GEN-5 (phần stale): xoá document qua content/Hub API không làm
mới text index của task, tên document còn khớp search tới event
Work kế hoặc rebuild. Audit đề xuất nối content →
`search.api.SearchIndexing`. Kiểm chứng trên main `fe8ece9`:
search đã phụ thuộc `content.api.ContentQuery` (đọc tên document
vào index text), nên content → search đóng vòng Maven, trái
architect-rules §1 (acyclic; vòng mới = thiết kế lại port).

INT-REV-RUNTIME-6: `BpmnGraphRules.hasServiceExtension` chỉ so
localName, `vendor:reference` bất kỳ tính là implementation.
Runtime (`SrReference`) đã có luật nhận diện riêng (prefix `sr`,
hoặc namespace kết thúc `/sr`, `:sr`, `/service-registry`); copy
luật sang bpmn tạo bản thứ hai sẽ drift (bài học GF-1 /
SlaReferenceSyntax, ADR-0001). Ratchet `PORT_CONSUMERS` cho
`SrReferenceKeys` chưa có `bpmn`; theo architect-rules §3 thêm
consumer là thay đổi luật, cần ADR cùng diff.

## Quyết định

1. Driven port mới `content.api.ContentIndexRefreshPort`
   (`taskDocumentsDeleted(tenantId, taskIds)`), content là owner,
   search là adapter duy nhất (`SearchIndexingService` implement,
   refresh after-commit như mọi Work hook). `ContentService`
   gọi port ở cuối `deleteRows` — đường xoá duy nhất của content
   API, Hub delete, form-file delete, folder subtree và version
   chain. `PORT_CONSUMERS[ContentIndexRefreshPort] =
   {content, search}`.
2. Luật nhận diện sr chuyển thành
   `SrReferenceKeys.isSrElement(namespace, prefix)` dùng chung;
   `SrReference` (runtime) delegate, `BpmnGraphRules` (validate)
   dùng cùng hàm. `PORT_CONSUMERS[SrReferenceKeys]` thêm `bpmn`.
3. Baseline đo lại chính xác: crossModuleImports 1007→1009,
   edge.search→content 1→2, edge.bpmn→engineshared 98→99,
   apiSurfaceContentClasses 11→12 (members phẳng),
   apiSurfaceEnginesharedPublicMembers 342→343. Không module,
   cạnh hay cặp hai chiều mới.

## Hệ quả

- Capability mở ra chỉ là tín hiệu refresh (không đọc/ghi DB qua
  port) và syntax thuần; module thứ ba import hai contract này
  vẫn bị ratchet chặn.
- Xoá document qua bất kỳ đường nào cũng làm mới task index sau
  commit; rollback không refresh. Refresh vẫn async after-commit
  như hợp đồng SearchIndexing hiện hữu, không phải đồng bộ.
- `vendor:reference`, `form:reference`, `sla:reference` không còn
  tính là service implementation; `sr:service`/`sr:reference`
  thật (prefix chuẩn hoặc namespace đúng) giữ nguyên. XML đang
  deploy dựa vào vendor extension sẽ bị validate chặn khi
  re-validate/redeploy; instance đang chạy không bị đụng.
