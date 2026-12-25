import { useCallback, useEffect, useRef, useState } from 'react';
import { useLocale } from '../../i18n';
import {
  recordTemplatesApi,
  type RecordTemplateSummary,
} from '../../api/recordTemplates';
import type { Identity } from '../../api/types';
import {
  can,
  clearMyPermissionsCache,
  usePermissions,
} from '../../api/rbacPermissions';
import { Btn, Chip, SelectField, TextField } from '../../ui';
import {
  filterTemplates,
  localized,
  missingDependencies,
  templateText,
  upgradeAvailable,
  type TemplateKindFilter,
  type TemplateLocale,
  type TemplateSort,
  type TemplateStatusFilter,
} from './templateLogic';
import { TemplateInstallPanel } from './TemplateInstallPanel';
import { workspaceAppApi } from '../workspaceapp/api';
import { landingPageUrl, pageHash } from '../workspaceapp/logic';
import './recordtemplates.css';

/**
 * Catalog mẫu có sẵn: toolbar tìm/lọc/sắp xếp có tổng số, card quét
 * được (tên, mô tả ngắn, trạng thái, phụ thuộc, 2 số liệu, CTA theo
 * trạng thái) + detail bên phải. Không quyền xem thì không hiện
 * catalog; server vẫn là cổng enforce. Sau cài/nâng cấp/hoàn tác
 * catalog nạp lại giữ lựa chọn; mở ứng dụng nối route thật.
 */
export interface TemplateGalleryPanelProps {
  identity: Identity;
}

