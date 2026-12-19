import { t as tr } from '../../i18n';
import { useEffect, useState } from 'react';
import { Checkbox, Input, Select, Switch, Tabs } from 'antd';
import { DeleteOutlined, PlusOutlined, ThunderboltOutlined } from '@ant-design/icons';
import { Identity } from '../../api/types';
import { workApi } from '../../formspike/api';
import { resolveLabel } from '../../formspike/schema';
import { IconBtn } from '../ui';
import { normalizeDefinitions } from '../createNewLogic';
import { EditorShell, Field, useModelEditor } from './shared';
import { ActionContent, BOT_KEYS } from './logic';

// Action editor depth [bundle: scope, mapped types/subTypes/states,
// confirmation, permissions, channels, icon]: every field is a
// picker (definitions/forms/groups/states) or structured rows
// (config, VI/EN labels) — no empty free-text boxes.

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
const ICONS = ['zap', 'archive/regular', 'play', 'close', 'check', 'plus',
  'edit', 'delete', 'send', 'star'].map((value) => ({ value, label: value }));
const STATES = ['ACTIVE', 'COMPLETED', 'TERMINATED', 'SUSPENDED',
  'DRAFT', 'OPEN', 'CLOSED'].map((value) => ({ value, label: value }));
const SUB_TYPES = ['retail', 'corporate', 'internal', 'external']
  .map((value) => ({ value, label: value }));
const GROUPS = ['approvers', 'managers', 'admin', 'flowableUser',
  'access-forms', 'access-design'].map((value) => ({ value, label: value }));

