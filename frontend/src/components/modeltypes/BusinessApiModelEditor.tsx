import { t as tr } from '../../i18n';
import { useState } from 'react';
import { Button, Checkbox, Input, InputNumber, Select } from 'antd';
import {
  DeleteOutlined, PlayCircleOutlined, PlusOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { IconBtn, toastError } from '../ui';
import { EditorShell, Field, useModelEditor } from './shared';
import { modelTypesApi } from './api';
import {
  BUSINESS_API_OPERATIONS, BusinessApiContent, BusinessApiEndpoint,
} from './logic';

// Business API editor [observed type + validator]: endpoints with
// operation + input/output parameters, invoke test-run per endpoint.

const TARGET_TYPES: Record<string, string[]> = {
  startInstance: ['cmmn', 'bpmn'],
  getInstance: ['cmmn', 'bpmn'],
  search: ['cmmn', 'bpmn'],
  executeAction: ['action'],
};

export function BusinessApiModelEditor({ identity, modelKey, modelName,
  saveTabId, onDirtyChange }: {
  identity: Identity; modelKey: string; modelName: string;
  saveTabId?: string; onDirtyChange?: (dirty: boolean) => void;
}) {
  const state = useModelEditor<BusinessApiContent>(
    identity, 'businessApi', modelKey, modelName,
    saveTabId, onDirtyChange);
  const c = state.content;
  const endpoints = c.endpoints ?? [];
  const [body, setBody] = useState('{"customerName":"An"}');
  const [result, setResult] = useState<
    Record<string, unknown> | null>(null);
  const [running, setRunning] = useState(false);

  const patchEndpoint = (index: number,
    partial: Partial<BusinessApiEndpoint>) =>
    state.patch({
      endpoints: endpoints.map((endpoint, i) => i === index
        ? { ...endpoint, ...partial } : endpoint),
    });

  const invoke = async (endpointKey: string) => {
    setRunning(true);
    try {
      await state.save();
      const parsed = JSON.parse(body || '{}') as
        Record<string, unknown>;
      setResult(await modelTypesApi.businessApiInvoke(
        identity, modelKey, endpointKey, parsed));
    } catch (e) {
      toastError(describeError(e));
    } finally {
      setRunning(false);
    }
  };

  return (
    <EditorShell modelKey={modelKey} state={state}>
      <div className="doc-model-fields">
        <Field label={tr('common.name60f6')}>
          <Input aria-label={tr('common.name60f6')} value={c.name}
            onChange={(e) => state.patch({ name: e.target.value })} />
        </Field>
        <Field label={tr('modelTypes.variablesJSON')}>
          <Input aria-label={tr('modelTypes.variablesJSON')}
            value={body} onChange={(e) => setBody(e.target.value)} />
        </Field>
      </div>
      <div className="row" style={{ gap: 8, marginTop: 12 }}>
        <strong>{tr('modelTypes.endpoints')}</strong>
        <IconBtn label={tr('common.add7904',
          [tr('modelTypes.endpoints')])}
          onClick={() => state.patch({
            endpoints: [...endpoints, {
              key: `endpoint${endpoints.length + 1}`,
              path: '/new', method: 'POST', responseStatus: 200,
              inputParameters: [], outputParameters: [],
              operation: {
                type: 'startInstance', targetScopeKey: 'loanCase',
                targetScopeType: 'cmmn',
              },
            }],
          })}>
          <PlusOutlined />
        </IconBtn>
      </div>
      {endpoints.map((endpoint, index) => (
        <section key={index} className="card" style={{ marginTop: 8 }}
          aria-label={`${tr('modelTypes.endpoints')} ${index + 1}`}>
          <div className="row" style={{ justifyContent: 'space-between' }}>
            <strong>{endpoint.method} {endpoint.path}</strong>
            <span className="row" style={{ gap: 2 }}>
              <Button size="small"
                icon={<PlayCircleOutlined aria-hidden />}
                loading={running}
                onClick={() => void invoke(endpoint.key)}>
                {tr('modelTypes.invoke')}
              </Button>
              <IconBtn danger
                label={tr('modelTypes.delete',
                  [tr('modelTypes.endpoints'), index + 1])}
                onClick={() => state.patch({
                  endpoints: endpoints.filter((_, i) => i !== index),
                })}>
                <DeleteOutlined />
              </IconBtn>
            </span>
          </div>
          <div className="doc-model-fields">
            <Field label={tr('common.key')}>
              <Input aria-label={`${tr('common.key')} ${index + 1}`}
                value={endpoint.key}
                onChange={(e) => patchEndpoint(index, {
                  key: e.target.value })} />
            </Field>
            <Field label={tr('modelTypes.method')}>
              <Select aria-label={`${tr('modelTypes.method')} ${index + 1}`}
                value={endpoint.method} style={{ width: '100%' }}
                options={['GET', 'POST', 'PUT', 'PATCH', 'DELETE']
                  .map((value) => ({ value, label: value }))}
                onChange={(method) =>
                  patchEndpoint(index, { method })} />
            </Field>
            <Field label={tr('modelTypes.path')}>
              <Input aria-label={`${tr('modelTypes.path')} ${index + 1}`}
                value={endpoint.path}
                onChange={(e) => patchEndpoint(index, {
                  path: e.target.value })} />
            </Field>
            <Field label={tr('modelTypes.responseStatus')}>
              <InputNumber
                aria-label={`${tr('modelTypes.responseStatus')} ${index + 1}`}
                value={endpoint.responseStatus} min={100} max={599}
                style={{ width: '100%' }}
                onChange={(value) => patchEndpoint(index, {
                  responseStatus: value ?? 200 })} />
            </Field>
            <Field label={tr('modelTypes.operation')}>
              <Select
                aria-label={`${tr('modelTypes.operation')} ${index + 1}`}
                value={endpoint.operation.type}
                style={{ width: '100%' }}
                options={BUSINESS_API_OPERATIONS.map((value) => ({
                  value, label: value }))}
                onChange={(type) => patchEndpoint(index, {
                  operation: {
                    ...endpoint.operation, type,
                    targetScopeType:
                      TARGET_TYPES[type][0],
                  },
                })} />
            </Field>
            <Field label={tr('modelTypes.targetType')}>
              <Select
                aria-label={`${tr('modelTypes.targetType')} ${index + 1}`}
                value={endpoint.operation.targetScopeType}
                style={{ width: '100%' }}
                options={(TARGET_TYPES[endpoint.operation.type]
                  ?? ['cmmn']).map((value) => ({ value, label: value }))}
                onChange={(targetScopeType) => patchEndpoint(index, {
                  operation: {
                    ...endpoint.operation, targetScopeType },
                })} />
            </Field>
            <Field label={tr('modelTypes.targetKey')}>
              <Input
                aria-label={`${tr('modelTypes.targetKey')} ${index + 1}`}
                value={endpoint.operation.targetScopeKey}
                onChange={(e) => patchEndpoint(index, {
                  operation: {
                    ...endpoint.operation,
                    targetScopeKey: e.target.value },
                })} />
            </Field>
          </div>
          <ParameterList
            title={tr('modelTypes.inputParameters')}
            parameters={endpoint.inputParameters ?? []}
            onChange={(inputParameters) =>
              patchEndpoint(index, { inputParameters })} />
          <OutputList
            title={tr('modelTypes.outputParameters')}
            parameters={endpoint.outputParameters ?? []}
            onChange={(outputParameters) =>
              patchEndpoint(index, { outputParameters })} />
        </section>
      ))}
      {result && (
        <div style={{ marginTop: 12 }} aria-label={tr('common.result')}>
          <span className="badge">
            {String(result.operation ?? '')} · {String(
              result.customerName ?? result.total
              ?? result.definitionKey ?? '')}
          </span>
        </div>
      )}
    </EditorShell>
  );
}

type InputParameter = NonNullable<
  BusinessApiEndpoint['inputParameters']>[number];

function ParameterList({ title, parameters, onChange }: {
  title: string;
  parameters: InputParameter[];
  onChange: (next: InputParameter[]) => void;
}) {
  const patch = (index: number, partial: Partial<InputParameter>) =>
    onChange(parameters.map((parameter, i) => i === index
      ? { ...parameter, ...partial } : parameter));
  return (
    <div style={{ marginTop: 8 }}>
      <div className="row" style={{ gap: 8 }}>
        <strong>{title}</strong>
        <IconBtn label={tr('common.add7904', [title])}
          onClick={() => onChange([...parameters, {
            name: `param${parameters.length + 1}`,
            displayName: `Param ${parameters.length + 1}`,
            type: 'string', source: 'body', required: false,
            target: { type: 'variable', value: 'param' },
          }])}>
          <PlusOutlined />
        </IconBtn>
      </div>
      {parameters.map((parameter, index) => (
        <div key={index} className="doc-model-fields"
          style={{ marginTop: 6 }}>
          <Field label={tr('common.name60f6')}>
            <Input aria-label={`${title} ${index + 1}`}
              value={parameter.name}
              onChange={(e) => patch(index, {
                name: e.target.value,
                displayName: parameter.displayName
                  || e.target.value })} />
          </Field>
          <Field label={tr('modelTypes.type', [''])}>
            <Select aria-label={`${title} type ${index + 1}`}
              value={parameter.type} style={{ width: '100%' }}
              options={['string', 'long', 'integer', 'double',
                'boolean', 'date', 'json'].map((value) => ({
                value, label: value }))}
              onChange={(type) => patch(index, { type })} />
          </Field>
          <Field label={tr('modelTypes.source')}>
            <Select aria-label={`${title} source ${index + 1}`}
              value={parameter.source ?? 'body'}
              style={{ width: '100%' }}
              options={['body', 'query', 'path', 'header']
                .map((value) => ({ value, label: value }))}
              onChange={(source) => patch(index, { source })} />
          </Field>
          <Field label={tr('modelTypes.target')}>
            <Input aria-label={`${title} target ${index + 1}`}
              value={`${parameter.target?.type ?? 'variable'}:${
                parameter.target?.value ?? ''}`}
              onChange={(e) => {
                const [type, ...rest] = e.target.value.split(':');
                patch(index, {
                  target: { type: type.trim(),
                    value: rest.join(':').trim() },
                });
              }} />
          </Field>
          <Checkbox checked={Boolean(parameter.required)}
            onChange={(e) => patch(index, {
              required: e.target.checked })}>
            {tr('modelTypes.required', [''])}
          </Checkbox>
          <IconBtn danger label={tr('modelTypes.delete', [title, index + 1])}
            onClick={() => onChange(
              parameters.filter((_, i) => i !== index))}>
            <DeleteOutlined />
          </IconBtn>
        </div>
      ))}
    </div>
  );
}

type OutputParameter = NonNullable<
  BusinessApiEndpoint['outputParameters']>[number];

function OutputList({ title, parameters, onChange }: {
  title: string;
  parameters: OutputParameter[];
  onChange: (next: OutputParameter[]) => void;
}) {
  const patch = (index: number, partial: Partial<OutputParameter>) =>
    onChange(parameters.map((parameter, i) => i === index
      ? { ...parameter, ...partial } : parameter));
  return (
    <div style={{ marginTop: 8 }}>
      <div className="row" style={{ gap: 8 }}>
        <strong>{title}</strong>
        <IconBtn label={tr('common.add7904', [title])}
          onClick={() => onChange([...parameters, {
            name: `out${parameters.length + 1}`,
            displayName: `Out ${parameters.length + 1}`,
            type: 'string',
            source: { type: 'variable', value: 'out' },
          }])}>
          <PlusOutlined />
        </IconBtn>
      </div>
      {parameters.map((parameter, index) => (
        <div key={index} className="doc-model-fields"
          style={{ marginTop: 6 }}>
          <Field label={tr('common.name60f6')}>
            <Input aria-label={`${title} ${index + 1}`}
              value={parameter.name}
              onChange={(e) => patch(index, {
                name: e.target.value,
                displayName: parameter.displayName
                  || e.target.value })} />
          </Field>
          <Field label={tr('modelTypes.source')}>
            <Input aria-label={`${title} source ${index + 1}`}
              value={parameter.source.value}
              onChange={(e) => patch(index, {
                source: { type: 'variable',
                  value: e.target.value } })} />
          </Field>
          <IconBtn danger label={tr('modelTypes.delete', [title, index + 1])}
            onClick={() => onChange(
              parameters.filter((_, i) => i !== index))}>
            <DeleteOutlined />
          </IconBtn>
        </div>
      ))}
    </div>
  );
}
