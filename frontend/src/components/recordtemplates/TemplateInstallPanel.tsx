import { useEffect, useState } from 'react';
import { useLocale } from '../../i18n';
import {
  recordTemplatesApi,
  type RecordTemplateSummary,
  type TemplateInstallPreview,
  type TemplateInstallResult,
} from '../../api/recordTemplates';
import { ApiError, type Identity } from '../../api/types';
import { Btn, CheckboxField, TextField } from '../../ui';
import {
  canInstall,
  itemActionLabel,
  itemKindLabel,
  localized,
  previewMatches,
  resultNotice,
  sameExpectation,
  templateText,
  upgradeAvailable,
  validCloneSuffix,
  type PreviewExpectation,
  type TemplateLocale,
} from './templateLogic';
import './recordtemplates.css';

/**
 * Chi tiết + cài/nâng cấp một gói: nội dung, phụ thuộc, vai trò,
 * lịch sử thật từ API; xem trước diff bắt buộc và gắn với đúng gói +
 * tuỳ chọn (đổi gói/checkbox là khoá lại); CTA theo trạng thái và
 * quyền; hoàn tác chỉ khi có bản trước thật, tách vùng nguy hiểm và
 * xác nhận phạm vi. Không mã thô/UUID/HTTP trên màn hình.
 */
export interface TemplateInstallPanelProps {
  identity: Identity;
  summary: RecordTemplateSummary;
  /** Toàn bộ catalog để hiện tên gói phụ thuộc thay mã nội bộ. */
  catalog?: RecordTemplateSummary[];
  canPreview?: boolean;
  canInstall?: boolean;
  onInstalled?: (result: TemplateInstallResult) => void;
  onOpenApp?: (appKey: string) => Promise<boolean> | boolean;
}

type BusyMode = 'preview' | 'install' | 'rollback' | 'open' | null;

