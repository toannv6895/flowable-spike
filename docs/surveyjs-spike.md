# Spike SurveyJS thay amis renderer (branch spike-surveyjs)

Ngày: 15/12/2026. Bản copy riêng `flowable-spike-surveyjs`, backend port 18081,
frontend preview 5176 (không đụng stack song song 8080/5173-5175).
SurveyJS `survey-core` + `survey-react-ui` **3.3.1, MIT** (xác nhận từ npm metadata).
Peer React của survey-react-ui: `^16.5 || ^17 || ^18.1 || ^19` — **React 19 được hỗ trợ
chính thức**; spike giữ React 18.3 vì amis còn song song trong cùng app
(cài phải `--legacy-peer-deps` do mobx-react-lite 2.2.2 của amis xung đột peer).

## Đã làm

- Adapter `frontend/src/surveyspike/adapter.ts` (**169 LOC**) + panel 135 LOC + test 29 LOC.
  Schema riêng -> SurveyJS: text/number/date/password/textarea/richText(comment),
  select/userPicker/groupOfPeople (dropdown), multiSelect (tagbox), radio,
  checkboxGroup, checkbox (boolean renderAs checkbox), switch, slider (rating slider),
  file, signature (signaturepad), heading/label/divider/alert/image (html/image),
  subform repeat -> paneldynamic, panel/modal/accordion/tabs/masterDetail -> panel phẳng,
  wizard steps -> pages + `checkErrorsMode: onNextPage`.
  Condition tree -> DSL `visibleIf/requiredIf/enableIf` (`{amount} > 100000`,
  `empty/notempty`, `anyof`, and/or/not). Span/offset -> width % + startWithNewLine
  (+ spacer html cho offset). Chưa map: badge/progress/chart/actionButton/
  validationPanel/taskList/processList/caseList/queryTable/documentGallery/
  pdfViewer/iframe/textList/blankSpace (trả null, bỏ qua lặng lẽ — cần cảnh báo khi chuyển thật).
  Chuỗi điều kiện trần/flw.* chưa dịch (throw rõ ràng).
- Datasource: masterData + identity users/groups **prefetch** qua API backend có
  identity header rồi inject choices (choicesByUrl không gắn được header nên không dùng).
- Outcome: Approve = nút Complete của SurveyJS (validate đầy đủ) -> onCompleting
  chặn, gọi `POST /api/forms/loanApplication/submit` thật; Reject = nút ngoài,
  đọc model.data, submit bỏ validation.
- i18n: label vi/en từ schema + `survey-core/i18n/vietnamese` cho UI SurveyJS,
  toggle VI/EN. Chữ UI tiếng Việt có sẵn ("Chọn...", "Thêm dòng", "Vui lòng trả lời").
- Page datatable: **SurveyJS không có CRUD datatable**. Phương án: giữ amis CRUD
  riêng cho page (kéo theo cả amis + MobX 4, mất lợi ích bỏ amis) hoặc bảng tự xây
  tối thiểu (sort/filter/pagination/export tự viết). Spike không render page.

## Số đo thật

| Chỉ số | SurveyJS spike | amis hiện tại |
|---|---|---|
| Chunk JS lazy (gzip) | **536 KB** (2,28 MB) | ~732-744 KB (2,58-2,61 MB) |
| CSS chunk (gzip) | **55 KB** (561 KB) | ~207 KB (1,00 MB) |
| Tổng JS+CSS gzip | **~591 KB** | ~950 KB |
| Build vite | 38-41s (build đầy đủ tsc+vite lần đầu 98s) | ~30-37s |
| LOC adapter + panel | 169 + 135 | adapter amis lớn hơn nhiều (44 type) |

Lưu ý: chunk SurveyJS chứa cả survey-core đầy đủ; research ước 409 KB gzip,
đo thật 536 KB JS. Vẫn nhẹ hơn amis ~38% tổng gzip, nhưng không nhẹ như kỳ vọng.
Nếu bỏ amis hẳn, dist còn giảm thêm chunk amis/monaco/exceljs.

## Test browser thật (Chromium headless, backend + frontend production build)

Evidence: `docs/evidence-surveyjs/` 01-12 PNG (local, snapshot không push binary),
results.json/results2.json.

| Tiêu chí | Kết quả |
|---|---|
| Render form Loan từ backend, layout span 6 hai cột | PASS |
| Condition collateral hiện + required khi amount > 100000 | PASS |
| Datasource masterData dropdown (Sản xuất/Bán lẻ/Dịch vụ) | PASS |
| User picker identity (Olivia/Reviewer/groups) | PASS |
| Subform repeat paneldynamic thêm dòng | PASS |
| Approve submit API thật (submissionId, variables đúng kiểu) | PASS |
| Reject bỏ validation submit | PASS |
| i18n VI/EN toggle | PASS |
| Wizard validate từng bước (chặn Next khi thiếu required) | PASS |
| Wizard sang bước 2 + signature pad vẽ | PASS (1 lần; lần chạy sau flaky automation) |
| Upload file qua onUploadFiles | **FAIL** — chọn file không phát request upload, chưa rõ automation hay handler; cần kiểm chứng tay |
| Page datatable | **Không có** (xem trên) |

Vitest adapter 2/2, tsc sạch. Phát hiện khi test: checkbox map boolean mặc định
không có giá trị -> required chặn; sửa renderAs checkbox. `vite.config.js` cũ
trong repo thắng `vite.config.ts` (proxy 8080) — bẫy cấu hình có sẵn, đã sửa trong bản copy.

## Điểm vướng / rủi ro chuyển đổi

1. **Page/datatable là khoảng trống lớn nhất**: thay amis = tự xây bảng hoặc giữ amis.
2. Layout span/offset chỉ gần đúng (width % + startWithNewLine); offset phải chèn
   spacer; hàng có component ẩn có thể lệch so với grid amis.
3. Datasource phải prefetch/inject choices thay choicesByUrl vì identity header;
   datasource phụ thuộc giá trị field khác (cascading) chưa kiểm chứng.
4. 15/44 component type chưa map (list/query/chart/gallery...), richText chỉ là
   comment thuần (mất định dạng), modal/accordion/tabs bị phẳng hoá.
5. Upload chưa chứng minh được; signature lưu data URL (backend variable phình).
6. Theme SurveyJS sáng, lệch theme tối của app; cần theme riêng (có theme API).
7. Creator builder trả phí không cần vì builder tự xây vẫn dùng.

## Khuyến nghị: GO có điều kiện cho task form, NO-GO thay toàn bộ amis ngay

SurveyJS thay renderer **task form** tốt: condition/repeat/wizard/signature/i18n
có sẵn, React 19, MIT, bundle nhẹ hơn, adapter chỉ 169 LOC cho phần lõi.
Nhưng chưa thay được Page/datatable và 15 component parity mới.

Công chuyển đổi ước lượng lại từ số đo: adapter đầy đủ 44 type + custom
(richText, list, queryTable, gallery) + theme + upload kiểm chứng + test lại
browser: **2-4 tuần-người cho form**, cộng **2-3 tuần** tự xây datatable page
nếu bỏ amis hẳn. Giữ amis cho page thì nhanh hơn nhưng không gỡ được pin
React 18/MobX 4 — lợi ích chính của việc đổi.
