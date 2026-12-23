import { useEffect, useState } from 'react';
import type { Identity } from '../../api/types';
import {
  templatesApi, type DocumentOutputFormat, type TemplateModel,
} from '../../formspike/api';
import { DOC_LABELS } from '../../formspike/constants';
import { SelectField, TextField } from '../../ui';
// DOC-09 generate-document config dùng chung CMMN (Diagram/Lifecycle)
// và BPMN serviceTask: template picker + output format/variable/name.

export interface GenerateDocumentConfig {
  documentTemplateKey?: string;
  documentOutputFormat?: DocumentOutputFormat;
  documentOutputVariable?: string;
  documentName?: string;
}

interface TemplateOption { value: string; label: string }

function toOptions(raw: unknown): TemplateOption[] {
  const items = Array.isArray(raw)
    ? raw
    : raw && typeof raw === 'object'
      && Array.isArray((raw as { items?: unknown }).items)
      ? (raw as { items: unknown[] }).items
      : [];
  return items.flatMap((item) => {
    if (!item || typeof item !== 'object') return [];
    const model = item as Partial<TemplateModel>;
    if (typeof model.key !== 'string' || !model.key) return [];
    const label = typeof model.name === 'string' && model.name
      ? `${model.name} · ${model.key}` : model.key;
    return [{ value: model.key, label }];
  });
}

export function GenerateDocumentFields({ identity, value, onChange }: {
  identity?: Identity;
  value: GenerateDocumentConfig;
  onChange: (patch: Partial<GenerateDocumentConfig>) => void;
}) {
  // null = chưa nạp xong / API lỗi -> input text tự do.
  const [options, setOptions] = useState<TemplateOption[] | null>(null);

  useEffect(() => {
    if (!identity) return undefined;
    let alive = true;
    templatesApi.list(identity)
      .then((raw) => { if (alive) setOptions(toOptions(raw)); })
      .catch(() => { if (alive) setOptions(null); });
    return () => { alive = false; };
  }, [identity]);

  const current = value.documentTemplateKey ?? '';
  const selectOptions = options && current
    && !options.some((option) => option.value === current)
    ? [{ value: current, label: current }, ...options]
    : options;

  return (
    <>
      <div className="field">
        <label>{DOC_LABELS.template}</label>
        {selectOptions ? (
          <SelectField aria-label={DOC_LABELS.template} value={current}
            onChange={(event) => onChange({
              documentTemplateKey: event.target.value || undefined,
            })}>
            <option value="">—</option>
            {selectOptions.map((option) => (
              <option key={option.value} value={option.value}>
                {option.label}
              </option>
            ))}
          </SelectField>
        ) : (
          <TextField aria-label={DOC_LABELS.template} value={current}
            placeholder="acceptanceLetter"
            onChange={(event) => onChange({
              documentTemplateKey: event.target.value || undefined,
            })} />
        )}
      </div>
      <div className="field">
        <label>{DOC_LABELS.outputFormat}</label>
        <SelectField aria-label={DOC_LABELS.outputFormat}
          value={value.documentOutputFormat ?? ''}
          onChange={(event) => onChange({
            documentOutputFormat: (event.target.value
              || undefined) as DocumentOutputFormat | undefined,
          })}>
          <option value="">—</option>
          <option value="word">{DOC_LABELS.word}</option>
          <option value="pdf">{DOC_LABELS.pdf}</option>
          <option value="text">{DOC_LABELS.text}</option>
        </SelectField>
      </div>
      <div className="field">
        <label>{DOC_LABELS.outputVariable}</label>
        <TextField aria-label={DOC_LABELS.outputVariable}
          value={value.documentOutputVariable ?? ''}
          placeholder="documentId"
          onChange={(event) => onChange({
            documentOutputVariable: event.target.value || undefined,
          })} />
      </div>
      <div className="field">
        <label>{DOC_LABELS.documentName}</label>
        <TextField aria-label={DOC_LABELS.documentName}
          value={value.documentName ?? ''}
          placeholder={'${customerName}'}
          onChange={(event) => onChange({
            documentName: event.target.value || undefined,
          })} />
      </div>
    </>
  );
}
