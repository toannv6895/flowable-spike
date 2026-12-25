# Lát dọc 1: giữ tồn / xuất / đối chiếu 3 chiều (2026-12-25)

Branch `vertical1-stock-3way-20261225`: hợp nhất `main` +
`p0-allocation-20261225` (9150defc) + `p0-approval-20261225`
(ed800a67), rồi bổ sung lát dọc. Approval Flyway đổi V68 → V73
(main đã có V68 persona, V72 allocation); allocation bổ sung V74.

## Core generic (business-blind, module `allocation`)

Core không biết kho/lô/hoá đơn. Template khai:

| Khái niệm template | Khai ở core |
|---|---|
| Lô tồn (hàng@kho@lô) | một `allocation_pool` mỗi lô, `capacity` = tồn lô, `sortAt` = ngày nhập (FIFO) hoặc hạn dùng (FEFO) |
| Đơn bán cần hàng | demand (`demandTypeKey=erp_sales_order`, `demandRef` = mã đơn) |
| Giữ tồn | `reserveAcross` nhiều pool, cấp theo `sortAt` tăng dần |
| Xuất kho | `consumeWithMovement`: tiêu thụ giữ chỗ + movement `-qty` trên `erp_stock_lot.qty` cùng giao dịch |
| Trả giữ / hết hạn | `release` từng phần, `expireSweep` + quét lười khi giữ mới |
| PO / phiếu nhập / hoá đơn mua | match document side `PO`/`GRN`/`INV`, `total` tiền, `quantity` + `unitPrice` tách lệch |
| Duyệt xuất/nhập/hoá đơn | approval binding ERP + policy SoD maker-checker + snapshot |

## Bất biến đã thực thi + test

- Giữ xuyên pool: khoá mọi pool theo `poolKey` tăng dần (thứ tự
  chuẩn hoá chống deadlock) rồi cấp phát theo `sortAt`; partial trả
  `shortfall` tường minh, all-or-nothing thiếu là lỗi không giữ gì;
  đua 10 luồng thứ tự ứng viên ngược nhau không vượt tổng sức chứa.
- Idempotency `reserve-across` theo batch: replay cùng batch, không
  giữ hai lần; cùng key khác payload là xung đột.
- Hết hạn xuyên pool trả sức chứa; release từng phần chỉ giảm phần
  đang giữ của đúng dòng.
- `consumeWithMovement`: `|delta|` phải bằng lượng tiêu thụ; guard
  movement hỏng thì rollback cả tiêu thụ (giữ chỗ nguyên vẹn);
  replay không ghi movement lần hai. Thứ tự khoá: pool →
  reservation → đích movement.
- Đối chiếu 3 chiều: trần tích luỹ theo từng phía đối tác (hoá đơn
  thứ hai không vượt tổng đã nhập), chứng từ giữa GRN không bị đếm
  matched hai lần khi nối PO–GRN và GRN–INV; nhóm trả
  `quantityVariance`, `priceSpread`, `variance` (tiền) và trạng thái
  `VARIANCE` khi lệch lượng hoặc tiền vượt tolerance tương ứng —
  template chặn thanh toán bằng trạng thái này.
- Approval SoD: policy tường minh trong `approvals.json` ERP
  (maker-checker, snapshot fields, bắt buộc ghi chú khi từ chối)
  cho nhập kho, xuất kho, hoá đơn mua, đơn bán; lõi duyệt
  snapshot/quorum/SoD/uỷ quyền của `p0-approval` giữ nguyên.

Test: `Vertical1AllocationTest` 6 test + `JdbcAllocationServiceTest`
8 test (module allocation), `TemplateDefinitionsContractTest` +
`RecordApprovalServiceTest` (recordstore).

## Template ERP

- Loại mới `erp_stock_lot` (32 loại): mã lô tồn, hàng, kho, số lô,
  ngày nhập, hạn dùng, `qty` movement không âm; grant như tồn kho.
- Dòng nhập/xuất thêm `lotCode`, `expiryDate` (dòng nhập thêm
  `receivedDate`) để truy vết lô trên chứng từ.
- Element `allocationPanel` bind nhiều pool qua trường
  `poolKeys` + `strategy` (FIFO/FEFO) trong builder; panel hiển thị
  bảng lô theo `sortAt`, giữ xuyên pool, thiếu tường minh, và lệch
  lượng/giá của nhóm đối chiếu. Template screen converter mang
  nguyên cấu hình `allocationPanel` khi cài gói.

## Carry-over (chưa làm, không giấu)

- Chưa có data-action step allocation: xác nhận đơn bán chưa tự giữ
  tồn và duyệt xuất kho chưa tự tiêu thụ giữ chỗ; đường hiện tại là
  panel/API `reserveAcross` + `consumeWithMovement`. Step cần port
  SPI để tránh vòng module recordstore ↔ allocation.
- Pool sức chứa chưa tự đồng bộ từ movement tồn lô: người thiết kế/
  vận hành tạo pool theo lô và cập nhật `capacity` khi nhập; consume
  gắn movement đã nguyên tử nhưng chiều nhập → tăng capacity chưa
  tự động.
- Chưa tự sinh match document từ dòng PO/GRN/INV và chưa chặn cứng
  action thanh toán theo `VARIANCE` trong template; engine + trạng
  thái đã sẵn, binding tự động là lát sau.
- Expire sweep là endpoint + quét lười, chưa scheduler nền.
