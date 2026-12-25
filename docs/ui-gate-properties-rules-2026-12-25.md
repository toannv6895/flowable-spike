# UI Gate properties panel — constitution + linter (2026-12-25)

Rule cho panel thuộc tính bên phải của designer (field/element/
table/band/report), rút từ research report designer hãng lớn.
Lõi thuần: `frontend/src/uiGateProperties.ts` (re-export qua
`uiGateLayoutRules.ts`). Adapter DOM:
`tools/ui-gate/properties-rule.js`
(`window.UIGatePropertiesLint()`). Seeded dương/âm từng rule +
clean fixture FP 0: `frontend/src/uiGateProperties.test.ts`.

## Research: hãng lớn làm thế nào

| Sản phẩm | Pattern properties đáng học |
|---|---|
| Microsoft Power BI (Format pane) | Hai tab Visual/General tách thuộc tính riêng của visual khỏi thuộc tính chung; card section gập/mở, header section sticky khi cuộn; search xuyên tab, highlight khớp; reset theo cấp nhóm/section/toàn visual; card có switch bật/tắt giữ nguyên cấu hình; theme đặt mặc định, sửa tay là override. |
| Microsoft SSRS / Report Builder | Properties pane theo category (Action/Border/Fill/Font/General) hoặc alphabetical; dialog Text Box Properties theo trang General/Number/Alignment/Font/Border/Fill/Visibility/Action; nút fx cạnh thuộc tính nhận biểu thức; ribbon + dialog + pane cùng một nguồn giá trị. |
| SAP Crystal Reports | Format Editor theo tab Common/Border/Font/Paragraph/Number/Hyperlink, tab hiện theo loại đối tượng; Common chứa suppress/keep-together/can-grow/align/lock; mẫu font xem trước ngay trong tab; Highlighting Expert tách conditional formatting khỏi định dạng tĩnh; Format Painter sao chép định dạng. |
| Oracle BI Publisher | Properties dialog theo kiểu dữ liệu: Type (Text/Number/Date) quyết định Format hiện ra; Text to Display là mẫu xem trước; tab Advanced chứa code/biểu thức, tab thường chỉ hiện lựa chọn an toàn; aggregation nằm cùng dialog field. |
| IBM Cognos | Properties pane nhóm theo Data/Box/Color & Background/Font & Text/Conditional; conditional style/variable là nhóm riêng, thứ tự ưu tiên khai báo rõ (style variable trước conditional style, khớp đầu tiên thắng); preview bằng dữ liệu mô phỏng khi sửa. |
| DevExpress | Properties panel: dropdown chọn đối tượng ở đầu panel, categorized/alphabetical, search lọc + highlight, mô tả thuộc tính theo yêu cầu (nút i), marker thuộc tính đã đổi + menu reset về mặc định, f-marker cho biểu thức (tô sáng khi có biểu thức), smart tag chứa thuộc tính thường dùng ngay cạnh canvas, Actions group theo ngữ cảnh, style kế thừa có marker khi bị ghi đè. |
| Telerik Web Report Designer | Properties Area: Appearance/Data/Layout/Behavior; categorized/alphabetical; indent guides cho thuộc tính lồng; search toàn cục; reset từng thuộc tính; chọn nhiều đối tượng chỉ hiện thuộc tính chung; stylesheet CSS-like tách style dùng chung khỏi override. |
| Stimulsoft | Properties grid: combobox chọn component, categorized/alphabetical, tab Properties/Events, mô tả thuộc tính, ba mức Basic/Standard/Professional theo độ sâu; Dictionary (dữ liệu) và Report Tree (cấu trúc) là panel riêng, không trộn vào Properties. |
| BoldReports | Panel phải hai tab DATA/PROPERTIES: gán dữ liệu tách khỏi trình bày; textbox có Basic Settings/Alignment/Border/Position; chọn textbox khác chọn đoạn text bên trong (hai cấp thuộc tính); chọn nhiều item cùng loại hiện thuộc tính loại đó, khác loại chỉ hiện thuộc tính chung (border/background/position/visibility), Name bị khóa. |
| ActiveReports / ActiveReportsJS | Properties + Explorer + Data là ba panel riêng; Basic/Advanced properties mode; chọn nhiều chỉ hiện thuộc tính chung; toolbar định dạng và Properties đồng bộ hai chiều ngay lập tức; TextBox CanGrow/CanShrink/ShrinkToFit/OutputFormat/SummaryFunc là thuộc tính cấp field rõ ngữ nghĩa. |

