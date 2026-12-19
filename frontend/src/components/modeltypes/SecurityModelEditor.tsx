import { t as tr } from '../../i18n';
import { useMemo, useState } from 'react';
import { Checkbox, Input, Segmented, Switch } from 'antd';
import { SafetyCertificateOutlined } from '@ant-design/icons';
import { Identity } from '../../api/types';
import { EditorShell, Field, useModelEditor } from './shared';
import {
  PERMISSION_SCOPES, RELATIONS, Relation, SecurityContent,
  normalizeMappings, permissionLabel,
} from './logic';

const RELATION_LABEL: Record<Relation, string> = {
  owner: 'Owner', assignee: 'Assignee', candidate: 'Candidate',
  participant: 'Participant', watcher: 'Watcher',
};

export function SecurityModelEditor({ identity, modelKey, modelName,
  saveTabId, onDirtyChange }: {
  identity: Identity; modelKey: string; modelName: string;
  saveTabId?: string; onDirtyChange?: (dirty: boolean) => void;
}) {
  const state = useModelEditor<SecurityContent>(
    identity, 'security', modelKey, modelName, saveTabId, onDirtyChange);
  const c = state.content;
  const [scope, setScope] = useState<string>('case');
  const mappings = useMemo(
    () => normalizeMappings(c.permissionMappings), [c.permissionMappings]);
  const rows = mappings.filter((m) => m.key.startsWith(`${scope}.`));

  const toggle = (key: string, relation: Relation, checked: boolean) => {
    state.patch({
      permissionMappings: mappings.map((m) => m.key === key
        ? {
          ...m,
          definition: {
            ...m.definition,
            permissionValues: {
              ...m.definition.permissionValues, [relation]: checked,
            },
          },
        }
        : m),
    });
  };
  const toggleColumn = (relation: Relation, checked: boolean) => {
    state.patch({
      permissionMappings: mappings.map((m) =>
        m.key.startsWith(`${scope}.`)
          ? {
            ...m,
            definition: {
              ...m.definition,
              permissionValues: {
                ...m.definition.permissionValues, [relation]: checked,
              },
            },
          }
          : m),
    });
  };

  return (
    <EditorShell icon={<SafetyCertificateOutlined aria-hidden />}
      modelKey={modelKey} state={state}>
      <div className="doc-model-fields">
        <Field label={tr('common.name60f6')}>
          <Input aria-label={tr('common.name60f6')} value={c.name}
            onChange={(e) => state.patch({ name: e.target.value })} />
        </Field>
        <Field label={tr('modelTypes.validateReadInParent')}>
          <Switch aria-label={tr('modelTypes.validateReadInParent')}
            checked={Boolean(c.validateReadPermissionInParent)}
            onChange={(v) => state.patch({
              validateReadPermissionInParent: v,
            })} />
        </Field>
        <Field label={tr('modelTypes.validateWriteInParent')}>
          <Switch aria-label={tr('modelTypes.validateWriteInParent')}
            checked={Boolean(c.validateWritePermissionInParent)}
            onChange={(v) => state.patch({
              validateWritePermissionInParent: v,
            })} />
        </Field>
        <Field label={tr('modelTypes.validateDeleteInParent')}>
          <Switch aria-label={tr('modelTypes.validateDeleteInParent')}
            checked={Boolean(c.validateDeletePermissionInParent)}
            onChange={(v) => state.patch({
              validateDeletePermissionInParent: v,
            })} />
        </Field>
      </div>

      <Segmented aria-label={tr('common.scope')} style={{ marginTop: 12 }}
        value={scope} onChange={(v) => setScope(String(v))}
        options={PERMISSION_SCOPES.map((s) => ({
          value: s, label: s[0].toUpperCase() + s.slice(1),
        }))} />

      <div className="security-matrix-wrap">
        <table className="security-matrix">
          <thead>
            <tr>
              <th aria-label={tr('modelTypes.permission')} />
              {RELATIONS.map((relation) => (
                <th key={relation}>
                  <Checkbox aria-label={tr('modelTypes.all', [relation])}
                    checked={rows.every(
                      (m) => m.definition.permissionValues[relation])}
                    onChange={(e) => toggleColumn(relation, e.target.checked)} />
                  <span>{RELATION_LABEL[relation]}</span>
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {rows.map((m) => (
              <tr key={m.key}>
                <td title={m.key}>{permissionLabel(m.key)}</td>
                {RELATIONS.map((relation) => (
                  <td key={relation}>
                    <Checkbox
                      aria-label={`${m.key} ${relation}`}
                      checked={m.definition.permissionValues[relation]}
                      onChange={(e) => toggle(m.key, relation, e.target.checked)} />
                  </td>
                ))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </EditorShell>
  );
}
