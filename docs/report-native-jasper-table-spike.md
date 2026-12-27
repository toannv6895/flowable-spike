# Spike native Jasper table — báo cáo differential

Ngày: 2026-12-26. Branch: `spike-native-jasper-table-20261226`, base `origin/main@59f7ea69`.
EC2: `i-0671802598c73e408` (m6i.2xlarge, SSM-only). Không merge production.

## Kết luận

**BUILD hybrid/adapter, chưa ADOPT thay flatten.**

Native Jasper table (`table.engine=NATIVE`) qua differential oracle lõi:
master-detail nhiều khách hàng, MERGE_ROWS qua trang, columnGroups/headerWrap,
width tiền cực lớn, P&L chart+table, header/footer modes, row number/zebra,
summary variable, NEW_PAGE_PER_GROUP, empty/masking/formula fail-closed,
120 + 10.000 dòng PDF/XLSX/DOCX, concurrent 4 job. Report module
389/389 test xanh trên EC2 (gồm 7 test native mới).

Chưa adopt thay flatten vì:

1. MERGE_ROWS vẫn cần post-process của dự án (native `DesignCell.rowSpan`
   chỉ tĩnh, không dynamic theo group): anchor suppression + flatten
   table-cell frames + stretch/continuation `(tiếp)` + XLSX mergeCell /
   DOCX vMerge. Native không xoá được lớp này.
2. Giới hạn fail-closed của lát spike: một bảng native/báo cáo, bảng phải
   ở DETAIL band và là phần tử duy nhất ở đó, cột động chưa map, phần tử
   ngoài bảng đọc field trực tiếp chưa map (chart được rewired sang
   subdataset), authored group band chỉ TEXT/FIELD/PAGE_NUMBER, detail
   colSpan/rowSpan > 1 chưa hỗ trợ.
3. DOCX native 10k nặng hơn rõ: 1.050.123 byte so với flatten 566.684
   byte (~1,85×), render chậm hơn trong các lần đo; PDF native cũng nặng
   hơn ~16% (1.877.054 vs 1.624.511 byte). XLSX tương đương, fill/render
   PDF-XLSX native nhanh hơn hoặc tương đương trong các lần đo EC2.
4. Designer/Pageless chưa có toggle `engine`: Pageless giữ nguyên
   FE/server feed, không đổi theo native. Chưa test Excel/Word thật,
   chưa UI Gate, chưa full suite toàn repo.

Hướng build tiếp nếu duyệt: giữ canonical IR + width solver/content
profile, native là lowering adapter sau cùng một schema; flatten giữ
làm đường mặc định/fallback cho case fail-closed ở trên; bổ sung
designer property, dynamic column, free-band field semantics, đo lại
DOCX/PDF byte size và governor/virtualizer chuyên sâu trước khi cân
nhắc đổi mặc định.

## Kiến trúc adapter

- Canonical schema/IR không đổi; thêm `table.engine = FLATTEN|NATIVE`
  (validator fail-closed, mặc định flatten).
- Native: `StandardTable` + subdataset riêng (fields/sort/groups/
  variables/parameters clone từ definition), `datasetRun` chỉ nhận
  hidden parameter rows đã phân quyền do renderer điền
  (`__native_rows_<tableKey>`); không connection/query/scriptlet/URL.
  Main report fill một dòng rỗng; TITLE/PAGE_HEADER/PAGE_FOOTER/
  SUMMARY/NO_DATA giữ ở main; chart rewired sang cùng subdataset;
  declared variable trả về main qua return value.
- Width solver/content profile giữ nguyên: solved leaf width (pt)
  thành `StandardColumn.width`; authored columnGroups thành
  `StandardColumnGroup` tree; footer/group-footer label colSpan thành
  synthetic wrapper phủ đúng các cột đầu; authored GROUP_HEADER/
  GROUP_FOOTER full-width thành outer wrapper span cell, thứ tự
  detail → Cộng → Ghi chú.
- HeaderMode REPEAT → `columnHeader`, hoặc synthetic innermost group
  khi có authored GROUP_HEADER (component in `columnHeader` trước
  `groupHeader`, nên cần synthetic group để header cột nằm dưới block
  khách hàng và lặp mỗi trang/mỗi master); FIRST → `tableHeader`;
  NONE → không header. FooterMode SUMMARY → `tableFooter` (một lần),
  PAGE → `columnFooter` (lặp mỗi trang, cộng chuyển trang),
  group footer → `groupFooters` theo group.
