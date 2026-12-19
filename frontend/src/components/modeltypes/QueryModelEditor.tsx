import { t as tr } from '../../i18n';
import { useMemo, useState } from 'react';
import {
  Button, Checkbox, Input, InputNumber, Segmented, Select, Switch,
  Table, Tabs,
} from 'antd';
import {
  DeleteOutlined, PlayCircleOutlined, PlusOutlined, SearchOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { IconBtn, toastError } from '../ui';
import { EditorShell, Field, useModelEditor } from './shared';
import { modelTypesApi } from './api';
import { QueryContent, QueryParameter } from './logic';
import {
  CONDITION_OPERATORS, QUERY_FIELDS, QueryAggregation,
  QueryBuilderState, QueryCondition, builderToTemplateFilter,
  defaultBuilder, templateFilterToBuilder,
} from './queryBuilder';

// Query editor depth [bundle: filter/aggregation builder, parameters,
// preview]: conditions + group/aggregation builder instead of raw
// JSON; JSON stays as a tab for custom templates. Builder state
// round-trips in content.builder, templateFilter regenerates.

const PARAM_TYPES = ['string', 'long', 'integer', 'double', 'boolean', 'date']
  .map((value) => ({ value, label: value }));
const SOURCES = [
  { value: 'case-instances', get label() { return tr('modelTypes.caseInstances'); } },
  { value: 'work-instances', get label() { return tr('modelTypes.workInstances'); } },
];
const AGG_TYPES = ['terms', 'count', 'sum', 'avg', 'min', 'max',
  'dateHistogram'].map((value) => ({ value, label: value }));

type Bucket = { key: string; docCount: number; value?: number };

export function QueryModelEditor({ identity, modelKey, modelName,
  saveTabId, onDirtyChange }: {
  identity: Identity; modelKey: string; modelName: string;
  saveTabId?: string; onDirtyChange?: (dirty: boolean) => void;
}) {
  const state = useModelEditor<QueryContent>(
    identity, 'query', modelKey, modelName, saveTabId, onDirtyChange);
  const c = state.content;
  const [rows, setRows] = useState<Record<string, unknown>[] | null>(null);
  const [buckets, setBuckets] = useState<Record<string, Bucket[]>>({});
  const [running, setRunning] = useState(false);
  const [paramValues, setParamValues] = useState<Record<string, string>>({});
  const params = Object.entries(c.parameters ?? {})
    .sort((a, b) => a[1].index - b[1].index);
  const paramNames = params.map(([name]) => name);

  const builder: QueryBuilderState | null = useMemo(
    () => c.builder ?? templateFilterToBuilder(c.templateFilter),
    [c.builder, c.templateFilter]);
  const aggregations = c.aggregations ?? [];
  const sorts = Object.entries(c.sortParameters ?? {}).map(
    ([field, order]) => ({
      field,
      order: typeof order === 'string' ? order
        : (order as { order?: string })?.order ?? 'asc',
    }));

  const applyBuilder = (next: QueryBuilderState) => {
    state.patch({
      builder: next,
      templateFilter: builderToTemplateFilter(next),
    });
  };
  const patchCondition = (index: number, patch: Partial<QueryCondition>) => {
    if (!builder) return;
    applyBuilder({
      ...builder,
      conditions: builder.conditions.map((condition, i) =>
        (i === index ? { ...condition, ...patch } : condition)),
    });
  };
  const setParams = (entries: [string, QueryParameter][]) => {
    const next: Record<string, QueryParameter> = {};
    entries.forEach(([name, param], index) => {
      if (name.trim()) next[name.trim()] = { ...param, index };
    });
    state.patch({ parameters: next });
  };
  const patchAggregation = (index: number,
    patch: Partial<QueryAggregation>) => {
    state.patch({
      aggregations: aggregations.map((agg, i) =>
        (i === index ? { ...agg, ...patch } : agg)),
    });
  };
  const setSorts = (next: { field: string; order: string }[]) => {
    const sortParameters: Record<string, { order: string }> = {};
    next.forEach(({ field, order }) => {
      if (field.trim()) sortParameters[field.trim()] = { order };
    });
    state.patch({ sortParameters });
  };

  const run = async () => {
    setRunning(true);
    try {
      await state.save();
      const parameters: Record<string, unknown> = {};
      Object.entries(paramValues).forEach(([name, value]) => {
        if (value.trim()) parameters[name] = value.trim();
      });
      const result = await modelTypesApi.runQuery(
        identity, modelKey, c.sourceIndex,
        { parameters, page: 1, perPage: 10, sorts });
      setRows(result.data);
      setBuckets(result.aggregations ?? {});
    } catch (e) {
      toastError(describeError(e));
    } finally {
      setRunning(false);
    }
  };

  const columns = rows && rows.length > 0
    ? Object.keys(rows[0]).filter((name) => name !== 'variables')
      .slice(0, 6).map((name) => ({
        title: name, dataIndex: name, key: name,
        render: (value: unknown) => value == null ? ''
          : typeof value === 'object' ? JSON.stringify(value) : String(value),
      }))
    : [];
  const fieldOptions = [...new Set([
    ...QUERY_FIELDS,
    ...(builder?.conditions.map((condition) => condition.field) ?? []),
    ...aggregations.map((agg) => agg.field ?? ''),
  ].filter(Boolean))].map((value) => ({ value, label: value }));

  const builderTab = (
    <div>
      {!builder && (
        <div className="row" style={{ gap: 8 }}>
          <span className="badge">{tr('editorDepth.customTemplate')}</span>
          <Button size="small" onClick={() => applyBuilder(defaultBuilder())}>
            {tr('editorDepth.builder')}
          </Button>
        </div>
      )}
      {builder && (
        <>
          <div className="row" style={{ gap: 8 }}>
            <Segmented aria-label={tr('editorDepth.builder')}
              value={builder.match}
              options={[
                { value: 'all', label: tr('editorDepth.matchAll') },
                { value: 'any', label: tr('editorDepth.matchAny') },
              ]}
              onChange={(match) => applyBuilder({
                ...builder, match: match as 'all' | 'any',
              })} />
            <IconBtn label={tr('editorDepth.addCondition')}
              onClick={() => applyBuilder({
                ...builder,
                conditions: [...builder.conditions, {
                  field: 'businessStatus', operator: 'eq', value: '',
                }],
              })}>
              <PlusOutlined />
            </IconBtn>
          </div>
          {builder.conditions.map((condition, index) => (
            <div className="row query-condition-row" key={index}>
              <Select aria-label={`${tr('editorDepth.field')} ${index + 1}`}
                showSearch mode="tags" maxCount={1}
                value={condition.field ? [condition.field] : []}
                options={fieldOptions} style={{ minWidth: 180 }}
                onChange={(values) => patchCondition(index, {
                  field: values[values.length - 1] ?? '',
                })} />
              <Select aria-label={`${tr('editorDepth.operator')} ${index + 1}`}
                value={condition.operator} style={{ width: 130 }}
                options={CONDITION_OPERATORS.map((value) => ({
                  value, label: tr(`editorDepth.${value}` as never),
                }))}
                onChange={(operator) => patchCondition(index, { operator })} />
              {!['exists', 'notExists'].includes(condition.operator) && (
                condition.parameter !== undefined ? (
                  <Select aria-label={`${tr('editorDepth.parameter')} ${index + 1}`}
                    showSearch allowClear value={condition.parameter || undefined}
                    placeholder={tr('editorDepth.parameter')}
                    options={paramNames.map((value) => ({ value, label: value }))}
                    style={{ minWidth: 140 }}
                    onChange={(parameter) => patchCondition(index, {
                      parameter: parameter ?? '',
                    })} />
                ) : (
                  <Input aria-label={`${tr('editorDepth.value')} ${index + 1}`}
                    value={condition.value ?? ''} style={{ width: 160 }}
                    onChange={(e) => patchCondition(index, {
                      value: e.target.value,
                    })} />
                )
              )}
              <Checkbox
                aria-label={`${tr('editorDepth.parameter')} ${index + 1}`}
                checked={condition.parameter !== undefined}
                onChange={(e) => patchCondition(index, e.target.checked
                  ? { parameter: paramNames[0] ?? '' }
                  : { parameter: undefined })}>
                {tr('editorDepth.parameter')}
              </Checkbox>
              <span className="row" style={{ gap: 4, flexWrap: 'nowrap' }}>
                <Switch size="small"
                  aria-label={`${tr('editorDepth.negate')} ${index + 1}`}
                  checked={Boolean(condition.negate)}
                  onChange={(negate) => patchCondition(index, { negate })} />
                <span>{tr('editorDepth.negate')}</span>
              </span>
              <IconBtn label={tr('common.delete0034', [condition.field])} danger
                onClick={() => applyBuilder({
                  ...builder,
                  conditions: builder.conditions
                    .filter((_, i) => i !== index),
                })}>
                <DeleteOutlined />
              </IconBtn>
            </div>
          ))}
        </>
      )}
      <div className="row" style={{ gap: 8, marginTop: 12 }}>
        <strong>{tr('editorDepth.sort')}</strong>
        <IconBtn label={tr('editorDepth.addSort')}
          onClick={() => setSorts([...sorts,
            { field: 'startTime', order: 'desc' }])}>
          <PlusOutlined />
        </IconBtn>
      </div>
      {sorts.map((sort, index) => (
        <div className="row query-condition-row" key={index}>
          <Select aria-label={`${tr('editorDepth.sort')} ${index + 1}`}
            showSearch mode="tags" maxCount={1} value={[sort.field]}
            options={fieldOptions} style={{ minWidth: 180 }}
            onChange={(values) => {
              const next = [...sorts];
              next[index] = {
                ...sort, field: values[values.length - 1] ?? '',
              };
              setSorts(next);
            }} />
          <Segmented aria-label={tr('editorDepth.sort')} value={sort.order}
            options={[
              { value: 'asc', label: tr('editorDepth.asc') },
              { value: 'desc', label: tr('editorDepth.desc') },
            ]}
            onChange={(order) => {
              const next = [...sorts];
              next[index] = { ...sort, order: String(order) };
              setSorts(next);
            }} />
          <IconBtn label={tr('common.delete0034', [sort.field])} danger
            onClick={() => setSorts(sorts.filter((_, i) => i !== index))}>
            <DeleteOutlined />
          </IconBtn>
        </div>
      ))}
    </div>
  );

  const aggregationsTab = (
    <div>
      <div className="row" style={{ gap: 8 }}>
        <strong>{tr('editorDepth.aggregations')}</strong>
        <IconBtn label={tr('editorDepth.addAggregation')}
          onClick={() => state.patch({
            aggregations: [...aggregations, {
              name: `agg${aggregations.length + 1}`, type: 'terms',
              field: 'businessStatus', size: 10,
            }],
          })}>
          <PlusOutlined />
        </IconBtn>
      </div>
      {aggregations.map((agg, index) => (
        <div className="row query-condition-row" key={index}>
          <Input aria-label={`${tr('editorDepth.aggName')} ${index + 1}`}
            value={agg.name} style={{ width: 150 }}
            onChange={(e) => patchAggregation(index,
              { name: e.target.value })} />
          <Select aria-label={`${tr('editorDepth.aggType')} ${index + 1}`}
            value={agg.type} options={AGG_TYPES} style={{ width: 140 }}
            onChange={(type) => patchAggregation(index, { type })} />
          {agg.type !== 'count' && (
            <Select aria-label={`${tr('editorDepth.field')} ${index + 1}`}
              showSearch mode="tags" maxCount={1}
              value={agg.field ? [agg.field] : []}
              options={fieldOptions} style={{ minWidth: 180 }}
              onChange={(values) => patchAggregation(index, {
                field: values[values.length - 1] ?? '',
              })} />
          )}
          {agg.type === 'terms' && (
            <InputNumber aria-label={tr('editorDepth.size')}
              value={agg.size ?? 10} min={1} max={100}
              onChange={(size) => patchAggregation(index,
                { size: size ?? 10 })} />
          )}
          {agg.type === 'dateHistogram' && (
            <Segmented aria-label={tr('editorDepth.interval')}
              value={agg.interval ?? 'month'}
              options={[
                { value: 'day', label: tr('editorDepth.day') },
                { value: 'week', label: tr('editorDepth.week') },
                { value: 'month', label: tr('editorDepth.month') },
              ]}
              onChange={(interval) => patchAggregation(index, {
                interval: interval as QueryAggregation['interval'],
              })} />
          )}
          <IconBtn label={tr('common.delete0034', [agg.name])} danger
            onClick={() => state.patch({
              aggregations: aggregations.filter((_, i) => i !== index),
            })}>
            <DeleteOutlined />
          </IconBtn>
        </div>
      ))}
    </div>
  );

  const parametersTab = (
    <div>
      <div className="row" style={{ gap: 8 }}>
        <strong>{tr('common.parameters')}</strong>
        <IconBtn label={tr('modelTypes.addParameter')} onClick={() => setParams([
          ...params,
          [`param${params.length + 1}`, { type: 'string', index: params.length }],
        ])}>
          <PlusOutlined />
        </IconBtn>
      </div>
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
          <Input aria-label={`${tr('editorDepth.mockValue')} ${name}`}
            placeholder={tr('editorDepth.mockValue')}
            value={paramValues[name] ?? ''} style={{ width: 150 }}
            onChange={(e) => setParamValues((prev) => ({
              ...prev, [name]: e.target.value,
            }))} />
          <IconBtn label={tr('common.delete0034', [name])} danger
            onClick={() => setParams(params.filter((_, i) => i !== rowIndex))}>
            <DeleteOutlined />
          </IconBtn>
        </div>
      ))}
    </div>
  );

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
      </div>
      <Tabs items={[
        { key: 'builder', label: tr('editorDepth.builder'), children: builderTab },
        {
          key: 'aggregations', label: tr('editorDepth.aggregations'),
          children: aggregationsTab,
        },
        {
          key: 'parameters', label: tr('editorDepth.parameters'),
          children: parametersTab,
        },
        {
          key: 'json', label: tr('editorDepth.templateJson'),
          children: (
            <Field label={tr('modelTypes.templateFilter')}>
              <Input.TextArea aria-label={tr('modelTypes.templateFilter')}
                rows={12} className="code-input" value={c.templateFilter}
                onChange={(e) => state.patch({
                  templateFilter: e.target.value, builder: undefined,
                })} />
            </Field>
          ),
        },
      ]} />
      {rows !== null && (
        <div aria-label={tr('editorDepth.results')}>
          <Table size="small" style={{ marginTop: 12 }} pagination={{ pageSize: 20, showSizeChanger: false, hideOnSinglePage: true }}
            scroll={{ x: 'max-content' }} columns={columns}
            dataSource={rows.map((row, i) => ({ ...row, __i: i }))}
            rowKey="__i" locale={{ emptyText: tr('common.noData') }} />
          {Object.entries(buckets).map(([name, list]) => (
            <div key={name} className="query-agg-result">
              <strong>{name}</strong>
              {list.map((bucket) => {
                const max = Math.max(1,
                  ...list.map((b) => b.docCount));
                return (
                  <div className="row" key={bucket.key}
                    style={{ gap: 8, flexWrap: 'nowrap' }}>
                    <span style={{ minWidth: 140 }}>{bucket.key}</span>
                    <span className="agg-bar"
                      style={{ width: `${(bucket.docCount / max) * 160}px` }} />
                    <span>{bucket.docCount}
                      {bucket.value !== undefined
                        ? ` · ${bucket.value}` : ''}</span>
                  </div>
                );
              })}
            </div>
          ))}
        </div>
      )}
    </EditorShell>
  );
}
