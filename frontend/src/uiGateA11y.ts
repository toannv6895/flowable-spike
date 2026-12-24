/**
 * UI Gate accessibility audit harness (desktop, P1 cụm D 2026-12-24).
 * Logic thuần, seeded được trong vitest không cần browser:
 * tương phản WCAG từ token, thứ tự focus, tên truy cập/aria.
 * Đo trên trang thật là việc của linter DOM; harness này chặn
 * regression ở lớp token + contract node trước khi render.
 */

export interface Rgb { r: number; g: number; b: number; a: number }

export function parseColor(value: string): Rgb | null {
  const hex = /^#([0-9a-f]{3}|[0-9a-f]{6}|[0-9a-f]{8})$/i.exec(value.trim());
  if (hex) {
    const h = hex[1].length === 3
      ? hex[1].split('').map((c) => c + c).join('') : hex[1];
    return {
      r: parseInt(h.slice(0, 2), 16),
      g: parseInt(h.slice(2, 4), 16),
      b: parseInt(h.slice(4, 6), 16),
      a: h.length === 8 ? parseInt(h.slice(6, 8), 16) / 255 : 1,
    };
  }
  const rgba = new RegExp(
    '^rgba?\\(\\s*(\\d+)\\s*,\\s*(\\d+)\\s*,\\s*(\\d+)\\s*'
    + '(?:,\\s*([\\d.]+)\\s*)?\\)$').exec(value.trim());
  if (rgba) {
    return {
      r: Number(rgba[1]), g: Number(rgba[2]), b: Number(rgba[3]),
      a: rgba[4] === undefined ? 1 : Number(rgba[4]),
    };
  }
  return null;
}

/** Alpha composite màu chữ lên nền đặc trước khi đo tương phản. */
export function compositeOver(fg: Rgb, bg: Rgb): Rgb {
  const mix = (f: number, b: number) => Math.round(f * fg.a + b * (1 - fg.a));
  return { r: mix(fg.r, bg.r), g: mix(fg.g, bg.g), b: mix(fg.b, bg.b), a: 1 };
}

export function relativeLuminance({ r, g, b }: Rgb): number {
  const lin = (v: number) => {
    const c = v / 255;
    return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  };
  return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
}

/** Tỉ lệ tương phản WCAG 2.x, 1..21. Nền phải đặc. */
export function contrastRatio(fgValue: string, bgValue: string): number {
  const fg = parseColor(fgValue);
  const bg = parseColor(bgValue);
  if (!fg || !bg) return Number.NaN;
  const solid = fg.a < 1 ? compositeOver(fg, bg) : fg;
  const [hi, lo] = [relativeLuminance(solid), relativeLuminance(bg)]
    .sort((a, b) => b - a);
  return (hi + 0.05) / (lo + 0.05);
}

export type ContrastKind = 'text' | 'large-text' | 'non-text';

export interface ContrastPair {
  name: string;
  fg: string;
  bg: string;
  kind: ContrastKind;
  /** Nợ đã biết: vẫn đo, chỉ báo khi tụt dưới sàn ghi ở đây. */
  debtFloor?: number;
  debtReason?: string;
}

export interface A11yFinding {
  rule: string;
  id: string;
  measured: string;
  expected: string;
}

export const CONTRAST_MIN: Record<ContrastKind, number> = {
  text: 4.5,
  'large-text': 3,
  'non-text': 3,
};

export function auditContrast(pairs: ContrastPair[]): A11yFinding[] {
  const findings: A11yFinding[] = [];
  for (const pair of pairs) {
    const ratio = contrastRatio(pair.fg, pair.bg);
    const min = CONTRAST_MIN[pair.kind];
    if (Number.isNaN(ratio)) {
      findings.push({
        rule: 'contrast-unparseable', id: pair.name,
        measured: `${pair.fg} trên ${pair.bg}`,
        expected: 'màu hex/rgba đo được',
      });
    } else if (pair.debtFloor !== undefined) {
      if (ratio < pair.debtFloor) {
        findings.push({
          rule: 'contrast-debt-regression', id: pair.name,
          measured: `${ratio.toFixed(2)}:1`,
          expected: `không tụt dưới sàn nợ ${pair.debtFloor}:1`
            + ` (${pair.debtReason ?? 'nợ đã ghi'})`,
        });
      }
    } else if (ratio < min) {
      findings.push({
        rule: 'contrast-aa', id: pair.name,
        measured: `${ratio.toFixed(2)}:1 (${pair.fg} trên ${pair.bg})`,
        expected: `>= ${min}:1 cho ${pair.kind}`,
      });
    }
  }
  return findings;
}

