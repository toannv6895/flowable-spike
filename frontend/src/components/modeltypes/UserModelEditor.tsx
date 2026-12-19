import { t as tr } from '../../i18n';
import { useState } from 'react';
import { Button, Input, Select } from 'antd';
import { PlayCircleOutlined } from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { toastError } from '../ui';
import { EditorShell, Field, useModelEditor } from './shared';
import { modelTypesApi } from './api';
import {
  UserContent, csvToList, initialValuesToText, listToCsv,
  textToInitialValues,
} from './logic';

// User model editor [observed type; fields from public docs].
// List fields edit as CSV, structured entries as compact text so
// unknown content fields round-trip untouched.

export function UserModelEditor({ identity, modelKey, modelName,
  saveTabId, onDirtyChange }: {
  identity: Identity; modelKey: string; modelName: string;
  saveTabId?: string; onDirtyChange?: (dirty: boolean) => void;
}) {
  const state = useModelEditor<UserContent>(
    identity, 'user', modelKey, modelName, saveTabId, onDirtyChange);
  const c = state.content;
  const [action, setAction] = useState('create');
  const [resolved, setResolved] = useState<
    Record<string, unknown> | null>(null);
  const [running, setRunning] = useState(false);

  const run = async () => {
    setRunning(true);
    try {
      await state.save();
      setResolved(await modelTypesApi.userResolve(
        identity, modelKey, action || undefined));
    } catch (e) {
      toastError(describeError(e));
    } finally {
      setRunning(false);
    }
  };

  const csvField = (label: string, value: string[] | undefined,
    patch: (next: string[]) => void) => (
    <Field label={label}>
      <Input aria-label={label} value={listToCsv(value)}
        onChange={(e) => patch(csvToList(e.target.value))} />
    </Field>
  );

  return (
    <EditorShell modelKey={modelKey} state={state}
      extra={(
        <Button icon={<PlayCircleOutlined aria-hidden />}
          loading={running} onClick={() => void run()}>
          {tr('modelTypes.resolve')}
        </Button>
      )}>
      <div className="doc-model-fields">
        <Field label={tr('common.name60f6')}>
          <Input aria-label={tr('common.name60f6')} value={c.name}
            onChange={(e) => state.patch({ name: e.target.value })} />
        </Field>
        <Field label={tr('modelTypes.initialState')}>
          <Input aria-label={tr('modelTypes.initialState')}
            value={c.initialState ?? ''}
            onChange={(e) => state.patch({
              initialState: e.target.value })} />
        </Field>
        <Field label={tr('modelTypes.initialSubState')}>
          <Input aria-label={tr('modelTypes.initialSubState')}
            value={c.initialSubState ?? ''}
            onChange={(e) => state.patch({
              initialSubState: e.target.value })} />
        </Field>
        <Field label={tr('modelTypes.initialUserType')}>
          <Select aria-label={tr('modelTypes.initialUserType')}
            value={c.initialUserType ?? 'default'}
            style={{ width: '100%' }}
            options={['default', 'external', 'bot'].map((value) => ({
              value, label: value }))}
            onChange={(initialUserType) =>
              state.patch({ initialUserType })} />
        </Field>
        <Field label={tr('modelTypes.initialUserSubType')}>
          <Input aria-label={tr('modelTypes.initialUserSubType')}
            value={c.initialUserSubType ?? ''}
            onChange={(e) => state.patch({
              initialUserSubType: e.target.value })} />
        </Field>
        <Field label={tr('modelTypes.icon')}>
          <Input aria-label={tr('modelTypes.icon')}
            value={c.icon ?? ''}
            onChange={(e) => state.patch({ icon: e.target.value })} />
        </Field>
        {csvField(tr('modelTypes.memberGroups'), c.memberGroups,
          (memberGroups) => state.patch({ memberGroups }))}
        {csvField(tr('modelTypes.lookupGroups'), c.lookupGroups,
          (lookupGroups) => state.patch({ lookupGroups }))}
        <Field label={tr('modelTypes.dynamicLookupVariable')}>
          <Input aria-label={tr('modelTypes.dynamicLookupVariable')}
            value={c.dynamicLookupVariable ?? ''}
            onChange={(e) => state.patch({
              dynamicLookupVariable: e.target.value })} />
        </Field>
        {csvField(tr('modelTypes.allowedFeatures'),
          c.allowedFeatures,
          (allowedFeatures) => state.patch({ allowedFeatures }))}
        <Field label={tr('modelTypes.formsAction')}>
          <Input aria-label={tr('modelTypes.formsAction')}
            value={(c.forms ?? []).map((f) =>
              `${f.action}=${f.form.key}`).join('; ')}
            onChange={(e) => state.patch({
              forms: e.target.value.split(';')
                .map((part) => part.trim()).filter(Boolean)
                .flatMap((part) => {
                  const eq = part.indexOf('=');
                  if (eq < 0) return [];
                  return [{ action: part.slice(0, eq).trim(),
                    form: { key: part.slice(eq + 1).trim() } }];
                }),
            })} />
        </Field>
        <Field label={tr('modelTypes.actionPermissions')}>
          <Input aria-label={tr('modelTypes.actionPermissions')}
            value={(c.actionPermissions ?? []).map((entry) =>
              `${entry.action}=${entry.permissions.join(',')}`)
              .join('; ')}
            onChange={(e) => state.patch({
              actionPermissions: e.target.value.split(';')
                .map((part) => part.trim()).filter(Boolean)
                .flatMap((part) => {
                  const eq = part.indexOf('=');
                  if (eq < 0) return [];
                  return [{ action: part.slice(0, eq).trim(),
                    permissions: csvToList(part.slice(eq + 1)) }];
                }),
            })} />
        </Field>
        <Field label={tr('modelTypes.actionHandlers')}>
          <Input aria-label={tr('modelTypes.actionHandlers')}
            value={(c.actionHandlers ?? []).map((entry) =>
              `${entry.action}=${entry.type}:${entry.key}`)
              .join('; ')}
            onChange={(e) => state.patch({
              actionHandlers: e.target.value.split(';')
                .map((part) => part.trim()).filter(Boolean)
                .flatMap((part) => {
                  const eq = part.indexOf('=');
                  if (eq < 0) return [];
                  const [type, ...rest] = part.slice(eq + 1)
                    .split(':');
                  return [{ action: part.slice(0, eq).trim(),
                    type: type.trim(), key: rest.join(':').trim() }];
                }),
            })} />
        </Field>
        <Field label={tr('modelTypes.initialValues')}>
          <Input aria-label={tr('modelTypes.initialValues')}
            value={initialValuesToText(c.initialValues)}
            onChange={(e) => state.patch({
              initialValues: textToInitialValues(e.target.value),
            })} />
        </Field>
        <Field label={tr('modelTypes.restAccessible')}>
          <Input aria-label={tr('modelTypes.restAccessible')}
            value={(c.restAccessibleVariables ?? []).map((entry) =>
              `${entry.name}=${entry.values.join(',')}`).join('; ')}
            onChange={(e) => state.patch({
              restAccessibleVariables: e.target.value.split(';')
                .map((part) => part.trim()).filter(Boolean)
                .flatMap((part) => {
                  const eq = part.indexOf('=');
                  if (eq < 0) return [];
                  return [{ name: part.slice(0, eq).trim(),
                    values: csvToList(part.slice(eq + 1)) }];
                }),
            })} />
        </Field>
        {csvField(tr('modelTypes.conversationFilters'),
          c.conversationFilters,
          (conversationFilters) =>
            state.patch({ conversationFilters }))}
        {csvField(tr('modelTypes.contactFilters'), c.contactFilters,
          (contactFilters) => state.patch({ contactFilters }))}
        <Field label={tr('common.action')}>
          <Input aria-label={tr('common.action')} value={action}
            onChange={(e) => setAction(e.target.value)} />
        </Field>
      </div>
      {resolved && (
        <div style={{ marginTop: 12 }} aria-label={tr('common.result')}>
          <span className="badge">
            {String(resolved.state ?? '')} · {String(
              resolved.userType ?? '')} · {resolved.actionAllowed
              ? tr('modelTypes.actionAllowed')
              : tr('modelTypes.actionDenied')}
          </span>
          <div className="muted" style={{ marginTop: 6 }}>
            {(resolved.groups as string[] | undefined)?.join(', ')}
          </div>
        </div>
      )}
    </EditorShell>
  );
}
