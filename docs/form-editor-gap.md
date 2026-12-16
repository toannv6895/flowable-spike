# Form editor — so sánh với Flowable Design (gap)

Ngày: 15/12/2026. Nguồn: tài liệu công khai
https://documentation.flowable.com/latest/reactmodel/user/design/form-editor
(menu bar, palette, canvas 12 slot, attribute bar, common attributes,
outcomes) + 2 ảnh mẫu Olivia gửi (Design form editor: breadcrumb
Workspaces/app, Overview/Models/Editing, tab model, toolbar icon nổi,
palette nhóm dọc, canvas giấy, panel phải Form-General + Model hierarchy,
quick search Ctrl+K; popup Outcomes: tooltip ? từng field, hộp info,
outcome list + label/value/visible/enabled/optional form/navigation/
style/primary/ignore payload/validation). Clean-room: học bố cục/luồng,
không copy asset/text.

## Đã có tương đương
- Palette nhóm + tìm kiếm không dấu, canvas giấy lưới 12 cột nét đứt,
  kéo-thả/resize span-offset, panel phải Field Settings, gear Form
  Settings drawer, mắt preview, undo/redo, Validate/Deploy, status dot.
- Cây cấu trúc component (Palette | Cây) — gần Model hierarchy nhưng chỉ
  trong form, chưa phải hierarchy model/app.
- Outcome đầy đủ: value/label/primary/ignoreValidation/ignorePayload/
  visibleWhen/enabledWhen/optionalOutcomeFormKey/navigationUrl/styleClass.

## Thiếu — làm ngay đợt này (rẻ)
1. Tooltip `?` từng property chính panel phải + Form Settings.
2. Hộp info ngắn trong Form Settings và mục Outcomes giải thích outcome
   dùng để hoàn thành task/điều hướng gateway.
3. Property search: ô tìm trong panel phải lọc field theo tên.
4. Outcome label về 1 text (nhất quán quyết định bỏ VI/EN builder).

## Thiếu — backlog ưu tiên (chưa làm, không fake)
| Ưu tiên | Hạng mục | Ghi chú |
|---|---|---|
| ~~P1~~ xong 15/12 tối | Tab model mở nhiều | Editor giữ mounted ẩn, chấm dirty, đóng tab cảnh báo unsaved |
| ~~P1~~ xong | Breadcrumb + Overview/Models/Editing | Click điều hướng, Overview đếm model theo type |
| ~~P1~~ xong | Quick search Ctrl+K | Model mở tab, component thêm vào form, property lọc/mở settings; phím mũi tên + Enter |
| ~~P1~~ xong | Outcome editor đầy đủ | visibleWhen/enabledWhen, optional form, navigation, style, ignore payload/validation, primary; runtime + validator + server từ chối outcome không khả dụng |
| P2 | Model hierarchy panel phải | Cây workspace/app/model/component, where-used |
| P2 | Menu bar đầy đủ | Save all, export, lock/unlock, revision editor, data model viewer, variable view, debug console |
| P2 | Toolbar icon nổi trên canvas | Hiện toolbar ở topbar + floating toolbar khi chọn component; chưa có dock nổi giữa canvas |
| P3 | Field alignment theo slot | Căn label/widget theo nhóm slot như docs |
| P3 | Dịch form theo ngôn ngữ | Chờ UI Dictionary (kế hoạch ở ui-ux-notes.md) |

## Khác biệt có chủ đích
- Form Settings là drawer qua gear thay vì click khoảng trống canvas:
  discoverability tốt hơn, panel phải chỉ Field Settings.
- Label 1 text tạm thời thay VI/EN; đa ngôn ngữ quay lại cùng UI Dictionary.

## Page editor (docs Flowable page-editor)
- Page editor gần như giống hệt Form editor; khác: component page phổ
  biến nằm đầu palette, tạo page qua dialog name/key/description rồi vào
  thẳng edit view, Page Details có name/description/version/creator/
  modified + History chọn version cũ, menu bar icon như form.
- Hiện tại: page builder đã cùng pattern topbar/palette block/canvas/
  drawer settings/mắt preview như form; tạo model chọn type ngay từ đầu
  (form/page phân biệt lúc Create, vào edit không chuyển type), sau tạo
  mở đúng editor. Thiếu: description/creator/history trong Page Details
  (properties panel mới có key/name/type/version/updated/workspace/app),
  save-all/export/lock/revision như menu bar — cùng backlog P2 ở trên.
- Nguyên tắc toolbar chốt: toàn icon + tooltip hover, text chỉ nút
  chính Deploy. Toggle Kéo-thả|JSON là mode sửa cùng model, giữ dạng
  icon segmented.