export interface A11yNode {
  id: string;
  /** Thẻ/role gốc: button, a, input, select, img, div... */
  tag: string;
  role?: string;
  tabIndex?: number;
  ariaHidden?: boolean;
  /** Tên truy cập đã resolve: aria-label/labelledby/text/alt. */
  accessibleName?: string;
  /** Chỉ icon, không text nhìn thấy. */
  iconOnly?: boolean;
  alt?: string;
  /** Input có label gắn (label for / aria-label / labelledby). */
  labelled?: boolean;
  hasPopup?: boolean;
  ariaExpanded?: boolean;
  /** role tương tác tự chế có handler phím Enter/Space. */
  keyboardHandler?: boolean;
  disabled?: boolean;
}

const NATIVE_INTERACTIVE = new Set(['button', 'a', 'input', 'select',
  'textarea', 'summary']);
const INTERACTIVE_ROLES = new Set(['button', 'link', 'checkbox', 'radio',
  'switch', 'tab', 'menuitem', 'option', 'textbox', 'combobox', 'slider']);

export function isFocusable(node: A11yNode): boolean {
  if (node.disabled) return false;
  if (node.tabIndex !== undefined) return node.tabIndex >= 0;
  return NATIVE_INTERACTIVE.has(node.tag)
    || (node.role !== undefined && INTERACTIVE_ROLES.has(node.role));
}

/**
 * Focus order + aria trên danh sách node theo thứ tự DOM.
 * tabIndex dương phá thứ tự tự nhiên nên cấm; node tương tác
 * phải có tên truy cập; aria-hidden không được chứa focus.
 */
export function auditFocusAndAria(nodes: A11yNode[]): A11yFinding[] {
  const findings: A11yFinding[] = [];
  const push = (rule: string, node: A11yNode, measured: string,
    expected: string) => findings.push({
    rule, id: node.id, measured, expected,
  });
  const positive = new Map<number, string[]>();
  for (const node of nodes) {
    const interactive = NATIVE_INTERACTIVE.has(node.tag)
      || (node.role !== undefined && INTERACTIVE_ROLES.has(node.role));
    if (node.tabIndex !== undefined && node.tabIndex > 0) {
      positive.set(node.tabIndex,
        [...(positive.get(node.tabIndex) ?? []), node.id]);
      push('focus-positive-tabindex', node,
        `tabIndex=${node.tabIndex}`,
        'tabIndex 0/-1, thứ tự theo DOM');
    }
    if (node.ariaHidden && isFocusable(node)) {
      push('aria-hidden-focusable', node, 'aria-hidden nhưng focus được',
        'gỡ aria-hidden hoặc tabIndex=-1 + disabled');
    }
    if (interactive && !node.disabled
      && !(node.accessibleName ?? '').trim()) {
      push('interactive-no-accessible-name', node,
        node.iconOnly ? 'nút chỉ icon, không aria-label'
          : 'phần tử tương tác không tên truy cập',
        'aria-label hoặc text nhìn thấy');
    }
    if (node.tag === 'img' && node.alt === undefined && !node.ariaHidden) {
      push('img-no-alt', node, 'img thiếu alt',
        'alt mô tả, hoặc alt="" + aria-hidden nếu trang trí');
    }
    if (['input', 'select', 'textarea'].includes(node.tag)
      && node.labelled === false) {
      push('input-no-label', node, 'input không label gắn',
        'label for / aria-label / aria-labelledby');
    }
    if (node.hasPopup && node.ariaExpanded === undefined) {
      push('disclosure-no-aria-expanded', node,
        'mở popup/menu nhưng thiếu aria-expanded',
        'aria-expanded theo trạng thái mở/đóng');
    }
    if (node.role !== undefined && INTERACTIVE_ROLES.has(node.role)
      && !NATIVE_INTERACTIVE.has(node.tag)
      && node.keyboardHandler === false) {
      push('role-interactive-no-keyboard', node,
        `role=${node.role} trên <${node.tag}> không handler phím`,
        'Enter/Space kích hoạt như nút thật, hoặc dùng thẻ gốc');
    }
  }
  for (const [tabIndex, ids] of positive) {
    if (ids.length > 1) {
      findings.push({
        rule: 'focus-duplicate-positive-tabindex',
        id: ids.join(','),
        measured: `tabIndex=${tabIndex} dùng ${ids.length} lần`,
        expected: 'không tabIndex dương',
      });
    }
  }
  return findings;
}
