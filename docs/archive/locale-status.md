# Locale VI/EN toàn app (2026-12-19)

Batch chương trình Olivia duyệt 2026-12-19, từ main `bf49af3` /
infra `e929f8e`. Frontend-only, không redeploy AWS.

## Kiến trúc

- Dictionary tập trung `frontend/src/i18n/messages.ts`: 2.209 key
  `module.tenKey` (common/design/work/hub/reports/documents/
  dashboards/form/formBuilder/bpmn/cmmn/dmn/sla/org/identity/
  modelTypes/eventRegistry/workspaceApp/assignment/api/app…),
  đủ cả VI lẫn EN.
- `frontend/src/i18n/index.ts`: store locale toàn cục, `t(key, params)`
  thay `{0}`/`{1}`, fallback EN rồi chính key; `useLocale()` cho
  React; `formatDate/Time/DateTime/Number` theo `vi-VN`/`en-US`.
- Selector VI/EN một điểm ở topbar (bỏ selector riêng của
  Event/Channel editor), lưu `localStorage['orchestrate-locale']`,
  mặc định VI, giữ sau reload.
- antd `ConfigProvider` locale `vi_VN`/`en_US` + dayjs locale đồng bộ
  (DatePicker, Pagination, Modal OK/Cancel, empty mặc định antd).
- Nhãn ở module-level const dùng getter; options antd materialize mỗi
  render để không đóng băng ngôn ngữ lúc load/cache theo identity.
- Toast/empty/error frontend, validation form, hint, aria-label,
  placeholder, menu/nav, filter, status label đều qua dictionary.
- Label form/page schema `{vi,en}` là dữ liệu model: giữ cơ chế
  `resolveLabel`, nay nhận locale toàn cục (kể cả preview builder).
  Tên model/dữ liệu người dùng/seed không dịch.

## Verify

- `tsc --noEmit` sạch; vitest 47 file / 454 test PASS, gồm
  `src/i18n/i18n.test.ts`: VI/EN cùng tập key, không key rỗng,
  placeholder khớp hai ngôn ngữ, fallback, persist, ngày/số theo
  locale.
- `npm run build` PASS.
- Chromium thật (`docs/evidence-locale/locale-check.mjs`, backend
  18084 + Vite 15175): ALL PASS, pageerror 0, mobile 390 overflow 0.
  Chuyển VI↔EN cùng màn Design/editor/Work Tasks/Reports/
  Dashboards/Documents/Hub + mobile; màn EN còn 0 ký tự tiếng Việt
  (trừ tên model/dữ liệu). Screenshot 01–16 ở
  `docs/evidence-locale/` (PNG local, snapshot push không mang binary).

## Còn sót tiếng Anh ở chế độ VI (chủ đích / giới hạn)

- Thuật ngữ chuẩn BPMN/CMMN/DMN và tên loại model/term kỹ thuật giữ
  EN cả hai ngôn ngữ: Design/Work/Hub, Workspace, Identity, Audit,
  Index, Deployment, Instance, Job, Dashboard Component, Decision
  Service, Query, Sequence, Form, Page, SLA, KPI, JSON, XML…
- Message lỗi từ backend giữ nguyên ngôn ngữ server khi frontend
  hiển thị nguyên văn (fallback/status/toast phía frontend đã theo
  locale). Backend không chạm trong batch này; muốn hết cần locale
  API/MessageSource phía server.
- Label form/page do người dùng nhập một ngôn ngữ: hiển thị như đã
  nhập (dữ liệu model, không phải UI chrome).
- Placeholder input ngày native của trình duyệt (`mm/dd/yyyy`).
