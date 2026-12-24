import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

const css = readFileSync('src/styles.css', 'utf8');
const block = css.slice(css.indexOf('UI new-rules bottom balance 2026-12-24'));
const shell = readFileSync('src/components/inspect/InspectShell.tsx', 'utf8');
const dashboards = readFileSync('src/components/DashboardsPanel.tsx', 'utf8');

/**
 * Regression rules mới 2026-12-24 cụm Work/Tổng quan/Inspect:
 * panel/listview/canvas bottom balance + empty-state-inside-container.
 * Ca gốc Inspect readonly: canvas h176 đáy cách viewport 519px,
 * panel trái/cột chính lệch đáy, 'Không có biến' dòng trơ ngoài grid.
 */
describe('ui new-rules work/inspect bottom balance gate', () => {
  it('Inspect shell desktop cao hết viewport, panel trái stretch', () => {
    expect(block).toContain('.inspect-shell{height:calc(100dvh - 56px);align-items:stretch;');
    expect(block).toContain('.inspect-side{min-height:0;overflow-y:auto}');
    expect(block).toContain('.inspect-list-main{flex:1 1 auto;min-height:96px;overflow-y:auto}');
    expect(block).toContain('.inspect-list-main>*{flex:0 0 auto}');
  });

  it('canvas Sơ đồ flex lấp đáy trang, element căn giữa canvas', () => {
    expect(block).toContain('.inspect-detail-grid{flex:1 1 auto;min-height:420px;');
    expect(block).toContain('.inspect-diagram-viewport{flex:1 1 auto;min-height:176px;');
    expect(block).toContain('align-items:center;justify-content:center}');
  });

  it('không inline alignItems start / height auto chặn stretch', () => {
    expect(shell).not.toContain("className=\"inspect-shell\" style={{ alignItems: 'start' }}");
    expect(shell).not.toContain("className=\"inspect-detail-grid\" style={{ alignItems: 'start' }}");
    expect(shell).not.toContain('inspect-diagram-card" style={{ height: \'auto\' }}');
    expect(shell).not.toContain('inspect-context" style={{ height: \'auto\' }}');
  });

  it('empty biến nằm trong grid bảng, căn giữa ô', () => {
    expect(shell).toContain('inspect-table inspect-var-grid');
    expect(shell).toContain('className="inspect-empty-cell"');
    expect(shell).not.toContain('<p className="muted">{tr(\'inspect.noVariables\')}</p>');
    expect(block).toContain('.inspect-empty-cell{text-align:center;vertical-align:middle;');
    expect(block).toContain('.inspect-empty-in-grid{display:flex;align-items:center;');
  });

  it('lưới SLA Tổng quan hai card stretch cùng đáy', () => {
    expect(dashboards).toContain("display: 'grid', gap: 16, alignItems: 'stretch',");
  });
});
