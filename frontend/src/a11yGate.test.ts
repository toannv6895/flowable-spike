import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { DS_TOKENS } from './designSystem';
import {
  auditContrast, auditFocusAndAria, contrastRatio,
  type A11yNode, type ContrastPair,
} from './uiGateA11y';

const c = DS_TOKENS.color;

/** Cặp màu chữ/nền thật của design system, đo AA tại token. */
const TEXT_PAIRS: ContrastPair[] = [
  { name: 'text/surface', fg: c.text, bg: c.surface, kind: 'text' },
  { name: 'text/bg', fg: c.text, bg: c.bg, kind: 'text' },
  { name: 'text/primaryTint', fg: c.text, bg: c.primaryTintSolid, kind: 'text' },
  { name: 'muted/surface', fg: c.textMuted, bg: c.surface, kind: 'text' },
  { name: 'muted/bg', fg: c.textMuted, bg: c.bg, kind: 'text' },
  { name: 'placeholder/surface', fg: c.placeholder, bg: c.surface, kind: 'text' },
  { name: 'primary/surface', fg: c.primary, bg: c.surface, kind: 'text' },
  { name: 'surface/primary', fg: c.surface, bg: c.primary, kind: 'text' },
  { name: 'surface/primaryHover', fg: c.surface, bg: c.primaryHover, kind: 'text' },
  { name: 'success/successBg', fg: c.success, bg: c.successBg, kind: 'text' },
  { name: 'danger/dangerBg', fg: c.danger, bg: c.dangerBg, kind: 'text' },
  { name: 'warning/warningBg', fg: c.warning, bg: c.warningBg, kind: 'text' },
  { name: 'frame/surface (viền khung)', fg: c.frame, bg: c.surface, kind: 'non-text' },
  { name: 'borderStrong/surface', fg: c.borderStrong, bg: c.surface, kind: 'non-text' },
];

/**
 * Nợ tương phản đã biết, đo sàn để không tụt thêm; sửa token là
 * quyết định thị giác riêng, không vá trong cụm QA.
 * - borderSubtle là viền control/divider trang trí 1.30:1.
 * - fill đặc success/warning với chữ trắng dưới AA chữ thường.
 */
const DEBT_PAIRS: ContrastPair[] = [
  {
    name: 'borderSubtle/surface', fg: c.borderSubtle, bg: c.surface,
    kind: 'non-text', debtFloor: 1.2,
    debtReason: 'divider mảnh style A #e6e6e6, khung thật dùng frame #8a8a8a đạt non-text',
  },
  {
    name: 'surface/successFill', fg: c.surface, bg: c.successFill,
    kind: 'text', debtFloor: 3.4,
    debtReason: 'fill đặc legacy, chữ trạng thái dùng success AA',
  },
  {
    name: 'surface/warningFill', fg: c.surface, bg: c.warningFill,
    kind: 'text', debtFloor: 2.5,
    debtReason: 'fill đặc legacy, chữ trạng thái dùng warning AA',
  },
];

