import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

// UI Gate Inspect desktop: regression cho finding critic 4,0/6,0 —
// list overlap, canvas/panel trong day, tab tran, empty ngoai grid.
const css = readFileSync(new URL('./styles.css', import.meta.url), 'utf8');
const shell = readFileSync(
  new URL('./components/inspect/InspectShell.tsx', import.meta.url), 'utf8');
const tail = css.slice(css.indexOf('Inspect UI Gate >9'));

describe('inspect UI gate desktop', () => {
  it('row phien cao theo noi dung, khong overlap', () => {
    expect(tail).toContain('.ds-btn.inspect-row{height:auto;min-height:54px}');
    expect(tail).toContain('.inspect-row{flex:0 0 auto;height:auto');
  });
  it('canvas va inspector keo het chieu cao', () => {
    expect(tail).toContain('height:calc(100dvh - 80px)');
    expect(tail).toContain('.inspect-detail-grid{display:grid;flex:1 1 auto');
    expect(tail).toContain('.inspect-diagram-viewport{flex:1 1 auto');
  });
  it('tab ngu canh vua mot hang, khong cuon ngang', () => {
    expect(tail).toContain(
      '.inspect-context .inspect-view-tabs{display:flex;flex-wrap:nowrap;\n  overflow:visible');
  });
  it('empty bien trong grid can giua', () => {
    expect(shell).toContain('className="inspect-empty-cell"');
    expect(css).toContain('.inspect-empty-cell{text-align:center');
  });
  it('kiem thu thu gon, cot trai mot viec chinh', () => {
    expect(shell).toContain('inspect-side-tools');
    expect(shell).toContain("tr('inspect.testing')");
  });
});
