// Element Registry — metadata thuần (không React/antd/renderer).
// Một nguồn cho palette/properties/docs/validator/test catalog.
// Definition đã lưu không đổi shape trong đợt này: mọi prop/enum mới
// đều additive + optional; giá trị lạ bị validator chặn (fail-closed).

export const REGISTRY_VERSION = '1.0.0' as const;
export const ELEMENT_BASELINE_VERSION = '1.0.0' as const;

export type ElementKind = 'field' | 'item' | 'container' | 'display' | 'action' | 'layout';
export type ElementCategory = 'input' | 'choice' | 'display' | 'container' | 'data' | 'action';
export type ElementBinding = 'variable' | 'display-only' | 'none';
export type ElementScope = 'form' | 'page' | 'both';
export type ElementValueType =
  | 'string' | 'number' | 'boolean' | 'date' | 'date-range'
  | 'string[]' | 'object' | 'object[]' | 'file' | 'none';
export type PropControl =
  | 'text' | 'number' | 'select' | 'switch' | 'color-token'
  | 'localized-text' | 'condition' | 'options' | 'binding' | 'json' | 'none';
export type ElementState =
  | 'empty' | 'one' | 'many' | 'ugly-data' | 'filled' | 'readonly'
  | 'disabled' | 'no-permission' | 'error' | 'loading' | 'vi' | 'en' | 'keyboard';

export interface DeprecationMeta {
  /** Phiên bản registry bắt đầu deprecate. */
  since: string;
  removeIn?: string;
  replacedBy?: string;
  migrationId?: string;
}

export interface PropMeta {
  key: string;
  control: PropControl;
  labelKey: string;
  helpKey?: string;
  /** Chỉ giá trị ngữ nghĩa đóng; không class/CSS/hex tự do. */
  enumValues?: readonly (string | number)[];
  default?: unknown;
  required?: boolean;
  deprecated?: DeprecationMeta;
}

export interface ItemMeta {
  /** Tên item con, vd 'tab', 'option', 'action'. Item không phải ComponentType top-level. */
  itemKind: string;
  /** Khóa trong definition chứa mảng item, vd 'tabs', 'options', 'items'. */
  containerKey: string;
  props: readonly PropMeta[];
}

export interface EventMeta {
  name: 'change' | 'click' | 'submit' | 'open' | 'close' | 'select';
  labelKey: string;
}

export interface ElementMeta {
  type: string;
  version: string;
  kind: ElementKind;
  category: ElementCategory;
  labelKey: string;
  descriptionKey: string;
  /** Tên icon miền (domain:form.<type>), không nhúng SVG/antd component. */
  icon: string;
  valueType: ElementValueType;
  binding: ElementBinding;
  scope: ElementScope;
  /** Thứ tự palette hiện hành; undefined = không có trong palette (vd hidden). */
  paletteOrder?: number;
  variableBase?: string;
  pageOnly?: boolean;
  props: readonly PropMeta[];
  items?: ItemMeta;
  events: readonly EventMeta[];
  states: readonly ElementState[];
  a11y: { keyboard: boolean; notesKey: string };
  since: string;
  deprecated?: DeprecationMeta;
}

const propLabelKey = (key: string): string => `elementRegistry.prop.${key}`;

/** Prop chung cấp một của mọi field (label/instructions/error thuộc FieldWrapper). */
export const COMMON_FIELD_PROPS: readonly PropMeta[] = Object.freeze([
  { key: 'label', control: 'localized-text', labelKey: propLabelKey('label'), required: true },
  { key: 'description', control: 'localized-text', labelKey: propLabelKey('description') },
  { key: 'tooltip', control: 'localized-text', labelKey: propLabelKey('tooltip') },
  { key: 'accessibilityText', control: 'localized-text', labelKey: propLabelKey('accessibilityText') },
  { key: 'labelPosition', control: 'select', labelKey: propLabelKey('labelPosition'),
    enumValues: ['top', 'left', 'hidden'], default: 'top' },
  { key: 'required', control: 'switch', labelKey: propLabelKey('required'), default: false },
  { key: 'disabled', control: 'switch', labelKey: propLabelKey('disabled'), default: false },
  { key: 'visibleWhen', control: 'condition', labelKey: propLabelKey('visibleWhen') },
  { key: 'tone', control: 'select', labelKey: propLabelKey('tone'),
    enumValues: ['standard', 'accent', 'positive', 'negative', 'warning', 'secondary'],
    default: 'standard' },
  { key: 'marginBelow', control: 'select', labelKey: propLabelKey('marginBelow'),
    enumValues: ['none', 'small', 'standard', 'large'], default: 'standard' },
]);

const HEX_STYLE_DEPRECATION: DeprecationMeta = Object.freeze({
  since: REGISTRY_VERSION,
  replacedBy: 'tone',
  migrationId: 'style-hex-to-tone',
});

/** Nợ hiện hữu: hex tự do trong ComponentStyle. Đọc definition cũ vẫn chạy,
 *  nhưng meta đánh dấu deprecated hướng về tone/token role; không mở đường nhập hex mới. */
export const DEPRECATED_STYLE_PROPS: readonly PropMeta[] = Object.freeze([
  { key: 'style.background', control: 'color-token', labelKey: propLabelKey('styleBackground'),
    deprecated: HEX_STYLE_DEPRECATION },
  { key: 'style.borderColor', control: 'color-token', labelKey: propLabelKey('styleBorderColor'),
    deprecated: HEX_STYLE_DEPRECATION },
  { key: 'style.textColor', control: 'color-token', labelKey: propLabelKey('styleTextColor'),
    deprecated: HEX_STYLE_DEPRECATION },
]);

export const COMMON_DISPLAY_PROPS: readonly PropMeta[] = Object.freeze([
  { key: 'label', control: 'localized-text', labelKey: propLabelKey('label') },
  { key: 'visibleWhen', control: 'condition', labelKey: propLabelKey('visibleWhen') },
  { key: 'tone', control: 'select', labelKey: propLabelKey('tone'),
    enumValues: ['standard', 'accent', 'positive', 'negative', 'warning', 'secondary'],
    default: 'standard' },
  { key: 'marginBelow', control: 'select', labelKey: propLabelKey('marginBelow'),
    enumValues: ['none', 'small', 'standard', 'large'], default: 'standard' },
]);

export function prop(
  key: string,
  control: PropControl,
  extra: Partial<Omit<PropMeta, 'key' | 'control' | 'labelKey'>> = {},
): PropMeta {
  return { key, control, labelKey: propLabelKey(key), ...extra };
}

export const FIELD_STATES: readonly ElementState[] = Object.freeze(
  ['empty', 'filled', 'readonly', 'disabled', 'error', 'vi', 'en', 'keyboard']);
export const DISPLAY_STATES: readonly ElementState[] = Object.freeze(
  ['empty', 'one', 'many', 'ugly-data', 'vi', 'en']);
export const CONTAINER_STATES: readonly ElementState[] = Object.freeze(
  ['empty', 'one', 'many', 'ugly-data', 'disabled', 'vi', 'en', 'keyboard']);
export const ACTION_STATES: readonly ElementState[] = Object.freeze(
  ['one', 'disabled', 'no-permission', 'vi', 'en', 'keyboard']);
