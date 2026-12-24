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
  localized,
  resultNotice,
  templateText,
  validCloneSuffix,
  type TemplateLocale,
} from './templateLogic';

/**
 * Cài một gói template: xem trước diff bắt buộc trước khi cài
 * (nút cài khoá tới khi xem trước đúng tuỳ chọn hiện tại), trùng
 * mã hiện rõ và chỉ nhân bản khi người cài đặt hậu tố tường minh.
 * Ít chữ, một primary (Cài đặt), secondary text-only.
 */
export interface TemplateInstallPanelProps {
  identity: Identity;
  summary: RecordTemplateSummary;
  onInstalled?: (result: TemplateInstallResult) => void;
}

export function TemplateInstallPanel({
  identity,
  summary,
  onInstalled,
}: TemplateInstallPanelProps) {
  const locale = useLocale() as TemplateLocale;
  const [suffix, setSuffix] = useState('');
  const [includeSample, setIncludeSample] = useState(true);
  const [preview, setPreview] = useState<TemplateInstallPreview | null>(
    null,
  );
  const [previewSuffix, setPreviewSuffix] = useState('');
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const run = async (mode: 'preview' | 'install') => {
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const body = {
        cloneSuffix: suffix.trim() || undefined,
        includeSample,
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
        const result = await recordTemplatesApi.install(
          identity,
          summary.templateKey,
          body,
        );
        setNotice(resultNotice(result, locale));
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
  return (
    <section aria-label={localized(summary.labels, locale)}>
      <h3>{localized(summary.labels, locale)}</h3>
      <p>{localized(summary.descriptions, locale)}</p>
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
      {preview && !preview.installable && (
        <p role="alert">{templateText(locale, 'conflict')}</p>
      )}
      {preview && (
        <ul>
          {preview.items.map((item) => (
            <li key={`${item.kind}-${item.key}`}>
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
          : templateText(locale, 'install')}
      </Btn>
    </section>
  );
}
