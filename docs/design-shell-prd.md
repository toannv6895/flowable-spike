# Design Shell v1 — PRD ngắn

Ngày: 15/12/2026. Sản phẩm: **Orchestrate Studio** (tên trung tính riêng).
Clean-room: học bố cục/luồng của nền tảng low-code quy trình (Design/Work,
workspace → app → model) từ hành vi quan sát được + tài liệu công khai;
không sao chép logo/icon/asset/văn bản nguyên văn của bất kỳ nhà cung cấp nào.

## Mục tiêu
Thay các tab rời rạc bằng một shell thống nhất: người thiết kế làm việc trong
**Design** (workspace/app/model + editor theo loại model), người vận hành làm
việc trong **Work** (inbox/task/case giữ nguyên). Mọi tính năng cũ vẫn truy
cập được trong shell.

## Navigation
- Top bar: tên sản phẩm + chuyển **Design | Work** + identity bar (tenant/user/
  groups, stand-in cho OIDC, giữ nguyên).
- Design: cột trái = workspace selector, app selector, tìm kiếm, lọc theo
  loại model, danh sách model, nút tạo model; vùng giữa = editor của model
  đang chọn; panel thuộc tính thống nhất (key/name/type/version/updated/
  workspace/app/refKey) hiển thị cho mọi loại model.
- Tiện ích cũ (Logs & metrics, Import OpenAPI) nằm trong Design dưới dạng
  view phụ, không mất tính năng.

## Workspace / App / Model
- **Workspace**: không gian chứa nhiều app, thuộc một tenant.
- **App**: gói các model liên quan (ví dụ `loanApp`), thuộc một workspace;
  là đơn vị đóng gói/deploy về sau.
- **Model**: một định nghĩa thiết kế, có `key` ổn định, `name`, `type`,
  `version` tăng dần mỗi lần lưu qua registry, `refKey` trỏ tới definition
  thật ở module sở hữu (form/page/service/sla/data...), `content` tùy chọn
  (XML/JSON cho loại chưa có editor). Registry chỉ giữ metadata + tham
  chiếu; nội dung thật vẫn ở module gốc, API cũ không đổi.

## Model type registry (v1)
| type | Editor trong shell | Trạng thái |
|---|---|---|
| `form` | Form builder + runtime hiện có | Có |
| `page` | Page builder hiện có | Có |
| `service` | Service Registry editor/detail/test | Có |
| `dataDictionary` | Panel Data Dictionary | Có |
| `dataObject` | Panel Data Object | Có |
| `masterData` | Panel Master Data | Có |
| `sla` | Panel SLA | Có |
| `bpmn` | Placeholder + xem XML seed | Chưa có visual editor |
| `cmmn` | Placeholder + xem XML seed | Chưa có visual editor |
| `dmn` | Placeholder + xem XML seed | Chưa có visual editor |
| `channel` | Placeholder (kênh sự kiện) | Roadmap |

Tạo model mới hỗ trợ tối thiểu form/page/service/sla (tạo luôn definition
tối thiểu ở module gốc để mở editor thật); các loại còn lại tạo metadata.

## API (module `design`, không phá API cũ)
- `GET/POST /api/design/workspaces`, `GET /api/design/workspaces/{key}`
- `GET/POST /api/design/apps[?workspaceKey=]`, `GET /api/design/apps/{key}`
- `GET/POST /api/design/models[?workspaceKey=&appKey=&type=&q=]`,
  `GET /api/design/models/{key}[?type=]`
- POST cùng key+type = version mới (versioned). Mọi truy vấn scope theo
  tenant từ header identity; tenant khác thấy danh sách rỗng / 404.
- Seed tenant `default`: workspace `default`, app `loanApp`, model tham
  chiếu definition hiện có (form `loanApplication`, page
  `slaDefinitionsPage`, service `customerService`, dictionary
  `customerDictionary`, data object `customer`, master data `businessTypes`,
  SLA `loanApplicationSLA`) + bpmn/cmmn/dmn mẫu dạng metadata kèm XML seed
  lấy từ resource mẫu của chính dự án.

## Đóng gói & deploy (roadmap gần)
App là đơn vị đóng gói: export một gói gồm manifest (app key/version) +
toàn bộ model (metadata + nội dung definition gốc theo refKey) → import/
deploy sang tenant/môi trường khác theo thứ tự phụ thuộc
(dictionary → master data → data object → service → sla → form/page →
bpmn/cmmn/dmn), kiểm tra tham chiếu chéo trước khi deploy, ghi audit.
v1 chưa làm export/deploy gói; registry đã đủ metadata để làm bước này.

## Roadmap editor
1. BPMN visual editor (canvas kéo-thả trên BPMN 2.0 XML của engine OSS,
   properties panel dùng chung, gắn form/sla/service reference qua picker).
2. CMMN visual editor (plan item/sentry/milestone) tương tự.
3. DMN decision table editor (bảng luật, hit policy, test input).
4. Channel model (kênh sự kiện: nguồn, mapping payload → biến case/process).
5. Properties panel sâu theo loại (validate, diff version, usage/where-used),
   khóa sửa đồng thời, quyền theo workspace (thay identity stand-in bằng OIDC).
