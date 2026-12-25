import { describe, expect, it } from 'vitest';
import type {
  RecordTemplateSummary,
  TemplateInstallPreview,
} from '../../api/recordTemplates';
import {
  canInstall,
  cardCta,
  cardFooter,
  groupPreviewItems,
  humanizeKey,
  installedByLabel,
  itemDetailText,
  itemDisplayName,
  previewActionCounts,
  warningText,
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

  it('CTA card duy nhất theo trạng thái/quyền, mọi locale', () => {
    const installed = {
      ...summary, installedVersion: 1, appKey: 'app-a',
    };
    // Đã cài bản mới nhất: chỉ mở ứng dụng, không bao giờ Install.
    expect(cardCta(installed, true)).toBe('openApp');
    expect(cardCta({ ...installed, appKey: null }, true))
      .toBeNull();
    expect(cardCta({ ...summary, version: 2, installedVersion: 1 },
      true)).toBe('previewUpgrade');
    expect(cardCta(summary, true)).toBe('previewInstall');
    expect(cardCta(summary, false)).toBeNull();
    expect(cardCta({ ...summary, version: 2, installedVersion: 1 },
      false)).toBeNull();
  });

  it('footer card cùng chỉ số mọi trạng thái/locale', () => {
    expect(cardFooter(summary, 'vi'))
      .toBe('4 màn hình · 2 loại bản ghi');
    expect(cardFooter({ ...summary, screenCount: 0 }, 'vi'))
      .toBe('0 màn hình · 2 loại bản ghi');
    expect(cardFooter(summary, 'en'))
      .toBe('4 screens · 2 record types');
  });

  it('thứ tự đề xuất không đổi theo locale', () => {
    const a = {
      ...summary, templateKey: 'zeta',
      labels: { vi: 'Aaa', en: 'Zzz' },
    };
    const b = {
      ...summary, templateKey: 'alpha',
      labels: { vi: 'Zzz', en: 'Aaa' },
    };
    const vi = filterTemplates([a, b], '', 'all', 'vi')
      .map((t) => t.templateKey);
    const en = filterTemplates([a, b], '', 'all', 'en')
      .map((t) => t.templateKey);
    expect(vi).toEqual(en);
    expect(vi).toEqual(['alpha', 'zeta']);
  });

  it('preview item hiện nhãn, không mã thô fin_*/approve_*', () => {
    const item = {
      kind: 'ACTION', key: 'approve_credit_request',
      action: 'CREATE' as const, detail: 'Tạo mới và phát hành',
      labels: { vi: 'Duyệt hạn mức', en: 'Approve credit' },
    };
    expect(itemDisplayName(item, 'vi', () => '')).toBe('Duyệt hạn mức');
    expect(itemDisplayName(item, 'en', () => ''))
      .toBe('Approve credit');
    expect(itemDisplayName(
      { ...item, labels: {}, key: 'fin_ar_allocation' },
      'vi', () => '')).toBe('Fin ar allocation');
    expect(humanizeKey('form/fin_invoice')).toBe('Fin invoice');
    expect(itemDetailText(item, 'en')).toBe('');
    expect(itemDetailText(
      { ...item, detail: 'Sẽ cài trước v2 (tối thiểu v1)' }, 'en'))
      .toBe('Will install first v2 (minimum v1)');
    expect(itemDetailText(
      { ...item, detail: 'Câu lạ chưa dịch' }, 'en')).toBe('');
  });

  it('nhóm/tóm tắt preview và cảnh báo theo mã', () => {
    const items = [
      { kind: 'TYPE', key: 'a', action: 'CREATE' as const,
        detail: '' },
      { kind: 'TYPE', key: 'b', action: 'CREATE' as const,
        detail: '' },
      { kind: 'ACTION', key: 'c', action: 'CONFLICT' as const,
        detail: '' },
    ];
    expect(groupPreviewItems(items).map((g) => g.kind))
      .toEqual(['TYPE', 'ACTION']);
    expect(previewActionCounts(items)).toEqual([
      { action: 'CONFLICT', count: 1 },
      { action: 'CREATE', count: 2 },
    ]);
    expect(warningText('DOWNGRADE_BLOCKED', 'en'))
      .toContain('no downgrade');
    expect(warningText('SOME_NEW_CODE', 'en'))
      .not.toContain('SOME_NEW_CODE');
    expect(installedByLabel('admin-1', 'vi')).toBe('Quản trị viên');
    expect(installedByLabel('admin-1', 'en')).toBe('Administrator');
  });

  it('nhãn loại hạng mục preview đủ, không mã thô', () => {
    expect(itemKindLabel('TYPE', 'vi')).toBe('Loại bản ghi');
    expect(itemKindLabel('SURFACE_ACCESS', 'en'))
      .toBe('Surface access');
    expect(itemKindLabel('UNKNOWN_KIND', 'vi')).toBe('');
  });
});
