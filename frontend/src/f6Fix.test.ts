import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

const read = (path: string) => readFileSync(path, 'utf8');

/** F6-fix integrator: 3 tồn đọng sau 5 dev màn (2026-12-23). */
describe('F6-fix tồn đọng', () => {
  it('SLA total=0 hiện Chưa có dữ liệu, không KPI 0/0', () => {
    const panel = read(
      'src/components/sla-phase1/SlaOverviewPanel.tsx');
    expect(panel).toContain('kpis.total === 0');
    expect(panel).toContain("tr('common.noData')");
    // KPI chỉ render ở nhánh total>0.
    expect(panel.indexOf('kpis.total === 0'))
      .toBeLessThan(panel.indexOf('className="sla9o-kpis"'));
  });

  it('editorChrome mobile: breadcrumb title/ellipsis, tablist co', () => {
    const shell = read('src/components/DesignShell.tsx');
    const chrome = shell.slice(
      shell.indexOf('design-editor-chrome'),
      shell.indexOf('design-editor-chrome') + 5000);
    // Workspace + app đều có title đầy đủ + nhãn ellipsis; tab model
    // giữ title=model.name.
    expect(chrome.match(/design-crumb-label/g)?.length)
      .toBeGreaterThanOrEqual(2);
    expect(chrome).toContain('title={workspaceLabel(');
    expect(chrome).toContain(
      "title={apps.find((a) => a.key === appKey)?.name ?? appKey}");
    expect(chrome).toContain('title={model.name}');
    const css = read('src/styles.css');
    const block = css.slice(css.indexOf('F6-fix editorChrome'));
    expect(block).toContain(
      '.design-editor-chrome .design-model-tablist{flex:1 1 0;min-width:0}');
    expect(block).toContain('.design-breadcrumb-inline{order:1;flex:1 1 40%');
    expect(block).toContain(
      '.design-editor-chrome .design-model-tablist{order:3;flex:1 1 51%');
    expect(block).toContain('text-overflow:ellipsis');
    // Block F6-fix nằm cuối file nên thắng rule ẩn breadcrumb cũ.
    expect(css.indexOf('F6-fix editorChrome'))
      .toBeGreaterThan(css.lastIndexOf(
        '.design-breadcrumb-inline{display:none}'));
  });

  it('menu Import OpenAPI đồng bộ icon upload với tile Design home', () => {
    const app = read('src/App.tsx');
    expect(app).toContain(
      "['import', tr('design.importOpenAPI'), "
      + '<CanonicalIcon key="p" action="upload" />');
    expect(app).not.toContain('action="import"');
    const shell = read('src/components/DesignShell.tsx');
    expect(shell).toContain('<CanonicalIcon action="upload" />'
      + "<span>{tr('design.importOpenAPI')}</span>");
  });
});
