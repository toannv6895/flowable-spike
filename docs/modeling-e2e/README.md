# BPMN/CMMN/DMN E2E sample test — 2026-12-16

Bộ model mẫu giàu element sinh từ chính code editor (graph JSON ->
`bpmnGraphToXml`/`cmmnGraphToXml`/`dmnModelToXml`), deploy qua API và
chạy thật trên Flowable OSS. Chạy lại:

```bash
# backend (async executor bật để boundary timer fire; mặc định tắt)
java -jar target/flowable-spike-0.1.0-SNAPSHOT.jar \
  --flowable.async-executor-activate=true
python3 docs/modeling-e2e/run_e2e.py
```

## Model mẫu

| File | Nội dung |
|---|---|
| `e2eLoanDecision.dmn.json/.xml` | DRD 2 decision (`riskAssessment` -> `e2eLoanDecision`), inputData salary/debtRatio, knowledgeSource creditPolicy, 5 requirement (information/authority), decisionService, DMNDI |
| `e2eLoanApproval.bpmn.json/.xml` | start -> script groovy -> DMN task -> exclusive gateway; approve: service task (Service Registry SCRIPT `e2eCalcService/vat` + mapping) -> user task form/SLA + boundary timer PT30S -> message catch `loanDisbursed` -> end; reject: user task -> end; escalated end; data object + text annotation association; data contract |
| `e2eLoanCase.cmmn.json/.xml` | stage Review: user event `approveLoan` --entry sentry--> human task form/SLA --complete--> decision task --complete--> milestone; timer PT4H; discretionary plan fragment `additionalChecks`/`requestDocuments`; user event `cancelReview` --exit sentry--> stage |

## Kết quả

- XML well-formed (BPMN 147 element, CMMN 114, DMN 118), round-trip
  import lại giữ đủ node/edge (BPMN 14 node/12 edge, CMMN 9 node/4
  sentry edge, DMN 2 decision/5 node DRD/5 requirement).
- API E2E **29/29 PASS**: save/validate (0 error; 1 warning DMN id
  decision phụ khác key) /deploy cả 3; DMN evaluate 2 nhánh
  APPROVE 0.08 / MANUAL_REVIEW 0.15; BPMN approve đi script+DMN+service
  tới manager task, form submit, chờ message, correlate
  `loanDisbursed` kết thúc process; reject tới notify task, complete
  qua API mới, kết thúc; boundary timer PT30S escalate kết thúc process
  (async executor bật khi chạy test); CMMN trigger user event kích hoạt
  human task, plan discretionary, form submit, decision task completed,
  milestone achieved.
- Browser Chromium thật mở cả 3 editor, 0 pageerror. Evidence
  `docs/evidence-design/103-e2e-bpmn-editor.png`,
  `104-e2e-cmmn-editor.png`, `105-e2e-dmn-editor.png` (PNG local).

## Lỗi phát hiện và đã sửa

1. **DMN có `<decisionService>` thì evaluate theo decision key fail**
   "No decision found for key": deployer Flowable đăng ký decision
   service thay vì từng decision. Fix `DmnDecisionServiceCompiler`
   strip decisionService ở bản deploy (XML lưu giữ chuẩn, orchestration
   ở editor như cũ).
2. **Script task groovy không chạy**: editor mặc định
   `scriptFormat=groovy` nhưng classpath không có engine. Thêm
   `groovy` + `groovy-jsr223` runtime (version Boot quản lý).
3. **Service task editor sinh XML không chạy được**: chỉ có
   `sr:reference`, thiếu `sr:service` + `sr:inputMapping/outputMapping`
   delegate đọc (`SERVICE_NOT_CONFIGURED`), và mapping JSON bị bọc
   `<sr:body>`. Editor BPMN/CMMN nay sinh đủ, props
   `mappingIn/mappingOut` ("amount=amount; total=totalWithVat"),
   import parse ngược.
4. **User/human task thiếu form/SLA runtime**: BPMN thiếu
   `flowable:formKey`, cả hai thiếu `form:reference`/`sla:reference`.
   Editor nay sinh đủ.
5. **CMMN decision/process task thiếu khai báo externalRef**: engine
   resolve qua `<decision>`/`<process>` ở definitions, thiếu thì
   "decisionKey is null" / "no externalRef defined". Editor nay sinh
   khai báo; processTask thêm `flowable:fallbackToDefaultTenant`.
6. **CMMN decision task không resolve decision default tenant**: case
   deploy tenant tường minh `default`, DMN deploy tenant trống, không
   fallback. DMN deploy nay deploy thêm bản tenant `default` khi là
   default tenant.
7. **Không có API correlate message / complete task không form**: thêm
   `POST /api/modeling/processes/{id}/message` (409 khi không execution
   nào chờ) và `POST /api/modeling/tasks/{taskId}/complete`
   (BPMN+CMMN, tenant isolation 404).
8. **Lock editor 500 khi StrictMode double-acquire**: transaction
   commit ngoài `synchronized` nên insert race unique index. Acquire
   nay retry trong transaction mới khi `DataIntegrityViolation`.

Regression test: `ModelingE2eRuntimeTest` (DMN decisionService,
groovy+message+complete), vitest bpmn/cmmn xml runtime extension.

## Partial còn lại

- DI warning khi deploy: DMN shape inputData/knowledgeSource và CMMN
  shape theo definition id bị engine báo "Invalid reference in diagram
  interchange", diagram image không lưu trong repository (không ảnh
  hưởng runtime; editor vẫn đọc DI của mình).
- Boundary timer chỉ fire khi async executor bật; cấu hình mặc định
  vẫn tắt (SLA poller riêng) — bật executor là quyết định platform
  chưa chốt.
- DMN validate warning `MODELING_XML_ID_MISMATCH` cho decision phụ
  trong DRD nhiều decision (validator so mọi decision id với key).
