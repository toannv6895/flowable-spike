# Template Kế toán + Hồ sơ (P1, 2026-12-25) — trạng thái

Nhãn: own-decision, dữ liệu khai báo trên core generic
business-blind; khung gói theo mini-management đã kiểm chứng
(type/field/relation, action movement + SoD, grant theo vùng,
báo cáo, mẫu in, màn hình, surface-access, approval, sample).

## Đã xây (branch p1-template-20261225)

- `record-templates/accounting`: đối tác kế toán, tài khoản
  quỹ/ngân hàng, phiếu thu tăng số dư, phiếu chi giảm số dư,
  duyệt tách nhiệm vụ (kế toán trưởng), phân quyền theo chi
  nhánh, báo cáo phiếu chi đã duyệt, in phiếu thu/chi, dữ liệu
  mẫu. Không thay thế kế toán thuế/sổ cái hai bên/kê khai hoá
  đơn điện tử.
- `record-templates/case-file`: đương sự, hạng mục hồ sơ,
  phiếu tiếp nhận, hồ sơ nhiều tài liệu, phê duyệt tách nhiệm
  vụ, phân quyền theo vùng, báo cáo hồ sơ đã phê duyệt, in bìa
  hồ sơ/phiếu tiếp nhận, dữ liệu mẫu.
- Type/screen/print key có tiền tố riêng (acct_*/case_*) để
  cài chung ERP/CRM/Kế toán/Hồ sơ trên một tenant không xung
  đột; loader classpath tự khám phá gói, gallery tự liệt kê.
- Kiểm chứng thật trên PostgreSQL riêng: cài cả bốn gói
  accounting/case-file/erp/crm cùng tenant tươi đều INSTALLED
  kèm gieo mẫu; hai vòng BLOCKED do trùng mã mẫu in/màn hình
  đã sửa ở gốc bằng tiền tố khoá.

## Chưa làm / partial

- Kế toán chưa có sổ cái hai bên, kỳ kế toán khoá sổ, đối
  chiếu ngân hàng, thuế/hoá đơn điện tử; Hồ sơ chưa gắn SLA
  hạn xử lý, đính kèm tệp thật (metadata/dòng tài liệu), lịch
  sử luân chuyển ngoài audit sẵn có.
- Màn hình kế thừa khung mini-management, chưa thiết kế riêng
  theo nghiệp vụ từng gói.
