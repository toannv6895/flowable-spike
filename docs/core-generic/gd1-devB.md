# GĐ1 lát B — expression TS / form core (Dev B)

Ngày 2026-12-23. Cụm file độc quyền theo `gd1-design.md` lát B:
`frontend/src/formspike/**` (expression/form), `frontend/src/i18n/messages.ts`
(key lỗi biểu thức), `frontend/src/components/AntdFormView.tsx`,
điểm đóng dấu form mới ở `FormBuilder.tsx`/`DesignShell.tsx`, báo cáo này.
Không sửa backend, `contracts/`, root pom, `modules/README.md`,
`tools/arch/*`, Flyway, corpus. Không push.

## Trạng thái

**Đã xây:**

- **Evaluator TS v2 BigInt** (`formspike/expressionV2.ts`): decimal
  coef+scale BigInt (cộng/trừ/nhân chính xác, chia/avg HALF_UP xa 0
  tới 10 chữ số thập phân, `round(x,n)` HALF_UP xa 0 kể cả n âm,
  `%` dấu theo số bị chia), ngày `date` ISO riêng
  (`daysBetween/addDays/year/month/day`), `hourIn/dateOf` theo múi
  giờ IANA qua `Intl`, chuỗi NFC (len theo code point, bằng/so sánh
  theo code point không collation), null lan truyền + Kleene rút gọn
  thật, ternary/coalesce lười, kiểu chặt (`'1' == 1` false), enum/
  reference một cấp, ngữ cảnh `$record/$input/$currentUser/$now`
  (đồng hồ tiêm được), giới hạn độ dài 1000 / sâu 32 / nút 256 /
  10.000 phần tử tổng hợp, 7 mã lỗi ổn định khớp Java
  (`EXPRESSION_PARSE_ERROR`, `EXPRESSION_TYPE_ERROR`,
  `EXPRESSION_UNKNOWN_FIELD`, `EXPRESSION_UNKNOWN_FUNCTION`,
  `EXPRESSION_REFERENCE_TOO_DEEP`, `EXPRESSION_COST_LIMIT_EXCEEDED`,
  `EXPRESSION_EVAL_ERROR`) với message tiếng Việt qua i18n.
- **Type-checker TS** (`checkExpressionV2` + `SchemaViewV2`) mirror
  checker Java: họ kiểu DECIMAL/STRING/BOOLEAN/DATE/DATETIME/ENUM/
  REFERENCE/CHILD_COLLECTION/NULL/UNKNOWN, UNKNOWN legacy dung thứ,
  bare collection/reference là lỗi, `lines.amount` ngoài tổng hợp là
  lỗi, không lồng tổng hợp, timezone literal kiểm tĩnh.
- **Corpus hợp đồng 100%**: runner TS
  (`formspike/expressionV2.corpus.test.ts`) đọc thẳng
  `contracts/expression/corpus.json` (không copy bản riêng), chạy
  cùng cách runner Java: ca có schema type-check trước và so mã lỗi,
  ca `type` so kiểu trả về, còn lại evaluate so giá trị chính xác.
  Tại thời điểm chạy corpus có **561 ca** (decimal 92, aggregate 106,
  string 50, compare 42, null 38, semantics 38, round 31, typecheck
  31, timezone 30, date 27, error 24, collation 16, enum 13, context
  12, reference 11; expected: dec 279, bool 96, error 61, null 43,
  str 36, date 30, type 15, datetime 1) — **đạt 561/561**. Corpus do
  Dev A/integrator mở rộng trong lúc làm (394 → 561); runner không
  hardcode số ca, chỉ assert ≥ 500.
- **Form cũ giữ ngữ nghĩa v1 qua cờ phiên bản**:
  `FormSchema/PageSchema.expressionSemanticsVersion?: 1 | 2`,
  `expressionSemanticsOf()` chỉ bật v2 khi cờ 2 tường minh; thiếu cờ
  = v1. Evaluator v1 giữ nguyên trong `expression.ts`, mọi API
  (`evaluateExpression`, `tryEvaluateExpression`, `isValidExpression`,
  `expressionVariables`, `resolveTemplateValue`, `parseAssignments`,
  `conditionVariables`, `evaluateCondition`) nhận
  `ExpressionOptions` mặc định v1 nên caller cũ không đổi hành vi.
  Normalize/parse/legacy-page round-trip giữ cờ tường minh, không tự
  nâng form cũ. Định nghĩa **mới** đóng dấu v2 tại điểm tạo thật:
  `FormBuilder.createNew` (form + page) và
  `DesignShell.createUnderlyingDefinition` (form + page).
- **Computed tổng hợp dòng con trên form thật** (`actions.ts`):
  `computeComputedValues`/`applyDefaultValues`/`newSubformRow` nhận
  options theo cờ schema; lớp form chuẩn hoá scope theo kiểu trường
  trước khi evaluate (number/slider → Decimal kể cả chuỗi decimal từ
  API mới, date → ExprDate, subform repeat vắng mặt → `[]`, trường
  dòng con thiếu → null) nên `sum(lines.amount)`,
  `sum(lines.amount, qty > 0)`, `sum(lines, qty * price, active)`,
  `count/avg/min/max` chạy trên subform thật; kết quả Decimal/ngày
  chuyển về giá trị form (number khi biểu diễn chính xác được —
  payload cũ không đổi trong khoảng thường — chuỗi decimal khi vượt
  khoảng đó, ISO string cho ngày). Computed lỗi giữ hành vi cũ:
  không ghi đè giá trị cũ.
