# Evidence — Hub phase 1 (frontend) 2026-12-18

Script: `hub-check.mjs` (seed qua API thật + Chromium thật, backend
jar local 8080 + Vite 5173, tắt stack sau test, port sạch).

Seed: 1 sample case + 1 sample process (`applicant=HubSeed`) + upload
`hub-evidence.png` vào Personal qua Documents API.

Kết quả: **tất cả PASS (35 check), pageerror 0** (lần chạy đầu content
seed `.txt` bị allowlist Documents chặn 400 — đổi sang PNG và chạy
lại PASS toàn bộ; screenshot là của lần chạy PASS).

- API: overview cases/processes/tasks = 1/1/2; user không có
  `access-hub` gọi `/api/hub/overview` = 403.
- UI Hub: sidebar Instances/Jobs/Deployments/Content/Indexes/
  Identity/Audit + badge count thật.
- Instances: case list; Process tab mở detail drawer (variables
  applicant=HubSeed, current activity, tasks, history).
- **Thao tác vận hành thật qua UI**: Suspend process (confirm modal)
  → UI + API đều `suspended`; Activate → API `running`.
- Jobs: panel dead-letter/executable/timer/suspended/history counts
  (seed mẫu không có job nên counts 0; retry/execute/reschedule thật
  đã verify ở `HubBackendTest` trên engine).
- Deployments: list thật, mở detail + XML resource hiện trong drawer.
- Content: tìm `hub-evidence`, detail versions/renditions.
- **Indexes rebuild thật qua UI**: confirm → last rebuild `completed`,
  indexed case/process/task thật.
- Identity: users/groups (olivia) read-only. Audit: row HUB
  `instance.suspend`/`index.rebuild` hiện thật.
- Mobile 390: không tràn ngang trang (overflow 0).
- Dọn seed qua Hub API: content delete, process terminate, case
  terminate đều 200.

Screenshot: `01-hub-instances.png`, `02-process-detail.png`,
`03-hub-jobs.png`, `04-deployment-xml.png`, `05-content-detail.png`,
`06-indexes-rebuild.png`, `07-identity.png`, `08-audit.png`,
`09-mobile-390.png` (PNG giữ local, snapshot push không nhận binary
như các batch trước).
