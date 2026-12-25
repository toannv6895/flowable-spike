import { useEffect, useState } from 'react';
import { useLocale } from '../../i18n';
import {
  recordTemplatesApi,
  type RecordTemplateSummary,
} from '../../api/recordTemplates';
import type { Identity } from '../../api/types';
import { Chip, TextField } from '../../ui';
import {
  filterTemplates,
  localized,
  summaryLine,
  templateText,
  upgradeAvailable,
  type TemplateLocale,
} from './templateLogic';
import { TemplateInstallPanel } from './TemplateInstallPanel';
import { workspaceAppApi } from '../workspaceapp/api';
import { landingPageUrl, pageHash } from '../workspaceapp/logic';

/**
 * Catalog marketplace: tìm kiếm + lọc loại gói, thẻ gói gọn
 * (nhãn, phiên bản, trạng thái cài/nâng cấp, phụ thuộc, quy mô),
 * chọn một gói để xem trước + cài/nâng cấp/hoàn tác.
 */
export interface TemplateGalleryPanelProps {
  identity: Identity;
}

type KindFilter = 'all' | 'application' | 'record';

export function TemplateGalleryPanel({
  identity,
}: TemplateGalleryPanelProps) {
  const locale = useLocale() as TemplateLocale;
  const [templates, setTemplates] = useState<RecordTemplateSummary[]>(
    [],
  );
  const [selected, setSelected] = useState<string | null>(null);
  const [query, setQuery] = useState('');
  const [kind, setKind] = useState<KindFilter>('all');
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

  const visible = filterTemplates(templates, query, kind, locale);
  const current =
    visible.find((t) => t.templateKey === selected) ?? visible[0];
  return (
    <section aria-label={templateText(locale, 'gallery')}>
      <h2>{templateText(locale, 'gallery')}</h2>
      {error && <p role="alert">{error}</p>}
      <TextField
        label={templateText(locale, 'search')}
        value={query}
        onChange={(event) => setQuery(event.target.value)}
        placeholder={templateText(locale, 'search')}
      />
      <div>
        {(['all', 'application', 'record'] as KindFilter[]).map(
          (value) => (
            <Chip
              key={value}
              active={kind === value}
              onClick={() => setKind(value)}
            >
              {templateText(locale, value)}
            </Chip>
          ),
        )}
      </div>
      {loaded && !error && visible.length === 0 && (
        <p>{templateText(locale, 'empty')}</p>
      )}
      <div>
        {visible.map((template) => (
          <Chip
            key={template.templateKey}
            active={template.templateKey === current?.templateKey}
            onClick={() => setSelected(template.templateKey)}
          >
            {localized(template.labels, locale)} · v{template.version}
            {' · '}
            {templateText(
              locale,
              template.kind === 'application'
                ? 'application'
                : 'record',
            )}
            {template.installedVersion != null &&
              ` · ${templateText(locale, 'installed')} v${template.installedVersion}`}
            {upgradeAvailable(template) &&
              ` · ${templateText(locale, 'upgradeAvailable')}`}
            {' · '}
            {summaryLine(template, locale)}
            {(template.dependsOn?.length ?? 0) > 0 &&
              ` · ${templateText(locale, 'dependsOn')}: ${template.dependsOn
                ?.map((dep) => dep.templateKey)
                .join(', ')}`}
          </Chip>
        ))}
      </div>
      {current && (
        <TemplateInstallPanel
          identity={identity}
          summary={current}
          onOpenApp={(appKey) => {
            void workspaceAppApi.list(identity).then((list) => {
              const app = list.apps.find(
                (entry) => entry.appKey === appKey,
              );
              const landing = app ? landingPageUrl(app) : null;
              if (app && landing) {
                window.location.hash = pageHash(
                  app.urlSegment,
                  landing,
                );
              }
            });
          }}
        />
      )}
    </section>
  );
}