describe('accessibility audit harness', () => {
  it('contrastRatio khớp mốc WCAG đã biết', () => {
    expect(contrastRatio('#000000', '#ffffff')).toBeCloseTo(21, 1);
    expect(contrastRatio('#ffffff', '#ffffff')).toBeCloseTo(1, 5);
    expect(contrastRatio('#52616c', '#ffffff')).toBeCloseTo(6.39, 1);
    // rgba chữ mờ composite lên nền trước khi đo.
    expect(contrastRatio('rgba(0,0,0,0.25)', '#ffffff'))
      .toBeLessThan(2);
  });

  it('cặp token chữ/nền đạt AA, nợ không tụt sàn', () => {
    expect(auditContrast([...TEXT_PAIRS, ...DEBT_PAIRS])).toEqual([]);
  });

  it('dương: cặp dưới AA và nợ tụt sàn bị bắt', () => {
    const bad = auditContrast([
      { name: 'x', fg: '#d9930d', bg: '#ffffff', kind: 'text' },
      {
        name: 'y', fg: '#ffffff', bg: '#e8c87a', kind: 'text',
        debtFloor: 2.5,
      },
    ]);
    expect(bad.map((f) => f.rule)).toEqual([
      'contrast-aa', 'contrast-debt-regression',
    ]);
  });

  it('âm: node chuẩn focus/aria không finding', () => {
    const nodes: A11yNode[] = [
      { id: 'save', tag: 'button', accessibleName: 'Lưu' },
      {
        id: 'refresh', tag: 'button', iconOnly: true,
        accessibleName: 'Làm mới',
      },
      { id: 'name', tag: 'input', labelled: true, accessibleName: 'Tên' },
      { id: 'logo', tag: 'img', alt: '' , ariaHidden: true },
      {
        id: 'menu', tag: 'button', accessibleName: 'Thao tác khác',
        hasPopup: true, ariaExpanded: false,
      },
      {
        id: 'tab1', tag: 'div', role: 'tab', tabIndex: 0,
        accessibleName: 'Tổng quan', keyboardHandler: true,
      },
    ];
    expect(auditFocusAndAria(nodes)).toEqual([]);
  });

  it('dương: tabIndex dương, icon không tên, aria-hidden focus', () => {
    const nodes: A11yNode[] = [
      { id: 'a', tag: 'button', tabIndex: 2, accessibleName: 'A' },
      { id: 'b', tag: 'button', tabIndex: 2, iconOnly: true },
      {
        id: 'c', tag: 'a', ariaHidden: true, accessibleName: 'C',
      },
      { id: 'd', tag: 'img' },
      { id: 'e', tag: 'input', labelled: false },
      {
        id: 'f', tag: 'button', accessibleName: 'F', hasPopup: true,
      },
      {
        id: 'g', tag: 'div', role: 'button', tabIndex: 0,
        accessibleName: 'G', keyboardHandler: false,
      },
    ];
    const rules = auditFocusAndAria(nodes).map((f) => f.rule);
    expect(rules).toContain('focus-positive-tabindex');
    expect(rules).toContain('focus-duplicate-positive-tabindex');
    expect(rules).toContain('interactive-no-accessible-name');
    expect(rules).toContain('aria-hidden-focusable');
    expect(rules).toContain('img-no-alt');
    expect(rules).toContain('input-no-label');
    expect(rules).toContain('disclosure-no-aria-expanded');
    expect(rules).toContain('role-interactive-no-keyboard');
  });

  it('lớp chung: focus ring toàn cục + switch/palette icon aria', () => {
    const css = readFileSync('src/styles.css', 'utf8');
    expect(css).toContain(
      ':focus-visible{outline:2px solid var(--ds-primary)');
    const runtime = readFileSync('src/components/AntdFormView.tsx', 'utf8');
    // Switch không text nhìn thấy phải có aria-label từ nhãn field.
    expect(runtime).toContain(
      'aria-label={resolveLabel(c.label, ctx.locale)}');
    const icons = readFileSync('src/components/PaletteIcons.tsx', 'utf8');
    expect(icons).toContain('aria-hidden');
    // Không tabIndex dương cứng trong runtime/builder element.
    for (const src of [runtime,
      readFileSync('src/components/FormBuilder.tsx', 'utf8'),
      readFileSync('src/components/elements/P0ElementField.tsx', 'utf8'),
      readFileSync('src/components/elements/P0GridField.tsx', 'utf8')]) {
      expect(src).not.toMatch(/tabIndex=\{[1-9]/);
      expect(src).not.toMatch(/tabIndex="[1-9]/);
    }
  });
});

describe('R94 contrast/perf gate', () => {
  it('chữ phụ/placeholder/fx đạt AA, content-visibility danh sách dài', () => {
    expect(contrastRatio('#6b6b6b', '#ffffff')).toBeGreaterThanOrEqual(4.5);
    expect(contrastRatio('#757575', '#ffffff')).toBeGreaterThanOrEqual(4.5);
    const css = readFileSync('src/styles.css', 'utf8');
    expect(css).toContain('.builder-prop-head-meta,.builder-properties .muted{color:#6b6b6b}');
    expect(css).toContain('content-visibility:auto');
    expect(css).toContain('@media (prefers-reduced-motion:reduce)');
  });
});
