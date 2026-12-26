# Slice G — iReport table components clean-room audit (2026-12-26)

## Trạng thái: DONE (audit + triển khai gap + oracle; chờ integrator merge)

- Base `main@953fb3a7` (verify `ls-remote` trước khi tạo worktree),
  branch `report-ir-ireport-table-20261226`, worktree EC2
  `/home/ec2-user/work/report-ir-ireport-table`.
- Clean-room: chỉ tham khảo cấu trúc thư mục/tên action-node-wizard
  ở mức hành vi từ
  `github.com/daemonblade/ireport/.../components/table`
  (actions/nodes/style/undo/widgets/wizard + TableCell/TableMatrix/
  TableModelUtils). Không copy code/text/asset AGPL/GPL. Mọi code
  dưới đây là code gốc trên IR bảng của sản phẩm.
- Không đổi schema/IR, không chạm renderer/validator: tránh trùng
  các slice song song header-colgroups / pageless-media / schema-fe /
  merge-multilevel / qa-gate / designer-ux.

## Audit: iReport/Jasper table vs IR/designer hiện tại

| Trục | iReport/Jasper | Hiện tại (base 953fb3a7) | Kết luận |
|---|---|---|---|
| Model | column + columnGroup lồng nhau, datasetRun riêng | columns + columnGroups lồng, 1 dataset chính; compiler flatten vào band, không dùng Jasper table component | DatasetRun/subdataset là gap thật nhưng lớn (schema+resolver+RBAC), để slice riêng; không làm nửa vời |
| Cell | mỗi cell chứa nhiều element, layout H/V, null cell | 1 expression/cột + cell/headerCell/footerCell style | Gap thật (ô xếp chồng mã+tên), cần schema+compiler+pageless; ghi carry-over, không nhét vào slice này |
| Span | rowSpan group header/footer, colSpan header/footer | header span = columnGroups, footer span = footerLabel/groupFooterLabel, dọc = MERGE_ROWS; detail colSpan/rowSpan >1 là design error fail-closed | Đủ cho hoá đơn VN; giữ nguyên |
| Header/footer | table/column/group header+footer riêng | headerMode REPEAT/FIRST/NONE, footerMode SUMMARY/PAGE/NONE, groupFooterExpression, footer label span | Đủ; thiếu chỉ là outline nhìn thấy được (đã bổ sung) |
| Property | property sheet theo node (table/columnGroup/section/cell) | 3 cấp Bảng/Cột/Đầu·chân, per-column align/wrap/width/cell | Đủ sâu; thiếu thao tác cột trực tiếp |
| Actions | AddColumn Before/After/Start/End, DeleteColumn, MoveColumn, GroupColumns, Add/DeleteCell, separator resize/dblclick | Chỉ chọn cột trong picker; thêm/xoá/đổi thứ tự phải chạy lại wizard rebuild | **Gap triển khai** (trừ GroupColumns thuộc slice header-colgroups, cell thuộc carry-over) |
| Wizard | dataset connection → columns → style preset | columns → group/sort → totals, không style step | **Gap triển khai**: thêm bước Kiểu bảng (preset) |
| Outline | node table/columnGroup/section/cell/nullCell | Cây cấu trúc dừng ở element, bảng là lá | **Gap triển khai**: node section/columnGroup/column dưới bảng |

## Defect thật tìm thấy khi audit

Chạy lại wizard sau khi bỏ cột: `applyTableWizard` giữ nguyên
`columnGroups`/`footerLabel` của bảng cũ. Nếu cột bị bỏ nằm trong
nhóm cột hoặc span nhãn chân nay che ô tổng, definition tạo ra bị
validator server từ chối (`REPORT_TABLE_LAYOUT` nhóm chứa cột
không tồn tại + `REPORT_TABLE_PROPS` nhãn chân che ô tổng — chứng
minh bằng test oracle `unrepairedDefinitionIsRejected`). Người dùng
không có đường sửa trong designer vì columnGroups chỉ hiện chip
chỉ-đọc.

## Đã triển khai

1. `frontend/src/reportdesigner/tableOps.ts` (mới, pure):
   `addTableColumn` (before/after/start/end; ưu tiên field chưa dùng,
   hết field thì nhân bản cột neo với khoá mới và bỏ biểu thức tổng
   để không cộng đôi), `deleteTableColumn` (từ chối cột cuối và cột
   gộp MERGE_ROWS), `moveTableColumn` (từ chối move làm tách lá của
   columnGroup), `repairTableReferences` (prune columnGroups/unwrap
   nhóm 1 lá, clamp span nhãn chân không che ô tổng, prune
   mergeColumnKeys), `tableOutline`, preset kiểu bảng
   grid/zebra/horizontal/minimal.
2. `designerModel.applyTableWizard`: repair references + áp
   `stylePreset` trong cùng edit (cả bảng mới và chạy lại wizard).
3. Designer: toolbar thao tác cột ở cấp Cột (thêm trước/sau, chuyển
   trái/phải, xoá; tooltip/aria VI/EN, disable ở biên/cột cuối);
   outline dưới element TABLE trong panel Cấu trúc (section +
   nhóm cột + cột lồng nhau, click chọn đúng cấp thuộc tính, tìm
   kiếm cấu trúc khớp cả nhãn cột).
4. Wizard: bước 4 Kiểu bảng (Giữ nguyên/Lưới/Chẵn-lẻ/Kẻ ngang/
   Không viền) với preview mini-table dùng variant CSS sẵn có.
5. i18n VI/EN đầy đủ (`reportTable.*`, `reportPanels.tableStyle*`).

## Kiểm chứng (EC2 i-0671802598c73e408)

- FE: `tableOps.test.ts` 9/9; toàn bộ reportdesigner+i18n
  162/162; `tsc --noEmit` sạch; `vite build` OK.
- Backend oracle `ReportIReportTableOpsOracleTest` 2/2: definition
  sau thao tác (xoá qty → nhóm unwrap, span 3→2, thêm note, zebra)
  validate 0 lỗi, render PDF 34.191B / XLSX 5.312B / DOCX 4.768B,
  parse-back đủ khách/ghi chú/Tổng cộng 9.000.000, cột đã xoá
  không lộ header; definition chưa repair bị validator từ chối
  đúng 2 lỗi trên.
- Chromium thật (backend 18091 H2 dev + vite preview 15191, seed
  app/report qua API): 15/15 PASS, 0 pageerror — outline hiện
  Đầu bảng/Chi tiết/Chân bảng/Số liệu/Số lượng, click outline mở
  cấp Cột, xoá Số lượng (Tổng cộng còn), thêm cột field chưa dùng,
  move trái/phải, wizard bước Kiểu bảng chọn Chẵn/lẻ áp dụng,
  Pageless (Cuộn dài) render 24 dòng mẫu + Tổng cộng 28.885.000.
  Ảnh: `workspace/report-ir-remaining-20261226/slice-g/shots/`.

## Carry-over (không làm trong slice này, nêu rõ)

- DatasetRun/subdataset cho bảng (bảng chạy dataset riêng + mapping
  tham số) và cell chứa nhiều element xếp chồng: cần schema +
  validator + compiler + Pageless + resolver RBAC, là slice riêng.
- Authoring columnGroups (tạo/gom/bỏ gom) thuộc slice
  header-colgroups đang chạy song song; slice G chỉ prune/guard.
- Separator kéo đổi rộng cột trên canvas + dblclick auto-fit:
  thuộc designer-ux; hiện đổi rộng qua properties/solver.
