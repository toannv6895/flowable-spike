import { useEffect, useState } from 'react';
import { Checkbox, Input, Select, Switch } from 'antd';
import { ThunderboltOutlined } from '@ant-design/icons';
import { Identity } from '../../api/types';
import { workApi } from '../../formspike/api';
import { resolveLabel } from '../../formspike/schema';
import { EditorShell, Field, useModelEditor } from './shared';
import { ActionContent, BOT_KEYS, csvToList, listToCsv } from './logic';

const CHANNELS = [
  { value: 'menu', label: 'Menu' },
  { value: 'quick-menu', label: 'Quick menu' },
];
const SCOPES = [
  { value: 'cmmn', label: 'Case (CMMN)' },
  { value: 'bpmn', label: 'Process (BPMN)' },
  { value: 'task', label: 'Task' },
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
        <Field label="Tên">
          <Input aria-label="Tên" value={c.name}
            onChange={(e) => state.patch({ name: e.target.value })} />
        </Field>
        <Field label="Bot">
          <Select aria-label="Bot" showSearch value={c.botKey}
            options={[...new Set([c.botKey, ...BOT_KEYS])]
              .map((value) => ({ value, label: value }))}
            style={{ width: '100%' }}
            onChange={(botKey) => state.patch({ botKey })} />
        </Field>
        <Field label="Signal / Case key">
          <Input aria-label="Signal" value={c.signalName ?? ''}
            onChange={(e) => state.patch({ signalName: e.target.value })} />
        </Field>
        <Field label="Form">
          <Select allowClear showSearch aria-label="Form"
            placeholder="Form" value={c.form?.key}
            options={formOptions} style={{ width: '100%' }}
            onChange={(key) => state.patch({
              form: key ? { key } : undefined,
            })} />
        </Field>
        <Field label="Scope">
          <Select allowClear aria-label="Scope" placeholder="Scope"
            value={c.scopeType} options={SCOPES} style={{ width: '100%' }}
            onChange={(scopeType) => state.patch({ scopeType })} />
        </Field>
        <Field label="Channel">
          <Select mode="multiple" aria-label="Channel"
            value={c.channels ?? []} options={CHANNELS}
            style={{ width: '100%' }}
            onChange={(channels) => state.patch({ channels })} />
        </Field>
        {csvField('Mapped types', c.mappedTypes,
          (mappedTypes) => state.patch({ mappedTypes }))}
        {csvField('Mapped states', c.mappedStates,
          (mappedStates) => state.patch({ mappedStates }))}
        {csvField('Permission groups', c.permissionGroups,
          (permissionGroups) => state.patch({ permissionGroups }))}
        <Field label="Identity link types">
          <Select mode="multiple" aria-label="Identity link types"
            value={c.permissionUserIdentityLinkTypes ?? []}
            options={IDENTITY_LINK_TYPES} style={{ width: '100%' }}
            onChange={(permissionUserIdentityLinkTypes) =>
              state.patch({ permissionUserIdentityLinkTypes })} />
        </Field>
        <Field label="Icon">
          <Select allowClear showSearch aria-label="Icon" placeholder="Icon"
            value={c.icon} options={ICONS} style={{ width: '100%' }}
            onChange={(icon) => state.patch({ icon })} />
        </Field>
        <Field label="Global">
          <Switch aria-label="Global" checked={Boolean(c.global)}
            onChange={(global) => state.patch({ global })} />
        </Field>
        <Field label="Bỏ qua xác nhận">
          <Checkbox aria-label="Bỏ qua xác nhận"
            checked={Boolean(c.ignoreConfirmationMessage)}
            onChange={(e) => state.patch({
              ignoreConfirmationMessage: e.target.checked,
            })} />
        </Field>
        {state.view?.supported === false && (
          <span className="badge">Bot chưa hỗ trợ chạy</span>
        )}
      </div>
    </EditorShell>
  );
}
