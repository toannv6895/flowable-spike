import { useState } from 'react';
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
  resultNotice,
  templateText,
  upgradeAvailable,
  validCloneSuffix,
  type TemplateLocale,
} from './templateLogic';

/**
 * Cài/nâng cấp một gói: xem trước diff bắt buộc trước khi cài
 * (gồm gói phụ thuộc, mô hình, ứng dụng, persona), trùng mã hoặc
 * phần đã tuỳ biến hiện rõ và không bị ghi đè; hoàn tác nâng cấp
 * và mở ứng dụng sau khi cài.
 */
export interface TemplateInstallPanelProps {
  identity: Identity;
  summary: RecordTemplateSummary;
  onInstalled?: (result: TemplateInstallResult) => void;
  onOpenApp?: (appKey: string) => void;
}

export function TemplateInstallPanel({
  identity,
  summary,
  onInstalled,
  onOpenApp,
}: TemplateInstallPanelProps) {
  const locale = useLocale() as TemplateLocale;
  const [suffix, setSuffix] = useState('');
  const [includeSample, setIncludeSample] = useState(true);
  const [includeDependencies, setIncludeDependencies] =
    useState(true);
  const [preview, setPreview] = useState<TemplateInstallPreview | null>(
    null,
  );
  const [previewSuffix, setPreviewSuffix] = useState('');
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const run = async (mode: 'preview' | 'install' | 'rollback') => {
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const body = {
        cloneSuffix: suffix.trim() || undefined,
        includeSample,
        includeDependencies,
      };
      if (mode === 'preview') {
        const result = await recordTemplatesApi.preview(
          identity,
          summary.templateKey,
          body,
        );
        setPreview(result);
        setPreviewSuffix(suffix.trim());
      } else {
        const result =
          mode === 'rollback'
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
          resultNotice(result, locale) +
            (preserved
              ? ` · ${templateText(locale, 'preserved')}`
              : ''),
        );
        setPreview(null);
        onInstalled?.(result);
      }
    } catch (e) {
      setError(
        e instanceof ApiError
          ? e.message
          : templateText(locale, 'loadError'),
      );
    } finally {
      setBusy(false);
    }
  };

  const suffixOk = validCloneSuffix(suffix);
  const upgrading = upgradeAvailable(summary);
  return (
    <section aria-label={localized(summary.labels, locale)}>
      <h3>
        {localized(summary.labels, locale)} ·{' '}
        {templateText(locale, 'version')} {summary.version}
      </h3>
      <p>{localized(summary.descriptions, locale)}</p>
      {(summary.dependsOn?.length ?? 0) > 0 && (
        <p>
          {templateText(locale, 'dependsOn')}:{' '}
          {summary.dependsOn
            ?.map(
              (dep) => `${dep.templateKey} ≥ v${dep.minVersion}`,
            )
            .join(', ')}
        </p>
      )}
      <TextField
        label={templateText(locale, 'cloneSuffix')}
        value={suffix}
        onChange={(event) => setSuffix(event.target.value)}
        placeholder="_v2"
      />
      <CheckboxField
        label={templateText(locale, 'includeSample')}
        checked={includeSample}
        onChange={(event) => setIncludeSample(event.target.checked)}
      />
      {(summary.dependsOn?.length ?? 0) > 0 && (
        <CheckboxField
          label={templateText(locale, 'includeDependencies')}
          checked={includeDependencies}
          onChange={(event) =>
            setIncludeDependencies(event.target.checked)
          }
        />
      )}
      {preview && !preview.installable && (
        <p role="alert">{templateText(locale, 'conflict')}</p>
      )}
      {preview && preview.warnings.length > 0 && (
        <ul>
          {preview.warnings.map((warning) => (
            <li key={warning}>{warning}</li>
          ))}
        </ul>
      )}
      {preview && (
        <ul>
          {preview.items.map((item) => (
            <li key={`${item.kind}-${item.key}`}>
              {itemKindLabel(item.kind, locale)
                ? `${itemKindLabel(item.kind, locale)} · `
                : ''}
              {item.key} — {itemActionLabel(item.action, locale)}
            </li>
          ))}
        </ul>
      )}
      {notice && <p role="status">{notice}</p>}
      {error && <p role="alert">{error}</p>}
      <Btn
        variant="secondary"
        disabled={busy || !suffixOk}
        onClick={() => void run('preview')}
      >
        {templateText(locale, 'preview')}
      </Btn>
      <Btn
        variant="primary"
        loading={busy}
        disabled={!canInstall(preview, previewSuffix, suffix, busy)}
        onClick={() => void run('install')}
      >
        {busy
          ? templateText(locale, 'installing')
          : upgrading
            ? templateText(locale, 'upgrade')
            : templateText(locale, 'install')}
      </Btn>
      {summary.installedVersion != null && (
        <Btn
          variant="secondary"
          disabled={busy || !suffixOk}
          onClick={() => void run('rollback')}
        >
          {templateText(locale, 'rollback')}
        </Btn>
      )}
      {summary.appKey && summary.installedVersion != null && (
        <Btn
          variant="secondary"
          disabled={busy}
          onClick={() => onOpenApp?.(summary.appKey as string)}
        >
          {templateText(locale, 'openApp')}
        </Btn>
      )}
    </section>
  );
}
