# Browser verify DOC-06 form attachment depth — 2026-12-18

Chromium thật (puppeteer-core), backend 8080 + Vite 5173 local.
Screenshot PNG giữ local (snapshot push không nhận binary).

## attachment-check.mjs — 14/14 PASS, pageerror 0

1. Seed metadata form (required Đối tác) + document model + design form
   (file plain + gallery contentQuery scope user/definitionKeys).
2. Builder: chọn file field, bật Nhiều tệp + Loại tài liệu + Bắt buộc
   loại, chọn loại được phép theo tên, Min 2 / Max 3, đuôi `pdf, png`,
   Preview gallery (`01-builder.png`), Deploy thành công.
3. Runtime preview: submit thiếu file bị chặn ("ít nhất 2 tệp"),
   file `.exe` bị chặn ("không đúng loại (.pdf, .png)").
4. Upload PDF + PNG: modal từng file chọn content type + metadata form
   Đối tác (`03-metadata.png`), preview gallery + tag tên loại
   (`02-runtime-upload.png`).
5. Submit thành công, variable `docs` là mảng 2 reference kèm
   `definitionId`/`definitionKey`.
6. Gallery contentQuery hiện đúng 2 file + tên loại (`04-gallery.png`).
7. Mobile 390 overflow 0 (`05-mobile-390.png`).

## attachment-autoupload-check.mjs — 7/7 PASS, pageerror 0

Form `autoupload:false`: file staged hiện "Chờ gửi", chưa có trên
server (GET /api/forms/files), submit mới upload, variable gửi đúng,
file trên server `submitted=true`.

Ba bug thật bắt được qua browser và đã sửa: metadata form bị reset bởi
`initialData` object mới mỗi render; gallery không refresh sau upload
trong cùng form; submit retry upload lại file pending đã upload
(thêm cache + guard double-submit). Input file native lộ do CSS global
ghi đè `hidden` cũng đã sửa.

Stack đã tắt sau verify, port 8080/5173 sạch. Không redeploy AWS,
không dùng cookie.
