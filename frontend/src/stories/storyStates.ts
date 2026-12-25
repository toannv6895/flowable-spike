import { ELEMENT_REGISTRY } from '../element-registry';
import type { ElementState } from '../element-registry';

/**
 * Ma trận state cho story/fixture suy ra từ `states` của Element
 * Registry (một nguồn sự thật, hợp đồng architect/QA mục 2.1 + 4.1).
 * Thứ tự hiển thị cố định ở đây; tập state thì lấy hợp (union) từ
 * registry nên element thêm state mới là ma trận tự mở rộng, test
 * axeGate.test.ts khóa tập hiện tại để thay đổi không lặng lẽ.
 * `loading` là state cấp story/fixture (không thuộc từng element
 * trong registry) nên khai riêng một chỗ duy nhất dưới đây.
 * `reduced-motion` của mục 4.1 chưa có trong registry lẫn story:
 * carry-over ghi ở docs/sailwind-learnings-20261225.md.
 */
const STATE_ORDER: readonly ElementState[] = [
  'empty', 'one', 'many', 'ugly-data', 'filled', 'readonly',
  'disabled', 'no-permission', 'error', 'loading', 'vi', 'en',
  'keyboard',
];

const registryStates = new Set<ElementState>(
  ELEMENT_REGISTRY.flatMap((meta) => meta.states),
);

export const STORY_ONLY_STATES = ['loading'] as const;

export const STORY_STATES: readonly ElementState[] = Object.freeze(
  STATE_ORDER.filter(
    (state) => registryStates.has(state)
      || (STORY_ONLY_STATES as readonly string[]).includes(state),
  ),
);

export type StoryState = ElementState;

/** Dữ liệu xấu dùng chung: tên dài, số lớn, ngày biên. Dữ liệu giả,
 * không chứa dữ liệu bản ghi thật hay thông tin đăng nhập. */
export const UGLY = {
  longName:
    'Nguyễn Văn Toàn — Phòng Kinh doanh khu vực miền Trung và Tây Nguyên, '
    + 'chi nhánh Đà Nẵng (hồ sơ chờ bổ sung chứng từ gốc)',
  bigNumber: '1.234.567.890',
  edgeDate: '31/12/2026',
  longOption:
    'Đơn vị trực thuộc cấp hai có tên rất dài để kiểm tra tràn chữ '
    + 'trong danh sách chọn ở khổ desktop',
} as const;
