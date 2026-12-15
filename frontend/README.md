# Service Registry Frontend (React + TypeScript + Vite)

Giao diện quản trị Service Registry: danh sách/chi tiết definition, editor tạo/sửa
và deploy version mới, test operation với form input sinh từ parameter schema,
execution logs & metrics, import OpenAPI.

## Chạy dev

1. Chạy backend Spring Boot ở cổng 8080 (xem hướng dẫn test ở `../docs/`).
2. Chạy stub service nếu muốn test operation mẫu: `python3 ../docs/stub_server.py`
3. Cài dependency và chạy frontend:

```bash
npm install
npm run dev
```

Mở http://localhost:5173. Vite proxy `/api` sang `http://localhost:8080`
nên không cần cấu hình CORS khi dev.

## Build production

```bash
npm run build
```

Kết quả trong `dist/`. Khi deploy thật, đặt frontend sau reverse proxy cùng
origin với backend hoặc cấu hình CORS ở backend; identity header
`X-Tenant`/`X-User`/`X-Groups` trên giao diện là stand-in cho OIDC và phải
được thay bằng token thật ở platform production.

## Cấu trúc

- `src/api/` — type theo API contract và client gọi REST API.
- `src/components/` — mỗi component một nhiệm vụ: danh sách, chi tiết, editor,
  test panel, logs/metrics, import OpenAPI, identity bar.
- `src/App.tsx` — điều phối tab/trạng thái.
- `src/styles.css` — design token và style dùng chung.
