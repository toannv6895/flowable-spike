// Enum ngữ nghĩa đóng lưu trong schema. Không class/CSS/hex tùy ý.
// Một bảng map duy nhất enum -> token role; renderer/token slice map
// token role -> giá trị thật (DS_TOKENS), component không tự map lại.

export const LABEL_POSITIONS = ['top', 'left', 'hidden'] as const;
export type LabelPosition = (typeof LABEL_POSITIONS)[number];

export const TONES = ['standard', 'accent', 'positive', 'negative', 'warning', 'secondary'] as const;
export type Tone = (typeof TONES)[number];

export const PROMINENCES = ['primary', 'secondary', 'tertiary', 'danger'] as const;
export type Prominence = (typeof PROMINENCES)[number];

export const MARGIN_BELOW_VALUES = ['none', 'small', 'standard', 'large'] as const;
export type MarginBelow = (typeof MARGIN_BELOW_VALUES)[number];

export const HEADING_LEVELS = [1, 2, 3, 4, 5, 6] as const;
export type HeadingLevel = (typeof HEADING_LEVELS)[number];

/** Style class định sẵn hiện hành (khớp STYLE_CLASSES trong schema.ts,
 *  test đối chiếu hai chiều). Không nhận class tùy ý từ definition. */
export const STYLE_CLASS_VALUES = [
  'card-shadow', 'muted', 'highlight', 'compact', 'bordered', 'rounded',
] as const;
export type StyleClassValue = (typeof STYLE_CLASS_VALUES)[number];

export const SEMANTIC_ENUMS = Object.freeze({
  labelPosition: LABEL_POSITIONS,
  tone: TONES,
  prominence: PROMINENCES,
  marginBelow: MARGIN_BELOW_VALUES,
  headingLevel: HEADING_LEVELS,
  styleClass: STYLE_CLASS_VALUES,
} as const);

export type SemanticEnumName = keyof typeof SEMANTIC_ENUMS;

/** Map duy nhất enum ngữ nghĩa -> token role (không phải class/CSS). */
export const TONE_TOKEN_ROLES: Readonly<Record<Tone, string>> = Object.freeze({
  standard: 'color.text',
  accent: 'color.primary',
  positive: 'color.success',
  negative: 'color.error',
  warning: 'color.warning',
  secondary: 'color.textSecondary',
});

export const PROMINENCE_TOKEN_ROLES: Readonly<Record<Prominence, string>> = Object.freeze({
  primary: 'color.primary',
  secondary: 'color.border',
  tertiary: 'color.textSecondary',
  danger: 'color.error',
});

export const MARGIN_BELOW_TOKEN_ROLES: Readonly<Record<MarginBelow, string>> = Object.freeze({
  none: 'spacing.none',
  small: 'spacing.small',
  standard: 'spacing.standard',
  large: 'spacing.large',
});

export function isSemanticEnumValue(name: SemanticEnumName, value: unknown): boolean {
  return (SEMANTIC_ENUMS[name] as readonly unknown[]).includes(value);
}
