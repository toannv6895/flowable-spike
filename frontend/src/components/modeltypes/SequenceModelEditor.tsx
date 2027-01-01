import { t as tr } from '../../i18n';
import { useState } from 'react';
import { Button, Input, InputNumber, Select, Switch } from 'antd';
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
    previewBase + i * (c.increment ?? 1), format.prefix, format.digits,
    format.suffix, format.pattern));

  const issueNext = async () => {
    setIssuing(true);
    try {
      const result = await modelTypesApi.sequenceNext(identity, modelKey);
      toastSuccess(result.formattedValue ?? tr('modelTypes.numberAssigned'));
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
          {tr('modelTypes.nextNumber')}
        </Button>
      ) : undefined}>
      <div className="doc-model-fields">
        <Field label={tr('common.name60f6')}>
          <Input aria-label={tr('common.name60f6')} value={c.name}
            onChange={(e) => state.patch({ name: e.target.value })} />
        </Field>
        <Field label={tr('common.start')}>
          <InputNumber aria-label={tr('common.start')} value={c.start}
            style={{ width: '100%' }}
            onChange={(v) => state.patch({ start: v ?? 1 })} />
        </Field>
        <Field label={tr('modelTypes.increment')}>
          <InputNumber aria-label={tr('modelTypes.increment')} value={c.increment}
            style={{ width: '100%' }}
            onChange={(v) => state.patch({ increment: v ?? 1 })} />
        </Field>
        <Field label={tr('common.max')}>
          <InputNumber aria-label={tr('common.max')} value={c.max ?? undefined}
            style={{ width: '100%' }} placeholder="—"
            onChange={(v) => state.patch({ max: v ?? null })} />
        </Field>
        <Field label={tr('modelTypes.cycle')}>
          <Switch aria-label={tr('modelTypes.cycle')} checked={Boolean(c.cycle)}
            onChange={(cycle) => state.patch({ cycle })} />
        </Field>
        <Field label={tr('modelTypes.prefix')}>
          <Input aria-label={tr('modelTypes.prefix')} value={format.prefix ?? ''}
            onChange={(e) => state.patch({
              format: { ...format, prefix: e.target.value },
            })} />
        </Field>
        <Field label={tr('modelTypes.digits')}>
          <InputNumber aria-label={tr('modelTypes.digits')} min={0} max={18}
            value={format.digits ?? undefined} style={{ width: '100%' }}
            onChange={(v) => state.patch({
              format: { ...format, digits: v ?? null },
            })} />
        </Field>
        <Field label={tr('modelTypes.minValue')}>
          <InputNumber aria-label={tr('modelTypes.minValue')}
            value={c.min ?? undefined} style={{ width: '100%' }}
            placeholder="—"
            onChange={(v) => state.patch({ min: v ?? null })} />
        </Field>
        <Field label={tr('modelTypes.suffix')}>
          <Input aria-label={tr('modelTypes.suffix')}
            value={format.suffix ?? ''}
            onChange={(e) => state.patch({
              format: { ...format, suffix: e.target.value },
            })} />
        </Field>
        <Field label={tr('modelTypes.formatPattern')}>
          <Input aria-label={tr('modelTypes.formatPattern')}
            value={format.pattern ?? ''}
            placeholder="HD-{yyyy}-{seq:6}"
            onChange={(e) => state.patch({
              format: { ...format,
                pattern: e.target.value || null },
            })} />
        </Field>
        <Field label={tr('modelTypes.resetPeriod')}>
          <Select aria-label={tr('modelTypes.resetPeriod')}
            value={c.resetPeriod ?? 'NONE'} style={{ width: '100%' }}
            onChange={(resetPeriod) => state.patch({ resetPeriod })}
            options={[
              { value: 'NONE', label: tr('modelTypes.resetNone') },
              { value: 'DAY', label: tr('modelTypes.resetDay') },
              { value: 'MONTH', label: tr('modelTypes.resetMonth') },
              { value: 'YEAR', label: tr('modelTypes.resetYear') },
            ]} />
        </Field>
        <Field label={tr('modelTypes.resetTimezone')}>
          <Input aria-label={tr('modelTypes.resetTimezone')}
            value={c.resetTimezone ?? 'Asia/Ho_Chi_Minh'}
            onChange={(e) => state.patch({
              resetTimezone: e.target.value })} />
        </Field>
        <Field label={tr('modelTypes.scopeMode')}>
          <Select aria-label={tr('modelTypes.scopeMode')}
            value={c.scopeMode ?? 'NONE'} style={{ width: '100%' }}
            onChange={(scopeMode) => state.patch({ scopeMode })}
            options={[
              { value: 'NONE', label: tr('modelTypes.scopeNone') },
              { value: 'OPTIONAL',
                label: tr('modelTypes.scopeOptional') },
              { value: 'REQUIRED',
                label: tr('modelTypes.scopeRequired') },
            ]} />
        </Field>
        <Field label={tr('common.current')}>
          <span className="badge" aria-label={tr('modelTypes.currentValue')}>
            {current != null
              ? formatSequenceValue(current, format.prefix, format.digits,
                  format.suffix, format.pattern)
              : '—'}
          </span>
        </Field>
      </div>
      <div className="row" style={{ gap: 8, marginTop: 12 }}
        aria-label={tr('common.preview')}>
        {preview.map((value) => (
          <code key={value} className="sequence-preview">{value}</code>
        ))}
      </div>
    </EditorShell>
  );
}
