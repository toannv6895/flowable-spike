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

Mở http://localhost:5173, identity mặc định trong UI cần groups chứa
`access-forms` (và `access-slas` cho tab SLA).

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

Builder kéo-thả chưa có (amis-editor đã đánh giá, chưa tích hợp);
identity là seed cấu hình; file chưa có xoá/list; inbox chưa lọc
candidate groups.
