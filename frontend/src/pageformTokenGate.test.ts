import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';
import { describe, expect, it } from 'vitest';
import { DS_ANTD_THEME, DS_TOKENS, dsCssVars } from './designSystem';
import { auditContrast } from './uiGateA11y';

// Wave A P0 T1-T3 (31/12/2026): token bổ sung vào DS_TOKENS một
// nguồn (không namespace --pf-* song song), focus ring một kiểu
// 4 vùng builder, target icon>=24/control>=32, contrast/lint gate.
const read = (rel: string) =>
  readFileSync(new URL(rel, import.meta.url), 'utf8');
const styles = read('./styles.css');
const uiCss = read('./ui/ui.css');
const reportCss = read('./reportdesigner/reportDesigner.css');

describe('T1 token vào DS_TOKENS + antd theme một nguồn', () => {
  it('focusRing/changedDot/textDisabled + focus/target token + CSS var', () => {
    expect(DS_TOKENS.color.focusRing).toBe(DS_TOKENS.color.primary);
    expect(DS_TOKENS.color.changedDot).toBe('#d97706');
    // Không hạ contrast disabled AA hiện hữu (placeholder 6.39:1)
    // xuống 3.06:1 của packet: token riêng nhưng giữ giá trị AA.
    expect(DS_TOKENS.color.textDisabled).toBe(DS_TOKENS.color.placeholder);
    expect(DS_TOKENS.focus).toEqual({ width: 2, offset: 1 });
    expect(DS_TOKENS.target).toEqual({ iconMin: 24, controlMin: 32 });
    const vars = dsCssVars();
    expect(vars['--ds-focus-ring']).toBe(DS_TOKENS.color.focusRing);
    expect(vars['--ds-focus-width']).toBe('2px');
    expect(vars['--ds-focus-offset']).toBe('1px');
    expect(vars['--ds-changed-dot']).toBe('#d97706');
    expect(vars['--ds-text-disabled']).toBe(DS_TOKENS.color.textDisabled);
    expect(vars['--ds-target-icon-min']).toBe('24px');
    expect(vars['--ds-target-control-min']).toBe('32px');
    expect(DS_ANTD_THEME.token.colorTextDisabled)
      .toBe(DS_TOKENS.color.textDisabled);
  });

  it('không namespace --pf- song song, không hex mới ngoài token trong CSS chạm tới', () => {
    for (const css of [styles, uiCss, reportCss]) {
      expect(css).not.toContain('--pf-');
    }
    // P2-T1: quét toàn frontend/src (trừ test), 0 namespace song song.
    const srcDir = new URL('.', import.meta.url).pathname;
    const walk = (dir: string): string[] => readdirSync(dir, { withFileTypes: true })
      .flatMap((e) => e.isDirectory() ? walk(join(dir, e.name))
        : /\.(ts|tsx|css)$/.test(e.name) && !/\.test\./.test(e.name)
          ? [join(dir, e.name)] : []);
    const offenders = walk(srcDir)
      .filter((f) => readFileSync(f, 'utf8').includes('--pf-'));
    expect(offenders).toEqual([]);
    expect(styles).not.toContain('#d97706');
    expect(uiCss).not.toContain('#d97706');
    expect(reportCss).not.toContain('#d97706');
  });
});

describe('T2 focus ring một kiểu + target', () => {
  it('focus-visible toàn cục + primitive dùng token focus, không chép px/hex', () => {
    expect(styles).toContain(
      ':focus-visible{outline:var(--ds-focus-width) solid var(--ds-focus-ring);'
      + 'outline-offset:var(--ds-focus-offset)}');
    expect(uiCss).toContain('outline: var(--ds-focus-width) solid var(--ds-focus-ring);');
    expect(uiCss).toContain('outline-offset: var(--ds-focus-offset);');
  });

  it('4 vùng builder palette/canvas/inspector/topbar cùng một ring', () => {
    for (const region of ['.builder-palette', '.builder-center',
      '.builder-properties', '.builder-topbar']) {
      expect(styles).toContain(`.form-builder-root ${region} :focus-visible`);
    }
  });

  it('target: icon-btn sàn 24, control builder sàn 32 qua token', () => {
    expect(uiCss).toContain('min-width: var(--ds-target-icon-min);');
    expect(uiCss).toContain('min-height: var(--ds-target-icon-min);');
    expect(styles).toContain('min-height:var(--ds-target-control-min)');
  });
});

