# Hub RBAC vai trò + Môi trường — contract API (UI 2026-12-24)

Trạng thái: **đã nối API thật (integrator 2026-12-24)** qua
adapter `hubApi`: vai trò `/api/rbac/**` (draft→publish,
assignments), môi trường `/api/identity/admin/environments`.
Không còn dữ liệu mẫu; lỗi hiện lỗi gọn như các panel Hub khác.
Contract `/api/hub/roles|environment` dưới đây là hình dạng UI,
adapter dịch sang API thật.

Quyền (mirror `HubAccessControl`, own-decision):

- Vai trò: `hub:role:read` xem, `hub:role:write` sửa;
  `access-hub`/`admin` toàn quyền; reader chỉ-đọc không thấy
  section Bảo mật.
- Môi trường: `hub:environment:read` / `hub:environment:write`;
  reader chỉ-đọc không thấy section Môi trường.
- Backend vẫn phải enforce `403` từng endpoint; UI ẩn chỉ là hiển thị.

## Vai trò

```http
GET    /api/hub/roles                 -> { items: HubRole[] } | HubRole[]
POST   /api/hub/roles                 { name } -> HubRole (201)
PUT    /api/hub/roles/{id}            -> HubRole; lệch expectedVersion: 409
DELETE /api/hub/roles/{id}            -> { id, deleted: true }
```

```jsonc
// HubRole
{
  "id": "role-auditor",
  "name": "Kiểm toán viên",
  "description": "Chỉ xem kiểm toán và nhật ký",
  "system": false,              // true: không xoá, ma trận khoá
  "version": 3,
  "permissions": {              // ma trận module/màn hình
    "hub.audit": ["view"],
    "work.tasks": ["view", "edit"]
  },
  "userIds": ["tuan.audit"],    // gán trực tiếp
  "groupIds": ["approvers"]     // gán qua nhóm
}
// PUT body: { name, description, permissions, userIds, groupIds,
//             expectedVersion }
```

Quy tắc ma trận (UI + backend cùng giữ): `edit`/`delete` kéo theo
`view`; bỏ `view` xoá cả hàng. Catalog màn hình hiện cố định ở
frontend (`rbacLogic.ts` `PERMISSION_MODULES`: Thiết kế / Công việc /
Hub / Kiểm tra / Quản trị); backend trả catalog riêng thì UI chuyển
sang đọc catalog đó, id màn hình giữ nguyên dạng `<module>.<screen>`.

Mô phỏng "user thấy gì" tính ở frontend từ danh sách vai +
`GET /api/hub/identity` (user + nhóm của user, API thật đã có):
hợp nhất vai gán trực tiếp và vai qua nhóm. Không cần endpoint riêng;
nếu backend muốn mô phỏng phía server (kể cả quyền ngoài vai trò),
thêm `GET /api/hub/roles/simulate?userId=` trả cùng hình dạng
`{ roleNames, screens: [{ screenId, actions }], hiddenCount }`.

## Môi trường (subdomain + SSO)

```http
GET  /api/hub/environment                       -> HubEnvironment
PUT  /api/hub/environment                       -> HubEnvironment; 409 nếu lệch expectedVersion
GET  /api/hub/environment/subdomain?value=acme  -> { subdomain, available }
POST /api/hub/environment/sso/test  { sso }     -> { ok: boolean }
```

```jsonc
// HubEnvironment
{
  "subdomain": "cong-ty-abc",   // nhãn DNS 3-40, chữ thường/số/gạch nối
  "domain": "example.com",      // domain gốc; null thì UI suy từ hostname
  "version": 2,
  "sso": {
    "mode": "oidc",             // off | oidc | saml
    "issuerUri": "https://login.example.com/realms/cong-ty-abc",
    "clientId": "orchestrate-web",
    "clientSecretRef": "secret://sso/client-secret",
    "scopes": "openid profile email",
    "emailDomains": "congtyabc.vn"
  }
}
// PUT body: HubEnvironment + { expectedVersion }
```

Validation UI đã giữ (backend giữ lại phía server): subdomain không
dành riêng (`admin`, `api`, `www`, …), SSO bật thì `issuerUri` phải
`https://`, OIDC thêm `clientId` + `clientSecretRef` dạng
`secret://…` (giá trị bí mật không bao giờ qua API này — nạp ở panel
Bí mật). Cấu hình IdP đầy đủ (preset, claim mapping, dry-run,
activate) vẫn ở `/api/identity/admin/provider` như hiện tại; đây là
mức môi trường, hai nơi phải đọc/ghi cùng một nguồn khi backend nối.

## Kiểm toán

Section Kiểm toán đã có filter đầy đủ trên `main` (tìm / danh mục /
hành động / người thực hiện / kết quả / khoảng thời gian, chip
aggregation bấm để lọc, xuất CSV/JSON theo đúng tập đang lọc,
`/api/audit/search|aggregations|stats|export`). Đợt này chỉ thêm nút
**Xoá bộ lọc** khi đang lọc. Không đổi contract audit.
