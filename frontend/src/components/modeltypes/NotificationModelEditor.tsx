import { t as tr } from '../../i18n';
import { useState } from 'react';
import { Button, Checkbox, Input, Select } from 'antd';
import {
  BellOutlined, DeleteOutlined, EyeOutlined, PlusOutlined,
  SendOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { IconBtn, toastError, toastSuccess } from '../ui';
import { EditorShell, Field, useModelEditor } from './shared';
import { modelTypesApi } from './api';
import {
  NOTIFICATION_EVENTS, NOTIFICATION_RECIPIENTS, NotificationContent,
  NotificationEntry, csvToList, listToCsv,
} from './logic';
import { InputParametersEditor } from './DashboardComponentModelEditor';

const EVENTS = NOTIFICATION_EVENTS.map((value) => ({ value, label: value }));
const RECIPIENTS = NOTIFICATION_RECIPIENTS
  .map((value) => ({ value, label: value }));
const SOURCES = ['text', 'template', 'default']
  .map((value) => ({ value, label: value }));

function newEntry(): NotificationEntry {
  return {
    event: 'taskCreated', deliveryMethods: ['email'],
    recipients: ['taskAssignee'], users: [], groups: [],
    title: '', body: '', titleSource: 'text', bodySource: 'text',
  };
}

export function NotificationModelEditor({ identity, modelKey, modelName,
  saveTabId, onDirtyChange }: {
  identity: Identity; modelKey: string; modelName: string;
  saveTabId?: string; onDirtyChange?: (dirty: boolean) => void;
}) {
  const state = useModelEditor<NotificationContent>(
    identity, 'notification', modelKey, modelName,
    saveTabId, onDirtyChange);
  const c = state.content;
  const [variables, setVariables] = useState('{"customerName":"An"}');
  const [result, setResult] = useState<Record<string, unknown>[] | null>(null);
  const [busy, setBusy] = useState(false);

  const patchEntry = (index: number, patch: Partial<NotificationEntry>) =>
    state.patch({
      entries: c.entries.map((entry, i) => i === index
        ? { ...entry, ...patch } : entry),
    });

  const run = async (send: boolean) => {
    setBusy(true);
    try {
      await state.save();
      const parsed = JSON.parse(variables || '{}') as
        Record<string, unknown>;
      const first = c.entries[0];
      const body = {
        event: first?.event,
        customEventKey: first?.customEventKey,
        variables: parsed,
        taskAssignee: 'olivia',
        initiator: 'olivia',
      };
      const outcome = send
        ? await modelTypesApi.notificationTestSend(
          identity, modelKey, body)
        : await modelTypesApi.notificationPreview(
          identity, modelKey, body);
      setResult(outcome.items);
      if (send) toastSuccess(tr('modelTypes.queuedQUEUED'));
    } catch (e) {
      toastError(describeError(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <EditorShell icon={<BellOutlined aria-hidden />}
      modelKey={modelKey} state={state}
      extra={(
        <>
          <Button icon={<EyeOutlined aria-hidden />} loading={busy}
            onClick={() => void run(false)}>
            {tr('common.preview')}
          </Button>
          <Button icon={<SendOutlined aria-hidden />} loading={busy}
            onClick={() => void run(true)}>
            {tr('modelTypes.sendTest')}
          </Button>
        </>
      )}>
      <div className="doc-model-fields">
        <Field label={tr('common.name60f6')}>
          <Input aria-label={tr('common.name60f6')} value={c.name}
            onChange={(e) => state.patch({ name: e.target.value })} />
        </Field>
        <Field label={tr('modelTypes.previewVariablesJSON')}>
          <Input aria-label={tr('modelTypes.previewVariables')} value={variables}
            onChange={(e) => setVariables(e.target.value)} />
        </Field>
      </div>

      <InputParametersEditor value={c.inputParameters ?? []}
        onChange={(inputParameters) => state.patch({ inputParameters })} />

      <div className="row" style={{ gap: 8, marginTop: 12 }}>
        <strong>{tr('modelTypes.entries')}</strong>
        <IconBtn label={tr('modelTypes.addEntry')} onClick={() => state.patch({
          entries: [...c.entries, newEntry()],
        })}>
          <PlusOutlined />
        </IconBtn>
      </div>
      {c.entries.map((entry, index) => (
        <section key={index} className="card"
          style={{ marginTop: 8 }} aria-label={`Entry ${index + 1}`}>
          <div className="row"
            style={{ justifyContent: 'space-between' }}>
            <strong>{entry.event}</strong>
            <IconBtn label={tr('modelTypes.deleteEntry', [index + 1])} danger
              onClick={() => state.patch({
                entries: c.entries.filter((_, i) => i !== index),
              })}>
              <DeleteOutlined />
            </IconBtn>
          </div>
          <div className="doc-model-fields">
            <Field label={tr('common.event')}>
              <Select aria-label={`Event ${index + 1}`}
                value={entry.event} options={EVENTS.map((o) => ({ ...o }))}
                style={{ width: '100%' }}
                onChange={(event) => patchEntry(index, { event })} />
            </Field>
            {entry.event === 'custom' && (
              <Field label={tr('modelTypes.customEvent')}>
                <Input aria-label={`Custom event ${index + 1}`}
                  value={entry.customEventKey ?? ''}
                  onChange={(e) => patchEntry(index, {
                    customEventKey: e.target.value,
                  })} />
              </Field>
            )}
            <Field label={tr('modelTypes.recipients')}>
              <Select aria-label={`Recipients ${index + 1}`}
                mode="multiple" value={entry.recipients}
                options={RECIPIENTS.map((o) => ({ ...o }))} style={{ width: '100%' }}
                onChange={(recipients) => patchEntry(index, {
                  recipients,
                })} />
            </Field>
            <Field label={tr('common.users')}>
              <Input aria-label={`Users ${index + 1}`}
                value={listToCsv(entry.users)}
                onChange={(e) => patchEntry(index, {
                  users: csvToList(e.target.value),
                })} />
            </Field>
            <Field label={tr('common.groups')}>
              <Input aria-label={`Groups ${index + 1}`}
                value={listToCsv(entry.groups)}
                onChange={(e) => patchEntry(index, {
                  groups: csvToList(e.target.value),
                })} />
            </Field>
            <Field label={tr('common.condition')}>
              <Input aria-label={`Condition ${index + 1}`}
                value={entry.condition ?? ''}
                placeholder={tr('modelTypes.amount0')}
                onChange={(e) => patchEntry(index, {
                  condition: e.target.value || undefined,
                })} />
            </Field>
          </div>
          <div className="row" style={{ gap: 12, marginTop: 8 }}>
            <Checkbox aria-label={`Email ${index + 1}`}
              checked={entry.deliveryMethods.includes('email')}
              onChange={(e) => patchEntry(index, {
                deliveryMethods: e.target.checked
                  ? [...entry.deliveryMethods, 'email']
                  : entry.deliveryMethods.filter((m) => m !== 'email'),
              })}>
              {tr('common.email')}
            </Checkbox>
            <Checkbox aria-label={`Teams ${index + 1}`}
              checked={entry.deliveryMethods.includes('teams')}
              onChange={(e) => patchEntry(index, {
                deliveryMethods: e.target.checked
                  ? [...entry.deliveryMethods, 'teams']
                  : entry.deliveryMethods.filter((m) => m !== 'teams'),
              })}>
              {tr('modelTypes.teams')}
            </Checkbox>
          </div>
          <div className="doc-model-fields">
            <Field label={tr('common.title')}>
              <Input aria-label={tr('modelTypes.title', [index + 1])}
                value={entry.title ?? ''}
                onChange={(e) => patchEntry(index, {
                  title: e.target.value,
                })} />
            </Field>
            <Field label={tr('modelTypes.titleSource')}>
              <Select aria-label={`Title source ${index + 1}`}
                value={entry.titleSource ?? 'text'} options={SOURCES.map((o) => ({ ...o }))}
                style={{ width: '100%' }}
                onChange={(titleSource) => patchEntry(index, {
                  titleSource,
                })} />
            </Field>
            <Field label={tr('modelTypes.bodySource')}>
              <Select aria-label={`Body source ${index + 1}`}
                value={entry.bodySource ?? 'text'} options={SOURCES.map((o) => ({ ...o }))}
                style={{ width: '100%' }}
                onChange={(bodySource) => patchEntry(index, {
                  bodySource,
                })} />
            </Field>
            {(entry.bodySource === 'template'
              || entry.titleSource === 'template') && (
              <Field label={tr('common.template')}>
                <Input aria-label={`Template ${index + 1}`}
                  value={entry.templateKey ?? ''}
                  onChange={(e) => patchEntry(index, {
                    templateKey: e.target.value,
                    titleTemplateKey: e.target.value,
                  })} />
              </Field>
            )}
          </div>
          <Field label={tr('common.body')}>
            <Input.TextArea aria-label={tr('modelTypes.content', [index + 1])} rows={3}
              value={entry.body ?? ''}
              onChange={(e) => patchEntry(index, {
                body: e.target.value,
              })} />
          </Field>
        </section>
      ))}

      {result !== null && (
        <div style={{ marginTop: 12 }} aria-label={tr('common.result')}>
          {result.map((item, index) => (
            <div key={index} className="row" style={{ gap: 8 }}>
              <span className="badge">{String(item.status ?? '')}</span>
              <strong>{String(item.title ?? '')}</strong>
              <span className="muted">
                {Array.isArray(item.recipients)
                  ? item.recipients.join(', ') : ''}
              </span>
            </div>
          ))}
          {result.length === 0 && (
            <span className="muted">{tr('modelTypes.noMatchingEntries')}</span>
          )}
        </div>
      )}
    </EditorShell>
  );
}
