import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

// Regression QA28 DES-1 (toast dưới viewport, senior-qa toast-geom2/3):
// antd 6 holder .ant-message/.ant-notification là position:fixed;
// height:100vh, placement class (.ant-message-top, specificity 0,2,0)
// đặt top theo config + bottom:auto, left:50% + translateX(-50%).
// Override cũ `.ant-message{top:auto!important;bottom:24px;...}`
// (specificity 0,1,0) thắng top bằng !important nhưng thua bottom:auto
// của placement -> top:auto + bottom:auto -> holder fixed rơi về
// static position sau shell 100vh: rect y=100vh, notice y=100vh+24,
// user không thấy toast nào. Cùng cơ chế ở .ant-notification mobile.
// Khóa contract: không rule nào được đặt vị trí lên holder; vị trí
// toast chỉ qua message.config/notification.config (ui.tsx top:72).
// Geometry thật kiểm chứng bằng Chromium trong báo cáo dev-toast.
const cssFiles = [
  '../styles.css',
  '../ui/ui.css',
  '../reportdesigner/reportDesigner.css',
] as const;
const ui = readFileSync(new URL('./ui.tsx', import.meta.url), 'utf8');

const HOLDER_SELECTORS = ['.ant-message', '.ant-notification'];
const FORBIDDEN = [
  'top', 'bottom', 'left', 'right', 'inset', 'inset-block',
  'inset-inline', 'transform', 'position', 'height', 'width',
];

function holderDeclarations(css: string): string[] {
  const noComments = css.replace(/\/\*[\s\S]*?\*\//g, '');
  const found: string[] = [];
  for (const match of noComments.matchAll(/([^{}]+)\{([^{}]*)\}/g)) {
    const selectors = match[1].split(',').map((s) => s.trim());
    if (!selectors.some((s) => HOLDER_SELECTORS.includes(s))) continue;
    for (const decl of match[2].split(';')) {
      const prop = decl.split(':')[0]?.trim().toLowerCase();
      if (prop) found.push(prop);
    }
  }
  return found;
}

describe('toast holder placement (QA28 DES-1)', () => {
  it.each(cssFiles)('%s không override vị trí holder antd 6', (file) => {
    const css = readFileSync(new URL(file, import.meta.url), 'utf8');
    const bad = holderDeclarations(css).filter((p) => FORBIDDEN.includes(p));
    expect(bad).toEqual([]);
  });

  it('vị trí toast qua config top-center dưới topbar, không qua CSS holder', () => {
    expect(ui).toContain('message.config({ top: 128, maxCount: 3 })');
    expect(ui).toContain('notification.config({ top: 128, maxCount: 3 })');
  });
});