- Security: dataset resolver/RBAC/masking ở server như cũ; masked
  field bị strip khỏi copy rows đưa vào subdataset; taint gate của
  compiler giữ nguyên; XLSX formula sanitize/guard giữ nguyên;
  compile cache key gồm definition hash nên hai engine không lẫn.

## Tham khảo clean-room (adopt concept / build / reject)

Chi tiết: `research-ireport.md`, `oracle.md` cùng thư mục workspace này.

- JasperReports 7.1.1 table component (LGPLv3, engine đã dùng):
  adopt API `StandardTable`/subdataset/`datasetRun`/section semantics
  qua adapter; không fork Jasper.
- iReport designer + fork `wumpz/ireport` (license fork chưa rõ,
  nền 5.6/Java 8/NetBeans RCP): chỉ học mô hình table + subdataset +
  datasetRun, outline/palette/property descriptor, wizard ép tạo
  subdataset trước table. Không copy code/text/asset, không port.
- Tự build: IR mỏng adapter designer→Jasper native (schema, validator,
  width solver, hierarchy wrapper, synthetic column-header group,
  merge post-process, security fence) vì không thư viện nào giữ được
  canonical schema/RBAC/masking/Pageless của dự án.

## Differential oracle đã chạy

Test: `ReportNativeTableTest` (7 test), cùng definition/dataset hai arm
flatten vs native, invariant ngữ nghĩa + parse-back exporter:

- Master-detail 6 khách × 20 dòng: 120 sentinel đúng thứ tự, block
  khách một lần/group, header cột lặp mỗi trang và nằm dưới block
  khách, Cộng 210.000/group trước Ghi chú, TỔNG CỘNG 1.260.000,
  overlap text 0, salary nhạy cảm không lộ; PDF/XLSX/DOCX parse-back.
- MERGE_ROWS 90 dòng cùng Tên hàng + null + nhóm khác: anchor,
  continuation `(tiếp)` qua trang, placeholder `(Không có giá trị)`,
  tổng 102.000, XLSX `mergeCell`, DOCX `vMerge`, PDF tổng đúng.
- ColumnGroups + header dài + tiền 987.653.333.345.679: span header,
  leaf header cùng hàng/cùng chiều cao, tiền không mất đuôi/`…`.
- P&L chart + table: chart render, không overlap chart/text, tổng
  bảng 60.000. (Chart category aggregation là hành vi hiện tại của
  cả hai arm, không phải khác biệt native.)
- Header FIRST/PAGE footer, row number + zebra, summary variable,
  NEW_PAGE_PER_GROUP mỗi master một trang.
- Empty dataset, masking `***` không lộ raw ở fill/XLSX, formula
  injection không thành công thức XLSX, validator engine sai và
  cột động native fail-closed.
- Perf 120/10.000 + concurrent 4 job khác tổng không cross-talk.
  Số đo EC2 một lần chạy (không phải p95): xem `evidence/perf-metrics.txt`.
  10k: flatten fill 632ms/245 trang, native 670ms/245 trang;
  PDF render flatten 1.273ms/1.624.511 byte, native 1.352ms/
  1.877.054 byte; XLSX flatten 1.082ms/410.013 byte, native
  1.043ms/410.680 byte; DOCX flatten 971ms/566.684 byte,
  native 1.311ms/1.050.123 byte. Các lần chạy khác dao động,
  thứ tự nhanh/chậm fill không ổn định; byte size ổn định.

## Evidence

Thư mục `evidence/`: master/merge/pl native vs flatten PDF, master/merge
native XLSX/DOCX, ảnh trang 1 master-native/master-flatten/merge-native/
pl-native, `perf-metrics.txt`. Ảnh master-native bản đầu cho thấy lỗi
header cột nằm trên block khách hàng; đã sửa bằng synthetic
column-header group, assert thứ tự trong test và generate lại
evidence: block khách hàng nằm trên header cột ở mọi master.

## Partial / blocked

- Partial: giới hạn fail-closed ở mục kết luận; footer label colSpan
  khác nhau giữa footer/group-footer dùng span lớn hơn; authored
  Ghi chú native là free text trong span cell, chưa style footer-cell
  như flatten; Pageless không đổi; designer chưa có property engine.
- Blocked/chưa đo: Excel/Word thật (không Windows/Office), UI Gate
  designer, full suite toàn repo, RAM peak/p95 perf, governor timeout/
  max-pages chuyên sâu cho subdataset, virtualizer đo riêng.
