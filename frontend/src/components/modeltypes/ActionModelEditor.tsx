import { t as tr } from '../../i18n';
import { useEffect, useState } from 'react';
import { Checkbox, Input, Select, Switch } from 'antd';
import { ThunderboltOutlined } from '@ant-design/icons';
import { Identity } from '../../api/types';
import { workApi } from '../../formspike/api';
import { resolveLabel } from '../../formspike/schema';
import { EditorShell, Field, useModelEditor } from './shared';
import { ActionContent, BOT_KEYS, csvToList, listToCsv } from './logic';

const CHANNELS = [
  { value: 'menu', get label() { return tr('modelTypes.menu'); } },
  { value: 'quick-menu', get label() { return tr('modelTypes.quickMenu'); } },
];
const SCOPES = [
  { value: 'cmmn', get label() { return tr('common.caseCMMN'); } },
  { value: 'bpmn', get label() { return tr('common.processBPMN'); } },
  { value: 'task', get label() { return tr('common.task'); } },
];
const IDENTITY_LINK_TYPES = [
  'owner', 'assignee', 'candidate', 'participant', 'watcher',
].map((value) => ({ value, label: value }));
const ICONS = ['zap', 'archive/regular', 'play', 'close', 'check', 'plus']
  .map((value) => ({ value, label: value }));

export function ActionModelEditor({ identity, modelKey, modelName,
  saveTabId, onDirtyChange }: {
  identity: Identity; modelKey: string; modelName: string;
  saveTabId?: string; onDirtyChange?: (dirty: boolean) => void;
}) {
  const state = useModelEditor<ActionContent>(
    identity, 'action', modelKey, modelName, saveTabId, onDirtyChange);
  const c = state.content;
  const [formOptions, setFormOptions] = useState<
    { value: string; label: string }[]>([]);
  useEffect(() => {
    workApi.listFormDefinitions(identity)
      .then((forms) => setFormOptions(forms.map((form) => ({
        value: form.key,
        label: `${resolveLabel(form.name, 'vi')} · ${form.key}`,
      }))))
      .catch(() => setFormOptions([]));
  }, [identity]);

  const csvField = (label: string, value: string[] | undefined,
    apply: (list: string[]) => void) => (
    <Field label={label}>
      <Input aria-label={label} value={listToCsv(value)}
        onChange={(e) => apply(csvToList(e.target.value))} />
    </Field>
  );

  return (
    <EditorShell icon={<ThunderboltOutlined aria-hidden />}
      modelKey={modelKey} state={state}>
      <div className="doc-model-fields">
        <Field label={tr('common.name60f6')}>
          <Input aria-label={tr('common.name60f6')} value={c.name}
            onChange={(e) => state.patch({ name: e.target.value })} />
        </Field>
        <Field label={tr('modelTypes.bot')}>
          <Select aria-label={tr('modelTypes.bot')} showSearch value={c.botKey}
            options={[...new Set([c.botKey, ...BOT_KEYS])]
              .map((value) => ({ value, label: value }))}
            style={{ width: '100%' }}
            onChange={(botKey) => state.patch({ botKey })} />
        </Field>
        <Field label={tr('modelTypes.signalCaseKey')}>
          <Input aria-label={tr('modelTypes.signal')} value={c.signalName ?? ''}
            onChange={(e) => state.patch({ signalName: e.target.value })} />
        </Field>
        <Field label={tr('common.form')}>
          <Select allowClear showSearch aria-label={tr('common.form')}
            placeholder={tr('common.form')} value={c.form?.key}
            options={formOptions} style={{ width: '100%' }}
            onChange={(key) => state.patch({
              form: key ? { key } : undefined,
            })} />
        </Field>
        <Field label={tr('common.scope')}>
          <Select allowClear aria-label={tr('common.scope')} placeholder={tr('common.scope')}
            value={c.scopeType} options={SCOPES.map((o) => ({ ...o }))} style={{ width: '100%' }}
            onChange={(scopeType) => state.patch({ scopeType })} />
        </Field>
        <Field label={tr('common.channel')}>
          <Select mode="multiple" aria-label={tr('common.channel')}
            value={c.channels ?? []} options={CHANNELS.map((o) => ({ ...o }))}
            style={{ width: '100%' }}
            onChange={(channels) => state.patch({ channels })} />
        </Field>
        {csvField('Mapped types', c.mappedTypes,
          (mappedTypes) => state.patch({ mappedTypes }))}
        {csvField('Mapped states', c.mappedStates,
          (mappedStates) => state.patch({ mappedStates }))}
        {csvField('Permission groups', c.permissionGroups,
          (permissionGroups) => state.patch({ permissionGroups }))}
        <Field label={tr('modelTypes.identityLinkTypes')}>
          <Select mode="multiple" aria-label={tr('modelTypes.identityLinkTypes')}
            value={c.permissionUserIdentityLinkTypes ?? []}
            options={IDENTITY_LINK_TYPES.map((o) => ({ ...o }))} style={{ width: '100%' }}
            onChange={(permissionUserIdentityLinkTypes) =>
              state.patch({ permissionUserIdentityLinkTypes })} />
        </Field>
        <Field label={tr('common.icon')}>
          <Select allowClear showSearch aria-label={tr('common.icon')} placeholder={tr('common.icon')}
            value={c.icon} options={ICONS.map((o) => ({ ...o }))} style={{ width: '100%' }}
            onChange={(icon) => state.patch({ icon })} />
        </Field>
        <Field label={tr('modelTypes.global')}>
          <Switch aria-label={tr('modelTypes.global')} checked={Boolean(c.global)}
            onChange={(global) => state.patch({ global })} />
        </Field>
        <Field label={tr('modelTypes.skipConfirmation')}>
          <Checkbox aria-label={tr('modelTypes.skipConfirmation')}
            checked={Boolean(c.ignoreConfirmationMessage)}
            onChange={(e) => state.patch({
              ignoreConfirmationMessage: e.target.checked,
            })} />
        </Field>
        {state.view?.supported === false && (
          <span className="badge">{tr('modelTypes.botDoesNotSupportRunningYet')}</span>
        )}
      </div>
    </EditorShell>
  );
}
