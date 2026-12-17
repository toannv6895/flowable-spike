# Browser evidence — canvas overflow fix (17/12/2026)

## Lỗi Olivia chỉ ra

Ảnh `evidence-page-form-unify/05-design-page-editor.png` và
`evidence-datatable-depth/05-design-page-editor.png`: trên canvas Design
Operations Dashboard Page, subform "Ghi chú nhanh" bị đẩy sát rìa phải,
tabs "Dữ liệu" gần như nằm ngoài canvas (chỉ thấy mép "T..."), không thấy
tab SLA/Task. Đính chính: claim "canvas không tràn ngang" ở batch datatable
depth chưa đúng — batch đó mới giảm tràn, chưa hết.

## Root cause (đo DOM trước fix)

Seed span hợp lệ (12; 6+6; 4+4+4; 6+6; 12) — không phải lỗi dữ liệu.
Wrapper container lồng trong `FormBuilder.tsx` dùng `flexBasis: '100%'`
trong khi `.builder-item` là flex-column + `flex-wrap: wrap`: flexBasis
100% theo chiều dọc là chiều cao, cộng label/mock vượt chiều cao item nên
flex-wrap đẩy wrapper thành cột thứ hai ở rìa phải. Đo trước fix: nested
tabs bắt đầu tại x=650/662 của canvas, item con tràn phải tới +264px;
subform nested tràn +101px.

## Fix generic

- Wrapper container (subform/panel/modal, masterDetail, tabs/wizard/
  accordion) dùng class `builder-nested-wrap { width: 100% }`.
- `.builder-item { flex-wrap: nowrap; min-width: 0 }`, mọi con
  `min-width: 0; max-width: 100%`, nested `width: 100%; overflow-x: hidden`.
- Label/mock/badge/button/link dài không khoảng trắng: `overflow-wrap:
  anywhere`; mock input bỏ `min-width: 130px` cứng.
- Toolbar nổi gói trong item (`max-width: calc(100% - 16px)`, wrap).
- Nút runtime/preview label dài ngắt dòng trong cột (`.ant-form .ant-btn`).
- Regression unit test `frontend/src/components/canvasOverflow.test.ts`
  khóa pattern; script DOM thật `canvas-overflow-check.mjs` trong thư mục này.

## Ma trận kiểm chứng (Chromium thật, backend + frontend preview)

Script tự seed `canvasMatrixPage` (80 component) + `canvasMatrixForm`
(78 component): input/selection/display/datatable/kpi/chart/container
(panel/tabs/accordion/wizard/modal/subform/masterDetail, lồng 2-3 cấp)/
button/action/list/person/attachment/richText, span 3/4/6/8/12 + offset,
label dài không khoảng trắng, datatable 10 cột. Đo mọi `.builder-item`
bounding box trong canvas (dung sai 2px), canvas `scrollWidth <=
clientWidth`, chọn tabs kiểm toolbar nổi trong canvas.

| Case | Canvas | Items | Tràn |
|---|---|---|---|
| Seed dashboard desktop 1440 Fit | 662 = scroll 662 | 13 | 0 |
| Seed dashboard desktop 100% | 662 = scroll 662 | 13 | 0 |
| Seed dashboard hẹp 900 Fit | 470 = scroll 470 | 13 | 0 |
| Matrix Page desktop Fit/100% | 662 = scroll 662 | 80 | 0 |
| Matrix Page hẹp 900 Fit | 470 = scroll 470 | 80 | 0 |
| Matrix Form desktop Fit/100% | 662 = scroll 662 | 78 | 0 |
| Matrix Form hẹp 900 Fit | 470 = scroll 470 | 78 | 0 |

Pageerror 0. Screenshot: `01-seed-dashboard-canvas.png`,
`02-matrix-page-canvas.png`, `03-matrix-form-canvas.png` (PNG local,
snapshot push không mang binary). Vitest 269/269 (thêm 3 regression),
`tsc --noEmit` sạch, build OK. Không đụng backend nên không chạy lại mvn.
