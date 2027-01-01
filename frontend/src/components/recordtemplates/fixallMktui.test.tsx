// Seeded regression fixall-mktui 2027-01-01: defect đo từ screenshot
// thật (ugly overflow 98px, mã phụ thuộc thô dep-b, số 999999 không
// phân tách, history note thừa) — khoá không tái phát.
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import type { RecordTemplateSummary } from '../../api/recordTemplates';
import { TemplateInstallPanel } from './TemplateInstallPanel';
import {
  cardFooter,
  dependencyLabel,
  formatCount,
} from './templateLogic';

const identity = { tenant: 't1', user: 'admin', groups: 'admin' };
const ugly: RecordTemplateSummary = {
  templateKey: 'ugly-long',
  version: 12,
  labels: { vi: 'Gói tên rất dài', en: 'Ugly' },
  descriptions: { vi: 'Mô tả', en: 'Desc' },
  domainLabels: { vi: 'Lĩnh vực', en: 'Domain' },
  typeCount: 1234,
  actionCount: 5678,
  grantCount: 901,
  reportCount: 234,
  printTemplateCount: 56,
  sampleRowCount: 999999,
  screenCount: 789,
  typeKeys: [],
  kind: 'application',
  dependsOn: [{ templateKey: 'dep-b', minVersion: 2 }],
  modelCount: 345,
  personaCount: 67,
  menuCount: 89,
  appKey: null,
  installedVersion: 3,
  rollbackAvailable: true,
  rollbackVersion: 2,
  personaLabels: [],
  installedCloneSuffixes: [],
};

describe('fixall-mktui seeded', () => {
  it('formatCount phân tách nghìn theo locale', () => {
    expect(formatCount(999999, 'vi')).toBe('999.999');
    expect(formatCount(999999, 'en')).toBe('999,999');
    expect(formatCount(13, 'vi')).toBe('13');
  });

  it('dependencyLabel không hiện mã thô khi gói vắng catalog', () => {
    expect(dependencyLabel('dep-b', [ugly], 'vi')).toBe('Dep b');
    expect(dependencyLabel('ugly-long', [ugly], 'vi'))
      .toBe('Gói tên rất dài');
  });

  it('cardFooter dùng số đã phân tách', () => {
    expect(cardFooter(ugly, 'vi'))
      .toBe('789 màn hình · 1.234 loại bản ghi');
  });

  it('detail ugly: không mã dep-b thô, số có phân tách, ít chữ', () => {
    const markup = renderToStaticMarkup(
      <TemplateInstallPanel identity={identity} summary={ugly}
        catalog={[ugly]} />,
    );
    expect(markup).not.toContain('dep-b');
    expect(markup).toContain('Dep b');
    expect(markup).toContain('999.999');
    expect(markup).not.toContain('999999');
    expect(markup).not.toContain(
      'Trạng thái lần cài gần nhất');
    expect(markup).toContain('mkt-options__chev');
    expect(markup).toContain('Hoàn tác về v2');
  });
});
