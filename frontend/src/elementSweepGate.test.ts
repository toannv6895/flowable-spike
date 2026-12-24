import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

const css = readFileSync('src/styles.css', 'utf8');
const block = css.slice(css.indexOf('Element sweep control-part 2026-12-24'));

/** Regression rà soát element: bộ phận trong control không lệch tâm dọc. */
describe('element sweep control-part gate', () => {
  it('switch handle neo tâm thay vì top cố định theo token cũ', () => {
    expect(block).toContain('body .ant-switch .ant-switch-handle{');
    expect(block).toContain('top:50%;transform:translateY(-50%)');
  });

  it('pagination mọi bộ phận cùng thang chiều cao và căn giữa', () => {
    expect(block).toContain('body .ant-pagination{align-items:center}');
    expect(block).toContain('.ant-pagination-jump-prev');
    expect(block).toContain('.ant-pagination-options .ant-select');
    expect(block).toContain('.ant-pagination-small .ant-pagination-options-quick-jumper input');
  });

  it('affix/input-number/picker/select đúng thang 28/32/36 theo size', () => {
    expect(block).toContain('body .ant-input-affix-wrapper-lg{min-height:var(--ds-control-h-lg)}');
    expect(block).toContain('body .ant-input-number-sm{min-height:var(--ds-control-h-sm)}');
    expect(block).toContain('body .ant-input-number-lg{min-height:var(--ds-control-h-lg)}');
    expect(block).toContain('body .ant-picker{min-height:var(--ds-control-h);align-items:center}');
    expect(block).toContain('body .ant-select-lg{min-height:var(--ds-control-h-lg)}');
  });

  it('segmented căn giữa flex, bỏ margin-bottom làm lệch nhãn -2px', () => {
    expect(block).toContain('display:inline-flex;align-items:center;flex-wrap:wrap');
    expect(block).toContain('margin-bottom:0');
  });
});
