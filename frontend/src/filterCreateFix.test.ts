import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

const read = (path: string) => readFileSync(path, 'utf8');
const css = read('src/styles.css');
const block = css.slice(css.indexOf('UI Gate filter-create fix 2026-12-24'));

/** Finding 2026-12-24: cụm lọc Tổng quan lệch cao/tâm + Tạo mới đè tab. */
describe('UI Gate filter-create fix', () => {
  it('block CSS nằm cuối file để thắng rule cũ', () => {
    expect(block.length).toBeGreaterThan(500);
    expect(css.indexOf('UI Gate filter-create fix 2026-12-24'))
      .toBeGreaterThan(css.indexOf('UI Gate retest 2026-12-24'));
  });

  it('Select căn giữa dọc lớp chung (multiple không dính đỉnh)', () => {
    expect(block).toContain('body .ant-select{align-items:center}');
    expect(block).toContain(
      'body .ant-select .ant-select-content{align-items:center');
  });

  it('Input.Search affix + nút search cùng chiều cao lớp chung', () => {
    expect(block).toContain('body .ant-input-search{align-items:stretch}');
    expect(block).toContain(
      'body .ant-input-search>.ant-btn{');
    expect(block).toContain('height:auto;align-self:stretch');
  });

  it('cụm lọc Tổng quan một thang 32/40, nút search vuông', () => {
    expect(block).toContain(
      '.dashboard-widget-filters>*{height:var(--ds-control-h);');
    expect(block).toContain(
      'width:var(--ds-control-h);height:100%;min-height:0;padding:0;');
    expect(block).toContain(
      'height:var(--ds-control-h-mobile);\n    min-height:var(--ds-control-h-mobile)}');
    // Mobile: ô Lọc trọn hàng, Sắp xếp/Cột chia hàng dưới.
    expect(block).toContain(
      '.dashboard-widget-filters>*:first-child{flex:1 1 100%}');
    expect(block).toContain(
      '.dashboard-widget-filters>*:nth-child(2){flex:1 1 0}');
    expect(block).toContain(
      '.dashboard-widget-filters>*:nth-child(3){flex:1 1 0}');
  });

  it('Tạo mới ngoài vùng cuộn nav, không sticky đè tab', () => {
    const panel = read('src/components/WorkPanel.tsx');
    const wrap = panel.indexOf('className="work-sidebar-wrap"');
    const create = panel.indexOf('className="work-create"');
    const cue = panel.indexOf(
      '<TabScrollCue className="work-sidebar"');
    expect(wrap).toBeGreaterThan(-1);
    expect(create).toBeGreaterThan(wrap);
    expect(cue).toBeGreaterThan(create);
    expect(block).toContain('.work-sidebar-wrap .work-create{position:static;');
    expect(block).toContain(
      '.work-sidebar-wrap>.tab-scroll-cue{flex:1 1 auto;min-width:0}');
    expect(block).not.toContain('position:sticky;left:0');
  });
});
