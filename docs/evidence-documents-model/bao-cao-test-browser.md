# Browser verify DOC-04/05 + case document config — 2026-12-18

Chromium thật (puppeteer-core), backend 8080 + Vite 5173 local.
Screenshot PNG giữ local (snapshot push không nhận binary).

## documents-model-check.mjs — 8/8 PASS, pageerror 0

1. Seed metadata form (required Đối tác) + design document model + PDF.
2. Design Ctrl+K mở document model editor, gắn Create form + Edit form,
   Save → v1 (`01-document-model-editor.png`).
3. Work > Documents > Personal > file: chọn content type, metadata form
   render Đối tác/Giá trị (`02-metadata-form.png`).
4. Save khi thiếu required bị chặn; nhập ACME Corp/5000, Save, đóng/mở
   lại thấy đúng metadata + type (`03-metadata-saved.png`).
5. Mobile 390 overflow 0 (`04-metadata-mobile-390.png`).

## document-scope-config-check.mjs — 5/5 PASS, pageerror 0

Design > Loan Case (CMMN) > Diagram > panel Case: toggle
Documents on root only + Document folder path "Hồ sơ/Gốc" nhập được
(`05-case-document-config.png`), mobile 390 overflow 0.

Hai bug thật bắt được qua browser và đã sửa: editor load-effect chạy lại
theo inline onDirtyChange làm mất lựa chọn form; drawer mở lại cùng file
không reload metadata schema.
