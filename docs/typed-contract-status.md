# Typed contract BPMN/CMMN/DMN (P1, 2026-12-25) — trạng thái

Nhãn: own-decision. Tham khảo Camunda call activity (binding
latest/deployment/version + in/out mapping khai báo là hợp
đồng; bpmn-to-code: chỉ biến khai báo mới tồn tại trong hợp
đồng). Adopt ba chế độ binding; tự tạo registry contract
version hoá + validate payload + breaking/impact trên store
model hiện có. Kiểu trường khớp CaseDataContractEnforcer CMMN
(string/long/double/boolean/date/datetime/object/array/any).

## Đã xây (branch p1-typed-contract-20261225)

- API `/api/modeling/definitions/{bpmn|cmmn|dmn}/{key}/contract`:
  GET/PUT (version hoá, hash, expectedVersion 409, kèm
  breaking + changes so bản trước), `/versions`,
  POST `/validate` (input/output: thiếu bắt buộc, sai kiểu,
  trường chưa khai báo), POST/GET `/pins` (consumer đăng ký
  binding latest/version/deployment; deployment ghim contract
  version lúc đăng ký), GET `/resolve?mode=&pinnedVersion=`
  (version hiệu lực + stale), GET `/impact` (breaking + consumer
  bị chạm: latest khi breaking, pin cũ khi provider đi xa hơn).
- Breaking = xoá trường, đổi kiểu, thêm trường bắt buộc, tuỳ
  chọn thành bắt buộc. Model phải tồn tại trong tenant; chéo
  tenant 404. Cổng EngineAccess như editor; POST
  `/contract/validate` là truy vấn thuần trong RBAC interceptor
  (reader kiểm tra được).
- UI: Design → model BPMN/CMMN/DMN → tab Sơ đồ | Hợp đồng
  (đầu vào/đầu ra mỗi dòng `tên:kiểu*`, consumer + binding).
- Flyway V69 `typed_contract` + `typed_contract_pin` (JPA entity
  tạo bảng ở dev). Lưu ý merge: branch song song có thể trùng
  số V68, integrator đã đổi thành V69 khi merge 2026-12-25.

## Chưa làm / partial

- Chưa enforce contract lúc start/evaluate thật (BPMN start,
  DMN evaluate, CMMN đã có enforcer riêng chưa nối registry
  này), chưa tự suy contract từ XML/content, chưa kiểm tra
  mapping in/out ở call activity/business rule task theo
  contract provider, editor trường dạng text (chưa grid).
- Deployment binding rút gọn: ghim lúc đăng ký, chưa theo lần
  deploy gói của model gọi.
