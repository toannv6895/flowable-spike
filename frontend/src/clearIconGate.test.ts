import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

const css = readFileSync('src/styles.css', 'utf8');
const block = css.slice(css.indexOf('Clear icon center 2026-12-24'));

/** Regression: clear 24px không lệch tâm dọc như margin-top âm của icon 12px. */
describe('clear icon center gate', () => {
  it('block nằm cuối styles.css để thắng rule clear cũ', () => {
    expect(block.length).toBeGreaterThan(300);
    expect(css.indexOf('Clear icon center 2026-12-24'))
      .toBeGreaterThan(css.indexOf('body .ant-select .ant-select-clear,'));
  });

  it('Select/AutoComplete và DatePicker clear neo tâm 50%', () => {
    expect(block).toContain('body .ant-select .ant-select-clear,');
    expect(block).toContain('body .ant-picker .ant-picker-clear{');
    expect(block).toContain('top:50%;margin-top:0;transform:translateY(-50%)');
  });

  it('Input clear/prefix/suffix và arrow/suffix căn giữa flex', () => {
    expect(block).toContain('.ant-input-clear-icon,');
    expect(block).toContain('.ant-input-prefix,');
    expect(block).toContain('.ant-input-suffix,');
    expect(block).toContain('.ant-select-arrow,');
    expect(block).toContain('.ant-picker-suffix{');
    expect(block).toContain('align-self:center;margin-top:0;margin-bottom:0');
  });
});
