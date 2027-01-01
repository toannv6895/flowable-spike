# Element Registry

Metadata thuần (không React/antd/renderer) cho 100 `ComponentType`
(99 palette + `hidden`): một nguồn cho palette/properties/docs/validator/
test catalog. Definition đã lưu không đổi shape; prop/enum mới additive
+ optional; enum lạ và class/CSS tùy ý bị validator chặn, prop chưa khai
và hex cũ chỉ cảnh báo để definition cũ vẫn chạy.

- `types.ts` — `ElementMeta`/`PropMeta`/`ItemMeta`/`EventMeta`/
  `DeprecationMeta`, `COMMON_FIELD_PROPS` (label/instructions/
  accessibility cấp một cho FieldWrapper).
- `enums.ts` — enum ngữ nghĩa đóng (`labelPosition`, `tone`,
  `prominence`, `marginBelow`, `headingLevel`, style class định sẵn)
  + map duy nhất enum -> token role. Không class/CSS/hex trong schema.
- `entries/` — mỗi file một nhóm palette (input/choice/display/
  container/data/action), chống va chạm merge.
- `index.ts` — cửa công khai duy nhất; danh sách DISPLAY/CONTAINER/
  PAGE_ONLY/PALETTE suy ra từ registry. Từ L15 (2027-01-01)
  `formspike/builder.ts` PALETTE/PALETTE_GROUPS suy ra trực tiếp từ
  registry (không còn danh sách tay); test đối chiếu hai chiều với
  union `ComponentType` trong `formspike/schema.ts`.
- `validate.ts` — validator fail-closed, trả `messageKey` + params.
- `deprecation.ts` — version/migration metadata + `planMigration`.
  Transform definition thật và impact report đếm definition đang dùng
  là đợt riêng.
- `i18n.ts` — catalog khóa VI/EN đủ cặp, một câu một khóa có
  placeholder `{name}`, format số/ngày bằng `Intl`. Integrator gom
  khóa vào `src/i18n/messages.ts` khi merge (file nóng).
- `generate-catalog.ts` — sinh `frontend/docs/element-catalog.json`
  + `.md` (component/prop/type/enum/default/event/a11y/deprecated).
  Chạy: esbuild bundle file này rồi `node <bundle> frontend/docs`.
  Test sinh-lại-diff-rỗng chặn sửa tay file sinh.

Item con (tab/option/step/section/textItem) khai trong `items` của
element cha, không thành `ComponentType` top-level. Hex tự do trong
`ComponentStyle` (`style.background`/`borderColor`/`textColor`) được
đánh dấu deprecated hướng về `tone`/token role, migration
`style-hex-to-tone`; xoá hẳn cần migration + impact report riêng.

## Adopt-vs-build (tham khảo trước khi tự tạo, 2026-12-25)

| Hạng mục | Quyết định | Lý do |
|---|---|---|
| Sailwind/Tailwind/Radix runtime | Không adopt | Design system thứ hai; Sailwind pre-1.0, breaking ở minor, i18n chính thức mới en-US (research 2026-12-25) |
| JSON Schema + Ajv (MIT, ~36KB gzip, draft 2020-12) | Chưa adopt runtime | Validator hiện chỉ kiểm enum/prop/item theo meta nội bộ; thêm Ajv vượt ngân sách bundle registry (+30KB gzip) và schema definition chưa phải JSON Schema công khai. Cân nhắc lại khi plugin manifest cần validate schema ngoài, đặt sau adapter `validate.ts` |
| Zod (MIT, zero-dep, JSON Schema conversion) | Không adopt | Schema là metadata khai báo, không phải parser runtime; thêm dependency + bundle cho việc type đã ép được, và definition lưu trữ không được phụ thuộc thư viện |
| react-docgen-typescript (MIT, dev-only) | Không adopt đợt này | Docs sinh từ registry metadata (nguồn sự thật của builder), không từ props React; docgen chỉ hợp khi cần docs component React riêng, thuộc lát Storybook |
| FormatJS/intl-messageformat (BSD-3, ICU) | Adopt pattern, chưa adopt runtime | Một câu một khóa + placeholder theo ICU; runtime hiện dùng `t()` sẵn có, thêm FormatJS là hệ i18n thứ hai. Placeholder `{name}` tương thích đường chuyển ICU sau này |
| Semver (chuẩn) | Adopt format | Version element/registry/migration theo semver; so sánh tự viết ~15 dòng thuần, không thêm dependency |
| Element Registry/enum/validator/docs generator | Tự sở hữu | Lõi schema/adapter của sản phẩm; không giải pháp sẵn khớp definition/palette/i18n hiện hữu mà không phá tương thích |

Bundle đo bằng esbuild minify: `index.ts` ~7KB gzip (ngân sách +30KB),
`i18n.ts` ~10KB gzip nếu integrator wire vào messages. Docs sinh ra
không vào bundle production; registry chưa được wire vào renderer/
palette trong lát này nên build production không đổi hành vi.
