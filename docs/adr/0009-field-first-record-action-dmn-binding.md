# ADR-0009: Field-first record action trên service task và DMN input binding qua port engineshared

Ngày: 2026-12-24. Người quyết: chủ dự án (chỉ đạo lát B2). Trạng thái: hiệu lực.
Hết hạn/xét lại: 2027-06-24 (cạnh mới recordstore->engineshared và danh tính hệ thống theo tenant).

## Bối cảnh

Core generic đã có executor hành động khai báo (bước create/update/
transition/appendMovement/reverseMovementsOf, idempotency theo
tenant+actionKey) và kho bản ghi, nhưng BPMN/CMMN/DMN chưa chạm
được: core không phụ thuộc platform theo architect-rules §1/§3.
Hướng chốt là element hiện có thêm field cấu hình, không builder
riêng, không element riêng.

## Quyết định

- BPMN `serviceTask` và CMMN service task (cmmn:Task
  flowable:type=java) mang extension `sr:recordAction` với field
  `actionKey` (bắt buộc), `targetVariable` (biến chứa UUID đích
  chính), `inputVariables` (biến nạp làm đầu vào cùng tên),
  `resultVariable` (mặc định `actionResult`), `idempotency` (mẫu
  khóa với placeholder process/case/activity/execution/
  planItem/var; mặc định process-or-case + activity nên retry là
  replay). Compiler deploy trong engineshared gắn delegate
  `${recordActionTask}`; cấu hình sai hoặc tranh chấp
  implementation khác (service/notification/decision/audit/class/
  expression/delegate khác/type khác java) chặn deploy.
- DMN input clause mang extension `sr:recordField` với field
  `typeKey` + `recordIdVariable` + `field`; evaluate qua
  DmnEvaluation nạp giá trị thật của đúng tenant vào biến
  inputExpression trước kiểm đầu vào. Thiếu một phần, recordId
  thiếu/không phải UUID, bản ghi tenant khác/không tồn tại, field
  không khai đều chặn evaluate fail-closed.
- Driven port `RecordActionPort`/`RecordFieldPort` ở
  engineshared.api; delegate ở engineshared.application; impl ở
  platform/recordstore (`RecordPortAdapter`) gọi
  DataActionDefinitionService/RecordStore hiện có. Cạnh mới duy
  nhất recordstore->engineshared (platform->core, đúng tầng);
  consumer allowlist ghi ở ArchitectureRatchetTest, baseline tăng
  đúng số đo kèm lý do này.
- Danh tính chạy: actor hệ thống có tên, nguồn PROCESS, tenant từ
  execution/case, nhóm admin của đúng tenant đó. Mô hình đã deploy
  trong tenant là uỷ quyền thiết kế của tenant; không chéo tenant.
  Thu hẹp theo service identity riêng từng mô hình là carry-over.

## Hệ quả

- Movement/rollup từ quy trình đi qua bước khai báo của hành động
  đã publish, cùng giao dịch/idempotency/audit của executor; không
  có đường ghi movement riêng từ BPMN/CMMN.
- Phần không thể bằng field element ở lát này, ghi rõ thay vì giả
  lập:
  - DMN chạy engine-native qua BPMN businessRuleTask/serviceTask
    type=dmn và CMMN decisionTask không qua DmnEvaluation nên
    binding chưa nạp ở hai đường đó; cần lát compiler rewrite sang
    delegate evaluate (element vẫn giữ nguyên, implementation đổi)
    mới khép được. Đã khép 2026-12-24 bằng ADR-0010 (bọc rule
    executor thay rewrite, lý do trong ADR đó).
  - Hành động cần vòng lặp tự do, gọi ngoài (HTTP/ERP), start
    process/signal từ trong hành động: executor khai báo cố ý
    không có các bước đó (outbox lát sau); field không mở thêm.
  - Chọn đích theo businessKey/query thay vì UUID trong biến:
    chưa có field; đích chính hiện là UUID.
  - Đầu vào tính bằng biểu thức/mapping đổi tên: hiện chỉ nạp biến
    cùng tên; mapping là field bổ sung khi có nhu cầu thật.
  - Service identity/quyền riêng từng mô hình thay admin tenant:
    carry-over ở trên.
