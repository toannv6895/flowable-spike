# UI Gate panel-fill linter — 2026-12-25 (cụm B)

Linter hình học deterministic cho panel/listview/card desktop.
Lõi thuần: `frontend/src/uiGatePanelFill.ts` (re-export qua
`uiGateLayoutRules.ts`). Adapter DOM inject vào trang thật:
`tools/ui-gate/panel-fill-rule.js` (`window.UIGatePanelFillLint()`,
mirror cùng logic; test parity seeded giữ hai bản không drift).
Seeded dương/âm từng rule + clean fixture FP 0:
`frontend/src/uiGatePanelFill.test.ts`. Seeded DOM chạy bằng
Chromium headless: `tools/ui-gate/fixtures/panel-fill-clean.html`
kỳ vọng `[]`, `panel-fill-dirty.html` kỳ vọng đủ 7 rule.

## Tham khảo open-source, adopt/build

| Nguồn | License | Đánh giá |
|---|---|---|
| Galen Framework | Apache-2.0 | Kiểm vị trí tương đối bằng spec language riêng, chạy Java/Selenium, bản ổn định 2.4.4 từ 2019. Không có khái niệm scroll-ownership/dead-area/footer-anchor; kéo Selenium + spec language vào gate hiện tại là nặng và khó thay thế ngược. |
| axe-core | MPL-2.0 | Pattern rule = selector pre-filter + checks, finding có selector/impact. Chỉ có rule accessibility, không có rule hình học panel; thêm dependency không cho rule nào cần dùng, bundle tăng vô ích. |
| renderlint / OverflowLint | MIT / chưa rõ độ chín | Thiên về overflow/overlap/contrast, khóa vào Playwright, còn trẻ; không có panel-fill/asymmetry/dead-area budget theo ngưỡng của dự án. |

Quyết định: **adopt** pattern selector-prefilter + finding shape
`{rule, severity, selector, bbox, measured, expected}` và cách
khai báo tường minh để miễn trừ; **build** lõi hình học thuần
(không dependency, seeded chạy trong vitest) + adapter DOM mỏng
thu thập candidate. Phần tự tạo là toàn bộ 7 rule dưới đây vì
không nguồn nào có sẵn ngữ nghĩa panel-fill của shell này
(inset đáy 16px, card auto-height khai báo, ngân sách dead area).

## 7 rule và ngưỡng

| Rule | Điều kiện finding | Severity |
|---|---|---|
| `panel-fill-viewport` | Đáy panel lệch đường đáy kỳ vọng > 8px. Đường đáy kỳ vọng: `expectedBottom` khai báo, hoặc đáy sibling đo được, hoặc đáy viewport − inset shell (mặc định 16px). Chỉ áp khi panel khai `data-ui-gate-fill`, hoặc cuộn được, hoặc nội dung kề kéo dài quá đáy > 48px (trang ngắn không bắt oan). | warning; trống dưới đáy viewport > 48px là **error**, trừ card auto-height khai báo |
| `panel-bottom-asymmetry` | Đáy panel kề nhau (cùng `rowId`) lệch > 8px; card cùng hàng lệch > 2px. Hàng panel chỉ xét khi cột cao nhất đã chạm đường đáy kỳ vọng (chưa fill thì rule trên đã bắt từng panel); hàng card xét bất kể vị trí. Card auto-height khai báo được miễn. | warning; lệch > 48px error |
| `panel-inline-dead-gap` | Gap ngang mỗi bên của panel trong cột chứa nó > gutter + 8px (gutter mặc định 16px). Adapter DOM chỉ đo khi panel là con duy nhất của cột hoặc có `data-ui-gate-column`, tránh bắt oan cột kề bên. | warning; vượt quá 48px error |
| `scroll-region-ownership` | Hơn một vùng cuộn dọc chưa khai báo lồng trong một panel; nội dung tràn mà không có vùng cuộn chính; header/toolbar/pager nằm trong vùng cuộn chính (sticky/fixed được adapter loại trước). | error |
| `empty-in-fill-region` | Empty state duy nhất trong vùng fill tràn khỏi vùng, hoặc tâm lệch tâm vùng > max(24px, 10% cạnh). Adapter DOM xét empty trong wrapper con so với cả panel; empty là con trực tiếp của panel do `empty-in-grid` xét để không đếm trùng. | tràn error; lệch tâm warning |
| `footer-anchor` | Đáy footer/pager cách đáy kỳ vọng (đáy panel − padding) > 8px, footer cuộn theo nội dung, hoặc tràn khỏi panel. Adapter chỉ xét footer/pager là con/cháu trực tiếp của panel hoặc khai `data-ui-gate-footer`. | warning; lệch > 48px / cuộn theo / tràn là error |
| `dead-area-budget` | Dead area > 15% diện tích vùng mà chưa khai báo lý do; > 25% là lỗi cứng trừ vùng canvas/preview/empty chủ đích. Lý do khai báo không miễn lỗi cứng > 25%. | > 15% warning; > 25% error |

