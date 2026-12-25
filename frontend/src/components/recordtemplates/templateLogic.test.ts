import { describe, expect, it } from 'vitest';
import type {
  RecordTemplateSummary,
  TemplateInstallPreview,
} from '../../api/recordTemplates';
import {
  canInstall,
  itemActionLabel,
  localized,
  summaryLine,
  validCloneSuffix,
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
};

describe('templateLogic', () => {
  it('nhãn theo locale, thiếu thì rơi về vi', () => {
    expect(localized(summary.labels, 'en')).toBe('Sample pack');
    expect(localized({ vi: 'Mẫu' }, 'en')).toBe('Mẫu');
  });

  it('dòng tóm tắt ít chữ hai ngôn ngữ', () => {
    expect(summaryLine(summary, 'vi')).toContain('2 loại');
    expect(summaryLine(summary, 'vi')).toContain('4 màn hình');
    expect(summaryLine(summary, 'en')).toContain('2 types');
    expect(summaryLine({ ...summary, dependsOn: ['erp'] }, 'vi'))
      .toContain('cần gói erp');
  });

  it('nút cài khoá tới khi xem trước đúng hậu tố hiện tại', () => {
    expect(canInstall(null, '', '', false)).toBe(false);
    expect(canInstall(preview, '', '', false)).toBe(true);
    expect(canInstall(preview, '', '_v2', false)).toBe(false);
    expect(
      canInstall({ ...preview, installable: false }, '', '', false),
    ).toBe(false);
    expect(canInstall(preview, '', '', true)).toBe(false);
  });

  it('hậu tố nhân bản đúng hình dạng', () => {
    expect(validCloneSuffix('')).toBe(true);
    expect(validCloneSuffix('_v2')).toBe(true);
    expect(validCloneSuffix('v2')).toBe(false);
    expect(validCloneSuffix('_2bad')).toBe(false);
    expect(validCloneSuffix('_a b')).toBe(false);
  });

  it('nhãn diff không lộ mã thô', () => {
    expect(itemActionLabel('CONFLICT', 'vi')).toBe('Trùng mã');
    expect(itemActionLabel('MERGE', 'en')).toBe('Merge access');
  });
});