describe('T3 contrast + changedDot kèm tooltip chữ', () => {
  it('chữ >=4.5, non-text (focus/changedDot) >=3 trên surface', () => {
    const c = DS_TOKENS.color;
    expect(auditContrast([
      { name: 'textDisabled/surface', fg: c.textDisabled, bg: c.surface, kind: 'text' },
      { name: 'focusRing/surface', fg: c.focusRing, bg: c.surface, kind: 'non-text' },
      { name: 'changedDot/surface', fg: c.changedDot, bg: c.surface, kind: 'non-text' },
    ])).toEqual([]);
    // Dương: cặp dưới ngưỡng bị gate bắt (seeded fail).
    expect(auditContrast([
      { name: 'bad', fg: '#e8c87a', bg: '#ffffff', kind: 'non-text' },
    ]).map((f) => f.rule)).toEqual(['contrast-aa']);
  });

  it('marker changed dùng token changedDot + title chữ VI/EN', () => {
    expect(reportCss).toContain('background: var(--ds-changed-dot);');
    const designer = read('./reportdesigner/ReportDesigner.tsx');
    const bookmark = read('./reportdesigner/StyleBookmarkPanel.tsx');
    expect(designer).toContain("title={t('reportDesigner.propChanged')}");
    expect(bookmark).toContain("title={t('reportDesigner.propChanged')}");
    const messages = read('./reportdesigner/messages/designerMessages.ts');
    expect(messages).toContain("'reportDesigner.propChanged': \"Đã sửa so với mặc định\"");
    expect(messages).toContain("'reportDesigner.propChanged': \"Changed from default\"");
  });
});

describe('P2-T1 cascade builder: 0 declaration chết bị shadow', () => {
  it('cùng selector/context, declaration sớm bị rule sau ghi đè = 0', () => {
    // Computed diff ngoài duyệt = 0 theo cấu trúc: chỉ xoá declaration
    // mà rule sau cùng selector + cùng @media ghi đè đúng property đó
    // (không !important sớm, không rule selector dùng chung dấu phẩy).
    const masked = styles.replace(/\/\*[\s\S]*?\*\//g,
      (m) => m.replace(/[^\n]/g, ' '));
    type Rule = { ctx: string; sel: string; body: string };
    const rules: Rule[] = [];
    const parse = (text: string, ctx: string) => {
      let i = 0;
      while (i < text.length) {
        const j = text.indexOf('{', i);
        if (j < 0) break;
        const sel = text.slice(i, j).trim();
        let depth = 1; let k = j + 1;
        while (k < text.length && depth) {
          if (text[k] === '{') depth += 1;
          else if (text[k] === '}') depth -= 1;
          k += 1;
        }
        const body = text.slice(j + 1, k - 1);
        if (sel.startsWith('@media') || sel.startsWith('@supports')) {
          parse(body, `${ctx}|${sel}`);
        } else if (!sel.startsWith('@')) {
          rules.push({ ctx, sel, body });
        }
        i = k;
      }
    };
    parse(masked, '');
    const byKey = new Map<string, string[][]>();
    for (const rule of rules) {
      if (!rule.sel.includes('builder-') || rule.sel.includes(',')) continue;
      const props = rule.body.split(';').map((d) => d.split(':')[0]?.trim())
        .filter(Boolean) as string[];
      const key = `${rule.ctx} ${rule.sel}`;
      byKey.set(key, [...(byKey.get(key) ?? []), props]);
    }
    const shadowed: string[] = [];
    for (const [key, lists] of byKey) {
      lists.forEach((props, idx) => {
        for (const prop of props) {
          if (lists.slice(idx + 1).some((later) => later.includes(prop))) {
            shadowed.push(`${key} ${prop}`);
          }
        }
      });
    }
    expect(shadowed).toEqual([]);
  });
});
