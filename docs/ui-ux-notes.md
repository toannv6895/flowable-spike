# UI/UX notes — giảm chữ, icon toolbar (15/12/2026)

Tham khảo bố cục/nguyên tắc (clean-room, không copy asset/text):

- Retool app builder: canvas preview là trung tâm, navbar chứa
  configure/preview/share, panel trái/phải theo tab, status bar gọn.
  https://docs.retool.com/4.86/build/apps/concepts/app-builder
- Retool classic IDE: canvas + left panel (components/tree) + inspector
  phải chia section Content/Interaction/Appearance, lưới 12 cột.
  https://docs.retool.com/classic-apps/concepts/ide
- Jotform/Typeform builder: palette nhóm theo mục đích, gear/settings
  theo field, ít chữ giải thích trên canvas, hành động chính nổi bật.
  https://github.com/exepad/exepad-app-builder/blob/HEAD/docs/latest/13-form-design-research.md
- Figma-like toolbar: icon button + tooltip + phím tắt trong tooltip,
  nhóm hành động bằng separator, trạng thái active rõ.

## Nguyên tắc áp dụng

1. Icon + tooltip + aria-label cho hành động phụ (undo/redo, thiết bị,
   lưới, xoá, nhân bản, đóng); nút chính giữ chữ ngắn (Deploy).
2. Đoạn giải thích dài chuyển vào tooltip icon `?` cạnh tiêu đề/field;
   trên màn hình chỉ giữ label ngắn, placeholder, trạng thái rỗng 1 câu.
3. Palette: icon + tên ngắn, bỏ mã type; tìm kiếm thay hướng dẫn.
4. Panel thuộc tính: tab/section ngắn, hint dạng tooltip.
5. Mật độ vừa: padding nhỏ hơn, model list 1 dòng/model, properties
   thu gọn dạng lưới nhỏ; khoảng trắng quanh canvas giữ nguyên.
6. Không ẩn hành động quan trọng: Deploy/Validate/Tạo mới luôn thấy;
   icon không rõ nghĩa (lưới, thiết bị) kèm tooltip vi/en.

## Review 6 điểm toolbar (15/12/2026, Olivia)

1. **Form Settings → icon gear + drawer: TỐT, áp dụng.** Settings cấp form
   ít dùng hơn Field Settings (mở mỗi lần click component); để tab ngang
   hàng khiến panel phải luôn chia đôi sự chú ý và tốn chiều dọc. Gear ở
   toolbar trên (chuẩn Jotform/Typeform/Figma) + drawer trượt phải giữ
   canvas nguyên trạng, đóng là quay lại field đang sửa. Rủi ro duy nhất:
   discoverability — giảm bằng tooltip "Form Settings" + click root trong
   cây cấu trúc cũng mở drawer. Panel phải từ nay chỉ Field Settings.
2. **VI/EN → dropdown combobox: TỐT, áp dụng.** Hai button cho lựa chọn
   loại trừ tốn chỗ và trùng ở nhiều header; combobox 1 control, mở rộng
   thêm ngôn ngữ sau này không tốn thêm chỗ. Áp dụng form/page/Work.
3. **Icon con mắt preview: TỐT, áp dụng.** Preview hiện nằm dưới builder
   khiến trang dài, phải cuộn và trùng button thiết bị/locale. Mắt toggle
   edit ↔ preview toàn canvas (chuẩn Retool/Figma), active rõ, bấm lại để
   quay về sửa; thiết bị/locale chỉ còn ở toolbar trên dùng cho cả hai.
4. **Button trùng lặp: GỘP.** Hàng header "Form + Chạy/Builder/Page +
   VI/EN" phía trên builder trùng tiêu đề/VI-EN/thiết bị trong toolbar
   form và hàng Preview phía dưới. Bỏ hàng header panel và hàng Preview;
   một toolbar duy nhất chứa mode, undo/redo, thiết bị, locale, mắt, gear,
   Validate, Deploy. Page builder trước đây chưa có topbar (Validate/Deploy
   ở đáy, settings rải trên đầu) — đưa về cùng pattern topbar + drawer.
5. **Status chấm tròn màu: TỐT, áp dụng.** "Đã lưu/Chưa deploy" dạng text
   dài; chấm tròn xanh (đã deploy, sạch) / vàng (có thay đổi chưa lưu) /
   đỏ (chưa deploy lần nào) quét mắt nhanh như VS Code/Figma. Màu không
   đứng một mình: tooltip + aria-label ghi rõ trạng thái và version.
6. **Header thẳng hàng: SỬA.** Brand, Design/Work, Models/Logs/OpenAPI và
   identity đang ở 3 hàng cao thấp khác nhau (label identity đẩy input
   lệch baseline). Gộp brand + Design/Work + identity vào một thanh cao
   cố định 52px, mọi control cao 36px căn giữa; identity bỏ label trên,
   dùng placeholder + aria-label. Hàng Models giữ riêng vì là điều hướng
   cấp hai trong Design, nhưng cùng chiều cao control 36px.