export function TemplateInstallPanel({
  identity,
  summary,
  catalog = [],
  canPreview = true,
  canInstall: installAllowed = true,
  onInstalled,
  onOpenApp,
}: TemplateInstallPanelProps) {
  const locale = useLocale() as TemplateLocale;
  const [suffix, setSuffix] = useState('');
  const [showOptions, setShowOptions] = useState(false);
  const [includeSample, setIncludeSample] = useState(true);
  const [includeDependencies, setIncludeDependencies] =
    useState(true);
  const [preview, setPreview] = useState<TemplateInstallPreview | null>(
    null,
  );
  const [previewFor, setPreviewFor] =
    useState<PreviewExpectation | null>(null);
  const [busy, setBusy] = useState<BusyMode>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [confirmRollback, setConfirmRollback] = useState(false);
  const [history, setHistory] = useState<TemplateInstallResult[]>([]);
  const [historyKey, setHistoryKey] = useState(0);

  // Đổi gói: xoá mọi state của gói trước (gallery cũng key theo gói).
  useEffect(() => {
    setSuffix('');
    setShowOptions(false);
    setIncludeSample(true);
    setIncludeDependencies(true);
    setPreview(null);
    setPreviewFor(null);
    setNotice(null);
    setError(null);
    setConfirmRollback(false);
  }, [summary.templateKey]);

  useEffect(() => {
    if (!canPreview) {
      setHistory([]);
      return;
    }
    let cancelled = false;
    recordTemplatesApi.installs(identity)
      .then((list) => {
        if (!cancelled) {
          setHistory(list.filter(
            (entry) => entry.templateKey === summary.templateKey,
          ).slice(0, 5));
        }
      })
      .catch(() => {
        if (!cancelled) setHistory([]);
      });
    return () => {
      cancelled = true;
    };
  }, [identity, summary.templateKey, canPreview, historyKey]);

  const expectation: PreviewExpectation = {
    templateKey: summary.templateKey,
    version: summary.version,
    cloneSuffix: suffix.trim(),
    includeSample,
    includeDependencies,
  };
  const suffixOk = validCloneSuffix(suffix);
  const upgrading = upgradeAvailable(summary);
  const installedLatest = summary.installedVersion != null
    && !upgrading;
  const previewCurrent = previewMatches(preview, expectation)
    && sameExpectation(previewFor, expectation);
  const installReady = previewCurrent
    && canInstall(preview, expectation, busy !== null);
  const showInstall = installAllowed
    && (!installedLatest || suffix.trim() !== '');

  const labelOf = (templateKey: string) => {
    const found = catalog.find((t) => t.templateKey === templateKey);
    return found ? localized(found.labels, locale) : templateKey;
  };

  const run = async (mode: 'preview' | 'install' | 'rollback') => {
    setBusy(mode);
    setError(null);
    if (mode !== 'preview') setNotice(null);
    try {
      const body = {
        cloneSuffix: suffix.trim() || undefined,
        includeSample,
        includeDependencies,
        previewToken: mode === 'install'
          ? preview?.previewToken : undefined,
      };
      if (mode === 'preview') {
        const result = await recordTemplatesApi.preview(
          identity,
          summary.templateKey,
          body,
        );
        setPreview(result);
        setPreviewFor(expectation);
      } else {
        const result = mode === 'rollback'
          ? await recordTemplatesApi.rollback(
            identity,
            summary.templateKey,
            body,
          )
          : await recordTemplatesApi.install(
            identity,
            summary.templateKey,
            body,
          );
        const preserved = result.steps.some(
          (step) => step.outcome === 'PRESERVED',
        );
        setNotice(
          resultNotice(result, locale)
            + (preserved
              ? ` · ${templateText(locale, 'preserved')}`
              : ''),
        );
        setPreview(null);
        setPreviewFor(null);
        setConfirmRollback(false);
        setHistoryKey((key) => key + 1);
        onInstalled?.(result);
      }
    } catch (e) {
      setError(
        e instanceof ApiError && e.message
          ? e.message
          : templateText(locale,
            mode === 'install' ? 'installFailed' : 'actionFailed'),
      );
      if (mode === 'install') {
        // Token lệch/trạng thái đổi: bắt xem trước lại.
        setPreview(null);
        setPreviewFor(null);
      }
    } finally {
      setBusy(null);
    }
  };

  const openApp = async () => {
    if (!summary.appKey || !onOpenApp) return;
    setBusy('open');
    setError(null);
    try {
      const opened = await onOpenApp(summary.appKey);
      if (!opened) {
        setError(templateText(locale, 'openAppFailed'));
      }
    } catch {
      setError(templateText(locale, 'openAppFailed'));
    } finally {
      setBusy(null);
    }
  };

  const contents: [number, string][] = [
    [summary.screenCount ?? 0, templateText(locale, 'screens')],
    [summary.typeCount, templateText(locale, 'types')],
    [summary.actionCount, templateText(locale, 'actions')],
    [summary.modelCount ?? 0, templateText(locale, 'models')],
    [summary.menuCount ?? 0, templateText(locale, 'menus')],
    [summary.personaCount ?? 0, templateText(locale, 'personas')],
    [summary.grantCount, templateText(locale, 'grants')],
    [summary.reportCount, templateText(locale, 'reports')],
    [summary.printTemplateCount,
      templateText(locale, 'printTemplates')],
    [summary.sampleRowCount, templateText(locale, 'sampleRows')],
  ];

  const sortedItems = preview
    ? [...preview.items].sort((a, b) =>
      Number(b.action === 'CONFLICT')
        - Number(a.action === 'CONFLICT'))
    : [];

  return (
    <article className="mkt-detail"
      aria-label={localized(summary.labels, locale)}>
      <h3 className="mkt-detail__title">
        {localized(summary.labels, locale)}
      </h3>
      <div className="mkt-detail__meta">
        <span className="mkt-badge">
          {templateText(locale, 'version')} {summary.version}
        </span>
        <span className="mkt-badge">
          {templateText(locale,
            summary.kind === 'application'
              ? 'application' : 'record')}
        </span>
        {localized(summary.domainLabels, locale) && (
          <span className="mkt-badge">
            {localized(summary.domainLabels, locale)}
          </span>
        )}
        {summary.installedVersion != null && (
          <span className={`mkt-badge ${upgrading
            ? 'mkt-badge--warning' : 'mkt-badge--success'}`}>
            {upgrading
              ? templateText(locale, 'upgradeAvailable',
                summary.version)
              : templateText(locale, 'installedVersion',
                summary.installedVersion)}
          </span>
        )}
        {(summary.installedCloneSuffixes?.length ?? 0) > 0 && (
          <span className="mkt-badge mkt-badge--info">
            {templateText(locale, 'cloneInstalled')}
          </span>
        )}
      </div>
      {localized(summary.descriptions, locale) && (
        <p className="mkt-detail__desc">
          {localized(summary.descriptions, locale)}
        </p>
      )}

      <section className="mkt-detail__section">
        <h4>{templateText(locale, 'contents')}</h4>
        <ul className="mkt-contents">
          {contents.filter(([count]) => count > 0)
            .map(([count, label]) => (
              <li key={label}>
                <strong>{count}</strong>
                {label}
              </li>
            ))}
        </ul>
      </section>

      {(summary.dependsOn?.length ?? 0) > 0 && (
        <section className="mkt-detail__section">
          <h4>{templateText(locale, 'dependsOn')}</h4>
          <ul className="mkt-deps">
            {summary.dependsOn?.map((dep) => {
              const depSummary = catalog.find(
                (t) => t.templateKey === dep.templateKey,
              );
              const depInstalled = depSummary?.installedVersion;
              const satisfied = depInstalled != null
                && depInstalled >= dep.minVersion;
              return (
                <li key={dep.templateKey}>
                  <span>
                    {labelOf(dep.templateKey)}
                    {' · '}
                    {templateText(locale, 'versionShort',
                      dep.minVersion)}+
                  </span>
                  <span className={`mkt-badge ${satisfied
                    ? 'mkt-badge--success'
                    : 'mkt-badge--warning'}`}>
                    {satisfied
                      ? `${templateText(locale,
                        'dependencyInstalled')} v${depInstalled}`
                      : templateText(locale,
                        'dependencyMissing')}
                  </span>
                </li>
              );
            })}
          </ul>
        </section>
      )}

      {(summary.personaLabels?.length ?? 0) > 0 && (
        <section className="mkt-detail__section">
          <h4>{templateText(locale, 'personas')}</h4>
          <ul className="mkt-personas">
            {summary.personaLabels?.map((labels, index) => (
              <li key={index} className="mkt-badge">
                {localized(labels, locale)}
              </li>
            ))}
          </ul>
        </section>
      )}

      {!canPreview && (
        <p className="mkt-alert" role="status">
          {templateText(locale, 'readOnly')}
        </p>
      )}
      {canPreview && !installAllowed && (
        <p className="mkt-alert" role="status">
          {templateText(locale, 'previewOnly')}
        </p>
      )}

      {canPreview && (
        <div className="mkt-options">
          {summary.sampleRowCount > 0 && (
            <CheckboxField
              label={templateText(locale, 'includeSample',
                summary.sampleRowCount)}
              checked={includeSample}
              disabled={busy !== null}
              onChange={(event) =>
                setIncludeSample(event.target.checked)}
            />
          )}
          {(summary.dependsOn?.length ?? 0) > 0 && (
            <CheckboxField
              label={templateText(locale, 'includeDependencies')}
              checked={includeDependencies}
              disabled={busy !== null}
              onChange={(event) =>
                setIncludeDependencies(event.target.checked)}
            />
          )}
          <div>
            <Btn variant="ghost" size="sm" dataPrimary={false}
              aria-expanded={showOptions}
              onClick={() => setShowOptions((open) => !open)}>
              {templateText(locale, 'options')}
            </Btn>
          </div>
          {showOptions && (
            <TextField
              label={templateText(locale, 'cloneSuffix')}
              instructions={templateText(locale,
                'cloneSuffixHint')}
              error={suffixOk ? undefined
                : templateText(locale, 'cloneSuffixInvalid')}
              value={suffix}
              disabled={busy !== null}
              onChange={(event) => setSuffix(event.target.value)}
              placeholder="_v2"
            />
          )}
        </div>
      )}

      <div className="mkt-actions" aria-busy={busy !== null}>
        {canPreview && (
          <Btn variant="secondary" dataPrimary={false}
            loading={busy === 'preview'}
            disabled={busy !== null || !suffixOk}
            onClick={() => void run('preview')}>
            {busy === 'preview'
              ? templateText(locale, 'previewing')
              : templateText(locale, 'preview')}
          </Btn>
        )}
        {showInstall && (
          <Btn variant="primary" loading={busy === 'install'}
            disabled={!installReady || !suffixOk}
            aria-describedby="mkt-install-reason"
            onClick={() => void run('install')}>
            {busy === 'install'
              ? templateText(locale, 'installing')
              : upgrading && suffix.trim() === ''
                ? templateText(locale, 'upgradeTo', summary.version)
                : templateText(locale, 'install')}
          </Btn>
        )}
        {summary.appKey && summary.installedVersion != null
          && onOpenApp && (
            <Btn variant={installedLatest ? 'primary' : 'secondary'}
              dataPrimary={installedLatest}
              loading={busy === 'open'}
              disabled={busy !== null}
              onClick={() => void openApp()}>
              {templateText(locale, 'openApp')}
            </Btn>
          )}
      </div>
      {showInstall && !installReady && busy === null && (
        <p className="mkt-reason" id="mkt-install-reason">
          {preview && !previewCurrent
            ? templateText(locale, 'previewStale')
            : templateText(locale, 'previewFirst')}
        </p>
      )}

      {preview && previewCurrent && !preview.installable && (
        <p className="mkt-alert mkt-alert--error" role="alert">
          {templateText(locale, 'conflict')}
        </p>
      )}
      {preview && previewCurrent && preview.warnings.length > 0 && (
        <div className="mkt-alert" role="status">
          <ul>
            {preview.warnings.map((warning) => (
              <li key={warning}>{warning}</li>
            ))}
          </ul>
        </div>
      )}
      {preview && previewCurrent && (
        <section className="mkt-detail__section"
          aria-label={templateText(locale, 'previewResult')}>
          <h4>{templateText(locale, 'previewResult')}</h4>
          <ul className="mkt-preview-items" aria-live="polite">
            {sortedItems.map((item) => (
              <li key={`${item.kind}-${item.key}`}>
                <span>
                  {itemKindLabel(item.kind, locale)
                    ? `${itemKindLabel(item.kind, locale)} · `
                    : ''}
                  {item.kind === 'DEPENDENCY'
                    ? labelOf(item.key) : item.key}
                  {item.detail ? ` — ${item.detail}` : ''}
                </span>
                <span className={`mkt-badge ${
                  item.action === 'CONFLICT'
                    ? 'mkt-badge--danger'
                    : item.action === 'UPGRADE'
                      ? 'mkt-badge--warning'
                      : item.action === 'CREATE'
                        ? 'mkt-badge--info' : ''}`}>
                  {itemActionLabel(item.action, locale)}
                </span>
              </li>
            ))}
          </ul>
        </section>
      )}
      {preview && !previewCurrent && (
        <p className="mkt-reason" role="status">
          {templateText(locale, 'previewStale')}
        </p>
      )}

      {notice && (
        <p className="mkt-alert mkt-alert--success" role="status">
          {notice}
        </p>
      )}
      {error && (
        <p className="mkt-alert mkt-alert--error" role="alert">
          {error}
        </p>
      )}


      {installAllowed && summary.rollbackAvailable
        && summary.rollbackVersion != null && (
          <div className="mkt-danger">
            {!confirmRollback ? (
              <Btn variant="danger" dataPrimary={false}
                disabled={busy !== null}
                onClick={() => setConfirmRollback(true)}>
                {templateText(locale, 'rollbackTo',
                  summary.rollbackVersion)}
              </Btn>
            ) : (
              <div className="mkt-alert mkt-alert--error"
                role="alertdialog"
                aria-label={templateText(locale, 'rollback')}>
                <p style={{ margin: 0 }}>
                  {templateText(locale, 'rollbackConfirm',
                    summary.rollbackVersion)}
                </p>
                <div className="mkt-actions">
                  <Btn variant="danger" dataPrimary={false}
                    loading={busy === 'rollback'}
                    disabled={busy !== null}
                    onClick={() => void run('rollback')}>
                    {busy === 'rollback'
                      ? templateText(locale, 'rollingBack')
                      : templateText(locale, 'rollbackTo',
                        summary.rollbackVersion)}
                  </Btn>
                  <Btn variant="secondary" dataPrimary={false}
                    disabled={busy !== null}
                    onClick={() => setConfirmRollback(false)}>
                    {templateText(locale, 'rollbackCancel')}
                  </Btn>
                </div>
              </div>
            )}
          </div>
        )}

      {canPreview && (
        <section className="mkt-detail__section">
          <h4>{templateText(locale, 'history')}</h4>
          {history.length === 0 ? (
            <p className="mkt-reason">
              {templateText(locale, 'historyEmpty')}
            </p>
          ) : (
            <ul className="mkt-history">
              {history.map((entry, index) => (
                <li key={`${entry.installedAt}-${index}`}>
                  <span>
                    {resultNotice(entry, locale)}
                    {' · v'}{entry.version}
                    {entry.cloneSuffix
                      ? ` · ${entry.cloneSuffix}` : ''}
                  </span>
                  <span className="mkt-card__meta">
                    {entry.installedAt
                      ? new Intl.DateTimeFormat(locale, {
                        dateStyle: 'medium',
                        timeStyle: 'short',
                      }).format(new Date(entry.installedAt))
                      : ''}
                    {entry.installedBy
                      ? ` · ${entry.installedBy}` : ''}
                  </span>
                </li>
              ))}
            </ul>
          )}
        </section>
      )}
    </article>
  );
}
