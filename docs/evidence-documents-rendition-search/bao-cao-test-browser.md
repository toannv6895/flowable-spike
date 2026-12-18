# Browser verify DOC-08 rendition + DOC-10 search — 2026-12-18

Chromium thật (puppeteer-core), backend 8080 + Vite 5173 local,
identity header `X-Tenant: default` / `X-User: olivia`.
Screenshot PNG giữ local (snapshot push không nhận binary).

## rendition-search-check.mjs — 23/23 PASS, pageerror 0, exit 0

Seed qua API trong page, tên duy nhất theo stamp (`rend<stamp>-…`):

- Document model `Rend Type <stamp>`; PNG + PDF thật upload qua
  Documents API vào Personal (201); docx thật (zip stored tối thiểu,
  POI đọc được), txt, csv upload qua form upload `/api/forms/files`
  (200, không scope → Personal) vì Documents allowlist chỉ
  pdf/png/jpg/jpeg. Zip thử upload bị allowlist chặn 400.
- Gắn content type cho docx (PUT definitionId, id lấy từ listing):
  listing hiện `definitionName`. Rendition fields: png/pdf/docx/txt
  có `thumbnailUrl`, docx/txt có `previewUrl` dạng `.../pdf`, csv
  cả hai null.

Checks:

1. Work > Documents > Personal: thumbnail png/pdf/docx/txt load thật
   (`img.doc-thumb` naturalWidth 64/300/226/226), csv icon fallback
   (`01-list-thumbnails.png`; list còn file seed của 2 lần chạy
   trước vì backend H2 in-memory cùng phiên).
2. Drawer docx embed PDF rendition (iframe blob, thấy text
   "HOP DONG RENDITION DOCX", `02-drawer-docx.png`), drawer txt
   embed PDF rendition, drawer csv "No preview" + icon + Download.
3. Search theo prefix tên: đúng 5 + "5 results"; filter Content type
   còn đúng docx "1 results" + badge Personal/content type
   (`03-search-filters.png`); xoá filter về cây Personal (ô search
   trống, không còn results); search lại + filter File type PDF còn
   đúng 1.
4. Design Ctrl+K gõ tên file docx: kết quả badge `Document` + hint
   Personal/ngày (`04-ctrlk-document.png`), chọn mở Work > Documents
   drawer docx với PDF rendition.
5. Mobile 390: search 5 results, mở drawer docx, overflow 0
   (`05-mobile-390.png`).

## Bug thật bắt qua browser và đã sửa

Ctrl+K chọn Document chuyển sang Work > Documents nhưng drawer
không mở khi `DocumentsPanel` mount mới: effect reset theo
`identity` (`setDetail(null)`) chạy sau effect `openItem`
(`setDetail(openItem)`) trong cùng lần mount nên xoá drawer vừa mở.
Sửa tối thiểu trong `frontend/src/components/documents/DocumentsPanel.tsx`:
đảo thứ tự hai effect (reset identity trước, openItem sau) + comment.
Chạy lại harness 23/23 PASS; vitest liên quan
`src/components/documents/logic.test.ts` 23/23 PASS.

Stack đã tắt sau verify, port 8080/5173 sạch. Không push, không
cookie, không redeploy AWS.
