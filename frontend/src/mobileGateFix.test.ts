import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

const read = (path: string) => readFileSync(path, 'utf8');
const css = read('src/styles.css');
const block = css.slice(css.indexOf('UI Gate mobile fix 2026-12-24'));

/** Finding mobile tồn đọng F6-fix (2026-12-23), sửa 2026-12-24. */
describe('UI Gate mobile fix', () => {
  it('block CSS nằm cuối file để thắng rule cũ', () => {
    expect(block.length).toBeGreaterThan(500);
    expect(css.indexOf('UI Gate mobile fix 2026-12-24'))
      .toBeGreaterThan(css.indexOf('F6-fix editorChrome'));
  });

  it('Work select sắp xếp/SLA không còn flex-basis thành chiều cao', () => {
    expect(block).toContain(
      '.work-list-sortrow>.ds-field>.work-list-sort:first-child{');
    expect(block).toContain('flex:none');
    expect(block).toContain('height:var(--ds-control-h-mobile)');
    expect(block).toContain('.work-sort-field{order:1;flex:1 1 140px');
    expect(block).toContain('.work-sla-field{order:2;flex:1 1 140px');
  });

  it('Tổng quan mobile: selector trọn hàng, icon một hàng, bảng cuộn', () => {
    expect(block).toContain(
      '.dashboard-head-select{flex:1 1 100%;max-width:none}');
    expect(block).toContain('.dashboard-head-icons{margin-left:auto}');
    expect(block).toContain(
      'width:max-content;min-width:100%;table-layout:fixed');
    expect(block).toContain('position:sticky;left:0');
    const panel = read('src/components/DashboardsPanel.tsx');
    expect(panel).toContain('className="dashboard-head-controls"');
    expect(panel).toContain('className="dashboard-table-wrap"');
    expect(panel).toContain('row dashboard-widget-filters');
  });

  it('BPMN toolbar mobile 2 hàng, phụ vào menu tràn có nhãn', () => {
    expect(block).toContain(
      '.bpmn-editor .modeling-toolbar .toolbar-mobile-overflow{');
    expect(block).toContain('display:none!important');
    expect(block).toContain(
      '.toolbar-overflow-menu button.toolbar-mobile-only-item{display:flex}');
    const editor = read('src/components/bpmn/BpmnEditor.tsx');
    // Nút gốc ẩn mobile + mục menu cùng handler.
    expect(editor).toContain('toolbar-mobile-overflow');
    expect(editor).toContain("key: 'validate'");
    expect(editor).toContain("key: 'deploy'");
    expect(editor).toContain('toolbar-mobile-only-item');
  });

  it('pill Nơi sử dụng bo góc token, căn trái, không oval cắt chữ', () => {
    expect(block).toContain(
      '.modeling-editor .bpmn-where-used .ds-btn{');
    expect(block).toContain('border-radius:var(--ds-radius)');
    expect(block).toContain('text-align:left');
    expect(block).toContain('overflow:visible');
  });

  it('Work empty: tiêu đề có nghĩa + CTA Tạo mới khi không có app', () => {
    const panel = read('src/components/WorkPanel.tsx');
    expect(panel).toContain("tr('work.noTasksDetailTitle')");
    expect(panel).not.toContain(
      'TASK_FILTERS.find(\n                            (f) => f.value === taskFilter)?.label');
    expect(panel.match(/work-empty-cta/g)?.length).toBe(2);
    expect(panel).toContain('apps.length === 0');
    const messages = read('src/i18n/messages.ts');
    expect(messages).toContain('Không có việc để mở');
    expect(messages).toContain('No task to open');
  });
});
