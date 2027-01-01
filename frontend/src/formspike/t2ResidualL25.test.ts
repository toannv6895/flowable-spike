import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

// L25 seeded regression: prop runtime đọc thật phải authorable ở panel,
// prop chết không được hiện như sửa được.
const builder = readFileSync('src/components/FormBuilder.tsx', 'utf8');
const display = readFileSync('src/components/AntdDisplay.tsx', 'utf8');

describe('L25 props authorable/dead', () => {
  it('chart pie chọn được ở panel và vẽ tròn ở runtime hợp nhất', () => {
    expect(builder).toContain('<option value="pie">');
    expect(display).toContain("c.chartType === 'pie'");
    expect(display).toContain('conic-gradient');
  });

  it('scopeDetail có editor scopeType/scopeFormKey/columns', () => {
    expect(builder).toContain('function ScopeDetailEditor');
    expect(builder).toContain("component.type === 'scopeDetail'");
    expect(builder).toContain('scopeFormKey: e.target.value.trim()');
  });

  it('exportCsv chỉ hiện cho datatable (nơi runtime có nút xuất)', () => {
    const editor = builder.slice(builder.indexOf('function PageDatasourceEditor'));
    const checkbox = editor.indexOf("tr('common.exportCSV')");
    const guard = editor.lastIndexOf("component.type === 'datatable'", checkbox);
    expect(guard).toBeGreaterThan(-1);
    expect(checkbox - guard).toBeLessThan(300);
  });
});
