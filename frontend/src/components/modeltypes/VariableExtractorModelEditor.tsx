import { t as tr } from '../../i18n';
import { useState } from 'react';
import { AutoComplete, Button, Input, Select, Switch } from 'antd';
import {
  DeleteOutlined, FilterOutlined, PlayCircleOutlined, PlusOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { IconBtn, toastError } from '../ui';
import { EditorShell, Field, useModelEditor } from './shared';
import { modelTypesApi } from './api';
import {
  EXTRACTOR_ANALYZERS, EXTRACTOR_EXTENDS, EXTRACTOR_FIELD_TYPES,
  ExtractorPreviewResult, VariableExtractorContent,
  VariableExtractorEntry, VariableProperty,
  normalizeVariableExtractorContent, validateVariableExtractor,
} from './logic';

// Editor trích xuất biến: trường tùy chỉnh + quy tắc + xem thử.
// Validation client chỉ nhắc nhẹ; server là nguồn sự thật khi lưu.

const EXTENDS_LABEL: Record<string, string> = {
  tasks: 'variableExtractor.extendsTasks',
  'case-instances': 'variableExtractor.extendsCaseInstances',
  'process-instances': 'variableExtractor.extendsProcessInstances',
  work: 'variableExtractor.extendsWork',
};
const TYPE_LABEL: Record<string, string> = {
  string: 'variableExtractor.typeString',
  integer: 'variableExtractor.typeInteger',
  long: 'variableExtractor.typeLong',
  double: 'variableExtractor.typeDouble',
  boolean: 'variableExtractor.typeBoolean',
  date: 'variableExtractor.typeDate',
};
const ANALYZER_LABEL: Record<string, string> = {
  keyword: 'variableExtractor.analyzerKeyword',
  whitespace: 'variableExtractor.analyzerWhitespace',
  standard: 'variableExtractor.analyzerStandard',
};

const options = (values: readonly string[], labels: Record<string, string>,
  current?: string) =>
  [...new Set([...(current ? [current] : []), ...values])]
    .map((value) => ({
      value,
      label: labels[value] ? tr(labels[value] as never) : value,
    }));

const cell = (basis: number) => ({
  flex: `1 1 ${basis}px`, minWidth: 0,
} as const);

export function VariableExtractorModelEditor({ identity, modelKey,
  modelName, saveTabId, onDirtyChange }: {
  identity: Identity; modelKey: string; modelName: string;
  saveTabId?: string; onDirtyChange?: (dirty: boolean) => void;
}) {
  const state = useModelEditor<VariableExtractorContent>(
    identity, 'variableExtractor', modelKey, modelName,
    saveTabId, onDirtyChange);
  // QA D7: content load có thể là object-map variableProperties;
  // chuẩn hoá trước khi render/validate/preview để không crash.
  const c = normalizeVariableExtractorContent(state.content);
  const fieldRows = c.variableProperties ?? [];
  const entries = c.variableExtractors ?? [];
  const issues = validateVariableExtractor(c);

  const [sample, setSample] = useState(
    '{\n  "customerName": "Nguyễn Văn A"\n}');
  const [scopeKey, setScopeKey] = useState('');
  const [previewing, setPreviewing] = useState(false);
  const [preview, setPreview] = useState<ExtractorPreviewResult | null>(
    null);

  const setProperties = (next: VariableProperty[]) =>
    state.patch({ variableProperties: next });
  const patchField = (index: number,
    patch: Partial<VariableProperty>) =>
    setProperties(fieldRows.map((property, i) =>
      (i === index ? { ...property, ...patch } : property)));
  const addField = () => {
    let n = fieldRows.length + 1;
    while (fieldRows.some((f) => f.name === `field${n}`)) n += 1;
    setProperties([...fieldRows,
      { name: `field${n}`, type: 'string', analyzer: 'standard' }]);
  };

  const setEntries = (next: VariableExtractorEntry[]) =>
    state.patch({ variableExtractors: next });
  const patchEntry = (index: number,
    patch: Partial<VariableExtractorEntry>) =>
    setEntries(entries.map((entry, i) => {
      if (i !== index) return entry;
      const next = { ...entry, ...patch };
      // QA D7: tắt transform thì xoá expression khỏi content
      // gửi đi (BE chặn expression khi transform=false).
      if (!next.transform) delete next.transformExpression;
      return next;
    }));

  const runPreview = async () => {
    let variables: Record<string, unknown>;
    try {
      const parsed: unknown = JSON.parse(sample);
      if (!parsed || typeof parsed !== 'object'
        || Array.isArray(parsed)) throw new Error('not-object');
      variables = parsed as Record<string, unknown>;
    } catch {
      toastError(tr('variableExtractor.invalidJson'));
      return;
    }
    setPreviewing(true);
    try {
      setPreview(await modelTypesApi.variableExtractorPreview(
        identity, modelKey, {
          variables,
          definition: { ...c, key: modelKey },
          ...(scopeKey.trim()
            ? { definitionKey: scopeKey.trim() } : {}),
        }));
    } catch (e) {
      toastError(describeError(e));
    } finally {
      setPreviewing(false);
    }
  };

  return (
    <EditorShell icon={<FilterOutlined aria-hidden />}
      modelKey={modelKey} state={state}>
      <div className="doc-model-fields">
        <Field label={tr('common.name60f6')}>
          <Input aria-label={tr('common.name60f6')} value={c.name}
            onChange={(e) => state.patch({ name: e.target.value })} />
        </Field>
        <Field label={tr('variableExtractor.extends')}>
          <Select aria-label={tr('variableExtractor.extends')}
            value={c.extends} style={{ width: '100%' }}
            options={options(EXTRACTOR_EXTENDS, EXTENDS_LABEL, c.extends)}
            onChange={(value) => state.patch({ extends: value })} />
        </Field>
        <Field label={tr('common.description')}>
          <Input aria-label={tr('common.description')}
            value={c.description ?? ''}
            onChange={(e) => state.patch({
              description: e.target.value,
            })} />
        </Field>
      </div>

      <div className="row" style={{ gap: 8, marginTop: 16 }}>
        <strong>{tr('variableExtractor.fields')}</strong>
        <IconBtn label={tr('variableExtractor.addField')}
          onClick={addField}>
          <PlusOutlined />
        </IconBtn>
      </div>
      {fieldRows.length === 0 && (
        <p className="muted">{tr('variableExtractor.emptyFields')}</p>
      )}
      {fieldRows.map((property, index) => (
        <div className="row query-param-row" key={index}>
          <Input aria-label={`${tr('variableExtractor.field')} ${index + 1}`}
            value={property.name} style={cell(180)}
            onChange={(e) => patchField(index,
              { name: e.target.value })} />
          <Select aria-label={`${tr('common.type')} ${index + 1}`}
            value={property.type} style={cell(140)}
            options={options(
              EXTRACTOR_FIELD_TYPES, TYPE_LABEL, property.type)}
            onChange={(type) => patchField(index, {
              type,
              // Analyzer tách từ chỉ áp cho chuỗi (server chặn khác).
              ...(type !== 'string' ? { analyzer: 'keyword' } : {}),
            })} />
          <Select aria-label={`${tr('variableExtractor.analyzer')} ${index + 1}`}
            value={property.analyzer ?? 'keyword'} style={cell(160)}
            disabled={property.type !== 'string'}
            options={options(
              EXTRACTOR_ANALYZERS, ANALYZER_LABEL, property.analyzer)}
            onChange={(analyzer) => patchField(index, { analyzer })} />
          <IconBtn label={tr('common.delete')} danger
            onClick={() => setProperties(
              fieldRows.filter((_, i) => i !== index))}>
            <DeleteOutlined />
          </IconBtn>
        </div>
      ))}

      <div className="row" style={{ gap: 8, marginTop: 16 }}>
        <strong>{tr('variableExtractor.rules')}</strong>
        <IconBtn label={tr('variableExtractor.addRule')}
          onClick={() => setEntries([...entries, {
            filter: { name: '' }, to: '', type: 'string',
          }])}>
          <PlusOutlined />
        </IconBtn>
      </div>
      {entries.length === 0 && (
        <p className="muted">{tr('variableExtractor.emptyRules')}</p>
      )}
      {entries.map((entry, index) => (
        <div key={index}>
          <div className="row query-param-row">
            <Input
              aria-label={`${tr('variableExtractor.variable')} ${index + 1}`}
              placeholder={tr('variableExtractor.variable')}
              value={entry.filter?.name ?? ''} style={cell(150)}
              onChange={(e) => patchEntry(index, {
                filter: { ...entry.filter, name: e.target.value },
              })} />
            <Input
              aria-label={`${tr('variableExtractor.scope')} ${index + 1}`}
              placeholder={tr('variableExtractor.scope')}
              value={entry.filter?.scopeDefinitionKey ?? ''}
              style={cell(150)}
              onChange={(e) => patchEntry(index, {
                filter: {
                  ...entry.filter,
                  scopeDefinitionKey: e.target.value || null,
                },
              })} />
            <Input
              aria-label={`${tr('variableExtractor.path')} ${index + 1}`}
              placeholder={tr('variableExtractor.path')}
              value={entry.path ?? ''} style={cell(150)}
              onChange={(e) => patchEntry(index, {
                path: e.target.value || undefined,
              })} />
            <AutoComplete
              aria-label={`${tr('variableExtractor.to')} ${index + 1}`}
              placeholder={tr('variableExtractor.to')}
              value={entry.to} style={cell(150)}
              options={fieldRows.map((f) => ({ value: f.name }))}
              onChange={(to) => patchEntry(index, { to })} />
            <Select aria-label={`${tr('common.type')} ${index + 1}`}
              value={entry.type} style={cell(130)}
              options={options(
                EXTRACTOR_FIELD_TYPES, TYPE_LABEL, entry.type)}
              onChange={(type) => patchEntry(index, { type })} />
            <Switch
              aria-label={`${tr('variableExtractor.transform')} ${index + 1}`}
              checked={Boolean(entry.transform)}
              onChange={(transform) => patchEntry(index, { transform })} />
            <IconBtn label={tr('common.delete')} danger
              onClick={() => setEntries(
                entries.filter((_, i) => i !== index))}>
              <DeleteOutlined />
            </IconBtn>
          </div>
          {entry.transform && (
            <div className="row query-param-row">
              <Input className="code-input"
                aria-label={tr('variableExtractor.transformExpression')}
                placeholder={tr('variableExtractor.transformExpression')}
                value={entry.transformExpression ?? ''}
                style={cell(320)}
                onChange={(e) => patchEntry(index, {
                  transformExpression: e.target.value,
                })} />
            </div>
          )}
        </div>
      ))}

      {issues.length > 0 && (
        <p className="muted" role="alert">
          {issues.map((issue) => tr(`variableExtractor.${issue}` as never))
            .join(' ')}
        </p>
      )}

      <div className="row" style={{ gap: 8, marginTop: 16 }}>
        <strong>{tr('common.preview')}</strong>
        <Button icon={<PlayCircleOutlined aria-hidden />}
          loading={previewing}
          onClick={() => void runPreview()}>
          {tr('common.preview')}
        </Button>
      </div>
      <div className="doc-model-fields" style={{ marginTop: 8 }}>
        <Field label={tr('variableExtractor.previewSample')}>
          <Input.TextArea className="code-input" rows={4}
            aria-label={tr('variableExtractor.previewSample')}
            value={sample}
            onChange={(e) => setSample(e.target.value)} />
        </Field>
        <Field label={tr('variableExtractor.scope')}>
          <Input aria-label={tr('variableExtractor.scope')}
            value={scopeKey}
            onChange={(e) => setScopeKey(e.target.value)} />
        </Field>
      </div>
      {preview && (
        <div style={{ marginTop: 8 }}>
          <strong>{tr('variableExtractor.previewResult')}</strong>
          {Object.keys(preview.variables ?? {}).length > 0 && (
            <>
              <p className="muted">
                {tr('variableExtractor.previewVariables')}
              </p>
              {Object.entries(preview.variables ?? {})
                .map(([field, value]) => (
                  <div className="row" key={field} style={{ gap: 8 }}>
                    <code>{field}</code>
                    <span>{typeof value === 'string'
                      ? value : JSON.stringify(value)}</span>
                  </div>
                ))}
            </>
          )}
          {Object.keys(preview.customFields ?? {}).length > 0 && (
            <>
              <p className="muted">
                {tr('variableExtractor.previewCustomFields')}
              </p>
              {Object.entries(preview.customFields ?? {})
                .map(([field, custom]) => (
                  <div className="row" key={field} style={{ gap: 8 }}>
                    <code>{field}</code>
                    <span>{typeof custom?.value === 'string'
                      ? custom.value
                      : JSON.stringify(custom?.value)}</span>
                    {custom?.analyzer && (
                      <span className="muted">{custom.analyzer}</span>
                    )}
                  </div>
                ))}
            </>
          )}
          {(preview.warnings?.length ?? 0) > 0 && (
            <>
              <strong>{tr('variableExtractor.warnings')}</strong>
              {preview.warnings?.map((warning) => (
                <p className="muted" key={warning}>{warning}</p>
              ))}
            </>
          )}
        </div>
      )}
    </EditorShell>
  );
}
