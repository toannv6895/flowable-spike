# UI fix 2026-12-17 — browser evidence

Chromium thật, backend 8080 + frontend preview 5173, pageerror 0.
Script: ui-fix-check.mjs — 22/22 PASS.

- 00-design-dropdown.png: dropdown Design (Models/Organization/
  Identity/Logs/Import OpenAPI), không còn thanh tab.
- 01-toolbar-compact.png: toolbar chọn component chỉ nhân bản/xoá,
  nằm trên item, không che field.
- 02-bpmn-assignment.png: Assignment nhãn tiếng Việt, panel không tràn.
- 03-preview-image-fullwidth.png: eye preview một layout, ảnh span 12
  đủ chiều ngang (1300/1316px cột).
- 04-sla-eye-preview.png: slaDefinitionsPage preview bảng, hết lỗi đỏ.
- 05-create-workspace-app.png: tạo workspace + application thật.
- 06-add-model-panel.png: +Model đầu panel, panel scroll riêng.

Vitest 312/312, build OK, backend FormWorkPageTest 10/10.
