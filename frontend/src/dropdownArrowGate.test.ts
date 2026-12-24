import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

const css = readFileSync('src/styles.css', 'utf8');
const block = css.slice(css.indexOf('Dropdown arrow right 2026-12-24'));
const builder = readFileSync('src/components/FormBuilder.tsx', 'utf8');

/** Regression: mũi tên dropdown mock canvas dính trái khi placeholder trống. */
describe('dropdown arrow right gate', () => {
  it('mock select/date tách text và suffix, không glyph một text node', () => {
    expect(builder).toContain('mock-input mock-select');
    expect(builder).toContain('<MockPart part="suffix" slot={3} className="mock-input-suffix">');
    expect(builder).toContain('<CanonicalIcon action="chevronDown" />');
    expect(builder).toContain('<CanonicalIcon action="calendar" />');
    expect(builder).not.toContain('{placeholder} ▾');
    expect(builder).not.toContain('{placeholder} ▦');
  });

  it('suffix neo cuối phải ở mock và runtime select/picker', () => {
    expect(block).toContain('.builder-mock .mock-input-suffix{');
    expect(block).toContain('body .ant-select .ant-select-arrow,');
    expect(block).toContain('body .ant-picker .ant-picker-suffix{');
    expect(block).toContain('margin-inline-start:auto;flex:0 0 auto');
  });

  it('clear nằm trái suffix, hover không chồng mũi tên', () => {
    expect(block).toContain('body .ant-select .ant-select-clear,');
    expect(block).toContain('body .ant-picker .ant-picker-clear{');
    expect(block).toContain('inset-inline-end:30px');
  });
});
