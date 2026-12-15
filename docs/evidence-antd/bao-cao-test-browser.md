# Evidence test browser spike antd (15/12/2026)

Chromium headless (puppeteer-core) + backend thật port 18081 + frontend
production build preview 5175. Screenshot 01-09 cùng thư mục (PNG local,
snapshot GitHub không hỗ trợ binary). Kết quả máy đọc: results.json.

Bộ chính 13/13 PASS: form Loan từ backend, label Approver, không chữ
Trung, collateral hiện khi amount > 100000, Approve validate chặn,
Reject bỏ validation submit thật, select masterData, user picker
identity, subform formList thêm dòng, wizard StepsForm, ProTable data
thật, toggle EN, không pageerror (trừ favicon 404).

Bộ bổ sung 5/5 PASS: wizard chặn Next khi bước 1 thiếu required,
upload input render, upload file thật hiện tên file, Approve đầy đủ
submit backend với document metadata + confirmed=true.

Bug spike phát hiện và sửa trong lúc test: thiếu `name` binding làm
values rỗng; `renderFormItem` bị beta bỏ qua (phải `formItemRender`);
checkbox/upload set checked/fileList tường minh làm hỏng inject.

## Migration antd đầy đủ (15/12/2026)

Browser Chromium thật + backend thật sau khi thay amis hoàn toàn:
bộ chính 11 PASS / 0 FAIL (screenshot 10–15: form Loan, filled, Reject,
page ProTable, builder, Work), bộ component giàu 12 PASS / 0 FAIL
(screenshot 16–17: taskList/query/chart/gallery/tabs/accordion/wizard/
richText/masterDetail, wizard Next bị chặn). Không chữ Trung, không
pageerror. Chi tiết: `docs/antd-migration.md`.

## Đợt component parity 59 type (15/12/2026)
Browser Chromium headless + backend thật: Form spike render Loan PASS,
builder palette hiện đủ 14 type mới (person/dataObjectSelect/
serviceModelSelect/button/link/list/createInstanceButton/
userEventListenerButton/expressionButton/serviceButton/dataObjectTable/
serviceModelTable/attachmentList/imageGallery), 0 pageerror.
Screenshot 18-parity-components.png, 19-builder-palette-59.png (local).
API live PASS: deploy parityDemo, submit semantics, create-instance.

## Redesign form editor UX (15/12/2026)

Chromium headless (puppeteer-core) + backend thật 8080 + frontend
production preview 5173: **15 PASS / 0 FAIL**, 0 pageerror.
Screenshot 20–24 cùng thư mục (PNG local): palette 6 nhóm + tìm kiếm,
toolbar nổi + breadcrumb, sửa label inline, preview Mobile 390,
trạng thái rỗng. Kiểm chứng thêm: Ctrl+Z undo/Ctrl+Y redo thêm component,
kéo-thả palette vào canvas, panel thuộc tính 4 tab, preview locale EN.

## Lưới nét đứt canh cột/hàng (15/12/2026)

Chromium headless + backend 8080 + frontend dev 5173: **8 PASS / 0 FAIL**,
0 pageerror. Lưới mặc định bật (12 cột, nhãn 1–12, border dashed,
pointer-events none), component chọn hiện badge span + tay nắm hai cạnh,
kéo resize cạnh phải thật 12→10 cột với dải cột highlight + nhãn
"cột 1–10 · span 10/12", thả ra hết highlight và bề rộng đổi đúng ~2 cột,
toggle tắt lưới, preview không có lưới, page builder có lưới + toggle.
Screenshot 25–28 cùng thư mục (PNG local): lưới nét đứt, đang kéo resize
trên lưới, tắt lưới, page builder có lưới.

## 4 điểm UX editor từ ảnh mẫu (15/12/2026)

Chromium headless-shell + backend thật 8080 + frontend production preview
5173: **12 PASS / 0 FAIL**, 0 pageerror. Top bar sticky (tên/key/version/
Đã lưu-Chưa lưu/undo-redo/thiết bị/locale/Validate/Deploy-Publish/Đóng),
canvas tờ giấy trên nền xám + lưới nét đứt, Form Settings
(key/name/outcomes/locale), tree panel (node/root, click đồng bộ canvas +
Field Settings, tìm kiếm lọc, toggle expand/collapse), giấy Mobile 390,
undo top bar, đóng editor về Chạy form.
Screenshot 29–33 cùng thư mục (PNG local): topbar+giấy, Form Settings,
tree panel, giấy mobile, top bar Chưa lưu.
