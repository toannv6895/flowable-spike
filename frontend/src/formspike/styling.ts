import type { CSSProperties } from 'react';
import {
  BUTTON_SIZES, BUTTON_VARIANTS, ButtonSize, ButtonVariant,
  ComponentStyle, ComponentType, FormComponent, STYLE_CLASSES, StyleClass,
} from './schema';

// Styling an toàn dùng chung runtime + canvas builder: chỉ màu hex,
// align enum, viền/bo góc trong giới hạn và style class định sẵn.
// Giá trị lạ (definition cũ/tự sửa JSON) bị bỏ qua, không đưa vào CSS.

export const BUTTON_COMPONENT_TYPES: readonly ComponentType[] = [
  'button', 'actionButton', 'createInstanceButton',
  'userEventListenerButton', 'expressionButton', 'serviceButton',
];

/** Component hiện tab Hiển thị trong editor và áp style ở runtime. */
export const STYLED_COMPONENT_TYPES: readonly ComponentType[] = [
  ...BUTTON_COMPONENT_TYPES,
  'modal', 'panel', 'tabs', 'accordion', 'wizard', 'subform',
  'heading', 'label', 'textDisplay', 'alert', 'badge', 'datatable',
  'kpi', 'chart', 'scopeDetail', 'list', 'record',
  // R57: control nhập chính cũng có Giao diện depth.
  'text', 'number', 'select', 'date', 'checkbox', 'switch', 'radio',
  'rating', 'calculated', 'panel', 'dynamicPanel', 'matrix',
];

export function isButtonComponent(type: ComponentType): boolean {
  return BUTTON_COMPONENT_TYPES.includes(type);
}

export function supportsStyle(type: ComponentType): boolean {
  return STYLED_COMPONENT_TYPES.includes(type);
}

const HEX_COLOR = /^#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$/;

export function isHexColor(value: unknown): value is string {
  return typeof value === 'string' && HEX_COLOR.test(value);
}

export function isStyleClass(value: unknown): value is StyleClass {
  return typeof value === 'string'
    && (STYLE_CLASSES as readonly string[]).includes(value);
}

/** Class CSS thật cho style class định sẵn; lạ -> undefined. */
export function styleClassName(styleClass: unknown): string | undefined {
  return isStyleClass(styleClass) ? `flw-style-${styleClass}` : undefined;
}

function clamped(value: unknown, min: number, max: number): number | undefined {
  return typeof value === 'number' && Number.isFinite(value)
    ? Math.max(min, Math.min(max, Math.round(value))) : undefined;
}

/** CSSProperties đã sanitize từ ComponentStyle (rỗng nếu không có style). */
export function componentCssStyle(
  style: ComponentStyle | undefined,
): CSSProperties {
  if (!style) return {};
  const css: CSSProperties = {};
  if (isHexColor(style.background)) css.background = style.background;
  if (isHexColor(style.textColor)) css.color = style.textColor;
  const borderWidth = clamped(style.borderWidth, 0, 8);
  if (isHexColor(style.borderColor) || borderWidth !== undefined) {
    css.borderStyle = 'solid';
    css.borderWidth = borderWidth ?? 1;
    if (isHexColor(style.borderColor)) css.borderColor = style.borderColor;
  }
  const radius = clamped(style.borderRadius, 0, 32);
  if (radius !== undefined) css.borderRadius = radius;
  if (style.align === 'left' || style.align === 'center'
    || style.align === 'right') {
    css.textAlign = style.align;
  }
  // R57 style depth từng cạnh, sanitize giới hạn an toàn.
  const fontSize = clamped(style.fontSize, 10, 32);
  if (fontSize !== undefined) css.fontSize = fontSize;
  if (style.fontWeight === 400 || style.fontWeight === 500
    || style.fontWeight === 600 || style.fontWeight === 700) {
    css.fontWeight = style.fontWeight;
  }
  const pad = (v: unknown) => clamped(v, 0, 48);
  if (pad(style.paddingTop) !== undefined) css.paddingTop = pad(style.paddingTop);
  if (pad(style.paddingRight) !== undefined) css.paddingRight = pad(style.paddingRight);
  if (pad(style.paddingBottom) !== undefined) css.paddingBottom = pad(style.paddingBottom);
  if (pad(style.paddingLeft) !== undefined) css.paddingLeft = pad(style.paddingLeft);
  const margin = (v: unknown) => clamped(v, -24, 64);
  if (margin(style.marginTop) !== undefined) css.marginTop = margin(style.marginTop);
  if (margin(style.marginBottom) !== undefined) css.marginBottom = margin(style.marginBottom);
  if (typeof style.opacity === 'number' && Number.isFinite(style.opacity)) {
    css.opacity = Math.max(0.2, Math.min(1, style.opacity));
  }
  if (style.italic === true) css.fontStyle = 'italic';
  if (style.underline === true) css.textDecoration = 'underline';
  if (style.shadow === 'sm') css.boxShadow = '0 1px 4px rgba(15,60,55,.14)';
  if (style.shadow === 'md') css.boxShadow = '0 6px 20px rgba(15,60,55,.18)';
  return css;
}

export function componentClassName(
  component: Pick<FormComponent, 'style'>,
  base?: string,
): string | undefined {
  const classes = [base, styleClassName(component.style?.styleClass)]
    .filter(Boolean);
  return classes.length ? classes.join(' ') : undefined;
}

export function buttonVariant(component: Pick<FormComponent, 'variant'>): ButtonVariant {
  return component.variant && BUTTON_VARIANTS.includes(component.variant)
    ? component.variant : 'default';
}

export function buttonSize(component: Pick<FormComponent, 'size'>): ButtonSize {
  return component.size && BUTTON_SIZES.includes(component.size)
    ? component.size : 'middle';
}

/** Props antd Button từ variant/size: danger = primary + danger. */
export function antdButtonProps(
  component: Pick<FormComponent, 'variant' | 'size'>,
): { type: 'primary' | 'default' | 'dashed' | 'link' | 'text'; danger?: boolean; size: ButtonSize } {
  const variant = buttonVariant(component);
  return {
    type: variant === 'danger' ? 'primary' : variant,
    ...(variant === 'danger' ? { danger: true } : {}),
    size: buttonSize(component),
  };
}

/** Class mock nút trên canvas khớp variant runtime (hết xanh giả). */
export function mockButtonClass(
  component: Pick<FormComponent, 'variant' | 'size' | 'style'>,
): string {
  return [
    'builder-mock', 'mock-button',
    `mock-button-${buttonVariant(component)}`,
    `mock-button-${buttonSize(component)}`,
    styleClassName(component.style?.styleClass),
  ].filter(Boolean).join(' ');
}
