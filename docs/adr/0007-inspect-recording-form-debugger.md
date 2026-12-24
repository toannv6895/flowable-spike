# ADR-0007: Inspect recording, skip/mock, form debugger — ranh giới cạnh

Ngày: 2026-12-24. Người quyết: dev lát ih-inspect đội Inspect/Hub
parity, theo hợp đồng architect đóng băng 2026-12-24
(`architect-contract.md` §2) + giao gốc bổ sung form debugger.
Trạng thái: hiệu lực.

## Bối cảnh

Demo Inspect 403 [observed]; tính năng theo docs Enterprise
[docs], chi tiết hợp đồng [own-decision]. Hợp đồng cấm module
mới và cạnh surface→surface mới (allowlist §3 giữ nguyên);
`inspect->design`, `inspect->testmodel` đã có. Ba điểm chạm
ranh giới cần ghi quyết định:

1. Record test từ thao tác Work thật cần cạnh `work<->inspect`.
2. Form debugger validate theo form schema cần `inspect` thành
   consumer của `form.api.FormDefinitions` (PORT_CONSUMERS hiện
   chỉ work/design/testmodel).
3. Materialise recording thành test model cần cửa ghi ở
   `testmodel.api` (hiện chỉ list/run).

## Quyết định

1. **Không mở cạnh mới.** Recording capture verb ghi của Inspect
   (variables/trigger/step/skip) cộng verb hành động riêng
   `POST /recordings/{id}/actions` thực hiện completeTask /
   manualActivation trên engine thật rồi ghi step, replay được
   qua test model. Capture trực tiếp thao tác trong Work UI là
   **partial tường minh**, mở lại cần ADR đổi luật + cạnh mới.
   Audit/history của Work không chứa payload biến đủ tin cậy để
   harvest (biến nhạy cảm đã mask), nên không lách bằng đường đó.
2. **Form debugger không thêm consumer form.** Dry-run diff
   payload + evaluate biểu thức trong scope đã merge (tập an
   toàn hiện hữu, biến nhạy cảm ngoài scope), `apply=true` ghi
   biến qua write-gate + audit + recording. Response ghi
   `validationAvailable:false`: validate schema form là partial,
   không fake. Mở lại = ADR thêm consumer PORT_CONSUMERS.
3. **Mở rộng `testmodel.api.TestModels.save`** (consumer vẫn chỉ
   inspect/testmodel như allowlist hiện hữu): key trùng +
   overwrite=false là 409, overwrite=true tạo version mới,
   validate như authoring Design. Action replay mới
   `manualActivation|skipActivity|trigger|deleteVariable` vào
   `TEST_ACTION_TYPES`; runtime testmodel tự move execution khi
   replay skip (testmodel->inspect không phải cạnh cho phép),
   cùng guard một outgoing flow vô điều kiện như Inspect.
4. **Breakpoint before/after + fast-forward** chỉ tại async/wait
   [own-decision giữ giới hạn OSS]: after hit khi activity vừa
   hoàn thành trên verb dời execution; fast-forward trần 50 job,
   không bao giờ bắn timer, process đang pause được re-pause.
   `executed` đếm job chính verb execute; async executor luôn
   bật có thể chạy job trước, số đếm không tuyên bố tổng job đã
   chạy trong cửa sổ.
5. **Skip/mock** BPMN service task đang current, đúng một
   outgoing flow vô điều kiện, reason bắt buộc; còn lại 422,
   execution không di chuyển, mock variable rollback khi engine
   từ chối. Không cơ chế chặn synchronous execution.
6. **Biến nhạy cảm trong recording**: giá trị actor tự nhập được
   lưu để replay [hợp đồng §2.1], mask ở mọi bề mặt đọc + audit;
   biến hệ thống `_` không harvest. Hệ quả ghi thẳng: test model
   materialise/export có thể chứa giá trị đó như test model
   authoring hiện hữu; khuyến nghị `secret://` cho credential
   thật, guard credential của Design vẫn chặn field tên
   credential ở dạng map khi finish/import.

## Hệ quả kiến trúc

Không module/cạnh/cặp hai chiều mới (generate-poms: internalEdges
191 giữ nguyên). Baseline đo lại chính xác: crossModuleImports
1009->1018, kernelImports 118->119, inspect->audit 5->9,
inspect->design 1->2, inspect->testmodel 1->2, inspect->web 3->5,
testmodel->design 12->13. Dependency ngoài mới chỉ khai trực
tiếp theo import thật: inspect thêm flowable-task-service-api +
hibernate-core (JSON steps), testmodel thêm flowable-bpmn-model /
cmmn-api / job-service-api. Migration V50 (recording + breakpoint
position; integrator renumber từ V47 của lát vì main đã có
V47 comment/V48 oauth/V49 governance), lát Hub là V51.