## Quyết định ngôn ngữ builder (15/12/2026, Olivia đổi hướng)

- Tạm bỏ chọn VI/EN trong form/page builder; component nhập **1 text duy
  nhất** cho label/placeholder/tooltip/mô tả, ghi vào cả `vi`/`en` để
  renderer và seed cũ không vỡ. Đọc label cũ ưu tiên `vi`.
- Điểm 2 ở review trên (VI/EN combobox) vì vậy **không áp dụng cho
  builder** đợt này; Work vẫn giữ combobox. Các điểm còn lại giữ nguyên:
  gear settings drawer, mắt preview, gộp button trùng, chấm màu status,
  header thẳng hàng.
- **Kế hoạch UI Dictionary (chưa triển khai):** bộ từ điển i18n riêng,
  tách khỏi Data Dictionary nghiệp vụ (object/enum). Entry `id + vi + en`
  versioned theo tenant, CRUD/import, seed từ label Loan. Schema
  label/placeholder/help tham chiếu `{dict: id}` kèm fallback inline;
  builder select search suggestion hiển thị `id | việt | eng`
  (vd gõ `hel` → `hello | Xin chào | Hello`), tạo entry nhanh từ builder;
  panel quản lý trong Design; renderer resolve theo locale, thiếu entry
  fallback inline rồi id. Khi làm mới quay lại đa ngôn ngữ trong builder.

## Bố cục sáng phẳng kiểu Design tool (16/12/2026, clean-room)

Đối chiếu ảnh mẫu Olivia gửi với UI cũ: cũ theme tối, card bo tròn,
tab pill gradient, nhiều hàng header; mẫu sáng trung tính, header trắng
một hàng, breadcrumb + Overview/Models/Editing dạng text gạch chân,
tab model phẳng, toolbar icon nổi, palette trắng, canvas xám nhạt +
giấy trắng viền nhấn, panel phải phẳng label/value, hierarchy dưới.

Đã áp dụng (học bố cục/mật độ, không copy logo/icon asset/CSS/text,
tên Orchestrate Studio giữ nguyên):
- Theme sáng trung tính toàn app (CSS variables + antd defaultAlgorithm),
  accent teal của riêng sản phẩm.
- Header trắng, Design/Work text gạch chân; breadcrumb và
  Overview/Models/Editing cùng hàng, Quick Search phải.
- Tab model phẳng gạch chân accent; model list hàng phẳng ngăn bởi
  đường kẻ, chọn có vạch trái.
- Palette tile trắng icon xám, panel phẳng; canvas nền xám nhạt,
  giấy trắng viền accent; toolbar trắng nổi đổ bóng nhẹ.
- Properties label/value phẳng + Model hierarchy (app → type → model,
  click mở, model hiện tại đậm) trong panel thuộc tính model.
- Work cùng tông sáng phẳng.

Còn khác mẫu: identity tenant/user/groups vẫn hiện ở header (stand-in
OIDC, mẫu là avatar), hierarchy nằm trong panel thuộc tính thay vì
đáy panel phải của từng editor, palette lưới icon thay vì list dọc
(quyết định UX trước của Olivia giữ nguyên).
Evidence: docs/evidence-design/49..52-ui-sang-*.png, browser 0 pageerror.

## Rà soát nhiều chữ toàn UI (16/12/2026, Olivia)

Chỗ còn nhiều chữ sau đợt sáng phẳng: panel SR/Data/SLA/Event còn
heading dài, nút chữ phụ, empty state dài, label form kèm giải thích;
Work còn heading/mô tả; builder properties còn label dài kèm mã kỹ
thuật; identity header còn 3 ô text thường trực.
Nguyên tắc đợt này: nút phụ icon+tooltip, nút chính chữ ngắn,
mô tả -> tooltip ?, label ngắn, empty 1 câu, trạng thái chấm/icon,
hành động phụ gom dropdown, aria-label đầy đủ.

## Không ghi giải thích implement vào UI (16/12/2026, Olivia)

- Không đưa câu giải thích cách triển khai/so sánh mode vào design/UI,
  vd "Config đầy đủ (như Diagram)", "Lifecycle giữ nguyên, không ẩn/xóa".
- UI chỉ có nhãn ngắn, icon, tooltip nghiệp vụ ngắn khi cần; giải thích
  kỹ thuật nằm trong docs/báo cáo, không nằm trên màn hình.
- Các mode sửa cùng dữ liệu phải dùng cùng tên trường và cùng giá trị;
  chuyển mode không được mất/đổi dữ liệu.
- Chỉ dùng tên chuẩn standard (CMMN/BPMN/DMN) làm nhãn UI/tooltip;
  không dùng thuật ngữ sản phẩm khác (vd Pega: Persona, Optional).
