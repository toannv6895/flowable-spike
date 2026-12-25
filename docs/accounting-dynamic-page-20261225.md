# Page động ERP/kế toán — Bảng cân đối / Sổ cái / Kho (2026-12-25)

Trạng thái: lát nhỏ nhất trên `main` c4cabbc4, branch
`accounting-dynamic-page-20261225`. Không merge main trong lát này.

## Cách làm (ít xâm lấn)

Không tạo gói template mới, không UI miền cứng, không Hub riêng.
Mở rộng gói `accounting` sẵn có (version 1 → 2) bằng định nghĩa
dữ liệu thuần:

- 4 loại bản ghi: `acct_gl_account` (dư đầu kỳ, phát sinh Nợ/Có là
  trường movement, dư cuối kỳ computed), `acct_journal_entry` +
  `acct_journal_line` (rollup tổng Nợ/Có, chuyển trạng thái
  ghi sổ/đảo/huỷ), `acct_stock_balance` (số lượng movement có guard
  không âm, giá trị tồn computed `qty * unitCost`).
- 3 Trang mẫu động: `acctTrialBalancePage` (Bảng cân đối phát
  sinh), `acctGeneralLedgerPage` (Sổ cái: bảng bút toán + nút
  ghi sổ/đảo + bảng dòng sổ cái), `acctWarehousePage` (Kho: tồn,
  điều chỉnh tồn, KPI, biểu đồ). Element dùng: heading, datatable
  (lưới, excelMode both), scopeDetail, actionButton, kpi, chart
  (reportKey), list (lịch sử) — toàn bộ element hiện có.
- 1 Biểu mẫu `acctJournalForm` với lưới master-detail dòng bút
  toán + nút ghi sổ.
- 3 báo cáo: `acct_trial_balance`, `acct_general_ledger`,
  `acct_stock_by_warehouse` (groupBy + SUM/COUNT hiện có).
- 3 hành động dữ liệu: `acct_post_journal_entry` (assert cân
  Nợ = Có, forEach dòng cộng movement phát sinh vào tài khoản,
  transition ghi sổ; SoD người ghi sổ khác người tạo),
  `acct_reverse_journal_entry` (đảo movement), 
  `acct_adjust_stock_balance` (điều chỉnh tồn theo input).
- Quyền theo nhóm sẵn có accountant / chief-accountant / auditor.

Tham khảo, không kéo nguyên branch: `app-template-finance-20261225`
c44be5df (mẫu trang cân đối/bút toán, loại fin_*), 
`finance-period-close-20261225` 86499887 và `p0-ledger-20261225`
a0e7759b (ledger module + Hub/element riêng — không dùng vì lát này
chỉ Page/Form/Grid/Report động).

## Sửa generic (thiếu thật, phát hiện khi chạy thật)

1. `JdbcDataActionExecutor`: delta movement bằng 0 trong lệnh đa
   trường bị bỏ qua (dòng bút toán chỉ Nợ hoặc chỉ Có); mọi delta
   đều 0 vẫn lỗi `MOVEMENT_DELTA_ZERO` như cũ. Trên main trước lát
   này, ghi sổ bút toán hai bên luôn lỗi delta 0 ở phía đối diện —
   không né được bằng `when` (đánh giá một lần, không có ngữ cảnh
   từng dòng forEach).
2. `ComputedFields.typedValues`: trường movement vắng mặt trong
   ngữ cảnh biểu thức = 0 (số dư movement khởi tạo 0), không phải
   null. Trước sửa, computed `balance` của tài khoản chưa có biến
   động (411) ra null và biến mất khỏi bản ghi; giá trị tồn kho
   trước điều chỉnh đầu tiên cũng vậy.

Lưu ý trần promotion: numeric tối đa 4 trường aggregatable/loại,
nên `balance` computed không khai aggregatable (báo cáo cân đối
tổng hợp dư đầu + phát sinh; dư cuối từng tài khoản hiện trên
lưới).

## Dataset / oracle số học (sample.json)

- Dư đầu kỳ: 111 = 100tr, 112 = 500tr, 131 = 200tr, 156 = 300tr
  (Nợ); 331 = 250tr, 411 = 850tr (Có). Tổng hai bên 1.100tr.
- Bút toán mẫu (nháp, ghi sổ bằng hành động): JE-001 thu khách
  hàng 50tr (111/131), JE-002 mua hàng chưa trả 120tr (156/331),
  JE-003 trả người bán qua ngân hàng 80tr (331/112). Phát sinh
  mỗi bên 250tr.
- Dư cuối kỳ oracle (dương = dư Nợ): 111 = 150tr, 112 = 420tr,
  131 = 150tr, 156 = 420tr, 331 = −290tr, 411 = −850tr; tổng 0.
- Kho mẫu: SP-A@KHO-HN đơn giá 1,2tr, SP-B@KHO-HN 2tr,
  SP-A@KHO-HCM 1,2tr. Số lượng là trường movement nên mẫu không
  gieo trực tiếp; oracle nạp bằng điều chỉnh tồn 100/50/25 →
  tổng 175, giá trị tồn 250tr.

`AccountingDynamicPageTemplateTest` ghim oracle trên + element/
binding; `TemplateDefinitionsContractTest` thêm gói accounting
(10 loại, 8 hành động).

## Partial / chưa làm

- Chưa khoá kỳ kế toán, chưa gói tài khoản TT133/TT99, chưa đối
  chiếu ngân hàng, chưa phân bổ công nợ (branch finance/ledger
  đang giữ các phần đó).
- Số dư luỹ kế dòng sổ cái là trường dữ liệu khai khi lập dòng,
  chưa tự tính lại khi ghi sổ/đảo hoặc chèn bút toán lùi ngày.
- Trang cân đối là số dư hiện tại theo tài khoản, chưa lọc theo
  kỳ/chi nhánh (binding datatable hiện chưa có filter theo biến).
- Kho là tồn theo hàng@kho + điều chỉnh; thẻ kho theo chứng từ
  nhập/xuất nằm ở gói ERP sẵn có, không nhân bản tại đây.
- Cài lại gói trên tenant đã cài version 1: loại/hành động/trang
  mới được tạo thêm theo cơ chế cài template; chưa kiểm chứng
  nâng cấp tại chỗ trên tenant thật trong lát này.
