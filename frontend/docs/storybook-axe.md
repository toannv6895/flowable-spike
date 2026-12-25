# Storybook + axe gate (executable specification)

Đợt Sailwind learnings 2026-12-25, lát storybook-axe. Hợp đồng:
architect/QA mục 2.6 + 4.1 + 4.4. Story là đặc tả chạy được của
primitive `src/ui/*` và element đại diện mỗi kind; axe là cổng cứng
trên Chromium thật.

## Lệnh

```bash
npm run storybook          # dev server, desktop 1440x900, toolbar VI/EN
npm run build-storybook    # bản tĩnh storybook-static/ (không commit)
npm run axe:gate           # build-storybook + axe mọi story, violation = fail
npm run stories:docs       # sinh docs/story-catalog.generated.md
node scripts/axe-gate.mjs --screenshots <dir>            # chụp 1440x900 + manifest sha256
node scripts/axe-gate.mjs --screenshots <dir> --golden <dir-golden>  # so golden
```

CI cần Chromium một lần: `npx playwright install chromium`
(hoặc đặt `CHROMIUM_PATH` trỏ Chromium có sẵn).

## Adopt-vs-build (tham khảo trước khi tự tạo)

| Hạng mục | Quyết định | License / maintenance / bundle / bảo mật |
|---|---|---|
| Storybook 10.6.11 (`storybook`, `@storybook/react-vite`, `addon-a11y`, `addon-docs`) | Adopt dev-only, pin exact | MIT, hệ addon/test lớn nhất, release đều. Bản 11.1.0 đòi Node ≥22.12 trong khi máy/CI hiện Node 20.20.2 nên pin 10.6.11 (Node ≥20.16); nâng Node thì nâng Storybook cùng đợt. Dev-only: không vào bundle production (đo diff ở báo cáo lát). Không chạy code ngoài, story chỉ render component nội bộ với dữ liệu giả. |
| axe-core 4.14.1 | Adopt dev-only, pin exact | MPL-2.0 (file-level copyleft chỉ khi sửa chính axe-core; ở đây dùng nguyên bản làm công cụ test). Deque duy trì, rule WCAG 2.0/2.1/2.2. Tiêm vào trang story trong Chromium thật. |
| `@axe-core/playwright` 4.14.1 | Không adopt đợt này | MPL-2.0 nhưng bản 4.14.1 đòi Node ≥22.12; wrapper chỉ tiêm axe-core + gom kết quả nên script cổng tiêm trực tiếp axe-core, ít dependency hơn. Xét lại khi nâng Node. |
| Ladle | Không adopt | MIT, nhẹ và nhanh hơn, React-only; hệ addon a11y/docs và maintenance nhỏ hơn Storybook, không có lợi thế đủ để đánh đổi chuẩn CSF + addon-a11y. |
| Histoire | Không adopt | MIT, mạnh cho Vue/Svelte; React là phụ, bản ổn định chậm, đòi Vite mới hơn. |
| Harness vitest hiện có | Giữ, bổ sung chứ không thay | Vitest hiện tại không có DOM layout thật (không jsdom/testing-library trong cây) nên không đo được contrast/focus/panel-fill. Axe trong jsdom phải tắt color-contrast, cho cảm giác an toàn giả. Vitest vẫn giữ cổng logic thuần: miễn trừ S14, phủ sóng, ma trận state (`src/stories/axeGate.test.ts`). |
| Playwright 1.66.1 | Adopt dev-only, pin exact | Apache-2.0, Microsoft duy trì. Chỉ lái Chromium cho axe/screenshot/keyboard; không vào bundle production. |

Phần tự tạo còn lại (lõi riêng, không có giải pháp sẵn khớp):
ma trận state + fixture ugly-data VI/EN, luật miễn trừ theo story,
đo phủ sóng x/97 đối chiếu PALETTE, hook screenshot/golden manifest,
catalog story sinh từ index. Cơ học khó (render workshop, rule axe,
lái trình duyệt) đều adopt qua adapter mỏng.

## Luật cổng

- Axe violation = fail. Miễn trừ chỉ theo từng story trong
  `src/stories/axe-exemptions.json`, bắt buộc `storyId` + `rule` +
  `reason` + `issue` + `expires` (YYYY-MM-DD). Toàn cục (`*`),
  thiếu trường, hết hạn, trùng, hoặc thừa (không còn violation
  tương ứng) đều làm cổng đỏ (seeded defect S14).
