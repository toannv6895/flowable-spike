# Evidence — Governance batch 19/12 tối (comments/approver/overview/branch)

Chromium thật (CDP), backend jar local 18081 + Vite 15173, DB tươi,
tắt stack sau test, port sạch. Seed qua API: revision Case Sequence
v1 (olivia) → deploy baseline → start 1→1000 → v2 (alice), policy
duyệt bật + approver bob/release-managers, APR-1 Chờ duyệt (alice
gửi), comments alice+bob, git commit + nhánh feature/evidence rồi
về main, role App Admin/Viewer. Script `governance-check.mjs`
assert: menu đóng, diff thật, không `tenantId`, overview khớp diff
hiển thị (1 modified/33 unchanged), Thảo luận (2), approver hiện,
lọc Đang chờ, nhánh + nút pull, roles không `user:alice`, mobile
overflow 0. **pageerror 0**.

- `01-diff.png` — diff v1→v2 thật, tóm tắt "Giá trị bắt đầu 1 → 1000",
  chi tiết kỹ thuật thu gọn, menu đóng.
- `02-diff-sequence.png` — cùng màn diff ổn định.
- `03-approval-overview-comments.png` — APR-1 Chờ duyệt, lọc
  Đang chờ/Lịch sử/Tất cả, người duyệt bob + release-managers,
  Tổng quan thay đổi (~1 Mô hình sửa, 33 Không đổi, chip Case
  Sequence), Thảo luận (2) alice/bob + ô gửi, diff chi tiết dưới.
- `04-git-branches.png` — tab Git: nhánh feature/evidence + main
  (head rút gọn), tạo nhánh mới, nút Kéo remote (pull), commit thật.
- `05-roles.png` — quyền một hệ nhãn VI, subject icon+tên.
- `06-mobile-390.png` — mobile 390, tab Vai trò đầy đủ, overflow 0.

PNG giữ local (snapshot push không nhận binary như các batch trước).
