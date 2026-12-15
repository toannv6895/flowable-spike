# Spike amis cho Form/Page — báo cáo

Ngày: 15/12/2026. Mục đích: kiểm chứng amis (Baidu) làm renderer sau lớp adapter
trước khi cam kết cho Form Engine parity.

## Đã làm

- Cài `amis@6.13.0` (license Apache-2.0 xác nhận từ package.json) +
  `mobx`/`mobx-react-lite` (amis import nhưng không khai đủ dependency —
  thiếu là build fail `mobx-react-lite`).
- Schema tối thiểu của mình (`frontend/src/formspike/schema.ts`): component tree
  stencil-like, binding `variable`, `visibleWhen`/`requiredWhen` là biểu thức trần,
  `outcomes`, datasource static/masterData; page schema với columns/filter.
- Adapter (`frontend/src/formspike/adapter.ts`): schema của mình → amis schema.
  Điều kiện dịch thành `visibleOn`/`requiredOn` dạng `${amount > 100000}`;
  outcome thành button submit, outcome phụ set biến `outcome` rồi submit;
  select master data dùng `source` API autocomplete.
- Form Loan mẫu: applicant (text, required), amount (number), loan type
  (select từ master data `businessTypes` qua API thật), collateral hiện + bắt buộc
  khi amount > 100,000, outcome Approve/Reject ghi payload hiển thị trên UI
  (chặn tại fetcher, chưa nối backend).
- Page datatable mẫu: amis CRUD trên API thật `/api/sla/definitions`,
  filter keyword, sort cột, pagination. API trả toàn bộ danh sách nên
  filter/sort/paginate làm phía client trong fetcher; identity header
  (X-Tenant/X-User/X-Groups) gắn như api client hiện tại.
- Tab "Form spike" trong frontend, lazy-load để tách chunk amis khỏi bundle chính.

## Kết quả build và bundle

- `npm run build` **fail OOM** ở heap Node mặc định (2 GB) khi bundle amis;
  pass với `NODE_OPTIONS=--max-old-space-size=4096`, thời gian build ~1m18s.
- `dist` tổng **20 MB**. Chunk FormSpikePanel **2,58 MB** (gzip 734 KB),
  cộng nhiều chunk phụ amis kéo theo (editor.main 2,5 MB, Tinymce 1,5 MB,
  echarts-wordcloud 1,1 MB, exceljs 940 KB, xlsx 430 KB...) dù spike chỉ dùng
  form + CRUD. Lazy-load giữ bundle chính nhỏ, nhưng người dùng mở tab form
  sẽ tải vài MB.
- Chưa thử `amis/minimal` + đăng ký renderer chọn lọc; đó là hướng giảm bundle
  cần spike tiếp nếu đi tiếp với amis.

## Cái amis làm sẵn được

- Form renderer: input-text/number/textarea/select/hidden, required,
  visibleOn/requiredOn theo biểu thức, validation, submit payload.
- Select datasource từ API (`source`), response chuyển qua fetcher.
- CRUD: bảng, filter form, sort cột, pagination, trạng thái loading.
- Theme cxd + helper CSS + iconfont nạp sẵn; giao diện nhất quán, không watermark.
- Fetcher tùy biến là điểm tích hợp tốt: gắn identity header, chuyển response
  backend sang định dạng `{status, data}` amis mong đợi.

## Điểm vướng

- **Bundle/build:** như trên — OOM build mặc định, dist 20 MB, nhiều chunk
  không dùng tới. Cần minimal import + chọn renderer, hoặc chấp nhận lazy chunk lớn.
- **Dependency thiếu:** phải tự cài mobx/mobx-react-lite; cảnh báo punycode externalized.
- **Docs tiếng Trung:** tra cứu component/props chủ yếu qua docs Trung và đọc
  type definitions trong package; spike này dựa nhiều vào `.d.ts`.
- **Theme:** cxd khác design system hiện tại; CSS amis (cxd.css + helper.css)
  nạp toàn cục, có thể xung đột style app chính — cần kiểm tra thị giác trên máy thật.
- **Outcome không phải khái niệm gốc:** phải mô phỏng bằng hidden field +
  setValue + submit; validation khi Reject vẫn chạy như Approve
  (chưa xử lý ignoreValidation theo outcome như Flowable).
- **Condition/binding:** biểu thức trần của mình dịch sang `${...}` khá thẳng,
  nhưng cây điều kiện builder của Flowable (AND/OR lồng nhau, flw.* helper)
  sẽ cần bộ dịch biểu thức riêng, chưa kiểm chứng ở spike này.
- **Chưa kiểm chứng:** custom renderer (user/group picker, sub-form/repeat,
  datasource Service Registry/query), amis-editor tích hợp Design,
  i18n nhãn form, chạy thật trên trình duyệt (sandbox không mở được localhost;
  build pass là bằng chứng hiện có, cần Olivia chạy thử trên máy).

## Effort thực tế

Spike gọn trong một buổi: phần lớn thời gian là cài package (358 packages),
xử lý build OOM và viết adapter/fetcher; bản thân form + CRUD schema rất ngắn.
Adapter + schema của mình khoảng 200 dòng; panel + fetcher khoảng 110 dòng.

## Khuyến nghị

**Go có điều kiện** cho renderer Page/datatable và form task cơ bản, với ba việc
phải làm trước khi cam kết dài hạn:

1. Spike `amis/minimal` + renderer chọn lọc để kéo bundle xuống mức chấp nhận được
   và build không cần heap 4 GB.
2. Olivia chạy thử tab Form spike trên máy thật: kiểm tra theme xung đột,
   outcome Reject, collateral ẩn/hiện, CRUD filter/sort.
3. Spike custom renderer một component đặc thù (user/group picker hoặc sub-form)
   để đo độ khó mở rộng.

Phần vẫn phải tự xây cho parity dù dùng amis: schema + adapter + bộ dịch điều kiện,
outcome semantics đầy đủ, datasource SR/query/master data chuẩn hóa,
custom component đặc thù, builder Design (amis-editor chưa đánh giá),
i18n, và API contract form runtime phía backend.