- Tag story: `keyboard-check` (cổng bấm Tab, focus phải nhìn thấy
  qua outline/box-shadow trên Chromium thật), `overlay-open`
  (overlay bắt đầu đóng, cổng bấm trigger rồi mới đo hộp thoại).
- Giới hạn: axe tự động chỉ bắt một phần WCAG. Axe xanh không
  đồng nghĩa đạt WCAG hay UI ≥ 9. Tương phản token do
  `uiGateA11y.ts`/`a11yGate.test.ts` đo; bố cục, panel-fill,
  alignment và điểm UI do UI Gate trên Chromium thật + critic chấm
  kèm screenshot. `incomplete` của axe được ghi vào báo cáo JSON
  để người xét, không tự tính là pass/fail.
- Fixture chỉ dùng dữ liệu giả; không dữ liệu bản ghi thật, không
  thông tin đăng nhập trong story/screenshot.

## Phủ sóng

Primitive `src/ui/*`: 8/8 có story cạnh component (Btn, IconBtn,
Chip, Field, TextField, SelectField, TextAreaField, CheckboxField)
với state empty/one/many/ugly/readonly/disabled/error/loading/
VI/EN/keyboard tuỳ bản chất control.

Element: phủ 18/97 đợt đầu (đại diện mỗi kind
field/item/container/display/action); phủ đủ 97 là đợt nối tiếp.
Sau hợp nhất integrator (2026-12-25): ma trận state suy ra từ
`states` của Element Registry (`src/stories/storyStates.ts`, tên
canonical `ugly-data`/`filled`; `loading` là state cấp story khai
riêng một chỗ), mẫu số + danh sách 79 element chưa phủ suy ra từ
`REGISTRY_PALETTE` (`src/stories/coverage.ts`), test đối chiếu hai
chiều với PALETTE + registry + nội dung story. `reduced-motion`
(mục 4.1) chưa có trong registry lẫn story: carry-over.

## Finding axe thật lần chạy đầu (2026-12-25)

Cổng bắt 3 lỗi sản phẩm thật, đã ghi miễn trừ theo story kèm hạn
2027-03-25 trong `axe-exemptions.json`, không vá lặng trong story:

- `SAILWIND-D-01` `aria-progressbar-name`: element `progress`
  render antd `Progress` không gắn `aria-label` từ label element
  (2 story display). Sửa ở renderer element.
- `SAILWIND-D-02` `color-contrast`: badge `info` dùng antd `Tag`
  màu cyan, chữ dưới AA. Sửa ở token/adapter badge.
- `SAILWIND-D-03` `color-contrast`: mô tả dưới field (antd Form
  extra) màu chữ mờ dưới AA. Sửa ở token/fieldwrapper.

Hết hạn mà chưa sửa thì cổng đỏ lại theo đúng luật S14.

Trạng thái sau hợp nhất FieldWrapper (axe Chromium thật
2026-12-25, 82 story): `SAILWIND-D-01` đã hết (progress gắn
`aria-label` từ label) và `SAILWIND-D-02` đã hết (badge chuyển
sang StatusText icon + chữ, bỏ Tag cyan) — cổng báo miễn trừ thừa
nên integrator đã xoá 3 miễn trừ D-01/D-02. `SAILWIND-D-03` còn
thật (mô tả dưới field vẫn dưới AA) nên giữ 1 miễn trừ hạn
2027-03-25; không vá lặng bằng đổi token trong đợt hợp nhất.

## Thay đổi package.json để integrator gom

Chỉ `devDependencies` pin exact + script, không dependency runtime:

```json
"scripts": {
  "storybook": "storybook dev -p 6006",
  "build-storybook": "storybook build",
  "axe:gate": "npm run build-storybook && node scripts/axe-gate.mjs",
  "stories:docs": "node scripts/generate-story-docs.mjs"
},
"devDependencies": {
  "@storybook/addon-a11y": "10.6.11",
  "@storybook/addon-docs": "10.6.11",
  "@storybook/react-vite": "10.6.11",
  "axe-core": "4.14.1",
  "playwright": "1.66.1",
  "storybook": "10.6.11"
}
```

`package-lock.json` sinh lại bằng `npm install` sau khi gom các lát;
không sửa tay lockfile. `storybook-static/` là bản sinh, đã thêm
vào `.gitignore` của frontend nếu chưa có.
