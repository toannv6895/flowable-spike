# AI Skills — Verify Flowable (Orchestrate Studio)

Bộ 13 custom verify skills dùng lại mỗi lần verify UI/API/runtime của dự án
reimplement Flowable Enterprise trên Community edition. Mỗi skill là checklist
browser thật + screenshot evidence, XML/API round-trip, deploy/start/evaluate
thật, báo cáo PASS/FAIL/BLOCKED tách riêng, partial không fake, stack dừng
và port sạch sau khi test.

## Cách dùng

Copy các thư mục `verify_*` vào `~/workspace/custom-skills/` để Muse index
qua skill search. `verify_flowable` là orchestrator: chọn skill con theo phạm
vi thay đổi và gộp evidence thành một báo cáo.

## Danh sách skill

| Skill | Phạm vi |
|---|---|
| [verify_flowable](verify_flowable/SKILL.md) — Verify Flowable | Route a Flowable Enterprise parity verification to the right module verify skills and combine their evidence into one honest report, for any verify, test, check or regression request on the Orchestrate Studio reimplementation. |
| [verify_app_package](verify_app_package/SKILL.md) — Verify App Package | Verify app package deploy, rollback and atomic compensation across all model types, for any packaging, publish or deployment change. |
| [verify_bpmn](verify_bpmn/SKILL.md) — Verify BPMN | Verify the BPMN editor and runtime with palette, canvas, XML round trip, deploy and start evidence, for any BPMN element, toolbar, simulation, diff or process execution change. |
| [verify_channel](verify_channel/SKILL.md) — Verify Channel | Verify inbound and outbound channels across internal, REST webhook and broker transports with security and blocked state evidence, for any channel editor or transport change. |
| [verify_cmmn](verify_cmmn/SKILL.md) — Verify CMMN | Verify the CMMN editor, case runtime and Work case view with sentry, discretionary planning, XML round trip, deploy and start evidence, for any CMMN element or case behavior change. |
| [verify_data_object](verify_data_object/SKILL.md) — Verify Data Object | Verify data dictionary, data object and master data definitions, instances and runtime binding, for any data module change. |
| [verify_design_shell](verify_design_shell/SKILL.md) — Verify Design Shell | Verify the Design shell navigation, model registry, tabs, quick search and editor embedding, for any shell, registry or cross editor UI change. |
| [verify_dmn](verify_dmn/SKILL.md) — Verify DMN | Verify the DMN decision table, DRD and decision service with XML round trip, deploy and evaluate evidence in both result directions, for any DMN editor or decision change. |
| [verify_event](verify_event/SKILL.md) — Verify Event | Verify event definitions, payload mapping and event driven start, boundary and listener behavior, for any Event Registry event model or mapping change. |
| [verify_form_page](verify_form_page/SKILL.md) — Verify Form and Page | Verify the form builder, page builder and runtime renderer with palette, canvas, outcome and datasource evidence, for any form component, page block or submission change. |
| [verify_service_registry](verify_service_registry/SKILL.md) — Verify Service Registry | Verify service definitions, operation execution, mapping and auth with HTTP boundary and blocked network evidence, for any Service Registry change. |
| [verify_sla](verify_sla/SKILL.md) — Verify SLA | Verify SLA calendars, runtime due dates, escalation, suspend and resume with business time evidence, for any SLA definition, calendar or runtime change. |
| [verify_work](verify_work/SKILL.md) — Verify Work | Verify the Work inbox, task and case runtime UI with claim, form, SLA and quick menu evidence, for any Work surface or runtime action change. |

Mỗi thư mục gồm `SKILL.md` (checklist) và `skill.yaml` (metadata name/description).
