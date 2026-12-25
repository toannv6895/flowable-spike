# Sailwind learnings — hợp nhất integrator (2026-12-25)

Branch `sailwind-learnings-20261225` từ `origin/main` `bfedcb91`,
hợp nhất theo thứ tự architect: registry `cc2776d8` →
fieldwrapper `cb7dc5c4` → dtcg `53cfa07b` → storybook-axe
`78d186cf`. Không merge main. Đợt này là hợp đồng + cổng kiểm:
definition đã lưu không đổi shape, default/palette/token không đổi
ngoài additive đã duyệt (`accessibilityText`, `headingLevel`,
`labelPosition: hidden`, enum ngữ nghĩa trong registry).

## Integrator đã nối

- Ma trận state story suy ra từ `states` của Element Registry
  (`src/stories/storyStates.ts`); tên canonical `ugly-data`/`filled`
  thay bản khai riêng `ugly`; `loading` là state cấp story khai một
  chỗ. Mẫu số phủ sóng + 79 element chưa phủ suy ra từ
  `REGISTRY_PALETTE` (`src/stories/coverage.ts`); phủ hiện tại
  18/97, test đối chiếu PALETTE + registry + nội dung story.
- Axe Chromium thật sau FieldWrapper: `SAILWIND-D-01`
  (aria-progressbar-name) và `SAILWIND-D-02` (badge Tag cyan) đã
  hết, cổng báo miễn trừ thừa nên đã xoá 3 miễn trừ tương ứng.
  `SAILWIND-D-03` (mô tả dưới field dưới AA) còn thật, giữ 1 miễn
  trừ hạn 2027-03-25 trong `src/stories/axe-exemptions.json`;
  sửa đúng là đổi token/adapter extra, không vá trong story.
- `package.json` chỉ thêm script + devDependencies pin exact
  (Storybook/addon 10.6.11, axe-core 4.14.1, playwright 1.66.1);
  lockfile sinh bằng npm, không sửa tay; không dependency runtime.

## Adopt-vs-build tổng hợp

| Hạng mục | Quyết định |
|---|---|
| Sailwind/Tailwind/Radix runtime | Không adopt: design system thứ hai, Sailwind pre-1.0 breaking ở minor, i18n chính thức mới en-US |
| Storybook + addon-a11y/docs, axe-core, Playwright | Adopt dev-only pin exact (MIT/MPL-2.0/Apache-2.0); bản mới hơn đòi Node ≥22.12 nên pin bản chạy Node 20.20.2 |
| DTCG format | Adopt format xuất một chiều từ `DS_TOKENS` (W3C Community Group 2025.10); Style Dictionary (Apache-2.0) chưa adopt vì chưa cần transform đa nền tảng |
| Ajv/Zod/FormatJS runtime | Chưa/không adopt: vượt ngân sách bundle hoặc thành hệ thứ hai; adopt pattern ICU placeholder + semver format |
| Element Registry, enum ngữ nghĩa, FieldWrapper contract, validator, docs generator, luật miễn trừ axe | Tự sở hữu: lõi schema/adapter, không giải pháp sẵn khớp definition/palette/i18n hiện hữu |

Chi tiết từng lát: `src/element-registry/README.md`,
`docs/fieldwrapper-contract.md`, `src/design-tokens/README.md`,
`docs/storybook-axe.md`.

## Partial / carry-over (chưa làm, không tính là xong)

- Phủ story/axe 18/97 element; 79 element chưa phủ, `reduced-motion`
  chưa có trong registry lẫn story.
- Registry chưa thay nguồn file nóng: PALETTE/DISPLAY/CONTAINER/
  PAGE_ONLY trong `formspike/schema.ts` + `builder.ts` vẫn là nguồn
  chạy, registry suy ra + test đối chiếu hai chiều. Chuyển hẳn khi
  sinh properties từ `COMMON_FIELD_PROPS` trong FormBuilder.
- Khóa i18n registry (448 khóa VI/EN, placeholder `{name}`) chưa
  gom vào `src/i18n/messages.ts` (placeholder `{0}`, ~10KB gzip
  bundle cho chuỗi UI chưa dùng): gom khi property editor wire
  registry, cùng đợt đổi placeholder có test parity.
- DTCG import token từ ngoài chưa làm (ngoài đợt theo architect
  mục 2.5); font-family/weight chưa xuất vì không nằm trong
  `DS_TOKENS`.
- Migration mới là metadata + `planMigration`; transform definition
  thật, impact report đếm definition đang dùng, xoá hex tự do khỏi
  `ComponentStyle` chưa làm.
- `SAILWIND-D-03` còn miễn trừ; validation group/error summary +
  focus lỗi đầu, quét element chuyên biệt/container theo registry
  states, test backend riêng cho validator mới: đợt riêng.
- UI chưa chấm điểm: chưa critic/UI Gate chấm trên màn thật nên
  không tuyên bố UI ≥ 9 hay đạt WCAG; axe xanh chỉ là cổng tự động.