export function TemplateGalleryPanel({
  identity,
}: TemplateGalleryPanelProps) {
  const locale = useLocale() as TemplateLocale;
  const permissionState = usePermissions(identity);
  const canView = can(permissionState.permissions, 'templateView');
  const canPreview = can(
    permissionState.permissions, 'templatePreview');
  const canInstall = can(
    permissionState.permissions, 'templateInstall');
  const [templates, setTemplates] = useState<RecordTemplateSummary[]>(
    [],
  );
  const [selected, setSelected] = useState<string | null>(null);
  const [query, setQuery] = useState('');
  const [kind, setKind] = useState<TemplateKindFilter>('all');
  const [status, setStatus] = useState<TemplateStatusFilter>('all');
  const [sort, setSort] = useState<TemplateSort>('recommended');
  const [error, setError] = useState<string | null>(null);
  const [loaded, setLoaded] = useState(false);
  const [reloadKey, setReloadKey] = useState(0);
  const detailRef = useRef<HTMLDivElement>(null);

  const load = useCallback(async (keepSelection: boolean) => {
    try {
      const list = await recordTemplatesApi.list(identity);
      setTemplates(list);
      setError(null);
      setSelected((current) => {
        if (keepSelection && current
          && list.some((t) => t.templateKey === current)) {
          return current;
        }
        // null = tự chọn gói đầu theo sắp xếp hiện tại (current).
        return keepSelection ? current : null;
      });
    } catch {
      setError(templateText(locale, 'loadError'));
    } finally {
      setLoaded(true);
    }
    // locale chỉ đổi chuỗi lỗi.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity]);

  useEffect(() => {
    if (!canView) return;
    setLoaded(false);
    void load(reloadKey > 0);
  }, [canView, load, reloadKey]);

  const visible = filterTemplates(templates, query, kind, locale, {
    status,
    sort,
  });
  const current =
    visible.find((t) => t.templateKey === selected) ?? visible[0];
  const hasFilters = query.trim() !== '' || kind !== 'all'
    || status !== 'all';
  const clearFilters = () => {
    setQuery('');
    setKind('all');
    setStatus('all');
  };
  const countOf = (value: TemplateKindFilter) =>
    value === 'all'
      ? templates.length
      : templates.filter(
        (t) => (t.kind ?? 'record') === value).length;

  const openApp = async (appKey: string): Promise<boolean> => {
    const list = await workspaceAppApi.list(identity);
    const app = list.apps.find((entry) => entry.appKey === appKey);
    const landing = app ? landingPageUrl(app) : null;
    if (!app || !landing) return false;
    window.location.hash = pageHash(app.urlSegment, landing);
    return true;
  };

  const selectAndFocusDetail = (templateKey: string) => {
    setSelected(templateKey);
    requestAnimationFrame(() => {
      detailRef.current?.scrollIntoView({
        behavior: 'smooth', block: 'nearest',
      });
    });
  };

  if (permissionState.status === 'loading') {
    return (
      <section className="mkt"
        aria-label={templateText(locale, 'gallery')}
        aria-busy="true">
        <div className="mkt__header">
          <div>
            <h2 className="mkt__title">
              {templateText(locale, 'gallery')}
            </h2>
            <p className="mkt__hint">
              {templateText(locale, 'loading')}
            </p>
          </div>
        </div>
        <div className="mkt__catalog">
          <div className="mkt__grid" aria-hidden="true">
            {[0, 1, 2, 3].map((index) => (
              <div key={index} className="mkt-skeleton" />
            ))}
          </div>
        </div>
      </section>
    );
  }

  if (permissionState.status === 'error' || !canView) {
    const isError = permissionState.status === 'error';
    return (
      <section className="mkt"
        aria-label={templateText(locale, 'gallery')}>
        <div className="mkt__header">
          <h2 className="mkt__title">
            {templateText(locale, 'gallery')}
          </h2>
        </div>
        <div className="mkt__catalog">
          <div className="mkt__empty" role={isError ? 'alert' : 'status'}>
            <h3>
              {templateText(locale,
                isError ? 'loadError' : 'noPermission')}
            </h3>
            {!isError && (
              <p>{templateText(locale, 'noPermissionHint')}</p>
            )}
            {isError && (
              <Btn variant="secondary" dataPrimary={false}
                onClick={() => {
                  clearMyPermissionsCache(identity);
                  setReloadKey((key) => key + 1);
                }}>
                {templateText(locale, 'retry')}
              </Btn>
            )}
          </div>
        </div>
      </section>
    );
  }

  return (
    <section className="mkt"
      aria-label={templateText(locale, 'gallery')}>
      <div className="mkt__header">
        <div>
          <h2 className="mkt__title">
            {templateText(locale, 'gallery')}
          </h2>
          <p className="mkt__hint">
            {templateText(locale, 'galleryHint')}
          </p>
        </div>
        <span className="mkt__total" aria-live="polite">
          {templateText(locale, 'total', visible.length)}
          {visible.length !== templates.length
            ? ` / ${templates.length}` : ''}
        </span>
      </div>

      <div className="mkt__toolbar">
        <div className="mkt__search">
          <TextField
            label={templateText(locale, 'searchLabel')}
            type="search"
            value={query}
            onChange={(event) => setQuery(event.target.value)}
            placeholder={templateText(locale, 'search')}
          />
        </div>
        <div className="mkt__kinds" role="group"
          aria-label={templateText(locale, 'kind')}>
          {(['all', 'application', 'record'] as TemplateKindFilter[])
            .map((value) => (
              <Chip key={value} active={kind === value}
                count={countOf(value)}
                onClick={() => setKind(value)}>
                {templateText(locale, value)}
              </Chip>
            ))}
        </div>
        <div className="mkt__select">
          <SelectField
            label={templateText(locale, 'status')}
            value={status}
            onChange={(event) => setStatus(
              event.target.value as TemplateStatusFilter)}
            options={[
              { value: 'all',
                label: templateText(locale, 'statusAll') },
              { value: 'installed',
                label: templateText(locale, 'statusInstalled') },
              { value: 'upgrade',
                label: templateText(locale, 'statusUpgrade') },
              { value: 'notInstalled',
                label: templateText(locale,
                  'statusNotInstalled') },
            ]}
          />
        </div>
        <div className="mkt__select">
          <SelectField
            label={templateText(locale, 'sort')}
            value={sort}
            onChange={(event) => setSort(
              event.target.value as TemplateSort)}
            options={[
              { value: 'recommended',
                label: templateText(locale, 'sortRecommended') },
              { value: 'name',
                label: templateText(locale, 'sortName') },
              { value: 'version',
                label: templateText(locale, 'sortVersion') },
            ]}
          />
        </div>
        {hasFilters && (
          <Btn variant="ghost" dataPrimary={false}
            className="mkt__clear" onClick={clearFilters}>
            {templateText(locale, 'clearFilters')}
          </Btn>
        )}
      </div>

      <div className="mkt__body">
        <div className="mkt__catalog">
          {error ? (
            <div className="mkt__empty" role="alert">
              <h3>{error}</h3>
              <Btn variant="secondary" dataPrimary={false}
                onClick={() => setReloadKey((key) => key + 1)}>
                {templateText(locale, 'retry')}
              </Btn>
            </div>
          ) : !loaded ? (
            <div className="mkt__grid" aria-busy="true"
              aria-label={templateText(locale, 'loading')}>
              {[0, 1, 2, 3].map((index) => (
                <div key={index} className="mkt-skeleton"
                  aria-hidden="true" />
              ))}
            </div>
          ) : templates.length === 0 ? (
            <div className="mkt__empty" role="status">
              <h3>{templateText(locale, 'empty')}</h3>
              <p>{templateText(locale, 'emptyHint')}</p>
            </div>
          ) : visible.length === 0 ? (
            <div className="mkt__empty" role="status">
              <h3>{templateText(locale, 'noResult')}</h3>
              <p>{templateText(locale, 'noResultHint')}</p>
              <Btn variant="secondary" dataPrimary={false}
                onClick={clearFilters}>
                {templateText(locale, 'clearFilters')}
              </Btn>
            </div>
          ) : (
            <ul className="mkt__grid">
              {visible.map((template) => {
                const missing = missingDependencies(
                  template, templates);
                const upgrading = upgradeAvailable(template);
                const isSelected =
                  template.templateKey === current?.templateKey;
                return (
                  <li key={template.templateKey}
                    className={`mkt-card${
                      isSelected ? ' is-selected' : ''}`}
                    aria-current={isSelected || undefined}>
                    <div className="mkt-card__head">
                      <Btn variant="ghost" dataPrimary={false}
                        className="mkt-card__title"
                        aria-label={`${templateText(locale,
                          'detail')}: ${localized(
                          template.labels, locale)}`}
                        onClick={() =>
                          setSelected(template.templateKey)}>
                        {localized(template.labels, locale)}
                      </Btn>
                      <span className="mkt-badge">
                        v{template.version}
                      </span>
                    </div>
                    <span className="mkt-card__meta">
                      {[
                        localized(template.domainLabels, locale),
                        templateText(locale,
                          template.kind === 'application'
                            ? 'application' : 'record'),
                      ].filter(Boolean).join(' · ')}
                    </span>
                    <p className="mkt-card__desc">
                      {localized(template.descriptions, locale)}
                    </p>
                    <div className="mkt-card__badges">
                      {template.installedVersion != null ? (
                        <span className={`mkt-badge ${upgrading
                          ? 'mkt-badge--warning'
                          : 'mkt-badge--success'}`}>
                          {upgrading
                            ? templateText(locale,
                              'upgradeAvailable', template.version)
                            : templateText(locale,
                              'installedVersion',
                              template.installedVersion)}
                        </span>
                      ) : (
                        <span className="mkt-badge">
                          {templateText(locale, 'notInstalled')}
                        </span>
                      )}
                      {missing.length > 0 && (
                        <span className="mkt-badge mkt-badge--warning">
                          {templateText(locale, 'needsDependency',
                            missing.map((dep) => {
                              const found = templates.find(
                                (t) => t.templateKey
                                  === dep.templateKey);
                              return found
                                ? localized(found.labels, locale)
                                : dep.templateKey;
                            }).join(', '))}
                        </span>
                      )}
                      {(template.installedCloneSuffixes?.length
                        ?? 0) > 0 && (
                        <span className="mkt-badge mkt-badge--info">
                          {templateText(locale, 'cloneInstalled')}
                        </span>
                      )}
                    </div>
                    <div className="mkt-card__foot">
                      <span className="mkt-card__counts">
                        {[
                          (template.screenCount ?? 0) > 0
                            ? `${template.screenCount} ${
                              templateText(locale, 'screens')}`
                            : `${template.typeCount} ${
                              templateText(locale, 'types')}`,
                          `${template.typeCount} ${
                            templateText(locale, 'types')}`,
                        ].join(' · ')}
                      </span>
                      <span className="mkt-card__actions">
                        <Btn variant="secondary" size="sm"
                          dataPrimary={false}
                          onClick={() => selectAndFocusDetail(
                            template.templateKey)}>
                          {templateText(locale, 'detail')}
                        </Btn>
                        {template.appKey
                          && template.installedVersion != null
                          && !upgrading ? (
                            <Btn variant="primary" size="sm"
                              dataPrimary={false}
                              onClick={() => {
                                setSelected(template.templateKey);
                                void openApp(
                                  template.appKey as string);
                              }}>
                              {templateText(locale, 'openApp')}
                            </Btn>
                          ) : canInstall && (upgrading
                            || template.installedVersion == null) ? (
                            <Btn variant="primary" size="sm"
                              dataPrimary={false}
                              aria-label={`${upgrading
                                ? templateText(locale, 'upgradeTo',
                                  template.version)
                                : templateText(locale, 'install')
                              }: ${localized(
                                template.labels, locale)}`}
                              onClick={() => selectAndFocusDetail(
                                template.templateKey)}>
                              {upgrading
                                ? templateText(locale, 'upgrade')
                                : templateText(locale, 'install')}
                            </Btn>
                          ) : null}
                      </span>
                    </div>
                  </li>
                );
              })}
            </ul>
          )}
        </div>

        <div ref={detailRef} style={{ minHeight: 0, display: 'flex' }}>
          {current ? (
            <TemplateInstallPanel
              key={current.templateKey}
              identity={identity}
              summary={current}
              catalog={templates}
              canPreview={canPreview}
              canInstall={canInstall}
              onInstalled={() => {
                void load(true);
              }}
              onOpenApp={openApp}
            />
          ) : (
            <article className="mkt-detail">
              <div className="mkt__empty" role="status">
                <h3>{templateText(locale,
                  templates.length === 0 ? 'empty' : 'noResult')}</h3>
                <p>{templateText(locale,
                  templates.length === 0
                    ? 'emptyHint' : 'noResultHint')}</p>
              </div>
            </article>
          )}
        </div>
      </div>
    </section>
  );
}
