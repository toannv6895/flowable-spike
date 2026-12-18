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
        <Field label="Tên">
          <Input aria-label="Tên" value={c.name}
            onChange={(e) => state.patch({ name: e.target.value })} />
        </Field>
        <Field label="Validate read in parent">
          <Switch aria-label="Validate read in parent"
            checked={Boolean(c.validateReadPermissionInParent)}
            onChange={(v) => state.patch({
              validateReadPermissionInParent: v,
            })} />
        </Field>
        <Field label="Validate write in parent">
          <Switch aria-label="Validate write in parent"
            checked={Boolean(c.validateWritePermissionInParent)}
            onChange={(v) => state.patch({
              validateWritePermissionInParent: v,
            })} />
        </Field>
        <Field label="Validate delete in parent">
          <Switch aria-label="Validate delete in parent"
            checked={Boolean(c.validateDeletePermissionInParent)}
            onChange={(v) => state.patch({
              validateDeletePermissionInParent: v,
            })} />
        </Field>
      </div>

      <Segmented aria-label="Scope" style={{ marginTop: 12 }}
        value={scope} onChange={(v) => setScope(String(v))}
        options={PERMISSION_SCOPES.map((s) => ({
          value: s, label: s[0].toUpperCase() + s.slice(1),
        }))} />

      <div className="security-matrix-wrap">
        <table className="security-matrix">
          <thead>
            <tr>
              <th aria-label="Permission" />
              {RELATIONS.map((relation) => (
                <th key={relation}>
                  <Checkbox aria-label={`Tất cả ${relation}`}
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
