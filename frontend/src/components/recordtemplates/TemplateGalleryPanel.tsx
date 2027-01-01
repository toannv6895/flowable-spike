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
  cardCta,
  cardFooter,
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
  const [openError, setOpenError] = useState<string | null>(null);
  const [canScrollMore, setCanScrollMore] = useState(false);
  const detailRef = useRef<HTMLDivElement>(null);
  const catalogRef = useRef<HTMLDivElement>(null);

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
      detailRef.current
        ?.querySelector<HTMLButtonElement>('[data-mkt-preview]')
        ?.focus({ preventScroll: true });
    });
  };

  const openFromCard = async (template: RecordTemplateSummary) => {
    if (!template.appKey) return;
    setSelected(template.templateKey);
    setOpenError(null);
    try {
      const opened = await openApp(template.appKey);
      if (!opened) {
        setOpenError(templateText(locale, 'openAppFailed'));
      }
    } catch {
      setOpenError(templateText(locale, 'openAppFailed'));
    }
  };

  const updateScrollCue = useCallback(() => {
    const el = catalogRef.current;
    if (!el) return;
    setCanScrollMore(
      el.scrollHeight - el.scrollTop - el.clientHeight > 24);
  }, []);

  useEffect(() => {
    updateScrollCue();
  }, [visible.length, loaded, updateScrollCue]);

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
        <div className="mkt__catalog mkt__catalog--fill">
          <div className="mkt__empty" role={isError ? 'alert' : 'status'}>
            {!isError && (
              <svg className="mkt__empty-icon" viewBox="0 0 24 24"
                width="36" height="36" fill="none"
                stroke="currentColor" strokeWidth="1.6"
                aria-hidden="true">
                <rect x="5" y="11" width="14" height="9" rx="2" />
                <path d="M8 11V8a4 4 0 0 1 8 0v3" />
              </svg>
            )}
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
      </div>
      {openError && (
        <p className="mkt-alert mkt-alert--error" role="alert">
          {openError}
        </p>
      )}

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
        <span className="mkt__total" aria-live="polite">
          {templateText(locale, 'total', visible.length)}
          {visible.length !== templates.length
            ? ` / ${templates.length}` : ''}
        </span>
        {hasFilters && visible.length > 0 && (
          <Btn variant="ghost" dataPrimary={false}
            className="mkt__clear" onClick={clearFilters}>
            {templateText(locale, 'clearFilters')}
          </Btn>
        )}
      </div>

      <div className={`mkt__body${
        !current ? ' mkt__body--single' : ''}`}>
        <div className="mkt__catalog" ref={catalogRef}
          onScroll={updateScrollCue}>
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
              <svg className="mkt__empty-icon" viewBox="0 0 24 24"
                width="36" height="36" fill="none"
                stroke="currentColor" strokeWidth="1.6"
                aria-hidden="true">
                <circle cx="11" cy="11" r="7" />
                <path d="m20 20-3.8-3.8" />
              </svg>
              <h3>{templateText(locale, 'noResult')}</h3>
              <p>{query.trim()
                ? templateText(locale, 'noResultQuery',
                  query.trim())
                : templateText(locale, 'noResultHint')}</p>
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
                      <span className="mkt-card__icon"
                        aria-hidden="true"
                        style={{
                          background: `hsl(${
                            [...template.templateKey].reduce(
                              (sum, ch) => sum
                                + ch.charCodeAt(0), 0) % 360
                          } 45% 88%)`,
                        }}>
                        {localized(template.labels, locale)
                          .trim().charAt(0).toUpperCase()}
                      </span>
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
                        {cardFooter(template, locale)}
                      </span>
                      <span className="mkt-card__actions">
                        {(() => {
                          const cta = cardCta(template, canInstall);
                          if (cta === 'openApp') {
                            return (
                              <Btn variant="primary" size="sm"
                                dataPrimary={false}
                                onClick={() => {
                                  void openFromCard(template);
                                }}>
                                {templateText(locale, 'openApp')}
                              </Btn>
                            );
                          }
                          if (cta === 'previewInstall'
                            || cta === 'previewUpgrade') {
                            return (
                              <Btn variant="primary" size="sm"
                                dataPrimary={false}
                                aria-label={`${templateText(locale,
                                  cta === 'previewUpgrade'
                                    ? 'previewToUpgrade'
                                    : 'previewToInstall')}: ${
                                  localized(template.labels,
                                    locale)}`}
                                onClick={() => selectAndFocusDetail(
                                  template.templateKey)}>
                                {templateText(locale,
                                  cta === 'previewUpgrade'
                                    ? 'previewToUpgrade'
                                    : 'previewToInstall')}
                              </Btn>
                            );
                          }
                          return null;
                        })()}
                      </span>
                    </div>
                  </li>
                );
              })}
            </ul>
          )}
        </div>

        {canScrollMore && current && (
          <span className="mkt__scroll-cue" aria-hidden="true">
            {templateText(locale, 'scrollMore')} ↓
          </span>
        )}
        {current && (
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
          ) : null}
        </div>
        )}
      </div>
    </section>
  );
}
