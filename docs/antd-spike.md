# Spike Ant Design + ProComponents SchemaForm (branch spike-antd)

Ngày: 15/12/2026. Bản copy riêng `flowable-spike-antd`, entry riêng
`frontend/spike.html` -> `src/antdspike/` (adapter 447 LOC + panel demo
170 LOC). Schema riêng vẫn là nguồn sự thật; adapter dịch sang
BetaSchemaForm columns. Backend không sửa; submit/datasource/page data
dùng API thật hiện có (backend chạy port 18081, frontend preview 5175
vì 5174 bị spike song song dùng; đã dừng, port sạch).

## Version / license (đo thật)

- `antd@6.7.4` MIT, peer react >= 18.
- `@ant-design/pro-components@3.1.16-2` MIT — **bản beta** (dist-tag
  `beta`), peer `antd ^6.0.0`, react >= 18. Bản latest 2.8.10 chỉ nhận
  antd ^4.24.15 || ^5.11.2. Tức antd 6 + ProComponents hiện chỉ có beta.
- `react@19.3.1` cài sạch sau khi gỡ amis/mobx (React 19 xung đột
  mobx-react-lite 2.2.2 của amis — lỗi ERESOLVE thật khi thử cài).
- BetaSchemaForm tự ghi trong code: "vẫn là beta, API có thể thay đổi".

## Đã kiểm chứng (browser Chromium thật, backend thật)

13/13 PASS bộ chính + 5/5 bộ bổ sung, screenshot `docs/evidence-antd/`
01-09 (PNG local, snapshot GitHub không push binary):

- Form Loan tải definition từ backend, render đủ field lõi, badge/
  progress/image, span 6 hai cột (grid + colProps + width 100%).
- visibleWhen/requiredWhen: dependency column evaluate cây điều kiện
  bằng JS trực tiếp (không dịch DSL); collateral hiện khi amount >
  100000, Approve bị chặn khi thiếu required.
- Outcome: Approve validate rồi submit thật (submissionId, variables
  gồm document metadata + confirmed); Reject bỏ validation submit thật.
- Datasource masterData qua `request` (options Sản xuất/Bán lẻ/Dịch vụ);
  serviceRegistry/dataObject cùng cơ chế request (chưa test SR thật vì
  stub bị sandbox chặn như amis).
- User picker custom (formItemRender + Select + /api/identity) có
  options thật; upload customRequest thật, file vào backend, metadata
  vào payload; subform formList thêm dòng; richText/signature custom
  tối thiểu đã viết (chưa có trong seed Loan nên chưa test browser).
- Wizard StepsForm (layoutType StepsForm): chặn Next khi bước 1 thiếu
  required — validate từng bước có sẵn, hơn amis hiện tại.
- ProTable page SLA definitions: data thật từ /api/pages/.../data,
  search keyword + pagination + sorter server qua request params.
- i18n vi_VN sẵn của antd/pro: placeholder "nhập dữ liệu", "Vui lòng
  chọn", nút Sau/Tìm kiếm/Làm lại, pagination tiếng Việt; toggle EN
  sạch, không chữ Trung ở cả hai locale. Không phải tự dịch dictionary
  như amis (~170 khóa).
- Vitest adapter 4/4 (condition evaluator, dependency columns, formList,
  normalize submit values).

## Số đo

- Bundle: chunk spike raw 1.677.229 B, **gzip 539.207 B**; toàn dist
  1.975.622 B, tổng gzip mọi asset 638.717 B, 34 file (nhiều chunk lazy
  valueType không dùng: Cascader/TreeSelect/ColorPicker...).
  So amis: chunk form gzip ~756 KB + CSS gzip ~207 KB, dist ~9,78 MB.
  Antd nhẹ hơn rõ, nhưng không nhẹ như kỳ vọng 90-460 KB của research
  vì ProComponents beta kéo toàn bộ valueType registry.
- Build: 23-80s tùy cache (lần đầu 80s, sau 23-35s) — chậm hơn amis
  (~30s) ở lần đầu, tương đương khi cache ấm. Heap mặc định pass.
- LOC adapter 447 (gồm picker/richText/signature custom + condition
  evaluator + normalize), panel demo 170. Adapter amis hiện 1017 LOC
  cho 44 component; adapter antd mới phủ nhóm lõi + display + container
  cơ bản, chưa phủ hết 44 type (tabs mới placeholder, list/query/chart/
  modal/accordion sâu chưa làm).

## Vướng mắc phát hiện khi spike (quan trọng)

1. **Beta API lệch tài liệu cũ:** custom renderer phải dùng
   `formItemRender(text, props, dom)`, không phải `renderFormItem`
   (bị bỏ qua lặng lẽ, field render thành text input). Binding dùng
   `name`, không phải `dataIndex` (thiếu name thì values rỗng khi
   submit). Cả hai đều không có lỗi cảnh báo.
2. **ProComponents cho antd 6 chỉ có beta 3.1.16-2**, API có thể đổi;
   chọn antd 5 + pro 2.8.10 stable thì lùi một major antd.
3. Grid span cần thêm `width: '100%'` mới đúng bề rộng; mặc định field
   bị khóa bề rộng md.
4. Checkbox/upload phải để Form.Item tự inject checked/fileList;
   set tường minh làm hỏng toggle/hiển thị file.
5. Tabs không có trong SchemaForm: biến con phẳng trong tab cần giải
   pháp riêng (render field thật trong Tabs qua form instance), chưa
   chứng minh được trong spike.
6. Entry spike build riêng; App hiện tại (amis panels) không build
   được trên branch này vì đã gỡ amis/mobx — chuyển đổi thật phải thay
   AmisFormView/builder preview/Work form cùng lúc, không chạy song
   song hai renderer trong một bundle dễ dàng (React 18 vs 19).

## Kết luận go/no-go

**Go có điều kiện** — ứng viên thay amis khả thi nhất về phủ Form+Page
một hệ (SchemaForm + ProTable), React 19, i18n vi_VN sẵn, bundle nhẹ
hơn, wizard validate từng bước có sẵn. Điều kiện: chấp nhận
ProComponents beta cho antd 6 (hoặc chốt antd 5 stable), và spike bổ
sung tabs/list/query/chart/modal trước khi cam kết toàn bộ 44 type.

Công chuyển đổi ước từ số đo: adapter mở rộng đủ 44 type + thay
AmisFormView/builder preview/Work + test lại browser toàn bộ ước
**3-5 tuần-người** như research; phần lõi đã chứng minh trong spike
này là ~1/3 quãng đường. Schema/backend/builder kéo-thả giữ nguyên.
