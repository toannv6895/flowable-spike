# Evidence — Governance 2026-12-19

Chromium thật (CDP), backend jar local 18081 + Vite 15173, tắt stack
sau test. Seed qua API: revision sequence v1→v2 (start 1→1000),
policy approvalRequired=true, APR-1 PENDING (alice gửi), git commit
snapshot loanApp (34 file), role appAdmin (alice, olivia) + viewer
(carol).

Kết quả: **pageerror 0**, mobile 390 overflow 0.

- `01-diff.png` — chứng minh: mở Governance từ icon history của row
  Case Sequence trong explorer, diff v1→v2 hiện `~ start 1 → 1000`,
  tổng +0 −0 ~1, ít chữ, không UUID.
- `02-diff-sequence.png` — chứng minh: cùng màn diff ổn định sau
  chờ load (không nhấp nháy/lỗi).
- `03-approval.png` — chứng minh: tab Duyệt deploy, switch Cần duyệt
  deploy bật, APR-1 PENDING người gửi alice, nút Duyệt/Từ chối, diff
  từng model (+/−/~ màu) ngay trong màn duyệt.
- `04-git.png` — chứng minh: tab Git, remote URL/branch/secret://
  config, commit snapshot, lịch sử commit thật (hash rút gọn,
  message, author), icon diff/restore từng commit.
- `05-roles.png` — chứng minh: tab Vai trò, quyền của tôi đủ 5,
  App Admin + Viewer kèm assignment user, form thêm vai trò/gán.
- `06-mobile-390.png` — chứng minh: mobile 390 không tràn ngang.

PNG giữ local, snapshot push không nhận binary như các batch trước.
