# Hướng dẫn test tay Form Engine (branch `form`)

## Chạy

Backend (Java 21, Maven):

```bash
mvn spring-boot:run
```

Frontend:

```bash
cd frontend && npm install && npm run dev
```

Mở http://localhost:5173, identity mặc định groups `access-forms,approvers`
(thêm `access-slas` nếu dùng tab SLA).

## Luồng Work mẫu

1. Tab **Work** → "Deploy + mở start form process mẫu"
   (`loanApprovalSample` deploy idempotent, start form `loanApplication`).
2. Điền applicant/amount/loanType, thử amount > 100000 để collateral hiện
   và bắt buộc; thử upload file (pdf/png/txt... tối đa 10 MB) và user picker.
3. Submit outcome → hiện processInstanceId, task review xuất hiện trong
   danh sách kèm dueDate và SLA (completion 4h).
4. "Mở form" trên task → Approve: process kết thúc, task biến mất.
   Lặp lại với Reject: task rework xuất hiện; Reject bỏ qua validation.

## Form spike / builder / page

- Tab **Form spike**: form Loan tải definition từ backend, toggle VI/EN,
  sửa definition JSON trong builder, validate, preview, deploy version mới.
- Page datatable tải definition `slaDefinitionsPage` + data từ backend;
  nguồn dữ liệu ghi rõ trên panel (fallback nếu API lỗi).

## API chính

- `GET /api/work/tasks`, `POST /api/work/sample-process/deploy`
- `GET/POST /api/forms/start/{processDefinitionKey}[/submit]`
- `GET/POST /api/forms/tasks/{taskId}[/submit]`
- `/api/pages` CRUD/validate, `GET /api/pages/{key}/data`
- `POST /api/forms/files`, `GET /api/forms/files/{fileId}`
- `GET /api/identity/users`, `GET /api/identity/groups` (stand-in chờ OIDC)

## Giới hạn đã biết

Identity là seed cấu hình theo tenant, chưa OIDC; chưa chạy browser thật
trong sandbox nên kéo-thả/preview/claim cần test tay theo các mục dưới.

## Builder kéo-thả

- Tab **Form spike** → chế độ Builder: kéo component từ palette vào canvas
  (hoặc bấm để thêm cuối), kéo sắp xếp lại, click chọn để sửa thuộc tính
  (label VI/EN, required, điều kiện hiện/bắt buộc đơn giản, datasource),
  nhân bản/xoá; preview amis cập nhật trực tiếp bên dưới.
- Mở definition có sẵn từ dropdown hoặc tạo mới key/name; Validate hiển thị
  problems; Deploy lưu version mới. Tab JSON (nâng cao) đồng bộ hai chiều.

## Form cấp process/case

- Tab **Work**: sau khi start process mẫu, bảng process instance có nút
  "Mở form scope" (`loanProcessOverview`) — sửa biến, submit Save, biến
  process cập nhật, task review không bị complete.
- "Start case mẫu" tạo `loanCaseSample`; mở form scope case
  (`loanCaseOverview`) submit cập nhật biến case; task review của case mở
  form `loanApplication` như task thường.
- API: `GET/POST /api/forms/process-instances/{id}[/submit]`,
  `GET/POST /api/forms/case-instances/{id}[/submit]`,
  `GET /api/work/process-instances`, `GET /api/work/case-instances`,
  `POST /api/work/sample-case/start`.

## Đợt phần còn lại (builder nested/page, claim, file, component mới)

- Builder: kéo palette vào trong subform/panel/từng tab, sắp xếp component
  con, sửa thuộc tính con; subform/panel/tabs không thả được vào subform
  (viền đỏ). Nhập thử ở preview rồi sửa label/required/điều kiện: dữ liệu
  nhập thử được giữ; đổi variable/type hoặc mở definition khác thì reset.
- Page builder: tab riêng trong Form spike — kéo sắp xếp cột, sửa
  name/label VI/EN/sortable, filter field, datasource
  masterData/serviceRegistry/slaDefinitions/static, preview datatable,
  validate, deploy version mới. Đổi datasource cần deploy mới thấy data mới.
- Work: toggle "Của tôi" lọc assignee/candidate theo identity (groups mặc
  định `access-forms,approvers`); task rework là candidateGroups=approvers,
  bấm Claim để nhận; đã có người claim thì báo 409.
- File: section file đã upload liệt kê, tải xuống, xoá (cả metadata + bytes).
- Component mới trong palette: richText (toolbar cơ bản), signature (vẽ
  canvas), image, badge, progress, panel, tabs. Form Loan mẫu có
  badge/progress/image ở đầu (bản fallback frontend).
- Submit form scope ghi biến `outcome_<formKey>` (vd
  `outcome_loanProcessOverview`), không đè biến `outcome` chung; task
  outcome giữ nguyên cho gateway.
- API thêm: `GET /api/work/tasks?mine=true`,
  `POST /api/work/tasks/{taskId}/claim`, `GET /api/forms/files`,
  `DELETE /api/forms/files/{fileId}`. Identity users/groups lọc theo tenant.