- **Luồn cờ qua runtime form**: `AntdFormView` tính `exprOptions` từ
  `props.schema`, truyền qua `ctx` vào visible/required/disabled/
  section, fieldNames, wizard step, validation (kể cả custom rule +
  dependencies), display text, thêm dòng subform, default/computed,
  action script/assign (kết quả chuyển về giá trị form), template
  navigation/parameters, outcome visible/enabled, kiểm tra cấu hình
  action. `collectPayload` tự lấy cờ từ schema.

**Partial / chưa làm (nêu rõ, không suy đoán):**

- **Fuzz differential TS↔Java ≥ 10.000 ca** (checklist E2): chưa
  chạy — thuộc cổng chung lát F/A; bằng chứng hiện có là corpus
  chung 561/561 hai phía theo cùng runner semantics.
- **Kiểm biểu thức form thật** (qf85ii / tenant mẫu, tỉ lệ v1≠v2):
  chưa làm, cây không có fixture form thật trong phạm vi lát B.
- **Backend giữ cờ + tính lại computed/validation khi ghi**: thuộc
  lát server. Frontend đóng dấu/gửi `expressionSemanticsVersion: 2`
  khi tạo mới và giữ cờ qua normalize/parse phía client; việc
  backend lưu nguyên trường này và recompute chưa được kiểm chứng
  trong lát B (cần integrator/EC2 xác nhận, đặc biệt backend có từ
  chối trường lạ hay không).
- **Bốn quyết định ngữ nghĩa chờ Toàn chốt** theo spec/checklist:
  corpus/Java/TS hiện giả định khuyến nghị spike; chưa tuyên bố đóng
  băng đặc tả.
- Scope action assign/script/template là giá trị form thô: số dạng
  chuỗi trong trường number chưa được chuẩn hoá Decimal như computed
  (evaluator v2 sẽ lỗi kiểu thay vì ép ngầm — fail-closed, không sai
  số im lặng).

## Khác biệt ngữ cảnh form so với record (chủ đích, đã ghi nhận)

- `$temp/$route/$response` chỉ tồn tại ở ngữ cảnh form; record
  context báo `EXPRESSION_UNKNOWN_FIELD` như Java.
- Trong chiếu/lọc tổng hợp ở form context, tên trần không có trên
  dòng con được lùi về biến form ngoài (tiện cho designer form);
  record context chỉ tra trường dòng con, giá trị ngoài qua
  `$record.<trường>` như Java.
- `$record/$input` trong form fallback về biến phẳng của form khi
  không có object ngữ cảnh riêng.
- Condition tree cấu trúc (visibleWhen dạng object) giữ ngữ nghĩa
  lỏng cũ ở cả hai phiên bản; chỉ điều kiện dạng chuỗi biểu thức
  theo cờ (v2 phải boolean, null → false, kiểu khác → fallback).
- `$currentUser` v2 chỉ bare/`.id` (chuỗi userId); `.groups` của v1
  không đọc được ở v2.
- `round(x)` một đối số (v1) không còn hợp lệ ở v2; `coalesce`
  không bỏ chuỗi rỗng ở v2.

## Bằng chứng test

```bash
cd frontend
npx vitest run \
  src/formspike/expressionV2.corpus.test.ts \
  src/formspike/expressionV2.test.ts \
  src/formspike/expression.test.ts \
  src/formspike/actions.test.ts \
  src/formspike/matrix.test.ts \
  src/formspike/antdAdapter.test.ts \
  src/formspike/validation.test.ts \
  src/formspike/pageUnify.test.ts
# Test Files 8 passed (8); Tests 97 passed (97)
# corpus: đạt 100% (561/561 ca, type-check + evaluate + mã lỗi)

npx tsc --noEmit
# exit 0, không lỗi
```

Test riêng lát B (`expressionV2.test.ts`, 11 test): thiếu cờ/cờ 1 =
v1, v1 giữ null-ép-0/so sánh lỏng/`round(-2.5,0) = -2`, normalize/
parse không tự nâng và giữ cờ 2; v2 `0.1 + 0.2 = 0.3` chính xác, số
> 2^53 chính xác, null lan truyền, so sánh chặt,
`round(-2.5,0) = -3`, Kleene/ternary/coalesce lười, mã lỗi ổn định,
`$temp`/`$currentUser.id`, điều kiện chuỗi v2; computed subform
`qty * price` từng dòng + `sum(lines.amount)` khớp từng đồng thập
phân (0.3 + 0.2 = 0.5, dòng null bị bỏ qua, chuỗi decimal từ API
được tính), subform vắng mặt/rỗng sum = 0 và avg = null, thêm/sửa/
xoá dòng cập nhật tổng, form v1 cùng cấu trúc không tự dùng tổng
hợp v2.

Chưa chạy toàn bộ frontend test suite; chỉ subset expression/form
liên quan ở trên + typecheck toàn frontend.

## File đã đổi

- Tạo mới: `frontend/src/formspike/expressionV2.ts`,
  `frontend/src/formspike/expressionV2.corpus.test.ts`,
  `frontend/src/formspike/expressionV2.test.ts`,
  `docs/core-generic/gd1-devB.md` (báo cáo này).
- Sửa: `frontend/src/formspike/expression.ts` (dispatch v1/v2),
  `schema.ts` (cờ + `expressionSemanticsOf`), `normalize.ts`,
  `pageUnify.ts`, `antdAdapter.ts` (giữ cờ + options),
  `actions.ts` (computed/default/new-row v2 + chuẩn hoá scope),
  `validation.ts`, `wizard.ts` (options), `frontend/src/i18n/messages.ts`
  (key lỗi v2), `frontend/src/components/AntdFormView.tsx` (luồn cờ),
  `FormBuilder.tsx`, `DesignShell.tsx` (đóng dấu v2 khi tạo mới).
- `frontend/node_modules` cài bằng `npm ci` để chạy test, không phải
  thay đổi sản phẩm.
