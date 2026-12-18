# Browser verify DOC-09 — 2026-12-18

Script: `documents-generate-check.mjs` (backend 8080 + vite 5173).
Kết quả: 7/7 PASS, pageerror 0, mobile 390 overflow 0.

1. Seed: template-models có `acceptanceLetter`; BPMN process
   Generate Document (pdf) deploy + start 200.
2. Design Ctrl+K mở template editor, variation seed
   `acceptance-letter.docx` — `01-template-editor.png`.
3. Work > Documents > Work > Flat thấy `Acceptance APP-<stamp>.pdf`
   — `02-documents-generated.png`.
4. Drawer file sinh ra mở — `03-generated-detail.png`.
5. API folder-items flat thấy file; mobile 390 —
   `04-generated-mobile-390.png`.

PNG giữ local (snapshot push không mang binary).
