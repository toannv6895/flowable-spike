import { t as tr } from '../../i18n';
import { useState } from 'react';
import { Button, Checkbox, Input, Select } from 'antd';
import {
  DeleteOutlined, PlayCircleOutlined, PlusOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { IconBtn, toastError } from '../ui';
import { EditorShell, Field, useModelEditor } from './shared';
import { modelTypesApi } from './api';
import {
  ASSERTION_OPERATORS, TestAssertion, TestCase, TestContent,
} from './logic';

// Test model editor [test-set concepts from docs]: target model +
// tests with variables and assertions, run on the real engines.

interface RunAssertion {
  name?: string; operator?: string; expected?: unknown;
  actual?: unknown; passed?: boolean;
}
interface RunTest {
  key?: string; name?: string; status?: string;
  assertions?: RunAssertion[];
}

export function TestModelEditor({ identity, modelKey, modelName,
  saveTabId, onDirtyChange }: {
  identity: Identity; modelKey: string; modelName: string;
  saveTabId?: string; onDirtyChange?: (dirty: boolean) => void;
}) {
  const state = useModelEditor<TestContent>(
    identity, 'test', modelKey, modelName, saveTabId, onDirtyChange);
  const c = state.content;
  const tests = c.tests ?? [];
  const [result, setResult] = useState<
    Record<string, unknown> | null>(null);
  const [running, setRunning] = useState(false);

  const patchTest = (index: number, partial: Partial<TestCase>) =>
    state.patch({
      tests: tests.map((test, i) => i === index
        ? { ...test, ...partial } : test),
    });

  const run = async () => {
    setRunning(true);
    try {
      await state.save();
      setResult(await modelTypesApi.testRun(identity, modelKey));
    } catch (e) {
      toastError(describeError(e));
    } finally {
      setRunning(false);
    }
  };

  const runTests = (result?.tests ?? []) as RunTest[];

  return (
    <EditorShell modelKey={modelKey} state={state}
      extra={(
        <Button icon={<PlayCircleOutlined aria-hidden />}
          loading={running} onClick={() => void run()}>
          {tr('modelTypes.runTests')}
        </Button>
      )}>
      <div className="doc-model-fields">
        <Field label={tr('common.name60f6')}>
          <Input aria-label={tr('common.name60f6')} value={c.name}
            onChange={(e) => state.patch({ name: e.target.value })} />
        </Field>
        <Field label={tr('modelTypes.targetType')}>
          <Select aria-label={tr('modelTypes.targetType')}
            value={c.targetType} style={{ width: '100%' }}
            options={['bpmn', 'cmmn', 'dmn', 'form'].map((value) => ({
              value, label: value }))}
            onChange={(targetType) => state.patch({ targetType })} />
        </Field>
        <Field label={tr('modelTypes.targetKey')}>
          <Input aria-label={tr('modelTypes.targetKey')}
            value={c.targetKey}
            onChange={(e) => state.patch({
              targetKey: e.target.value })} />
        </Field>
      </div>
      <div className="row" style={{ gap: 8, marginTop: 12 }}>
        <strong>{tr('modelTypes.tests')}</strong>
        <IconBtn label={tr('common.add7904', [tr('modelTypes.tests')])}
          onClick={() => state.patch({
            tests: [...tests, {
              key: `test${tests.length + 1}`,
              name: `Test ${tests.length + 1}`,
              variables: {}, assertions: [],
            }],
          })}>
          <PlusOutlined />
        </IconBtn>
      </div>
      {tests.map((test, index) => (
        <section key={index} className="card" style={{ marginTop: 8 }}
          aria-label={`${tr('modelTypes.tests')} ${index + 1}`}>
          <div className="row" style={{ justifyContent: 'space-between' }}>
            <strong>{test.name || test.key}</strong>
            <span className="row" style={{ gap: 8 }}>
              <Checkbox checked={Boolean(test.skip)}
                onChange={(e) => patchTest(index, {
                  skip: e.target.checked })}>
                {tr('modelTypes.skip', [''])}
              </Checkbox>
              <IconBtn danger
                label={tr('modelTypes.delete',
                  [tr('modelTypes.tests'), index + 1])}
                onClick={() => state.patch({
                  tests: tests.filter((_, i) => i !== index),
                })}>
                <DeleteOutlined />
              </IconBtn>
            </span>
          </div>
          <div className="doc-model-fields">
            <Field label={tr('common.key')}>
              <Input aria-label={`${tr('common.key')} ${index + 1}`}
                value={test.key}
                onChange={(e) => patchTest(index, {
                  key: e.target.value })} />
            </Field>
            <Field label={tr('common.name60f6')}>
              <Input
                aria-label={`${tr('common.name60f6')} ${index + 1}`}
                value={test.name}
                onChange={(e) => patchTest(index, {
                  name: e.target.value })} />
            </Field>
            <Field label={tr('modelTypes.variablesJSON')}>
              <Input
                aria-label={`${tr('modelTypes.variablesJSON')} ${index + 1}`}
                value={JSON.stringify(test.variables ?? {})}
                onChange={(e) => {
                  try {
                    patchTest(index, {
                      variables: JSON.parse(e.target.value || '{}'),
                    });
                  } catch { /* keep typing */ }
                }} />
            </Field>
          </div>
          <AssertionList
            assertions={test.assertions ?? []}
            onChange={(assertions) =>
              patchTest(index, { assertions })} />
        </section>
      ))}
      {result && (
        <div style={{ marginTop: 12 }} aria-label={tr('common.result')}>
          <span className="badge">
            {tr('modelTypes.passed')} {String(result.passed ?? 0)}
            {' · '}{tr('modelTypes.failed')} {String(
              result.failed ?? 0)}
            {' · '}{tr('modelTypes.skipped')} {String(
              result.skipped ?? 0)}
          </span>
          {runTests.map((test, index) => (
            <div key={index} className="muted" style={{ marginTop: 6 }}>
              {test.name}: {test.status}
              {(test.assertions ?? []).map((assertion, i) => (
                <div key={i}>
                  {assertion.name} {assertion.operator}{' '}
                  {tr('modelTypes.expected')}: {String(
                    assertion.expected)} · {tr('modelTypes.actual')}:{' '}
                  {String(assertion.actual)} · {assertion.passed
                    ? tr('modelTypes.passed')
                    : tr('modelTypes.failed')}
                </div>
              ))}
            </div>
          ))}
        </div>
      )}
    </EditorShell>
  );
}

function AssertionList({ assertions, onChange }: {
  assertions: TestAssertion[];
  onChange: (next: TestAssertion[]) => void;
}) {
  const patch = (index: number, partial: Partial<TestAssertion>) =>
    onChange(assertions.map((assertion, i) => i === index
      ? { ...assertion, ...partial } : assertion));
  return (
    <div style={{ marginTop: 8 }}>
      <div className="row" style={{ gap: 8 }}>
        <strong>{tr('modelTypes.assertions')}</strong>
        <IconBtn
          label={tr('common.add7904', [tr('modelTypes.assertions')])}
          onClick={() => onChange([...assertions, {
            output: 'decision', operator: 'equals',
            expected: 'APPROVE',
          }])}>
          <PlusOutlined />
        </IconBtn>
      </div>
      {assertions.map((assertion, index) => (
        <div key={index} className="doc-model-fields"
          style={{ marginTop: 6 }}>
          <Field label={tr('modelTypes.target')}>
            <Input
              aria-label={`${tr('modelTypes.assertions')} ${index + 1}`}
              value={assertion.output ?? assertion.variable
                ?? assertion.state ?? assertion.task ?? ''}
              onChange={(e) => patch(index, {
                output: e.target.value, variable: undefined,
              })} />
          </Field>
          <Field label={tr('modelTypes.operation')}>
            <Select
              aria-label={`${tr('modelTypes.assertions')} op ${index + 1}`}
              value={assertion.operator} style={{ width: '100%' }}
              options={ASSERTION_OPERATORS.map((value) => ({
                value, label: value }))}
              onChange={(operator) => patch(index, { operator })} />
          </Field>
          <Field label={tr('modelTypes.expected')}>
            <Input
              aria-label={`${tr('modelTypes.expected')} ${index + 1}`}
              value={typeof assertion.expected === 'string'
                ? assertion.expected
                : JSON.stringify(assertion.expected ?? '')}
              onChange={(e) => {
                let expected: unknown = e.target.value;
                try {
                  expected = JSON.parse(e.target.value);
                } catch { /* keep string */ }
                patch(index, { expected });
              }} />
          </Field>
          <IconBtn danger
            label={tr('modelTypes.delete',
              [tr('modelTypes.assertions'), index + 1])}
            onClick={() => onChange(
              assertions.filter((_, i) => i !== index))}>
            <DeleteOutlined />
          </IconBtn>
        </div>
      ))}
    </div>
  );
}
