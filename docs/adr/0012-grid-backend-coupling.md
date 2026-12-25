# ADR-0012: Coupling grid backend trong module form

Ngày: 2026-12-25. Trạng thái: chấp nhận (integrator grid-full-20261225).
Liên quan: ADR-0011 (DataGrid hai làn adapter), `docs/grid-backend-20261225.md`.

## Bối cảnh

Năm branch grid hợp nhất thêm grid backend vào module `form`:
group/aggregate/filterTree/header-values/pivot/tree/export/batch/
master-detail/presence. ArchitectureRatchetTest đo tăng coupling:

- `form->audit` 4 → 6, `form->dataobject` 7 → 10
- `crossModuleImports` 1177 → 1182, `kernelImports` 135 → 136
- Không module mới, không cạnh mới, không cặp hai chiều mới.

## Giảm thật đã làm trước khi đụng baseline

Bản đầu của backend có `FormGridController` riêng, làm
`form->web` 8 → 9 và kernel +1 nữa (cross 1183, kernel 137).
Integrator gộp toàn bộ verb `/api/forms/grid/*` vào
`FormQueryTableController` — cùng họ query-table, cùng semantics
identity/tenant/component-permission, controller đó đã import
`web.api.HeaderAccessService` + `kernel.http.ApiHeaders` — xoá
`FormGridController`, gỡ hẳn tăng `form->web` và 1 kernel import.
Grid view/export/presence/aggregate services không import module
nào ngoài `form` (dùng lại đường nạp dòng của query-table).

## Phần tăng còn lại và lý do

- `form->audit` +2: controller grid audit success/denied cho
  export/pivot/batch/master-detail (verb nhạy cảm), và
  `GridBatchEditService` audit trong cùng giao dịch ghi. Bỏ audit
  để giữ ratchet là sai thứ tự ưu tiên; form đã là audit writer.
- `form->dataobject` +3: `GridBatchEditService` là writer
  data-object duy nhất mới trong form (instance/service/exception
  qua `dataobject.api`, đúng cửa công khai). Gộp vào
  `FormQueryTableService` (đã ~940 dòng, đường đọc) để né ratchet
  sẽ tạo god class đọc+ghi; tách service ghi riêng là đúng trách
  nhiệm đơn lẻ.
- `kernelImports` +1: `CurrentUserContext` trong batch service để
  tenant/user đi theo giao dịch ghi, cùng pattern query-table.

## Quyết định

Cập nhật `architecture-baseline.txt` đúng số đo exact của
ArchitectureRatchetTest (không buffer): audit 6, dataobject 10,
cross 1182, kernel 136.

## Điều kiện gỡ (removal condition)

Khi form có port ghi data-object trong `form.api` (hoặc grid
chuyển sang recordstore generic có keyset/aggregate DB), batch
service bỏ import `dataobject.api` trực tiếp và hạ baseline tương
ứng. Khi có audit writer dùng chung trong form, hai import
`audit.api` mới gộp về một và hạ `form->audit`.
