import { describe, expect, it } from 'vitest';
import type {
  RecordTemplateSummary,
  TemplateInstallPreview,
} from '../../api/recordTemplates';
import {
  canInstall,
  filterTemplates,
  foldText,
  itemActionLabel,
  itemKindLabel,
  localized,
  missingDependencies,
  previewMatches,
  resultNotice,
  sameExpectation,
  summaryLine,
  upgradeAvailable,
  validCloneSuffix,
  type PreviewExpectation,
} from './templateLogic';

const summary: RecordTemplateSummary = {
  templateKey: 'sample-pack',
  version: 1,
  labels: { vi: 'Mẫu', en: 'Sample pack' },
  descriptions: { vi: '', en: '' },
  domainLabels: { vi: 'Nhân sự', en: 'People' },
  typeCount: 2,
  actionCount: 2,
  grantCount: 6,
  reportCount: 1,
  printTemplateCount: 1,
  sampleRowCount: 2,
  screenCount: 4,
  typeKeys: ['alpha', 'beta'],
};

const preview: TemplateInstallPreview = {
  templateKey: 'sample-pack',
  version: 1,
  cloneSuffix: '',
  installable: true,
  items: [],
  sampleRowCount: 2,
  warnings: [],
  previewToken: 'token-a',
};

const expectation: PreviewExpectation = {
  templateKey: 'sample-pack',
  version: 1,
  cloneSuffix: '',
  includeSample: true,
  includeDependencies: true,
};

