import { getElementMeta, REGISTRY_PALETTE } from '../element-registry';
import type { ElementState } from '../element-registry';
import type { ComponentType } from '../formspike/schema';

/**
 * Phủ sóng story+axe theo element (đo x/99, không nói chung chung).
 * Mẫu số và danh sách chưa phủ suy ra từ Element Registry
 * (REGISTRY_PALETTE); danh sách đã phủ là bản đo sự thật của
 * ElementStates.stories.tsx, axeGate.test.ts đối chiếu hai chiều
 * với PALETTE, registry và nội dung story, lệch phía nào cũng đỏ.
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

/** Tổng element palette theo registry (mẫu số phủ sóng). */
export const REGISTRY_PALETTE_TOTAL = REGISTRY_PALETTE.length;

/** Element palette chưa có story, suy ra từ registry. */
export const UNCOVERED_ELEMENT_TYPES: readonly string[] = Object.freeze(
  REGISTRY_PALETTE
    .map((item) => item.type)
    .filter((type) => !(ELEMENT_STORY_COVERAGE as readonly string[])
      .includes(type)),
);

/** State bắt buộc của một element theo registry (fixture/story). */
export function registryStatesOf(type: string): readonly ElementState[] {
  return getElementMeta(type)?.states ?? [];
}

/** Primitive src/ui có story cạnh component. */
export const UI_PRIMITIVE_STORIES = [
  'Btn', 'IconBtn', 'Chip', 'Field',
  'TextField', 'SelectField', 'TextAreaField', 'CheckboxField',
] as const;
