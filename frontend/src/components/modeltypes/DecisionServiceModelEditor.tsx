import { t as tr } from '../../i18n';
import { useEffect, useState } from 'react';
import { Button, Input, Select } from 'antd';
import {
  DeleteOutlined, PlayCircleOutlined, PlusOutlined, SwapOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { designApi } from '../../api/design';
import { describeError } from '../../formspike/api';
import { IconBtn, toastError } from '../ui';
import { EditorShell, Field, useModelEditor } from './shared';
import { modelTypesApi } from './api';
import {
  DecisionEntry, DecisionServiceContent, mappingsToText, textToMappings,
} from './logic';

function EntryList({ title, entries, dmnKeys, onChange }: {
  title: string;
  entries: DecisionEntry[];
  dmnKeys: string[];
  onChange: (next: DecisionEntry[]) => void;
}) {
  const patch = (index: number, partial: Partial<DecisionEntry>) =>
    onChange(entries.map((entry, i) => i === index
      ? { ...entry, ...partial } : entry));
  return (
    <div style={{ marginTop: 12 }}>
      <div className="row" style={{ gap: 8 }}>
        <strong>{title}</strong>
        <IconBtn label={tr('common.add7904', [title])} onClick={() => onChange([
          ...entries,
          { decisionKey: dmnKeys[0] ?? 'loanDecision',
            inputMappings: [], outputMappings: [] },
        ])}>
          <PlusOutlined />
        </IconBtn>
      </div>
      {entries.map((entry, index) => (
        <section key={index} className="card" style={{ marginTop: 8 }}
          aria-label={`${title} ${index + 1}`}>
          <div className="row" style={{ justifyContent: 'space-between' }}>
            <strong>{entry.decisionKey || '—'}</strong>
            <IconBtn label={tr('modelTypes.delete', [title, index + 1])} danger
              onClick={() => onChange(
                entries.filter((_, i) => i !== index))}>
              <DeleteOutlined />
            </IconBtn>
          </div>
          <div className="doc-model-fields">
            <Field label="DMN">
              <Select aria-label={`DMN ${title} ${index + 1}`}
                value={entry.decisionKey || undefined}
                showSearch allowClear
                options={dmnKeys.map((value) => ({ value, label: value }))}
                style={{ width: '100%' }}
                onChange={(decisionKey) => patch(index, {
                  decisionKey: decisionKey ?? '',
                })} />
            </Field>
            <Field label={tr('common.decision')}>
              <Input aria-label={`Decision ${title} ${index + 1}`}
                value={entry.decisionId ?? ''} placeholder={tr('modelTypes.wholeTable')}
                onChange={(e) => patch(index, {
                  decisionId: e.target.value || undefined,
                })} />
            </Field>
            <Field label={tr('common.inputMapping')}>
              <Input aria-label={`Input mapping ${title} ${index + 1}`}
                value={mappingsToText(entry.inputMappings)}
                placeholder={tr('modelTypes.salarySalary')}
                onChange={(e) => patch(index, {
                  inputMappings: textToMappings(e.target.value),
                })} />
            </Field>
            <Field label={tr('modelTypes.outputMapping')}>
              <Input aria-label={`Output mapping ${title} ${index + 1}`}
                value={mappingsToText(entry.outputMappings)}
                placeholder={tr('modelTypes.scoreScore')}
                onChange={(e) => patch(index, {
                  outputMappings: textToMappings(e.target.value),
                })} />
            </Field>
          </div>
        </section>
      ))}
    </div>
  );
}

export function DecisionServiceModelEditor({ identity, modelKey, modelName,
  saveTabId, onDirtyChange }: {
  identity: Identity; modelKey: string; modelName: string;
  saveTabId?: string; onDirtyChange?: (dirty: boolean) => void;
}) {
  const state = useModelEditor<DecisionServiceContent>(
    identity, 'decisionService', modelKey, modelName,
    saveTabId, onDirtyChange);
  const c = state.content;
  const [dmnKeys, setDmnKeys] = useState<string[]>(['loanDecision']);
  const [variables, setVariables] = useState('{"salary":2000,"riskTier":"LOW"}');
  const [result, setResult] = useState<Record<string, unknown> | null>(null);
  const [running, setRunning] = useState(false);

  useEffect(() => {
    designApi.listModels(identity, { type: 'dmn' })
      .then((models) => {
        const keys = models.map((m) => m.refKey);
        if (keys.length > 0) setDmnKeys(keys);
      })
      .catch(() => undefined);
  }, [identity]);

  const run = async () => {
    setRunning(true);
    try {
      await state.save();
      const parsed = JSON.parse(variables || '{}') as
        Record<string, unknown>;
      const evaluated = await modelTypesApi.decisionServiceEvaluate(
        identity, modelKey, parsed);
      setResult(evaluated as unknown as Record<string, unknown>);
    } catch (e) {
      toastError(describeError(e));
    } finally {
      setRunning(false);
    }
  };

  const outputs = (result?.outputs ?? null) as
    Record<string, unknown> | null;
  const steps = (result?.steps ?? []) as Record<string, unknown>[];

  return (
    <EditorShell icon={<SwapOutlined aria-hidden />}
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
        <Field label={tr('modelTypes.testVariablesJSON')}>
          <Input aria-label={tr('modelTypes.testVariables')} value={variables}
            onChange={(e) => setVariables(e.target.value)} />
        </Field>
      </div>

      <EntryList title={tr('modelTypes.encapsulatedDecisions')}
        entries={c.encapsulatedDecisions ?? []} dmnKeys={dmnKeys}
        onChange={(encapsulatedDecisions) =>
          state.patch({ encapsulatedDecisions })} />
      <EntryList title={tr('modelTypes.outputDecisions')}
        entries={c.outputDecisions ?? []} dmnKeys={dmnKeys}
        onChange={(outputDecisions) =>
          state.patch({ outputDecisions })} />

      {outputs !== null && (
        <div style={{ marginTop: 12 }} aria-label={tr('common.result')}>
          <div className="row" style={{ gap: 8, flexWrap: 'wrap' }}>
            {Object.entries(outputs).map(([name, value]) => (
              <span key={name} className="badge">
                {name}: {typeof value === 'object'
                  ? JSON.stringify(value) : String(value)}
              </span>
            ))}
          </div>
          <div className="muted" style={{ marginTop: 6 }}>
            {steps.map((step) => String(step.decisionId
              ?? step.decisionKey)).join(' → ')}
          </div>
        </div>
      )}
    </EditorShell>
  );
}