Nguồn chính: Microsoft Learn (Power BI format visual, Report
Builder design view), SAP Crystal Reports learning (Formatting
Objects), Oracle BI Publisher Template Builder docs, IBM Cognos
Analytics docs (conditional styles/variables, chart properties),
DevExpress docs (Properties Panel), Telerik docs (Customizing
Report Items, Web Report Designer overview), Stimulsoft manual
(Panels), BoldReports help (TextBox, multiselection),
ActiveReportsJS docs (Designer Interface Elements, TextBox).

## Constitution properties (bắt buộc)

1. **Định danh trước thuộc tính.** Đầu panel luôn hiện tên + loại
   đối tượng đang chọn; lồng cấp (Báo cáo › Bảng › Nhóm/Dòng/
   Cột/Ô, textbox › đoạn text) có breadcrumb bấm quay lại được.
   Không chọn gì thì hiện thuộc tính Báo cáo/Trang, không để
   trống, không khối "Tóm tắt" chỉ-để-xem neo đáy.
2. **Taxonomy section cố định, một thứ tự.** Nội dung → Dữ liệu
   → Định dạng giá trị → Chữ → Trình bày → Nền & viền → Bố cục
   → Hiển thị → Điều kiện → Hành động → Nâng cao. Section ngoài
   taxonomy phải khai báo; không section trùng, không đổi thứ
   tự theo element. Dữ liệu (binding) và trình bày tách rõ —
   tab/section riêng, không trộn field nguồn vào nhóm màu/font.
3. **Preset trước, chi tiết thu gọn.** Lựa chọn thường dùng hiện
   ngay (preset viền, format mẫu, segmented căn lề); chi tiết
   từng cạnh/từng cấp nằm trong nhóm gập. Mức Basic/Advanced
   hoặc section gập thay cho việc đổ mọi thuộc tính một lượt.
4. **Search khi panel dài.** Trên 24 thuộc tính hoặc từ 5
   section: ô tìm kiếm xuyên section, không dấu, highlight
   khớp, kết quả giữ ngữ cảnh section. Header section sticky
   khi cuộn trong section dài; gập/mở tất cả là thao tác phụ.
5. **Marker + reset theo cấp.** Giá trị khác mặc định/kế thừa
   style/theme phải có marker nhìn thấy; reset được từng thuộc
   tính, từng section và toàn panel. Override style/theme phân
   biệt được với giá trị kế thừa — không để người dùng đoán vì
   sao sửa không ăn.
6. **Biểu thức có marker fx.** Thuộc tính gắn biểu thức/binding
   khác hẳn giá trị hằng (marker fx + tô sáng); mở expression
   builder từ marker; lỗi biểu thức hiện tại hàng, không biến
   thành ô trống im lặng.
7. **Định dạng theo kiểu dữ liệu + xem trước mẫu.** Field số/
   tiền/ngày/boolean chỉ hiện nhóm format của kiểu đó; format
   kèm mẫu hiển thị cập nhật theo lựa chọn (kể cả null/âm/số
   lớn). Kiểu dữ liệu quyết định control, không hiện mọi format
   cho mọi field.
8. **Một lưới label/control.** Một cột label cố định, một chiều
   cao control, một nhịp hàng cho toàn panel; đơn vị hiện một
   lần; segmented/icon cho căn lề và lựa chọn ít; color swatch
   kèm mã; thuộc tính lồng có indent guide. Lệch lưới > 2px là
   finding.
9. **Một thuộc tính một control.** Quick action/smart tag/toolbar
   được trùng thuộc tính với panel chỉ khi đồng bộ hai chiều
   tức thì và khai báo; hai control cùng sửa một giá trị mà
   không đồng bộ là lỗi. Chọn nhiều đối tượng chỉ hiện thuộc
   tính chung, giá trị khác nhau hiện trạng thái hỗn hợp.
