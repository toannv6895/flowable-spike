import { t as tr } from '../../i18n';
import { Btn, TextField } from '../../ui';
import { CloseOutlined } from '@ant-design/icons';
import { useState } from 'react';
import { CmmnCaseRole, formatCaseRoles, parseCaseRoles } from './model';

/**
 * Case roles as labelled rows (role name + groups) instead of exposing
 * the stored "role: group; role" text syntax in a raw textarea. The
 * stored string format is unchanged (formatCaseRoles/parseCaseRoles).
 */
export function CaseRolesEditor({ value, onChange }: {
  value: string | undefined;
  onChange: (value: string | undefined) => void;
}) {
  // Local rows so a just-added blank role stays editable; only named
  // roles are written back to the stored string.
  const [draft, setDraft] = useState<CmmnCaseRole[] | null>(null);
  const roles = draft ?? parseCaseRoles(value);
  const update = (next: CmmnCaseRole[]) => {
    setDraft(next);
    onChange(formatCaseRoles(next.filter((r) => r.name.trim())));
  };
  return (
    <div className="case-roles-editor">
      {roles.map((role, index) => (
        <div className="case-roles-row" key={index}>
          <TextField size="sm" aria-label={tr('cmmn.roleName')}
            placeholder={tr('cmmn.roleName')}
            value={role.name}
            onChange={(e) => update(roles.map((r, i) => (i === index
              ? { ...r, name: e.target.value } : r)))}  />
          <TextField size="sm" aria-label={tr('cmmn.roleGroups')}
            placeholder={tr('cmmn.roleGroups')}
            value={role.groups.join(', ')}
            onChange={(e) => update(roles.map((r, i) => (i === index
              ? {
                ...r,
                groups: e.target.value.split(',')
                  .map((g) => g.trim()).filter(Boolean),
              } : r)))}  />
          <Btn variant="ghost" size="sm" className="assignment-clear"
            aria-label={`${tr('common.delete')} ${role.name}`}
            title={tr('common.delete')}
            onClick={() => update(roles.filter((_, i) => i !== index))}>
            <CloseOutlined aria-hidden />
          </Btn>
        </div>
      ))}
      <Btn variant="secondary" size="sm" className="builder-mini"
        onClick={() => update([...roles, { name: '', groups: [] }])}>
        {tr('cmmn.addCaseRole')}
      </Btn>
    </div>
  );
}
