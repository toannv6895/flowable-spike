import { t as tr } from '../../i18n';
import { useState } from 'react';
import { Button, Checkbox, Input, Select } from 'antd';
import {
  BarChartOutlined, DeleteOutlined, PlayCircleOutlined, PlusOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { IconBtn, toastError } from '../ui';
import { EditorShell, Field, useModelEditor } from './shared';
import { modelTypesApi } from './api';
import { DashboardComponentContent, InputParameter } from './logic';

const TYPES = ['value', 'pieChart', 'barChart', 'lineChart', 'table']
  .map((value) => ({ value, label: value }));
const CATEGORIES = [
  { value: '', label: '—' },
  ...['agent', 'case', 'process', 'task']
    .map((value) => ({ value, label: value })),
];
const SOURCES = [
  { value: 'cases', get label() { return tr('common.case'); } },
  { value: 'processes', get label() { return tr('common.process'); } },
  { value: 'tasks', get label() { return tr('common.task'); } },
  { value: 'slaDefinitions', label: 'SLA' },
  { value: 'queryModel', get label() { return tr('modelTypes.queryModel'); } },
];
const PARAM_TYPES = ['string', 'long', 'integer', 'double', 'boolean', 'date']
  .map((value) => ({ value, label: value }));

export function InputParametersEditor({ value, onChange }: {
  value: InputParameter[];
  onChange: (next: InputParameter[]) => void;
}) {
  return (
    <div>
      <div className="row" style={{ gap: 8, marginTop: 12 }}>
        <strong>{tr('modelTypes.inputParameters')}</strong>
        <IconBtn label={tr('modelTypes.addParameter')} onClick={() => onChange([
          ...value,
          { name: `param${value.length + 1}`, type: 'string' },
        ])}>
          <PlusOutlined />
        </IconBtn>
      </div>
      {value.map((param, index) => (
        <div className="row query-param-row" key={index}>
          <Input aria-label={`Parameter ${index + 1}`} value={param.name}
            onChange={(e) => onChange(value.map((p, i) => i === index
              ? { ...p, name: e.target.value } : p))} />
          <Input aria-label={tr('modelTypes.label', [param.name])} placeholder={tr('common.label')}
            value={param.label ?? ''}
            onChange={(e) => onChange(value.map((p, i) => i === index
              ? { ...p, label: e.target.value } : p))} />
          <Select aria-label={tr('modelTypes.type', [param.name])} value={param.type}
            options={PARAM_TYPES.map((o) => ({ ...o }))} style={{ width: 120 }}
            onChange={(type) => onChange(value.map((p, i) => i === index
              ? { ...p, type } : p))} />
          <Checkbox aria-label={tr('modelTypes.required', [param.name])}
            checked={Boolean(param.required)}
            onChange={(e) => onChange(value.map((p, i) => i === index
              ? { ...p, required: e.target.checked } : p))}>
            {tr('common.required')}
          </Checkbox>
          <IconBtn label={tr('common.delete0034', [param.name])} danger
            onClick={() => onChange(value.filter((_, i) => i !== index))}>
            <DeleteOutlined />
          </IconBtn>
        </div>
      ))}
    </div>
  );
}

export function DashboardComponentModelEditor({ identity, modelKey,
  modelName, saveTabId, onDirtyChange }: {
  identity: Identity; modelKey: string; modelName: string;
  saveTabId?: string; onDirtyChange?: (dirty: boolean) => void;
}) {
  const state = useModelEditor<DashboardComponentContent>(
    identity, 'dashboardComponent', modelKey, modelName,
    saveTabId, onDirtyChange);
  const c = state.content;
  const config = c.configuration ?? {};
  const [preview, setPreview] = useState<Record<string, unknown> | null>(null);
  const [running, setRunning] = useState(false);
  const source = c.queryModel?.key ? 'queryModel'
    : config.source ?? 'cases';

  const patchConfig = (patch: Record<string, unknown>) =>
    state.patch({ configuration: { ...config, ...patch } });

  const run = async () => {
    setRunning(true);
    try {
      await state.save();
      setPreview(await modelTypesApi.componentQuery(
        identity, modelKey, { parameters: {} }));
    } catch (e) {
      toastError(describeError(e));
    } finally {
      setRunning(false);
    }
  };

  const points = (preview?.points ?? []) as
    { label: string; value: number }[];
  const items = (preview?.items ?? []) as Record<string, unknown>[];

  return (
    <EditorShell icon={<BarChartOutlined aria-hidden />}
      modelKey={modelKey} state={state}
      extra={(
        <Button icon={<PlayCircleOutlined aria-hidden />} loading={running}
          onClick={() => void run()}>
          {tr('common.preview')}
        </Button>
      )}>
      <div className="doc-model-fields">
        <Field label={tr('common.name60f6')}>
          <Input aria-label={tr('common.name60f6')} value={c.name}
            onChange={(e) => state.patch({ name: e.target.value })} />
        </Field>
        <Field label={tr('common.kind')}>
          <Select aria-label={tr('common.kind')} value={c.type} options={TYPES.map((o) => ({ ...o }))}
            style={{ width: '100%' }}
            onChange={(type) => state.patch({ type })} />
        </Field>
        <Field label={tr('common.category')}>
          <Select aria-label={tr('common.category')} value={c.category ?? ''}
            options={CATEGORIES.map((o) => ({ ...o }))} style={{ width: '100%' }}
            onChange={(category) => state.patch({
              category: (category || null) as
                DashboardComponentContent['category'],
            })} />
        </Field>
        <Field label={tr('common.source')}>
          <Select aria-label={tr('common.source')} value={source} options={SOURCES.map((o) => ({ ...o }))}
            style={{ width: '100%' }}
            onChange={(next) => {
              if (next === 'queryModel') {
                state.patch({
                  queryModel: { key: c.queryModel?.key ?? '' },
                  configuration: { ...config, source: undefined },
                });
              } else {
                state.patch({
                  queryModel: null,
                  configuration: { ...config, source: next },
                });
              }
            }} />
        </Field>
        {source === 'queryModel' ? (
          <Field label={tr('modelTypes.queryModel')}>
            <Input aria-label={tr('modelTypes.queryModel')} value={c.queryModel?.key ?? ''}
              placeholder="loanCaseQuery"
              onChange={(e) => state.patch({
                queryModel: { key: e.target.value },
              })} />
          </Field>
        ) : (
          <>
            <Field label={tr('common.groupBy')}>
              <Input aria-label={tr('common.groupBy')} value={config.labelField ?? ''}
                placeholder="status"
                onChange={(e) => patchConfig({
                  labelField: e.target.value || undefined,
                })} />
            </Field>
            <Field label={tr('common.aggregate')}>
              <Select aria-label={tr('common.aggregate')}
                value={config.aggregate ?? 'count'}
                options={['count', 'sum', 'avg']
                  .map((value) => ({ value, label: value }))}
                style={{ width: '100%' }}
                onChange={(aggregate) => {
                  patchConfig({ aggregate });
                  state.patch({
                    queryResultMapping: {
                      aggregationDefinitions: [{ name: aggregate }],
                    },
                  });
                }} />
            </Field>
          </>
        )}
      </div>

      <InputParametersEditor value={c.inputParameters ?? []}
        onChange={(inputParameters) => state.patch({ inputParameters })} />

      {preview !== null && (
        <div style={{ marginTop: 12 }} aria-label={tr('common.preview')}>
          {preview.value !== undefined && points.length === 0 && (
            <div style={{ fontSize: 32, fontWeight: 700 }}>
              {String(preview.value)}
            </div>
          )}
          {points.map((point) => (
            <div key={point.label} className="row"
              style={{ gap: 8, flexWrap: 'nowrap' }}>
              <span style={{ width: 140 }}>{point.label}</span>
              <span>{point.value}</span>
            </div>
          ))}
          {items.length > 0 && (
            <div className="muted">{items.length} {tr('common.rows')}</div>
          )}
        </div>
      )}
    </EditorShell>
  );
}
