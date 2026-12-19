# Evidence model types đợt 3 — browser Chromium thật (2026-12-19)

Script: `model-types-3-check.mjs` (backend 8080 + frontend preview
5173, identity olivia/default). Kết quả: **ALL PASS, pageerror 0,
mobile 390 overflow 0**. Stack đã tắt sau test.

| Ảnh | Chứng minh |
|---|---|
| `00-home.png` | App Loan Application chứa seed đợt 3 (Default User / Loan Business API / Loan Decision Test) trong Design |
| `01-user-editor.png` | User editor đủ field docs (state/type/groups/features/forms/permissions/handlers/initial values/REST/filters) + Resolve thật hiện `active · default · Được phép` + groups đã gộp |
| `02-business-api-editor.png` | BusinessApi editor 2 endpoint (POST /loans startInstance, GET /loans/search search) với input/output parameters + Gọi thử tạo case thật, badge `startInstance · An` |
| `03-test-editor.png` | Test editor target DMN loanDecision, 2 test + assertion + Chạy test Đạt 2, expected/actual APPROVE + MANUAL_REVIEW |
| `04-mobile-390.png` | Mobile 390px không tràn ngang (overflow 0) |

Check script PASS: design seed 3 type (24 type), app list seeds,
open 3 editor, user fields + resolve, businessApi endpoints +
invoke, test assertions + run passed, Ctrl+K finds businessApi,
mobile overflow, pageerror 0.
