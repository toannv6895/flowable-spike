import { t as tr } from '../../i18n';
import { useState } from 'react';
import { Button, Checkbox, Input, Select, Table } from 'antd';
import { DeleteOutlined, PlayCircleOutlined, PlusOutlined, SearchOutlined } from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { IconBtn, toastError } from '../ui';
import { EditorShell, Field, useModelEditor } from './shared';
import { modelTypesApi } from './api';
import {
  QueryContent, QueryParameter, sortParamsToText, textToSortParams,
} from './logic';

const PARAM_TYPES = ['string', 'long', 'integer', 'double', 'boolean', 'date']
  .map((value) => ({ value, label: value }));
const SOURCES = [
  { value: 'case-instances', get label() { return tr('modelTypes.caseInstances'); } },
  { value: 'work-instances', get label() { return tr('modelTypes.workInstances'); } },
];

export function QueryModelEditor({ identity, modelKey, modelName,
  saveTabId, onDirtyChange }: {
  identity: Identity; modelKey: string; modelName: string;
  saveTabId?: string; onDirtyChange?: (dirty: boolean) => void;
}) {
  const state = useModelEditor<QueryContent>(
    identity, 'query', modelKey, modelName, saveTabId, onDirtyChange);
  const c = state.content;
  const [rows, setRows] = useState<Record<string, unknown>[] | null>(null);
  const [running, setRunning] = useState(false);
  const params = Object.entries(c.parameters ?? {})
    .sort((a, b) => a[1].index - b[1].index);

  const setParams = (entries: [string, QueryParameter][]) => {
    const next: Record<string, QueryParameter> = {};
    entries.forEach(([name, param], index) => {
      if (name.trim()) next[name.trim()] = { ...param, index };
    });
    state.patch({ parameters: next });
  };

  const run = async () => {
    setRunning(true);
    try {
      await state.save();
      const result = await modelTypesApi.runQuery(
        identity, modelKey, c.sourceIndex,
        { parameters: {}, page: 1, perPage: 10 });
      setRows(result.data);
    } catch (e) {
      toastError(describeError(e));
    } finally {
      setRunning(false);
    }
  };

  const columns = rows && rows.length > 0
    ? Object.keys(rows[0]).slice(0, 6).map((name) => ({
      title: name, dataIndex: name, key: name,
      render: (value: unknown) => value == null ? ''
        : typeof value === 'object' ? JSON.stringify(value) : String(value),
    }))
    : [];

  return (
    <EditorShell icon={<SearchOutlined aria-hidden />}
      modelKey={modelKey} state={state}
      extra={(
        <Button icon={<PlayCircleOutlined aria-hidden />} loading={running}
          onClick={() => void run()}>
          {tr('modelTypes.testRun')}
        </Button>
      )}>
      <div className="doc-model-fields">
        <Field label={tr('common.name60f6')}>
          <Input aria-label={tr('common.name60f6')} value={c.name}
            onChange={(e) => state.patch({ name: e.target.value })} />
        </Field>
        <Field label={tr('modelTypes.sourceIndex')}>
          <Select aria-label={tr('modelTypes.sourceIndex')} value={c.sourceIndex}
            options={SOURCES.map((o) => ({ ...o }))} style={{ width: '100%' }}
            onChange={(sourceIndex) => state.patch({ sourceIndex })} />
        </Field>
        <Field label={tr('modelTypes.sortFieldAscDesc')}>
          <Input aria-label={tr('modelTypes.sortParameters')}
            value={sortParamsToText(c.sortParameters)}
            onChange={(e) => state.patch({
              sortParameters: textToSortParams(e.target.value),
            })} />
        </Field>
      </div>

      <div className="row" style={{ gap: 8, marginTop: 12 }}>
        <strong>{tr('common.parameters')}</strong>
        <IconBtn label={tr('modelTypes.addParameter')} onClick={() => setParams([
          ...params,
          [`param${params.length + 1}`, { type: 'string', index: params.length }],
        ])}>
          <PlusOutlined />
        </IconBtn>
      </div>
      <div className="query-params">
        {params.map(([name, param], rowIndex) => (
          <div className="row query-param-row" key={`${name}-${rowIndex}`}>
            <Input aria-label={`Parameter ${rowIndex + 1}`} value={name}
              onChange={(e) => {
                const next = [...params];
                next[rowIndex] = [e.target.value, param];
                setParams(next);
              }} />
            <Select aria-label={tr('modelTypes.type', [name])} value={param.type}
              options={PARAM_TYPES.map((o) => ({ ...o }))} style={{ width: 120 }}
              onChange={(type) => {
                const next = [...params];
                next[rowIndex] = [name, { ...param, type }];
                setParams(next);
              }} />
            <Checkbox aria-label={tr('modelTypes.required', [name])}
              checked={Boolean(param.mandatory)}
              onChange={(e) => {
                const next = [...params];
                next[rowIndex] = [name, { ...param, mandatory: e.target.checked }];
                setParams(next);
              }}>
              {tr('common.required')}
            </Checkbox>
            <IconBtn label={tr('common.delete0034', [name])} danger
              onClick={() => setParams(
                params.filter((_, i) => i !== rowIndex))}>
              <DeleteOutlined />
            </IconBtn>
          </div>
        ))}
      </div>

      <Field label={tr('modelTypes.templateFilter')}>
        <Input.TextArea aria-label={tr('modelTypes.templateFilter')} rows={12}
          className="code-input" value={c.templateFilter}
          onChange={(e) => state.patch({ templateFilter: e.target.value })} />
      </Field>

      {rows !== null && (
        <Table size="small" style={{ marginTop: 12 }} pagination={false}
          scroll={{ x: 'max-content' }} columns={columns}
          dataSource={rows.map((row, i) => ({ ...row, __i: i }))}
          rowKey="__i"
          locale={{ emptyText: tr('common.noData') }} />
      )}
    </EditorShell>
  );
}
