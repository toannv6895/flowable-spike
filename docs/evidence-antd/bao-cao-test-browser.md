# Evidence test browser spike antd (15/12/2026)

Chromium headless (puppeteer-core) + backend thật port 18081 + frontend
production build preview 5175. Screenshot 01-09 cùng thư mục (PNG local,
snapshot GitHub không hỗ trợ binary). Kết quả máy đọc: results.json.

Bộ chính 13/13 PASS: form Loan từ backend, label Approver, không chữ
Trung, collateral hiện khi amount > 100000, Approve validate chặn,
Reject bỏ validation submit thật, select masterData, user picker
identity, subform formList thêm dòng, wizard StepsForm, ProTable data
thật, toggle EN, không pageerror (trừ favicon 404).

Bộ bổ sung 5/5 PASS: wizard chặn Next khi bước 1 thiếu required,
upload input render, upload file thật hiện tên file, Approve đầy đủ
submit backend với document metadata + confirmed=true.

Bug spike phát hiện và sửa trong lúc test: thiếu `name` binding làm
values rỗng; `renderFormItem` bị beta bỏ qua (phải `formItemRender`);
checkbox/upload set checked/fileList tường minh làm hỏng inject.
