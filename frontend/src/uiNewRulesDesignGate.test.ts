import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

const css = readFileSync('src/styles.css', 'utf8');
const formBuilder = readFileSync('src/components/FormBuilder.tsx', 'utf8');
const databuilderCss = readFileSync(
  'src/components/databuilder/databuilder.css', 'utf8');

/** Regression UI Gate rules mới cụm Design/editor/builder (2026-12-24):
 *  control-part-inline-end (mũi tên dropdown neo cuối phải),
 *  control-part-vertical-center, panel-listview-bottom-balance. */
describe('ui new rules design gate', () => {
  it('mock select/date tách suffix riêng, không gộp glyph vào text node', () => {
    expect(formBuilder).toContain('builder-mock mock-input mock-select');
    expect(formBuilder).toContain('className="mock-input-text"');
    expect(formBuilder).toContain('CanonicalIcon action="chevronDown" className="mock-input-suffix"');
    expect(formBuilder).not.toContain('{placeholder} ▾');
    expect(formBuilder).not.toContain('{placeholder} ▦');
  });

  it('suffix mock neo cuối phải và value cắt ellipsis', () => {
    expect(css).toContain('.builder-mock .mock-input-suffix{');
    expect(css).toContain('margin-inline-start:auto;flex:0 0 auto');
    expect(css).toContain('.builder-mock .mock-input-text{');
  });

  it('builder dữ liệu kéo gần hết chiều cao, card cuối mỗi cột giãn đáy', () => {
    expect(databuilderCss).toContain('min-height: calc(100dvh - 150px)');
    expect(databuilderCss).toContain(
      '.db-main > .card:last-child, .db-rail > .card:last-child { flex: 1 1 auto; }');
    expect(databuilderCss).toContain(
      '.db-layout { grid-template-columns: 1fr; min-height: 0; }');
  });
});