describe('templateLogic', () => {
  it('nhãn theo locale, thiếu thì rơi về vi', () => {
    expect(localized(summary.labels, 'en')).toBe('Sample pack');
    expect(localized({ vi: 'Mẫu' }, 'en')).toBe('Mẫu');
  });

  it('dòng tóm tắt ít chữ hai ngôn ngữ', () => {
    expect(summaryLine(summary, 'vi')).toContain('2 loại bản ghi');
    expect(summaryLine(summary, 'vi')).toContain('4 màn hình');
    expect(summaryLine(summary, 'en')).toContain('2 record types');
    // Phụ thuộc không nhồi vào dòng tóm tắt card nữa.
    expect(summaryLine({ ...summary, dependsOn: [{ templateKey: 'erp', minVersion: 1 }] }, 'vi'))
      .not.toContain('erp');
  });

  it('nút cài khoá tới khi xem trước đúng gói + tuỳ chọn (M1/m2)', () => {
    expect(canInstall(null, expectation, false)).toBe(false);
    expect(canInstall(preview, expectation, false)).toBe(true);
    // Preview gói A không mở khoá cài gói B.
    expect(canInstall(preview,
      { ...expectation, templateKey: 'other-pack' }, false))
      .toBe(false);
    expect(previewMatches(preview,
      { ...expectation, version: 2 })).toBe(false);
    expect(canInstall(preview,
      { ...expectation, cloneSuffix: '_v2' }, false)).toBe(false);
    expect(
      canInstall({ ...preview, installable: false },
        expectation, false),
    ).toBe(false);
    expect(canInstall(preview, expectation, true)).toBe(false);
    // Đổi checkbox sau preview là lệch tuỳ chọn đã duyệt.
    expect(sameExpectation(expectation,
      { ...expectation, includeSample: false })).toBe(false);
    expect(sameExpectation(expectation,
      { ...expectation, includeDependencies: false })).toBe(false);
    expect(sameExpectation(expectation, expectation)).toBe(true);
    expect(sameExpectation(null, expectation)).toBe(false);
  });

  it('hậu tố nhân bản đúng hình dạng', () => {
    expect(validCloneSuffix('')).toBe(true);
    expect(validCloneSuffix('_v2')).toBe(true);
    expect(validCloneSuffix('v2')).toBe(false);
    expect(validCloneSuffix('_2bad')).toBe(false);
    expect(validCloneSuffix('_a b')).toBe(false);
  });

  it('catalog lọc theo loại gói và từ khoá', () => {
    const app = {
      ...summary, templateKey: 'sales-app', kind: 'application' as const,
      labels: { vi: 'Bán hàng', en: 'Sales' },
      installedVersion: 1, version: 2, modelCount: 13,
      personaCount: 4, menuCount: 3,
      dependsOn: [{ templateKey: 'erp', minVersion: 1 }],
    };
    expect(filterTemplates([summary, app], '', 'application', 'vi'))
      .toEqual([app]);
    expect(filterTemplates([summary, app], 'bán', 'all', 'vi'))
      .toEqual([app]);
    expect(upgradeAvailable(app)).toBe(true);
    expect(upgradeAvailable(summary)).toBe(false);
    expect(summaryLine(app, 'vi')).toContain('13 mô hình');
  });

  it('nhãn upgrade/rollback/dependency hai ngôn ngữ', () => {
    expect(itemActionLabel('UPGRADE', 'vi')).toBe('Nâng cấp');
    expect(itemKindLabel('DEPENDENCY', 'en')).toBe('Dependency');
    expect(resultNotice({
      templateKey: 'x', version: 1, cloneSuffix: '',
      status: 'ROLLED_BACK', steps: [], installedBy: '',
      installedAt: '',
    }, 'vi')).toContain('hoàn tác');
  });

  it('nhãn diff không lộ mã thô', () => {
    expect(itemActionLabel('CONFLICT', 'vi')).toBe('Trùng mã');
    expect(itemActionLabel('MERGE', 'en')).toBe('Merge access');
  });

  it('tìm bỏ dấu hai ngôn ngữ, lọc trạng thái, sắp xếp', () => {
    const accounting = {
      ...summary, templateKey: 'accounting', kind: 'record' as const,
      labels: { vi: 'Kế toán', en: 'Accounting' },
      installedVersion: 1, version: 1,
    };
    const sales = {
      ...summary, templateKey: 'sales', kind: 'application' as const,
      labels: { vi: 'Bán hàng', en: 'Sales' },
      installedVersion: 1, version: 2,
    };
    const fresh = {
      ...summary, templateKey: 'fresh', kind: 'application' as const,
      labels: { vi: 'Kho vận', en: 'Warehouse' },
      installedVersion: null, version: 1,
    };
    expect(foldText('Kế toán Đẹp')).toBe('ke toan dep');
    expect(filterTemplates([accounting, sales], 'ke toan', 'all', 'vi'))
      .toEqual([accounting]);
    expect(filterTemplates([accounting, sales], 'accounting', 'all', 'vi'))
      .toEqual([accounting]);
    expect(filterTemplates([accounting, sales, fresh], '', 'all', 'vi',
      { status: 'upgrade' })).toEqual([sales]);
    expect(filterTemplates([accounting, sales, fresh], '', 'all', 'vi',
      { status: 'notInstalled' })).toEqual([fresh]);
    expect(filterTemplates([accounting, sales, fresh], '', 'all', 'vi',
      { status: 'installed' })).toEqual([accounting]);
    // Đề xuất: có bản mới trước, đã cài, chưa cài.
    expect(filterTemplates([fresh, accounting, sales], '', 'all', 'vi')
      .map((t) => t.templateKey))
      .toEqual(['sales', 'accounting', 'fresh']);
    expect(filterTemplates([sales, accounting], '', 'all', 'en',
      { sort: 'name' }).map((t) => t.templateKey))
      .toEqual(['accounting', 'sales']);
  });

  it('phụ thuộc thiếu theo version tối thiểu', () => {
    const erp = { ...summary, templateKey: 'erp', installedVersion: 1 };
    const app = {
      ...summary, templateKey: 'sales-app',
      dependsOn: [{ templateKey: 'erp', minVersion: 2 }],
    };
    expect(missingDependencies(app, [erp, app]))
      .toEqual([{ templateKey: 'erp', minVersion: 2 }]);
    expect(missingDependencies(app,
      [{ ...erp, installedVersion: 2 }, app])).toEqual([]);
    expect(missingDependencies(summary, [summary])).toEqual([]);
  });

  it('nhãn loại hạng mục preview đủ, không mã thô', () => {
    expect(itemKindLabel('TYPE', 'vi')).toBe('Loại bản ghi');
    expect(itemKindLabel('SURFACE_ACCESS', 'en'))
      .toBe('Surface access');
    expect(itemKindLabel('UNKNOWN_KIND', 'vi')).toBe('');
  });
});
