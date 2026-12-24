# ADR-0010: DMN engine-native nạp sr:recordField ở tầng rule executor

Ngày: 2026-12-24. Người quyết: chủ dự án (chỉ đạo lát C core
generic còn lại). Trạng thái: hiệu lực, khép carry-over DMN
native của ADR-0009. Hết hạn/xét lại: 2027-06-24 cùng ADR-0009.

## Bối cảnh

ADR-0009 nạp binding `sr:recordField` (loại bản ghi + biến mã
+ trường) ở đường DmnEvaluation, còn DMN chạy engine-native qua
BPMN businessRuleTask/serviceTask type=dmn và CMMN decisionTask
thì bỏ qua binding: task lặng lẽ dùng biến caller tự cấp thay
giá trị thật của bản ghi. ADR-0009 dự kiến compiler rewrite
sang delegate evaluate.

Rewrite delegate bị loại ở lát này vì đổi ngữ nghĩa native trên
mọi decision task, kể cả bảng không có binding: resultVariable,
decisionTableThrowErrorOnNoHits, sameDeployment/fallback tenant,
khóa quyết định dạng biểu thức, output nhiều dòng, audit/history
của activity, và DMN chỉ có trong deployment (không có trong
kho định nghĩa) sẽ gãy vì delegate evaluate đòi định nghĩa đã
lưu. Element giữ nguyên nhưng implementation đổi là thay đổi
hành vi rộng hơn nhu cầu.

## Quyết định

- Bọc `RuleEngineExecutor` của DMN engine
  (`RecordFieldRuleEngine` ở dmn.api, impl
  `RecordFieldRuleEngineExecutor` ở dmn.application, app
  assembly gắn qua BeanPostProcessor trên configuration bean;
  autoconfigure DMN của Flowable không thu thập
  EngineConfigurationConfigurer cho DmnEngineConfiguration,
  kiểm chứng thực nghiệm 2026-12-24). Trước mỗi
  lần chạy bảng, input mang `sr:recordField` được nạp qua
  RecordFieldPort hiện có theo tenant của execution/case trong
  ExecuteDecisionContext, thắng biến caller cùng tên, ép kiểu
  theo typeRef của input như đường DmnEvaluation (decimal bản
  ghi lưu dạng chuỗi). Extension sr được converter DMN giữ
  nguyên trong model input clause (kiểm chứng thực nghiệm
  2026-12-24), nên không cần compiler rewrite.
- Phủ mọi đường native qua executor: businessRuleTask,
  serviceTask type=dmn, CMMN decisionTask, decision service và
  quyết định phụ thuộc (required decision). Đường
  DmnEvaluation giữ binder của nó (kiểm đầu vào trước engine);
  executor nạp lại cùng giá trị, idempotent.
- Tenant fail-closed, không oracle: tenant đọc bản ghi là
  tenant của execution/case (trống = tenant mặc định), kể cả
  khi bảng fallback về tenant mặc định. Binding thiếu một
  phần, biến mã thiếu/không phải UUID, bản ghi không tồn
  tại/tenant khác/đã xóa (cùng RECORD_NOT_FOUND từ port),
  trường không khai, giá trị trường thiếu/rỗng/sai kiểu, hơn
  một binding trên một input, port vắng mặt đều chặn chạy bảng
  422 cùng dạng lỗi đường DmnEvaluation; thông điệp không mang
  mã bản ghi hay tenant.
- Không cạnh module mới: dmn vẫn chỉ phụ thuộc engineshared
  trong core; app assembly nối cửa dmn.api. Baseline ratchet
  tăng đúng số đo (api dmn thêm một lớp hợp đồng, cạnh
  dmn->engineshared thêm tham chiếu của executor).

## Hệ quả

- Ngữ nghĩa native giữ nguyên cho bảng không binding và cho
  phần ngoài binding của bảng có binding.
- Giá trị trường thiếu/rỗng/sai kiểu chặn cứng ở đường native
  thay vì trả rỗng kèm warning như DmnEvaluation: task trong
  quy trình không có bề mặt warning, để rule catch-all duyệt
  trên dữ liệu không có thật là fail-open.
- Validator XML của DMN chưa chặn binding thiếu field lúc
  deploy (chỉ content editor chặn); runtime chặn fail-closed
  cả hai đường — carry-over cũ của ADR-0009, không mở ở lát này.
- Executor tùy biến khác đặt sau configurer này sẽ thay mất
  lớp nạp binding; thêm executor mới phải bọc lớp này, ghi ở
  đây để lần sửa engine config sau không lặng lẽ gỡ binding.
