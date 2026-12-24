# ADR-0005: Thân bình luận rich text lưu HTML đã sanitize kèm text thuần trích xuất

Ngày: 2026-12-24. Người quyết: architect đội comment rich editor.
Trạng thái: hiệu lực. Không phải ngoại lệ cạnh: không module mới,
không cạnh dependency mới, không sửa luật trong `docs/architect-rules.md`.

## Bối cảnh

`comments` (platform) hiện lưu `body varchar(4000)` text thuần; mention,
thông báo email, lịch sử sửa, attachment, reaction đều dựa trên `body`.
Editor rich text cần lưu định dạng (đậm/nghiêng/gạch chân/danh sách/liên
kết) mà không mở đường stored XSS, không phá client cũ chỉ đọc `body`,
và không để mention/thông báo/tìm kiếm phải parse HTML.

`form.application.RichTextSanitizer` đã có nhưng là lớp nội bộ của
`form` (không qua cửa `api`, §2) và allowlist của nó rộng hơn nhu cầu
bình luận (thêm `b`/`i`). Kéo `comments -> form` chỉ để sanitize là
coupling sai trách nhiệm; đưa sanitizer vào `kernel` chưa đủ điều kiện
admission §5 (mới 2 module dùng, chưa tới 3).

## Quyết định

- Module/class: giữ nguyên module `platform/comments`. Logic thuần mới
  ở `comments.domain.CommentBodySanitizer` (một trách nhiệm: sanitize
  HTML theo allowlist + trích text thuần). `CommentService`
  (application) gọi sanitizer trước khi lưu; controller/entity chỉ
  mang thêm trường `bodyHtml`. Không cạnh phụ thuộc mới:
  `comments -> audit, identity, kernel, notification, web` giữ nguyên.
- Allowlist thẻ lưu trữ: đúng `p, br, strong, em, u, ul, ol, li, a`
  (`b`/`i` từ editor được chuẩn hoá thành `strong`/`em` khi lưu).
  Thuộc tính duy nhất được lưu là `a[href]` với URL tuyệt đối
  `http://`/`https://`; mọi thuộc tính khác (kể cả `on*`, `style`,
  `class`, `target`, `rel`) bị loại — frontend tự thêm
  `rel="noopener noreferrer"`/`target` khi render nếu muốn.
  `script/style/iframe` (và `object/embed/svg/math/template/noscript/
  title/textarea`) bị loại cùng nội dung; thẻ lạ khác bị bóc thẻ, giữ
  text. `javascript:`/`data:`/URL tương đối/protocol-relative/`mailto:`
  mất `href`, giữ text liên kết. Thẻ không đóng/đóng lệch được cân bằng
  lại thành HTML lồng đúng.
- Hợp đồng API (tương thích ngược):
  - `POST /api/comments`, `PATCH /api/comments/{id}` nhận thêm trường
    tuỳ chọn `bodyHtml`. Có `bodyHtml` (kể cả rỗng) thì đó là nguồn sự
    thật: server sanitize, `body` lưu/trả về là text thuần trích xuất,
    `body` gửi kèm bị bỏ qua. Không có `bodyHtml` thì hành vi cũ nguyên
    vẹn: `body` text thuần, `bodyHtml = null`.
  - Response (`CommentView`, SSE, changes) thêm `bodyHtml` (null với
    bình luận cũ/text thuần/đã xoá); `body` luôn là text thuần nên
    client cũ, tìm kiếm và thông báo không đổi. `HistoryView` thêm
    `bodyHtml` tương ứng.
  - Giới hạn: text trích xuất ≤ 4000 ký tự (giới hạn cũ), HTML đã
    sanitize ≤ 20000, HTML thô gửi lên ≤ 50000; rỗng sau sanitize là
    400 như body rỗng cũ.
- Mention/attachment giữ quan hệ riêng như cũ
  (`collab_comment_mention`, `collab_comment_attachment`): mention
  `@userId` chỉ trích từ text thuần (không tính `@` trong `href`),
  hợp nhất danh sách `mentions` tường minh, kiểm tra cùng tenant và
  thông báo bằng excerpt text thuần như trước.
- Migration `V47__comment_rich_body.sql`: thêm cột nullable
  `body_html varchar(20000)` vào `collab_comment` và
  `collab_comment_history`. Bình luận cũ giữ `body_html = null` =
  text thuần, không backfill. Nếu branch song song đã chiếm V47 khi
  merge thì integrator đổi số migration, không sửa nội dung.

## Hệ quả

- Stored XSS bị chặn ở phía ghi: HTML lưu trữ chỉ chứa allowlist trên,
  frontend được render `bodyHtml` như HTML; `body` vẫn phải escape khi
  hiển thị như text (hành vi cũ).
- Hai sanitizer (form, comments) tồn tại song song với allowlist khác
  nhau có chủ đích. Khi module thứ ba cần sanitize HTML, xét lại
  admission kernel (§5) bằng ADR mới thay vì copy lần ba.
- Rollback: bỏ qua `bodyHtml` ở client; cột nullable không ảnh hưởng
  code cũ đọc `body`.
