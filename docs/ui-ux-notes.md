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