10. **Conditional tách riêng, ưu tiên rõ.** Định dạng có điều
    kiện/ẩn-hiện theo điều kiện là section riêng; thứ tự áp
    dụng (style kế thừa → conditional → override) ghi rõ trong
    UI khi có xung đột, khớp đầu tiên hay khớp cuối thắng phải
    nhất quán với renderer.
11. **Mô tả theo yêu cầu, không text thường trực.** Giải thích
    thuộc tính qua tooltip/nút i/dòng mô tả khi chọn hàng;
    không đoạn văn giải thích chiếm panel, không nhãn kỹ thuật
    (band/element id thô) trong Properties.
12. **Panel fill, không trống đáy, không heading mồ côi.**
    Áp rule panel-fill hiện có; thêm: trống đáy sau hàng cuối
    > 96px mà không khai báo fill là finding; heading section
    không đứng một mình cuối vùng cuộn. Nút icon trong panel
    theo icon constitution (aria-label + tooltip, nghĩa đoán
    được).

## Linter: 12 rule deterministic

| Rule | Điều kiện finding | Severity |
|---|---|---|
| `properties-object-identity` | Header thiếu tên/loại đối tượng | error |
| `properties-section-taxonomy` | Section trùng / ngoài taxonomy / sai thứ tự | error / warning |
| `properties-search-when-long` | > 24 thuộc tính hoặc ≥ 5 section mà không search | error |
| `properties-changed-marker-reset` | Đã đổi thiếu marker/reset; section có đổi thiếu reset section | error / warning |
| `properties-expression-marker` | Biểu thức thiếu marker fx | error |
| `properties-type-driven-format` | Format không thuộc kiểu dữ liệu field | error |
| `properties-label-control-grid` | Lệch x/rộng label, x/cao control > 2px | warning |
| `properties-orphan-heading` | Heading đáy vùng cuộn, 0 hàng, dưới < 44px | warning |
| `properties-duplicate-control` | Cùng thuộc tính ≥ 2 control, không khai báo sync | error |
| `properties-bottom-void` | Trống đáy > 96px, không khai báo fill | warning |
| `properties-icon-affordance` | Nút icon thiếu aria-label/tooltip | error |
| `properties-format-preview` | Có định dạng giá trị, không xem trước mẫu | warning |

Khai báo DOM: `data-ui-gate-properties` (panel),
`data-ui-gate-prop-identity`, `data-ui-gate-prop-search`,
`data-ui-gate-prop-section="<id taxonomy>"`,
`data-ui-gate-prop="<id thuộc tính>"` kèm
`-changed/-marker/-reset/-expression/-fx/-field-type/
-format-kind/-sync-duplicate`, `data-ui-gate-prop-format-preview`,
`data-ui-gate-prop-fill`. Chi tiết trong đầu file adapter.

## Adopt/build

Adopt pattern categorized/search/marker/reset/fx từ
DevExpress/Telerik/Power BI và taxonomy tab từ SSRS/SAP/Bold —
đều là pattern UX, không dependency, không copy code/asset.
Build lõi thuần + adapter DOM theo cùng khuôn panel-fill
(selector-prefilter, finding shape, khai báo tường minh) vì
không thư viện open-source nào có rule properties theo taxonomy
và ngưỡng của dự án; axe-core (MPL-2.0) chỉ phủ accessibility
chung, Galen/renderlint không có ngữ nghĩa properties panel.

## Partial / giới hạn

- Linter chưa gắn caller vào gate màn thật; màn Report/Form/Page
  cần thêm data attribute khai báo rồi chạy adapter trên desktop
  thật (empty/one/many/ugly/readonly/no-permission/keyboard/EN).
- Rule hình học dùng candidate đo từ DOM; trạng thái hỗn hợp
  multi-select, cascade style/theme và conditional precedence
  là rule ngữ nghĩa kiểm bằng test component, chưa đo tự động.
- Ngưỡng 24 thuộc tính/96px/44px là own-decision từ pattern
  hãng lớn + panel hiện tại; chỉnh qua options khi có bằng
  chứng màn thật, không nới để qua gate.
