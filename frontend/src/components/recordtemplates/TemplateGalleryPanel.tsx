import { useEffect, useState } from 'react';
import { useLocale } from '../../i18n';
import {
  recordTemplatesApi,
  type RecordTemplateSummary,
} from '../../api/recordTemplates';
import type { Identity } from '../../api/types';
import { Chip } from '../../ui';
import {
  localized,
  summaryLine,
  templateText,
  type TemplateLocale,
} from './templateLogic';
import { TemplateInstallPanel } from './TemplateInstallPanel';

/**
 * Thư viện mẫu: danh sách gói đóng sẵn, chọn một gói để xem trước
 * + cài. Trạng thái rỗng/lỗi/một mục rõ ràng, ít chữ.
 */
export interface TemplateGalleryPanelProps {
  identity: Identity;
}

export function TemplateGalleryPanel({
  identity,
}: TemplateGalleryPanelProps) {
  const locale = useLocale() as TemplateLocale;
  const [templates, setTemplates] = useState<RecordTemplateSummary[]>(
    [],
  );
  const [selected, setSelected] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [loaded, setLoaded] = useState(false);

  useEffect(() => {
    let cancelled = false;
    recordTemplatesApi
      .list(identity)
      .then((list) => {
        if (!cancelled) {
          setTemplates(list);
          setSelected(list[0]?.templateKey ?? null);
          setLoaded(true);
        }
      })
      .catch(() => {
        if (!cancelled) {
          setError(templateText(locale, 'loadError'));
          setLoaded(true);
        }
      });
    return () => {
      cancelled = true;
    };
    // locale chỉ đổi chuỗi lỗi; nạp lại theo identity.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity]);

  const current = templates.find((t) => t.templateKey === selected);
  return (
    <section aria-label={templateText(locale, 'gallery')}>
      <h2>{templateText(locale, 'gallery')}</h2>
      {error && <p role="alert">{error}</p>}
      {loaded && !error && templates.length === 0 && (
        <p>{templateText(locale, 'empty')}</p>
      )}
      <div>
        {templates.map((template) => (
          <Chip
            key={template.templateKey}
            active={template.templateKey === selected}
            onClick={() => setSelected(template.templateKey)}
          >
            {localized(template.labels, locale)} ·{' '}
            {summaryLine(template, locale)}
          </Chip>
        ))}
      </div>
      {current && (
        <TemplateInstallPanel identity={identity} summary={current} />
      )}
    </section>
  );
}
