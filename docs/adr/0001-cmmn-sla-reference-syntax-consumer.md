# ADR-0001: cmmn là consumer của SlaReferenceSyntax

Ngày: 2026-12-23. Người quyết: architect trưởng đội SLA (thiết kế
`2026-12-23-sla-team/design.md` §2, phản biện đối kháng §1 cùng ngày).
Trạng thái: hiệu lực.

## Bối cảnh

F-5-11: validator CMMN chỉ kiểm `slaKey`/`slaRef` trong graph, trong khi
runtime (`SlaCmmnEventListener`) đọc `sla:reference` từ XML ở case, stage
và humanTask. Ghost key chỉ có trong XML validate sạch, deploy 200, start
422 — vỡ bất biến validate ⇔ deployable.

Quét XML CMMN cần đúng luật nhận diện runtime dùng
(`SlaReferenceSyntax.isSlaReferenceElement`: prefix `sla`, hoặc namespace
kết thúc `/sla`/`:sla`). Copy luật sang cmmn tạo bản thứ hai và sẽ drift
(bài học GF-1 ghost alias ở BPMN). Nhưng ratchet `PORT_CONSUMERS` cho
`SlaReferenceSyntax` chỉ cho phép `{engineshared, bpmn, sla}`; theo
architect-rules §3, thêm consumer là thay đổi luật, cần ADR trong cùng diff.

## Quyết định

Thêm `cmmn` vào `PORT_CONSUMERS[SlaReferenceSyntax]` thành
`{engineshared, bpmn, cmmn, sla}`, đối xứng với `bpmn`. Validator CMMN
(`CmmnXmlRules.validateXmlSlaReferences`) dùng chung luật nhận diện này để
quét đúng ba vị trí runtime đọc (case/stage/humanTask extensionElements),
kiểm existence qua `CmmnReferenceChecker.slaExists` (seed policy hiện tại
không đổi) và agreement graph↔XML cho stage/humanTask.

## Hệ quả

- Capability được mở chỉ là syntax thuần (nhận diện, không ghi DB, không
  bean). Phần ghi (MATERIALISE seed) vẫn qua `SlaReferencePort`, mà
  allowlist đã có `cmmn` từ bước 5 — không cạnh module mới, cmmn đã phụ
  thuộc engineshared.
- Module thứ năm import `SlaReferenceSyntax` vẫn bị ratchet chặn (probe
  `design` trong ArchitectureRatchetTest giữ nguyên).
- Case-level chỉ existence, chưa chặn presence-mismatch (graph không có
  field case-level; quyết định sản phẩm D-2 còn mở). Version pin vẫn mù
  (F-5-10, carry-over riêng).
- Model đang deploy sẵn có ghost/mismatch sẽ bị chặn khi re-validate/
  redeploy cho tới khi sửa key; instance đang chạy không bị đụng.
