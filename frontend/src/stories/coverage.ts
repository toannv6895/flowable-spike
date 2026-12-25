import type { ComponentType } from '../formspike/schema';

/**
 * Phủ sóng story+axe theo element (đo x/97, không nói chung chung).
 * Danh sách này là bản đo, không phải nguồn sự thật thứ hai:
 * axeGate.test.ts đối chiếu hai chiều với PALETTE và với nội dung
 * ElementStates.stories.tsx, lệch phía nào test cũng đỏ. Khi registry
 * hợp nhất, integrator thay nguồn đo bằng `states` của registry.
 */
export const ELEMENT_STORY_COVERAGE: readonly ComponentType[] = [
  // field
  'text', 'number', 'date', 'textarea', 'select', 'switch',
  // item (lựa chọn con trong field cha)
  'radio', 'checkboxGroup',
  // container
  'panel', 'tabs', 'modal',
  // display
  'heading', 'alert', 'badge', 'progress', 'list', 'divider',
  // action
  'button',
];

/** Primitive src/ui có story cạnh component. */
export const UI_PRIMITIVE_STORIES = [
  'Btn', 'IconBtn', 'Chip', 'Field',
  'TextField', 'SelectField', 'TextAreaField', 'CheckboxField',
] as const;
