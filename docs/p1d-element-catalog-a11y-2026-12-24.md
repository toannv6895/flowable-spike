# P1 cụm D — element catalog / convention / UI Gate / a11y (2026-12-24, desktop)

Branch `p1d-20261224` từ main `3bdc842c`. Không thêm type mới;
chỉ harness kiểm tra lớp chung + sửa defect nhỏ lớp chung.
Cụm A/B/C thêm type mà thiếu một mặt catalog thì gate đỏ ngay.

## Done

### 1. Element catalog coverage test
- `frontend/src/uiGateElementCatalog.ts`: audit thuần, oracle là
  catalog chứ không phải số đếm cứng.
- `frontend/src/elementCatalogGate.test.ts`: nuôi source thật
  (schema/builder/PaletteIcons/FormBuilder/AntdFormView +
  `ComponentTypes.java`/`PageComponentTypes.java`).
- Luật: palette ⊆ union, union − palette = {hidden};
  `ALL_COMPONENT_TYPES` = union; mỗi palette type có nhóm,
  nhãn ngắn VI/EN, nhãn VI/EN, icon riêng (không fallback),
  mock canvas tường minh (default generic không tính),
  property editor (generic-only phải khai lý do, cấm khi có
  field config riêng), `variableBase` đúng phía display/input,
  cờ pageOnly khớp; runtime tường minh (case/nhánh riêng,
  default `<Input>` không tính); backend nhận type ở
  `ComponentTypes.VALUES` hoặc `PageComponentTypes.PAGE_ONLY`;
  phương trình display: frontend `DISPLAY` = backend
  `DISPLAY_VALUES` + `CONTAINER_VALUES` + `PAGE_ONLY`.
- Seeded dương: type giả `savedView` thiếu mặt bị bắt đủ
  mock/runtime/backend/icon/nhóm/nhãn ngắn/property;
  display lệch phương trình bị bắt.
- Hiện trạng đo được: 72 palette + hidden, adapter 73,
  backend form 70 + page-only 3 (datatable/kpi/scopeDetail).

### 2. Convention spec cho type P1 mới
- `frontend/src/uiGateElementSpec.ts`: thêm slot spec cho
  16 type P1 (savedView, activityTimeline, approvalChecklist,
  importWizard, auditDiff, notificationCenter, cardList,
  smartInput, barcode, mapPicker, unitDuration, codeEditor,
  miniChart, orgChart, chatThread, a11yToolbar), kind = tên
  type, neo start/value/end, icon theo trạng thái dùng tên
  CanonicalIcon sẵn có (filter/upload/bell/pin/send/gear…).
- `P1_ELEMENT_CONVENTIONS`: category display/input, hình giá
  trị bind (display = none, không payload), empty state,
  yêu cầu aria từng type. Test ép display ⇒ value `none`.
- `tools/ui-gate/element-convention-rule.js`: mirror SPEC;
  test chống drift TS ↔ JS.

### 3. UI Gate rules check
- Panel-fill: `uiGatePanelFill` + `tools/ui-gate/panel-fill-rule.js`
  đã có; test seeded âm/dương + chống drift selector.
- Control-part: `evaluateElementConvention` seeded thêm kind
  P1 (savedView clear neo end + icon chevron, smartInput chuẩn).
- Empty-in-grid mới: `frontend/src/uiGateLayoutRules.ts`
  (`evaluateEmptyInGrid`: tràn container, lệch tâm khi empty là
  nội dung duy nhất, dung sai max(24px, 10% cạnh); empty kèm
  nội dung khác không ép căn giữa) +
  `tools/ui-gate/empty-in-grid-rule.js` linter DOM cùng luật,
  selector chống drift bằng test. CSS lớp chung empty-state
  căn giữa được chốt bằng test.

### 4. Accessibility audit harness
- `frontend/src/uiGateA11y.ts`: tương phản WCAG (hex/rgba
  composite), `auditContrast` theo kind text/large/non-text;
  `auditFocusAndAria` (tabIndex dương/trùng, aria-hidden vẫn
  focus, tương tác không tên truy cập, img thiếu alt, input
  không label, disclosure thiếu aria-expanded, role tương tác
  không handler phím).
- `frontend/src/a11yGate.test.ts`: cặp token thật đạt AA
  (text 13.33:1, muted/placeholder 6.39:1, primary 5.36:1,
  success 5.37:1, danger 6.15:1, warning 6.84:1, frame
  non-text 3.06:1); seeded dương/âm focus/aria; chốt lớp
  chung: focus ring `:focus-visible` 2px teal, switch có
  aria-label từ nhãn field, palette icon aria-hidden,
  không tabIndex dương cứng trong runtime/builder/P0 field.

### 5. Defect nhỏ lớp chung đã sửa
- CanvasMock thiếu case tường minh cho 6 type, rơi default
  generic (label/placeholder, không hook spec): `text`,
  `iframe`, `pdfViewer`, `scopeDetail`, `validationPanel`,
  `work-action`. Đã thêm case dùng MockControl/MockPart +
  CanonicalIcon đúng nghĩa (validationPanel = warning,
  xem/nhúng/chi tiết = eye, work-action = nút như button).

## Partial / nợ đã ghi (không vá trong cụm QA)
- Tương phản nợ có sàn đo trong test, tụt sàn là đỏ:
  `borderSubtle` trên trắng 1.30:1 (viền trang trí; khung
  thật dùng frame 3.06:1), chữ trắng trên `successFill`
  3.46:1 và `warningFill` 2.58:1 (fill đặc legacy; chữ trạng
  thái dùng token success/warning đạt AA). Sửa token là
  quyết định thị giác riêng.
- `signature` chỉ có property editor chung (không field
  config riêng) — khai trong `CATALOG_GENERIC_PROPERTY_ONLY`.
- Harness a11y/layout là logic thuần + seeded + chốt source;
  đo DOM thật (focus order thật, empty căn giữa trên màn thật)
  cần linter chạy trên stack desktop 1440x900 ở vòng retest,
  chưa chạy trong cụm này.

## Blocked
- Không. Screenshot harness không thuộc cụm D (không thêm
  type/màn mới); mock sửa nhỏ được phủ bằng catalog gate.

## Kết quả chạy (EC2, worktree p1d-20261224)
- Gate mới + liên quan: elementCatalogGate 5, a11yGate 6,
  uiGateLayoutRules 9, elementConventionGate 8,
  builder + antdAdapter + elementSweepGate — tổng 89 test pass.
- `tsc --noEmit` pass; `vite build` pass (outDir /tmp, đã xoá).
- Không chạy được do môi trường symlink node_modules chuỗi
  (module resolution diagram-js): `paletteGate.test.ts`
  fail mức suite, 0 test chạy; không liên quan diff cụm D.
- Fail có sẵn trên main `3bdc842c`, ngoài diff cụm D:
  `designSystem.test.ts` DC-6 ×2 (font-size .5 trong
  styles.css; diff styles.css của cụm D = 0).

## Cách chạy
```bash
cd frontend
npx vitest run src/elementCatalogGate.test.ts \
  src/a11yGate.test.ts src/uiGateLayoutRules.test.ts \
  src/elementConventionGate.test.ts
npx tsc --noEmit
```
