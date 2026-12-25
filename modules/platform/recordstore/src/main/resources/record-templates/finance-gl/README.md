# Gói application template `finance-gl` — Kế toán tổng hợp

Phụ thuộc gói `erp` (khai `dependsOn` trong `template.json`; preview/cài bị chặn
khi ERP chưa cài cùng tenant). Mọi nghiệp vụ nằm trong JSON của gói; core chỉ
thêm primitive generic `dependsOn` cho gói template.

## Chuỗi nghiệp vụ

- Bán: báo giá → đơn bán → xuất kho → hoá đơn bán (chuyển chứng từ sao chép
  dòng, hạn thanh toán = ngày hoá đơn + điều khoản của đối tác) → phải thu
  (open item: `outstandingAmount`, `agingBucket`) → phiếu thu tiền mặt/chuyển
  khoản → phân bổ một phiếu thu cho nhiều hoá đơn (`fin_ar_allocation`, guard
  tổng phân bổ ≤ số tiền phiếu và ≤ còn phải thu từng hoá đơn) → bút toán
  Nợ 131 / Có 511 / Có 3331, thu tiền Nợ 111|112 / Có 131, giá vốn Nợ 632 / Có 156.
- Mua: đơn mua → nhập kho → hoá đơn mua → phải trả → phiếu chi → phân bổ
  (`fin_ap_allocation`) → bút toán Nợ 156 / Nợ 1331 / Có 331, chi Nợ 331 / Có 111|112.
- Bù trừ phải thu/phải trả cùng đối tác (`fin_offset`, duyệt tách người lập).
- Sổ cái: bút toán nháp → ghi sổ (cân Nợ = Có, kỳ mở, ngày trong kỳ, SoD người
  lập ≠ người ghi) → số dư tài khoản + số dư theo kỳ bằng movement chỉ-ghi-thêm;
  sai thì đảo bút toán hoặc tạo bút toán đảo sang kỳ khác, không sửa bút toán đã ghi.
- Kỳ kế toán: mở → khoá sổ (kế toán trưởng) → đóng; mở khoá bắt buộc lý do.
- Ngân hàng: sao kê + dòng sao kê (nhập tay/Excel trên lưới), khớp từng dòng
  với chứng từ, chốt đối chiếu chỉ khi tổng khớp = tổng vào + tổng ra.
- Báo cáo: cân đối phát sinh, sổ cái, B01/B02 theo `reportLine`, tuổi nợ,
  phân bổ theo đối tác, trạng thái khớp ngân hàng.

## Application / placeholder Page / nguồn dữ liệu

Cài gói tạo workspace `finance` + application `financeGlApp`, các Trang mẫu
được gắn vào menu application như trang thường. Trang `finOverviewPage`
(Tổng quan tài chính) là placeholder: field gắn nguồn ngay trên element —
Việc/Hồ sơ hệ thống (`taskList`/`caseList`), từ điển
(`dictionary finance/AccountType`), đối tượng dữ liệu
(`dataObject finAccountObject`), dịch vụ (`serviceRegistry finBankService/
listAccounts`), biểu đồ/bảng bản ghi custom (`fin_*`, `erp_*`). Không có trang
hay element "Nguồn dữ liệu" riêng. Tenant tự tạo Data Dictionary/Data Object/
Service Registry theo các khoá trên (không đóng gói secret/endpoint); chưa tạo
thì field trống, phần còn lại của trang vẫn chạy.

## Giới hạn đã biết (partial)

- Ánh xạ tài khoản (posting) nằm trong định nghĩa hành động của gói, chưa có
  bảng posting setup sửa qua UI; đổi ánh xạ = sửa gói + cài tenant mới (chưa có
  nâng cấp version cho tenant đã cài).
- Giá vốn nhập tay khi lập bút toán từ phiếu xuất (chưa lớp giá FIFO/bình quân).
- Tuổi nợ tính tại lần ghi gần nhất của hoá đơn (computed), chưa làm mới theo ngày.
- Huỷ phiếu thu/chi đã phân bổ: huỷ phân bổ trước, rồi mới huỷ phiếu.
- B03 lưu chuyển tiền tệ, thuyết minh B09, tờ khai thuế, phát hành e-invoice:
  chưa có. Hệ tài khoản mẫu rút gọn dùng chung TT133/TT99, tenant bổ sung chi tiết.
- Nhân bản gói bằng `cloneSuffix` bị chặn khi gói có `dependsOn` (tham chiếu
  loại của gói phụ thuộc chưa đổi tên theo hậu tố).
