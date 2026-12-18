# Browser verify Documents — 2026-12-18

Chromium thật (puppeteer-core), backend 8080 + vite 5173, script
`documents-check.mjs`. Seed qua API trong page context: folder
"Hồ sơ vay" + `hop-dong.pdf` + `cccd.png` vào Personal (201 cả ba).

Kết quả 5/5 PASS, pageerror 0:

1. Seed folder/pdf/png 201.
2. Work > Documents hiện cây Personal/Work — `01-documents-top.png`.
3. Personal liệt kê folder + 2 file, breadcrumb Top/Personal, toolbar
   icon, Folders/Flat, sort — `02-documents-personal.png`.
4. Click file mở drawer: preview, Metadata (content type + key/value),
   Versions v1 + download — `03-documents-detail.png`.
5. Mobile 390: overflow 0 — `04-documents-mobile-390.png`.

Screenshot PNG giữ local trong thư mục này (snapshot push chỉ nhận
UTF-8, không đẩy binary).
