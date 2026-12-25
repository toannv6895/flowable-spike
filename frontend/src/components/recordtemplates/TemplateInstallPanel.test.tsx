import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import type { RecordTemplateSummary } from '../../api/recordTemplates';
import { TemplateInstallPanel } from './TemplateInstallPanel';

const identity = { tenant: 't1', user: 'admin', groups: 'admin' };
const base: RecordTemplateSummary = {
  templateKey: 'sales',
  version: 2,
  labels: { vi: 'Bán hàng', en: 'Sales' },
  descriptions: { vi: 'Mô tả bán hàng', en: 'Sales description' },
  domainLabels: { vi: 'Kinh doanh', en: 'Sales' },
  typeCount: 3,
  actionCount: 4,
  grantCount: 2,
  reportCount: 1,
  printTemplateCount: 0,
  sampleRowCount: 5,
  screenCount: 6,
  typeKeys: [],
  kind: 'application',
  dependsOn: [{ templateKey: 'erp', minVersion: 1 }],
  modelCount: 2,
  personaCount: 1,
  menuCount: 3,
  appKey: 'salesApp',
  installedVersion: null,
  rollbackAvailable: false,
  rollbackVersion: null,
  personaLabels: [{ vi: 'Nhân viên bán hàng', en: 'Sales rep' }],
  installedCloneSuffixes: [],
};
const erp: RecordTemplateSummary = {
  ...base,
  templateKey: 'erp',
  labels: { vi: 'ERP vận hành', en: 'ERP' },
  dependsOn: [],
  installedVersion: null,
};

const html = (node: React.ReactNode) =>
  renderToStaticMarkup(<>{node}</>);

describe('TemplateInstallPanel', () => {
  it('detail đủ nội dung/phụ thuộc/vai trò, CTA cài khoá trước preview', () => {
    const markup = html(
      <TemplateInstallPanel identity={identity} summary={base}
        catalog={[base, erp]} />,
    );
    expect(markup).toContain('Bán hàng');
    expect(markup).toContain('Nội dung gói');
    expect(markup).toContain('ERP vận hành');
    expect(markup).toContain('Nhân viên bán hàng');
    expect(markup).toContain('Xem trước trước khi cài');
    // Chưa từng nâng cấp: không nút hoàn tác.
    expect(markup).not.toContain('Hoàn tác về');
    // Không lộ mã phụ thuộc thô thay tên.
    expect(markup).not.toContain('Phụ thuộc: erp');
  });

  it('đã cài bản mới nhất: mở ứng dụng là chính, không cài lại mơ hồ', () => {
    const markup = html(
      <TemplateInstallPanel identity={identity}
        summary={{ ...base, installedVersion: 2 }}
        catalog={[base, erp]} onOpenApp={() => true} />,
    );
    expect(markup).toContain('Mở ứng dụng');
    expect(markup).toContain('Đã cài v2');
    expect(markup).not.toContain('Hoàn tác về');
  });

  it('có bản trước thật mới hiện hoàn tác về đúng version', () => {
    const markup = html(
      <TemplateInstallPanel identity={identity}
        summary={{
          ...base, installedVersion: 2,
          rollbackAvailable: true, rollbackVersion: 1,
        }}
        catalog={[base, erp]} />,
    );
    expect(markup).toContain('Hoàn tác về v1');
  });

  it('readonly: không CTA preview/cài, có giải thích ngắn', () => {
    const markup = html(
      <TemplateInstallPanel identity={identity} summary={base}
        catalog={[base, erp]}
        canPreview={false} canInstall={false} />,
    );
    expect(markup).toContain('Chỉ xem');
    expect(markup).not.toContain('>Xem trước<');
    expect(markup).not.toContain('>Cài đặt<');
  });

  it('designer preview được nhưng không cài', () => {
    const markup = html(
      <TemplateInstallPanel identity={identity} summary={base}
        catalog={[base, erp]}
        canPreview canInstall={false} />,
    );
    expect(markup).toContain('Xem trước');
    expect(markup).toContain('cài đặt cần quản trị');
    expect(markup).not.toContain('>Cài đặt<');
  });
});
