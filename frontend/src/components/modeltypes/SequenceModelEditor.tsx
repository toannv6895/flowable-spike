import { useState } from 'react';
import { Button, Input, InputNumber, Switch } from 'antd';
import { NumberOutlined, PlayCircleOutlined } from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { toastError, toastSuccess } from '../ui';
import { EditorShell, Field, useModelEditor } from './shared';
import { modelTypesApi } from './api';
import { SequenceContent, formatSequenceValue } from './logic';

export function SequenceModelEditor({ identity, modelKey, modelName,
  saveTabId, onDirtyChange }: {
  identity: Identity; modelKey: string; modelName: string;
  saveTabId?: string; onDirtyChange?: (dirty: boolean) => void;
}) {
  const state = useModelEditor<SequenceContent>(
    identity, 'sequence', modelKey, modelName, saveTabId, onDirtyChange);
  const c = state.content;
  const [issuing, setIssuing] = useState(false);
  const format = c.format ?? {};
  const current = state.view?.currentValue;
  const previewBase = current != null && current >= (c.start ?? 1)
    ? current + (c.increment ?? 1) : (c.start ?? 1);
  const preview = [0, 1, 2].map((i) => formatSequenceValue(
    previewBase + i * (c.increment ?? 1), format.prefix, format.digits));

  const issueNext = async () => {
    setIssuing(true);
    try {
      const result = await modelTypesApi.sequenceNext(identity, modelKey);
      toastSuccess(result.formattedValue ?? 'Đã cấp số');
      await state.reload();
    } catch (e) {
      toastError(describeError(e));
    } finally {
      setIssuing(false);
    }
  };

  return (
    <EditorShell icon={<NumberOutlined aria-hidden />}
      modelKey={modelKey} state={state}
      extra={state.view ? (
        <Button icon={<PlayCircleOutlined aria-hidden />} loading={issuing}
          onClick={() => void issueNext()}>
          Cấp số tiếp
        </Button>
      ) : undefined}>
      <div className="doc-model-fields">
        <Field label="Tên">
          <Input aria-label="Tên" value={c.name}
            onChange={(e) => state.patch({ name: e.target.value })} />
        </Field>
        <Field label="Start">
          <InputNumber aria-label="Start" value={c.start}
            style={{ width: '100%' }}
            onChange={(v) => state.patch({ start: v ?? 1 })} />
        </Field>
        <Field label="Increment">
          <InputNumber aria-label="Increment" min={1} value={c.increment}
            style={{ width: '100%' }}
            onChange={(v) => state.patch({ increment: v ?? 1 })} />
        </Field>
        <Field label="Max">
          <InputNumber aria-label="Max" value={c.max ?? undefined}
            style={{ width: '100%' }} placeholder="—"
            onChange={(v) => state.patch({ max: v ?? null })} />
        </Field>
        <Field label="Cycle">
          <Switch aria-label="Cycle" checked={Boolean(c.cycle)}
            onChange={(cycle) => state.patch({ cycle })} />
        </Field>
        <Field label="Prefix">
          <Input aria-label="Prefix" value={format.prefix ?? ''}
            onChange={(e) => state.patch({
              format: { ...format, prefix: e.target.value },
            })} />
        </Field>
        <Field label="Digits">
          <InputNumber aria-label="Digits" min={0} max={18}
            value={format.digits ?? undefined} style={{ width: '100%' }}
            onChange={(v) => state.patch({
              format: { ...format, digits: v ?? null },
            })} />
        </Field>
        <Field label="Hiện tại">
          <span className="badge" aria-label="Giá trị hiện tại">
            {current != null
              ? formatSequenceValue(current, format.prefix, format.digits)
              : '—'}
          </span>
        </Field>
      </div>
      <div className="row" style={{ gap: 8, marginTop: 12 }}
        aria-label="Preview">
        {preview.map((value) => (
          <code key={value} className="sequence-preview">{value}</code>
        ))}
      </div>
    </EditorShell>
  );
}
