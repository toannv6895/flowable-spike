# Define field-first — lát A2 (2026-12-24)

Hướng chốt: core generic cấp khả năng; Design Biểu mẫu/Trang mẫu/
BPMN/CMMN/DMN là define chính. Lát này **không dựng builder riêng**:
chỉ bổ sung/cập nhật field thuộc tính trên element hiện có, cộng một
element bản ghi tối thiểu vì trước đó không có element nào mang được
mặt bản ghi (danh sách/chi tiết/hành động/Excel/báo cáo/in/số dư/
lịch sử) trong Biểu mẫu/Trang mẫu. Loại bản ghi, hành động, báo cáo,
mẫu in vẫn là model Design; element chỉ giữ field tham chiếu và có
lối mở nhanh tới định nghĩa loại bản ghi
(`#/design/recordType/<typeKey>`).

## Đã có sẵn trước lát này (giữ nguyên, không làm lại)

- Regex validation: `validations[]` type `pattern` (full-match,
  chặn pattern dài/nested-quantifier phía server, message VI/EN),
  cùng min/max/minLength/maxLength/email/url/custom.
- Event: `onChange[]` cho input, `actions[]` + confirm +
  permissionGroups + responseMapping cho nút, chuỗi FormAction
  script/assign/service/event/createInstance/navigation/reload.
- Giá trị: `defaultValue` (tĩnh hoặc `{{expr}}`), `computed`
  (biểu thức an toàn, server ghi đè khi submit).
- Datasource chọn lựa/bảng: static/masterData/serviceRegistry/
  dataObject/queryModel; datatable/kpi/scopeDetail trên Trang mẫu.
- Component bản ghi sẵn có: danh sách/chi tiết (recordreports),
  nút hành động (recordactions), Excel xuất/nhập (recordexcel),
  chạy báo cáo + in (recordreports), API số dư/lịch sử
  (`/api/records/{typeKey}/instances/{id}/balances|history`).

## Bổ sung trong lát này

### Field thuộc tính

- `validations[].pattern`: editor thêm thử mẫu tại chỗ + báo mẫu
  không hợp lệ ngay khi soạn (compile cùng luật runtime).
- Event mới `onBlur[]` / `onFocus[]` (input) và `onClick[]`
  (input/link/element bảng-chi tiết-bản ghi; nút giữ `actions[]`).
  Cùng chuỗi FormAction, cùng guard chống vòng lặp qua runActions.
- `valueSource` — nguồn cập nhật giá trị, một field chọn loại:
  - `static`: giá trị tĩnh, đồng bộ `defaultValue`.
  - `variable`: từ biến form khác, đồng bộ `computed`, chỉ đọc.
  - `expression`: biểu thức an toàn, đồng bộ `computed`, chỉ đọc.
  - `record`: nạp data của một bản ghi (API thật) vào biến, chỉ đọc,
    cập nhật khi id bản ghi đổi.
  - `recordField`: nạp một trường của bản ghi, chọn trường theo
    nhãn trong định nghĩa loại bản ghi.
  Definition cũ chỉ có `defaultValue`/`computed` được suy ra nguồn
  tương ứng trong editor, không cần migrate.
- `recordBinding` trên element hiện có `datatable`, `list`,
  `masterDetail`, `scopeDetail`, `queryTable`, `dataObjectTable`,
  `button`, `link` và element mới `record` (palette nhóm Dữ liệu,
  icon + nhãn ngắn "Bản ghi/Record", cả Biểu mẫu và Trang mẫu):
  - `view`: list / detail / action / excelExport / excelImport /
    report / print / balances / history.
  - `typeKey` (trừ report), `recordIdVariable` hoặc `recordId`
    tĩnh/`{{variable}}` (view theo bản ghi), `actionKey` (lọc một
    hành động; trống = mọi hành động khả dụng), `reportKey`,
    `printTemplateKey`.
  - Chọn loại bản ghi/hành động/báo cáo/mẫu in/trường từ API thật
    theo nhãn VI/EN; gõ tay key vẫn được. Lối mở nhanh "Mở loại
    bản ghi" nhảy tới định nghĩa trong Design.
  - Runtime: bảng/chi tiết có binding render mặt bản ghi thay mặt
    cũ của element; nút/link có binding mở drawer; danh sách mở
    được chi tiết, chi tiết in được. Chưa gắn/chưa chọn bản ghi
    hiện trạng thái trống trung tính, không mock, không raw UUID.
  - Deploy validate fail-closed phía server (Form + Page): view/
    kind lạ, thiếu typeKey/reportKey/recordId/field, element
    `record` thiếu binding đều bị chặn. Element bảng/chi tiết/link
    có binding được miễn yêu cầu nguồn/cột/href cũ vì mặt hiển thị
    đã đổi; datatable Trang mẫu có binding không cần page datasource.

## Không làm được bằng field element (liệt kê, không tự dựng builder)

- **Định nghĩa loại bản ghi / hành động / báo cáo / mẫu in / chính
  sách truy cập**: là model Design có vòng đời draft/publish/retire
  và validator riêng; element chỉ tham chiếu. Sửa chúng vẫn ở màn
  Bản ghi trong Design (lối mở nhanh dẫn tới đó).
- **Trường con trong subform lấy nguồn từ bản ghi**: runtime nạp
  `valueSource` record/recordField ở cấp form phẳng; dòng subform
  lặp chưa có ngữ cảnh id theo dòng trong contract hiện tại.
- **Báo cáo khóa cứng một reportKey**: panel chạy báo cáo sẵn có
  cho phép đổi báo cáo sau khi mở (binding chỉ chọn sẵn); khóa cứng
  cần prop mới ở panel đó, ngoài phạm vi field element.
- **Excel theo bộ lọc/cột khai trên element**: panel Excel sẵn có
  tự cho chọn cột khi xuất; binding chưa mang filter/cột cố định.
- **Hành động bản ghi cần đầu vào (inputs)**: nút hành động sẵn có
  chạy không đầu vào; khai input theo field form cần contract
  mapping riêng, chưa làm.
- **Số dư/lịch sử dạng bảng giàu**: chưa có panel đứng riêng nên
  runtime hiện danh sách nhãn trường/giá trị và dòng lịch sử từ API
  thật; biểu đồ/xuất file cho hai mặt này không thuộc field element.
- **Regex có cờ (i/m/s/u)**: contract pattern hiện tại không có cờ
  ở cả frontend lẫn backend submit; thêm cờ phải đổi cả hai phía
  cùng lúc để không lệch kết quả, chưa làm trong lát này.
- **Event onLoad/onSubmit cấp form, onRowClick của bảng**: chưa có
  điểm móc runtime tương ứng (bảng bản ghi tự quản lý mở chi tiết);
  thêm phải thiết kế contract vòng đời form riêng.
- **Loại bản ghi trong danh sách model theo workspace/app**: loại
  bản ghi chưa phải model type trong cây Design; lối mở nhanh đi
  qua màn Bản ghi. Đưa vào cây model là việc của tầng Design model,
  không phải field element.
