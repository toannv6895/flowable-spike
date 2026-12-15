# Migration Form Engine: amis → antd + ProComponents

Ngày: 15/12/2026. Branch `spike-antd`. Olivia đã quyết chuyển sang
antd + ProComponents sau spike so sánh với SurveyJS/amis.

## Đồng bộ trước migrate

Bản copy `flowable-spike-antd` đã đồng bộ backend/schema/builder với
branch `form` tại 76ae60c (44 component palette + hidden = 45 type)
trước khi migrate; diff `src/` backend và `frontend/src` chỉ còn thư mục
spike. Schema riêng vẫn là nguồn sự thật, backend/builder kéo-thả/page
builder giữ nguyên logic.

## Đã làm

- Renderer mới: `frontend/src/components/AntdFormView.tsx` (form runtime,
  outcome, container, custom field) + `AntdDisplay.tsx` (ProTable page/
  list/query/masterDetail, gallery/PDF/chart) +
  `frontend/src/formspike/antdAdapter.ts` (payload/condition/script thuần).
- Phủ đủ 45 type: lõi input, select/multiSelect/checkboxGroup/radio
  datasource static/masterData/serviceRegistry/dataObject, userPicker/
  groupOfPeople qua /api/identity, file upload thật, richText/signature
  custom giữ lại, subform repeat + không repeat, panel/tabs/accordion/
  modal/wizard (validate từng bước), heading/label/divider/image/badge/
  progress/alert/blankSpace/textDisplay/textList/iframe sandbox,
  actionButton script literal + service, chart SVG, validationPanel,
  task/process/case list mở Work item, queryTable, documentGallery,
  pdfViewer, masterDetail.
- Condition tree + flw.* evaluate trực tiếp JS (wizard.ts), visible/
  required/enabled, ignored/disabled semantics, layout span/offset lưới
  24 cột antd (span×2), labelPosition/tooltip/description/tabIndex.
- Outcome: Approve validate + focus lỗi đầu, Reject ignoreValidation;
  submit `{outcome, variables}` tới form/task/start/scope URL như cũ,
  handler báo submission/problems về panel.
- Page datatable ProTable: backend pagination/filter keyword/sort +
  multi-sort phụ, export CSV toàn bộ, polling, cell badge/link.
- Builder/page builder preview bằng renderer antd; Work mở form
  task/scope/start bằng renderer antd.
- Gỡ amis/mobx hoàn toàn: xóa adapter amis, CustomRenderers, UserPicker,
  amis-locale/selective/theme, condition dịch DSL, entry spike.
  `package.json`: react/react-dom 19.3.1, antd 6.7.4,
  @ant-design/pro-components 3.1.16-2 (beta cho antd 6, MIT), dayjs.
  Không còn dependency amis/mobx.
- i18n: ConfigProvider vi_VN/en_US cho form + page/list/query (pagination
  ProTable hết tiếng Trung), label schema {vi,en} như cũ, theme tối.

## Kiểm chứng thật

- vitest **55/55** (antdAdapter 11 test mới: payload/condition/44+1 type/
  script/sort/parse/classify; builder/pageBuilder/work giữ lại phần
  không phụ thuộc amis).
- mvn test **133/133** backend không vỡ.
- `npm run build` pass heap mặc định ~15s; dist **2,16 MB**, tổng JS
  gzip ~696 KB (amis trước: dist ~9,78 MB, chunk form gzip ~756 KB +
  CSS ~207 KB).
- Browser Chromium thật + backend thật, screenshot
  `docs/evidence-antd/10–17` (PNG local):
  - Bộ chính **11 PASS / 0 FAIL**: form Loan render, không chữ Trung,
    gõ tiếng Việt, Reject bỏ validation, page ProTable, builder palette
    + preview, Work task list, không pageerror.
  - Bộ component giàu **12 PASS / 0 FAIL**: taskList, queryTable, chart,
    gallery, tabs, accordion, wizard, richText, masterDetail render dữ
    liệu thật; wizard Next bị chặn khi thiếu required; không chữ Trung,
    không pageerror.
- Stack đã dừng, port sạch.

## Partial / rủi ro còn lại

- ProComponents 3.1.16-2 là **beta** cho antd 6; API có thể đổi. Phương
  án lùi: antd 5 + pro 2.8.10 stable (chưa spike lại sau migrate).
- Chưa chạy lại toàn bộ 45+8 test browser của amis (mobile, form 100
  component, datatable 100 dòng, claim, case scope submit qua UI);
  bộ chính + component giàu đã phủ luồng cốt lõi.
- actionButton service gọi thật vẫn BLOCKED trong sandbox (backend→stub
  bị chặn) như trước, cần máy Olivia kiểm chứng.
- DatePicker/Slider/Upload đã nối contract; upload qua UI chưa test lại
  bằng chuột thật trong đợt này (API seed upload PASS, spike trước đã
  test upload UI PASS).
- Chunk antd/ProComponents vẫn kéo valueType lazy không dùng
  (Cascader/TreeSelect/ColorPicker) do ProTable registry.
