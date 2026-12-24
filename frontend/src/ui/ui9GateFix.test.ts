import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { DS_TOKENS, dsCssVars } from '../designSystem';
import { ICON_ALIASES, iconFor } from '../icons/registry';

// UI9 linter/token/icon/contrast desktop 2026-12-24 (main 8e2c3c93):
// khoá lớp chung để token-drift/contrast/icon-semantics không quay lại.
const read = (rel: string) =>
  readFileSync(new URL(rel, import.meta.url), 'utf8');
const styles = read('../styles.css');
const uiCss = read('./ui.css');

function contrast(fg: string, bg: string): number {
  const lum = (hex: string) => {
    const ch = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255)
      .map((c) => (c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4));
    return 0.2126 * ch[0] + 0.7152 * ch[1] + 0.0722 * ch[2];
  };
  const [a, b] = [lum(fg), lum(bg)];
  return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
}

describe('UI9 gate fix lớp chung', () => {
  it('primary-tint là màu palette đặc, không color-mix ngoài palette', () => {
    const vars = dsCssVars();
    expect(vars['--ds-primary-tint']).toBe(DS_TOKENS.color.primaryTintSolid);
    expect(vars['--ds-primary-tint']).not.toContain('color-mix');
    expect(vars['--ds-border-mid']).toBe(DS_TOKENS.color.borderMid);
  });

  it('avatar topbar: primaryHover trên tint đạt AA dư (trước 4.53:1)', () => {
    expect(contrast(DS_TOKENS.color.primaryHover,
      DS_TOKENS.color.primaryTintSolid)).toBeGreaterThan(6);
    expect(styles).toContain('color: var(--ds-primary-hover); font: inherit; font-weight: 700;');
  });

  it('styles.css không còn hex trùng token palette (token hoá đúng giá trị)', () => {
    for (const hex of ['#0e7490', '#155e75', '#52616c', '#dde3e6',
      '#cbd5e1', '#b42318', '#e6f2f5']) {
      expect(styles.toLowerCase()).not.toContain(hex);
    }
    expect(styles).not.toMatch(/color-mix\(in srgb,\s*var\(--accent\)\s*\d+%,\s*#fff\)/);
  });

  it('nút disabled lớp ui đọc được, không opacity làm mờ chữ', () => {
    const block = uiCss.slice(uiCss.indexOf('.ds-btn:disabled'));
    expect(block.slice(0, 180)).toContain('color: var(--ds-text-muted)');
    expect(block.slice(0, 180)).not.toContain('opacity');
    expect(contrast(DS_TOKENS.color.textMuted,
      DS_TOKENS.color.surface2)).toBeGreaterThan(4.5);
  });

  it('icon svg block + căn giữa, không ngồi baseline chữ', () => {
    expect(uiCss).toContain('.ds-btn__icon svg');
    expect(uiCss).toContain('display: block;');
  });

  it('deploy/database có icon chuẩn, alias cấm finding 2026-12-24', () => {
    expect(iconFor('deploy').antd).toBe('RocketOutlined');
    expect(iconFor('deploy', 'primary').antd).toBe('RocketOutlined');
    expect(iconFor('database').antd).toBe('DatabaseOutlined');
    expect(iconFor('retry').antd).toBe('RedoOutlined');
    const forbidden = ICON_ALIASES.filter((a) => a.kind === 'forbidden')
      .map((a) => a.from).join(' ');
    expect(forbidden).toContain('CloudUploadOutlined (Triển khai)');
    expect(forbidden).toContain('ReloadOutlined (Thử lại)');
  });
});