## Khai báo tường minh (data attribute)

- `data-ui-gate-fill="panel|listview|card"` — panel phải fill viewport; cũng là cách đưa panel ngoài danh sách selector mặc định vào linter.
- `data-ui-gate-auto-height` — card auto-height, miễn fill/asymmetry.
- `data-ui-gate-auto-width` — miễn inline-dead-gap.
- `data-ui-gate-row="id"` — nhóm cùng hàng cho asymmetry (mặc định adapter nhóm theo cha; card thêm bucket theo top).
- `data-ui-gate-column` — biên cột chứa panel cho inline-dead-gap.
- `data-ui-gate-gutter="16"`, `data-ui-gate-bottom-inset="16"` — gutter/inset riêng của màn.
- `data-ui-gate-nested-scroll` — vùng cuộn lồng chủ đích (table body, code…).
- `data-ui-gate-scroll-away` — header/toolbar/pager chủ đích cuộn theo.
- `data-ui-gate-footer`, `data-ui-gate-footer-flow` — footer neo đáy / footer flow theo nội dung.
- `data-ui-gate-dead-area="canvas|preview|empty"`, `data-ui-gate-dead-area-reason="..."` — miễn trừ/lý do dead area.
- `data-ui-gate-region="header|toolbar|pager|footer"` — đánh dấu chrome khi class không rõ.

## Partial / giới hạn đã biết

- Chưa chạy linter trên màn thật trong cụm này (seeded thuần +
  parity TS/JS + seeded DOM Chromium sạch/bẩn); integrator chạy
  trên màn desktop thật và xử lý
  finding/khai báo tại màn hình thật. Màn hiện có vùng cuộn lồng
  chưa khai báo (table body…) sẽ bị `scroll-region-ownership`
  bắt cho tới khi thêm `data-ui-gate-nested-scroll` hoặc sửa layout.
- Dead area ở adapter DOM là ước lượng dải trống đáy (đáy nội
  dung thật cuối cùng → đáy content-box), không phải hợp diện
  tích 2D; vùng < 240×240 và panel > 3000 phần tử con bị bỏ qua
  ở adapter. Lõi thuần nhận `deadAreaPx` đo tường minh.
- Asymmetry ở adapter DOM nhóm theo cha (hoặc `data-ui-gate-row`);
  panel kề nhau khác cha cần khai `data-ui-gate-row` mới so được.
- Header/toolbar/pager/footer ở adapter chỉ xét độ sâu ≤ 2 dưới
  panel (tránh table-header/card-footer); chrome lồng sâu hơn cần
  `data-ui-gate-region`/`data-ui-gate-footer`.
- Empty trong card lồng trong panel không so với panel (card tự
  chịu trách nhiệm qua empty-in-grid).
