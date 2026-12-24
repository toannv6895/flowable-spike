# ADR-0005 — Deploy package idempotent theo hash nội dung (GF-6)

Ngày: 2026-12-24. Trạng thái: own-decision (chưa có bằng chứng demo/docs
cho hành vi deploy trùng nội dung).

## Bối cảnh

Deploy package song song ×4 cùng một nội dung tạo 4 package version
(1–4) dù không có gì thay đổi: lock per-app trong
`AppPackageService` serialize các lần deploy, nhưng mỗi lần vẫn
snapshot + deploy lại + lưu version mới kèm audit. Retry/double-click/
parallel caller vì thế làm phình lịch sử version và audit, và
"version mới nhất" không còn nghĩa "nội dung mới nhất".

## Quyết định

Deploy mà nội dung chuẩn hoá (model type/key/refKey + snapshot +
workspace-app mounting; bỏ field bookkeeping biến động: version,
definitionVersion, deployedVersion, registryVersion, deploymentId,
timestamp, id) có SHA-256 trùng package DEPLOYED mới nhất thì là
replay: trả chính version đó với `idempotent=true`, không lưu
version mới, không audit thêm, không deploy lại model. Hash lưu
trong manifest (`contentHash`) và trả trong view; package cũ chưa có
hash được tính lại từ manifest khi so.

Chọn idempotent-return thay vì 409: caller song song/retry đều nhận
kết quả thành công cùng một version, khớp ngữ nghĩa "deploy nội dung
này" thay vì "tạo version mới"; 409 buộc mọi caller phải tự xử lý
tranh chấp cho một thao tác vốn không có xung đột nội dung.

## Hệ quả / giới hạn

- Deploy sau UNDEPLOYED/FAILED/ROLLED_BACK vẫn tạo version mới (chỉ
  replay khi package mới nhất đang DEPLOYED và trùng nội dung).
- Rollback/import không đổi ngữ nghĩa (rollback về nội dung hiện tại
  vẫn 409 như trước).
- Lock per-app là in-JVM: hai node deploy song song cùng nội dung vẫn
  có thể tạo hai version. Đóng hẳn cần ràng buộc DB theo
  (tenant, workspace, app, content_hash) — việc riêng khi chạy
  multi-node thật, ghi nhận tại đây thay vì tuyên bố đã xong.
- Snapshot chứa field biến động ngoài danh sách strip sẽ làm hash
  khác và deploy tạo version mới như cũ (fail-open về hành vi cũ,
  không mất dữ liệu).