function tagOptions(presets: { value: string; label: string }[],
  current?: string[]) {
  const seen = new Set(presets.map((o) => o.value));
  return [...presets,
    ...(current ?? []).filter((v) => !seen.has(v))
      .map((value) => ({ value, label: value }))];
}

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
  const [definitionOptions, setDefinitionOptions] = useState<
    { value: string; label: string }[]>([]);
  useEffect(() => {
    workApi.listFormDefinitions(identity)
      .then((forms) => setFormOptions(forms
        .filter((form) => form.key)
        .map((form) => ({
          value: form.key as string,
          label: `${resolveLabel(form.name, 'vi')} · ${form.key}`,
        }))))
      .catch(() => setFormOptions([]));
    workApi.listDefinitions(identity)
      .then((payload) => setDefinitionOptions(
        normalizeDefinitions(payload).map((item) => ({
          value: item.key as string, label: `${item.name} · ${item.key}`,
        }))))
      .catch(() => setDefinitionOptions([]));
  }, [identity]);

  const tagField = (label: string, value: string[] | undefined,
    presets: { value: string; label: string }[],
    apply: (list: string[]) => void) => (
    <Field label={label}>
      <Select mode="tags" aria-label={label} value={value ?? []}
        options={tagOptions(presets, value)} style={{ width: '100%' }}
        onChange={apply} />
    </Field>
  );
  const configEntries = Object.entries(c.config ?? {});
  const setConfig = (entries: [string, unknown][]) => {
    const config: Record<string, unknown> = {};
    entries.forEach(([key, value]) => {
      if (key.trim()) config[key.trim()] = value;
    });
    state.patch({ config });
  };
  const configValueText = (value: unknown) => typeof value === 'string'
    ? value : JSON.stringify(value);
  const parseConfigValue = (text: string): unknown => {
    if (text === 'true') return true;
    if (text === 'false') return false;
    if (text.trim() !== '' && !Number.isNaN(Number(text))) {
      return Number(text);
    }
    return text;
  };
  const labels = c.labels ?? {};
  const patchLabel = (locale: 'vi' | 'en',
    field: 'name' | 'confirmation', value: string) => {
    state.patch({
      labels: {
        ...labels,
        [locale]: { ...labels[locale], [field]: value },
      },
    });
  };

  const generalTab = (
    <div className="doc-model-fields">
      <Field label={tr('common.name60f6')}>
        <Input aria-label={tr('common.name60f6')} value={c.name}
          onChange={(e) => state.patch({ name: e.target.value })} />
      </Field>
      <Field label={tr('editorDepth.description')}>
        <Input aria-label={tr('editorDepth.description')}
          value={c.description ?? ''}
          onChange={(e) => state.patch({ description: e.target.value })} />
      </Field>
      <Field label={tr('modelTypes.bot')}>
        <Select aria-label={tr('modelTypes.bot')} showSearch value={c.botKey}
          options={[...new Set([c.botKey, ...BOT_KEYS])]
            .map((value) => ({ value, label: value }))}
          style={{ width: '100%' }}
          onChange={(botKey) => state.patch({ botKey })} />
      </Field>
      <Field label={tr('modelTypes.signalCaseKey')}>
        <Select aria-label={tr('modelTypes.signal')} showSearch
          mode="tags" maxCount={1}
          value={c.signalName ? [c.signalName] : []}
          options={tagOptions(definitionOptions,
            c.signalName ? [c.signalName] : [])}
          style={{ width: '100%' }}
          onChange={(values) => state.patch({
            signalName: values[values.length - 1] ?? '',
          })} />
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
        <Select allowClear aria-label={tr('common.scope')}
          placeholder={tr('common.scope')}
          value={c.scopeType} options={SCOPES.map((o) => ({ ...o }))}
          style={{ width: '100%' }}
          onChange={(scopeType) => state.patch({ scopeType })} />
      </Field>
      <Field label={tr('common.channel')}>
        <Select mode="multiple" aria-label={tr('common.channel')}
          value={c.channels ?? []} options={CHANNELS.map((o) => ({ ...o }))}
          style={{ width: '100%' }}
          onChange={(channels) => state.patch({ channels })} />
      </Field>
      <Field label={tr('common.icon')}>
        <Select allowClear showSearch aria-label={tr('common.icon')}
          placeholder={tr('common.icon')}
          value={c.icon} options={ICONS.map((o) => ({ ...o }))}
          style={{ width: '100%' }}
          onChange={(icon) => state.patch({ icon })} />
      </Field>
      <Field label={tr('modelTypes.global')}>
        <Switch aria-label={tr('modelTypes.global')}
          checked={Boolean(c.global)}
          onChange={(global) => state.patch({ global })} />
      </Field>
      <Field label={tr('modelTypes.skipConfirmation')}>
        <Checkbox aria-label={tr('modelTypes.skipConfirmation')}
          checked={Boolean(c.ignoreConfirmationMessage)}
          onChange={(e) => state.patch({
            ignoreConfirmationMessage: e.target.checked,
          })} />
      </Field>
      {!c.ignoreConfirmationMessage && (
        <Field label={tr('editorDepth.confirmation')}>
          <Input aria-label={tr('editorDepth.confirmation')}
            value={c.confirmationMessage ?? ''}
            onChange={(e) => state.patch({
              confirmationMessage: e.target.value,
            })} />
        </Field>
      )}
      {state.view?.supported === false && (
        <span className="badge">{tr('modelTypes.botDoesNotSupportRunningYet')}</span>
      )}
    </div>
  );

  const mappingTab = (
    <div className="doc-model-fields">
      {tagField(tr('editorDepth.mappedTypes'), c.mappedTypes,
        definitionOptions,
        (mappedTypes) => state.patch({ mappedTypes }))}
      {tagField(tr('editorDepth.mappedSubTypes'), c.mappedSubTypes,
        SUB_TYPES,
        (mappedSubTypes) => state.patch({ mappedSubTypes }))}
      {tagField(tr('editorDepth.mappedStates'), c.mappedStates,
        STATES, (mappedStates) => state.patch({ mappedStates }))}
      {tagField(tr('editorDepth.mappedSubStates'), c.mappedSubStates,
        STATES, (mappedSubStates) => state.patch({ mappedSubStates }))}
      {tagField(tr('editorDepth.permissionGroups'), c.permissionGroups,
        GROUPS,
        (permissionGroups) => state.patch({ permissionGroups }))}
      <Field label={tr('modelTypes.identityLinkTypes')}>
        <Select mode="multiple"
          aria-label={tr('modelTypes.identityLinkTypes')}
          value={c.permissionUserIdentityLinkTypes ?? []}
          options={IDENTITY_LINK_TYPES.map((o) => ({ ...o }))}
          style={{ width: '100%' }}
          onChange={(permissionUserIdentityLinkTypes) =>
            state.patch({ permissionUserIdentityLinkTypes })} />
      </Field>
    </div>
  );

  const configTab = (
    <div>
      <div className="row" style={{ gap: 8 }}>
        <strong>{tr('editorDepth.config')}</strong>
        <IconBtn label={tr('editorDepth.addConfig')}
          onClick={() => setConfig([...configEntries,
            [`key${configEntries.length + 1}`, '']])}>
          <PlusOutlined />
        </IconBtn>
      </div>
      {configEntries.map(([key, value], index) => (
        <div className="row query-param-row" key={index}>
          <Input aria-label={`${tr('editorDepth.configKey')} ${index + 1}`}
            value={key} style={{ width: 180 }}
            onChange={(e) => {
              const next = [...configEntries];
              next[index] = [e.target.value, value];
              setConfig(next);
            }} />
          <Input aria-label={`${tr('editorDepth.value')} ${index + 1}`}
            value={configValueText(value)} style={{ width: 220 }}
            onChange={(e) => {
              const next = [...configEntries];
              next[index] = [key, parseConfigValue(e.target.value)];
              setConfig(next);
            }} />
          <IconBtn label={tr('common.delete0034', [key])} danger
            onClick={() => setConfig(
              configEntries.filter((_, i) => i !== index))}>
            <DeleteOutlined />
          </IconBtn>
        </div>
      ))}
      <div className="doc-model-fields" style={{ marginTop: 12 }}>
        <Field label={tr('editorDepth.labelVi')}>
          <Input aria-label={tr('editorDepth.labelVi')}
            value={labels.vi?.name ?? ''}
            onChange={(e) => patchLabel('vi', 'name', e.target.value)} />
        </Field>
        <Field label={tr('editorDepth.labelEn')}>
          <Input aria-label={tr('editorDepth.labelEn')}
            value={labels.en?.name ?? ''}
            onChange={(e) => patchLabel('en', 'name', e.target.value)} />
        </Field>
        <Field label={tr('editorDepth.confirmVi')}>
          <Input aria-label={tr('editorDepth.confirmVi')}
            value={labels.vi?.confirmation ?? ''}
            onChange={(e) => patchLabel('vi', 'confirmation',
              e.target.value)} />
        </Field>
        <Field label={tr('editorDepth.confirmEn')}>
          <Input aria-label={tr('editorDepth.confirmEn')}
            value={labels.en?.confirmation ?? ''}
            onChange={(e) => patchLabel('en', 'confirmation',
              e.target.value)} />
        </Field>
      </div>
    </div>
  );

  return (
    <EditorShell icon={<ThunderboltOutlined aria-hidden />}
      modelKey={modelKey} state={state}>
      <Tabs items={[
        { key: 'general', label: tr('editorDepth.general'), children: generalTab },
        {
          key: 'mapping', label: tr('editorDepth.mappedTypes'),
          children: mappingTab,
        },
        {
          key: 'config', label: tr('editorDepth.config'),
          children: configTab,
        },
      ]} />
    </EditorShell>
  );
}
