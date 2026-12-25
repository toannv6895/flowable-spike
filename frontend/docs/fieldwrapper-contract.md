# FieldWrapper contract

Ngày: 2026-12-25. Lát `sailwind-fieldwrapper-20261225`, tích hợp vào
`sailwind-learnings-20261225` bởi integrator. Không merge main tại lát này.

## Nguồn tham khảo và adopt-vs-build

- Báo cáo research Appian Sailwind (2026-12-25): học contract
  FieldWrapper (label/instructions/required/disabled/help/validation/
  accessibility text/labelPosition/showWhen), heading ngữ nghĩa,
  không truyền tin chỉ bằng màu. Không adopt Sailwind/Tailwind/Radix
  runtime: pre-1.0, breaking change ở minor, package scope cá nhân,
  i18n chính thức mới en-US, và sẽ tạo design system thứ hai cạnh
  Ant Design/ProComponents + `src/ui` hiện có (Apache-2.0 nếu spike
  adapter hẹp sau này, pin exact version).
- W3C/WAI forms guidance: label nối bằng `for`/`id`, nhóm nhiều
  control bằng `fieldset`/`legend`, instructions/error nối bằng
  `aria-describedby`, lỗi bằng chữ + `aria-invalid`, không chỉ màu.
- Phần cơ học đã adopt từ trước và giữ nguyên: Ant Design
  `Form.Item` (value/onChange/rules injection) ở runtime
  Biểu mẫu/Trang mẫu; native input/select/textarea/checkbox ở
  primitive `src/ui`. Phần tự sở hữu: contract, mapper schema,
  enum ngữ nghĩa, validate phía server — lõi schema/adapter của
  sản phẩm, không có giải pháp sẵn khớp definition hiện hữu.
- Không thêm dependency mới, không đổi giá trị token, không đổi
  default/shape definition đã lưu.

## Contract

Một wrapper duy nhất: `frontend/src/ui/Field.tsx` (mở rộng, không
wrapper thứ hai). Prop mới đều optional, API cũ (`hint`) giữ tương
thích ngược dưới dạng alias deprecated của `instructions`, một
đường render duy nhất.

| Canonical | Lưu trữ definition | Ghi chú |
|---|---|---|
| `label` | `label` | `labelPosition: hidden` vẫn giữ accessible name |
| `instructions` | `description` | nối `aria-describedby` |
| `help` | `tooltip` | nút trợ giúp có accessible name (`helpLabel`) |
| `accessibilityText` | `accessibilityText` | additive; có nhãn = mô tả, không nhãn = accessible name |
| `labelPosition` | `labelPosition` | `top`/`left`/`hidden`; lạ fallback `top`, server fail-closed |
| `required` | `required` + `requiredWhen` | dấu `*` ẩn khỏi SR, `aria-required` + `requiredText` |
| `disabled`/`readOnly` | `disabled`/`readonly` + nhóm quyền | trình bày nhất quán; khóa thật ở control/server |
| `error` | validation runtime | icon + chữ + `role="alert"` + `aria-invalid` |
| `showWhen` | `visibleWhen` | ngoài wrapper: renderer quyết ẩn/hiện |

Nhóm nhiều control (radio/checkbox group, dateRange, composite):
`fieldset`/`legend` thật, `disabled` khóa cả nhóm. Heading:
`src/ui/Heading.tsx`, cấp h1–h6 (`headingLevel`, additive, mặc
định 4 như cũ) độc lập cỡ chữ. Trạng thái: `src/ui/StatusText.tsx`,
icon hình dạng theo tone + chữ tone cho screen reader, màu chỉ là
tín hiệu phụ.

## Một chủ sở hữu label/error

- Primitive `src/ui` và form tự dựng: `Field` sở hữu.
- Runtime Biểu mẫu/Trang mẫu: antd `Form.Item` sở hữu (còn tiêm
  value/onChange/rules), props nhãn sinh từ cùng mapper
  `frontend/src/formspike/fieldWrapper.ts`
  (`resolveFieldWrapper`/`formItemLabelProps` trong AntdFormView).
- Cấm chồng `Field` + `Form.Item` cùng sinh label/error
  (double label). Display element không qua cả hai.

## COMMON_FIELD_PROPS

Khai một lần trong `element-registry` (lát registry) theo
storageKey. Lát này chỉ giữ bảng alias canonical -> storageKey tại
`formspike/fieldWrapper.ts` (`FIELD_WRAPPER_ALIASES`), không khai
danh sách prop thứ hai; property editor sinh control cấp một từ
registry. Hiện tại `accessibilityText` đã ở tab cơ bản cạnh nhãn;
`description`/`tooltip`/`labelPosition` còn ở tab Nâng cao của
FormBuilder — chuyển cấp một thuộc integrator/registry khi sinh
properties từ registry, tránh hai lát cùng sửa file nóng.

## Validate

Server (`FormDefinitionValidator.validateBaseProps`) mirror cùng
contract: `accessibilityText` LocalizedText, `headingLevel` nguyên
1–6, `labelPosition` thuộc `top|left|hidden`. Enum/shape lạ bị
chặn lúc deploy; renderer fallback trung tính với definition lạ.

## Đã migrate trong lát này

- `src/ui`: Field, TextField, SelectField, TextAreaField,
  CheckboxField, Heading, StatusText.
- Runtime: heading, badge, progress (aria-label), alert
  (accessibilityText), gridData/propertyGrid (trước đây Form.Item
  không nhãn), field mặc định + masked qua mapper, radio/
  checkbox group (id + aria-label nhóm).
- Display: heading/badge masterDetail, heading trang, instructions
  display kèm accessibilityText.
- Property editor: accessibilityText (cơ bản), headingLevel
  (heading), labelPosition hidden.

## Còn lại (carry-over tường minh)

- Element chuyên biệt trong `components/elements/*` và container
  (panel/tabs/wizard/subform) chưa qua contract từng cái; chúng đi
  qua Form.Item/mapper ở cấp cha hoặc tự render nhãn — cần quét
  riêng theo registry states, không tuyên bố phủ 97 element.
- Chuyển description/tooltip/labelPosition lên cấp một trong
  property editor (integrator/registry).
- Validation group/error summary chuẩn hoá toàn form: đợt riêng.
- Axe/Storybook phủ sóng: lát storybook-axe; lát này chỉ có
  screenshot Chromium + kiểm tra DOM/axe thủ công trên fixture.

## Ghi chú trạng thái CSS (2026-12-25)

Rule global ds-5 trong `styles.css` (`input:not(.ant-input):not(...)`)
specificity cao hơn primitive `src/ui`, từng nuốt viền lỗi và nền
disabled/readonly của `.ds-*-field`. Đã khôi phục bằng selector
trạng thái specificity cao hơn ngay sau rule ds-5, giữ nguyên viền
mặc định toàn ứng dụng; kiểm chứng computed style trên Chromium
(viền lỗi `rgb(180, 35, 24)`, nền disabled/readonly
`rgb(247, 249, 250)`).
