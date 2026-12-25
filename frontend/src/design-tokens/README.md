# Design token DTCG — bản xuất một chiều

`DS_TOKENS` trong `../designSystem.ts` là **nguồn token duy nhất**
(CSS variables + theme antd đều suy từ đó). Thư mục này chỉ chứa
bản xuất cho plugin/tool ngoài theo format W3C Design Tokens
Community Group (DTCG, `$type`/`$value`, alias `{path.to.token}`,
color/dimension theo bản ổn định 2025.10):

- `tokens.dtcg.json` — file sinh ra, **không sửa tay**. Test
  `dtcg.test.ts` sinh lại từ `DS_TOKENS` và đòi diff rỗng; sửa tay
  hoặc đổi token mà quên sinh lại đều làm test đỏ.
- `dtcg.ts` — exporter + validator thuần (cấu trúc, `$type` kế thừa,
  hình dạng giá trị, alias tồn tại/đúng type/không vòng lặp,
  contrast AA) và bảng mapping semantic role duy nhất
  `SEMANTIC_TOKEN_ROLES`.
- Sinh lại file sau khi đổi `DS_TOKENS`:
  `npx vite-node scripts/generate-dtcg.ts` (trong `frontend/`).

Đợt này **chỉ xuất một chiều**. Import token từ ngoài vào runtime
ngoài phạm vi: khi làm phải qua `validateDtcg` + contrast +
fail-closed, không nạp token tùy ý từ definition/plugin. Giá trị
token không đổi trong đợt này (computed diff = 0).

## Semantic role

Plugin/element chỉ nhận role, không hardcode màu. Bảng dưới đối
chiếu `SEMANTIC_TOKEN_ROLES` trong `dtcg.ts` (test kiểm mọi role
đều có mặt ở đây); role tone khớp enum `Tone` của element registry.

| Role | Alias tới |
|---|---|
| `semantic.standard` | `{color.text}` |
| `semantic.accent` | `{color.primary}` |
| `semantic.positive` | `{color.success}` |
| `semantic.negative` | `{color.danger}` |
| `semantic.warning` | `{color.warning}` |
| `semantic.secondary` | `{color.textMuted}` |
| `semantic.background` | `{color.bg}` |
| `semantic.surface` | `{color.surface}` |
| `semantic.surfaceSubtle` | `{color.surface2}` |
| `semantic.onAccent` | `{color.surface}` |
| `semantic.border` | `{color.borderSubtle}` |
| `semantic.frame` | `{color.frame}` |

Cặp chữ/nền phải đạt AA (4.5:1) khai trong `DTCG_CONTRAST_PAIRS`
và được test trên token thật: standard/secondary/accent trên
surface, standard trên background, onAccent trên accent,
positive/negative/warning trên nền trạng thái tương ứng.

## Adopt-vs-build (tham khảo trước khi tự tạo, 2026-12-25)

| Hạng mục | Quyết định | Lý do |
|---|---|---|
| Format DTCG | Adopt | Chuẩn trao đổi của W3C Community Group (bản ổn định 2025.10, không phải W3C Recommendation); plugin/tool ngoài đọc được, nguồn vẫn là `DS_TOKENS` |
| Style Dictionary | Chưa adopt | Apache-2.0, maintenance tốt, là reference implementation của DTCG; nhưng giá trị của nó là transform đa nền tảng (CSS/iOS/Android/nhiều theme) — hiện chỉ xuất một chiều cho web, thêm devDependency + config + lockfile churn chưa có bằng chứng cần. Chỉ adopt khi có nhu cầu transform đa nền tảng thật; exporter hiện tại giữ đúng format DTCG nên chuyển đổi sau này không đổi file token |
| Validator DTCG đóng gói sẵn | Chưa adopt | Các validator độc lập còn pre-1.0/beta hoặc license không phù hợp; nhu cầu hiện tại hẹp (kiểm bản xuất của chính mình + contrast theo cặp role) nên validator thuần trong `dtcg.ts` đủ và không thêm dependency. Đánh giá lại khi mở import token từ ngoài |
| Exporter/validator/mapping role | Tự sở hữu | Phần lõi gắn với schema token hiện hữu; cơ học nhỏ, thuần, test được không cần DOM, bundle production không đổi vì không nơi nào import vào runtime |

Không thêm design system thứ hai: không Tailwind, không CSS toàn
cục, không dependency runtime cho token.
