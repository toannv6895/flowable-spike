import { useState } from 'react';
import { Popover } from 'antd';
import { Identity } from '../api/types';

interface Props {
  identity: Identity;
  onChange: (identity: Identity) => void;
}

/** Identity gọn header: avatar + chấm trạng thái, sửa tenant/user/groups
 * trong popover (stand-in OIDC, không mất khả năng sửa). */
export function IdentityBar({ identity, onChange }: Props) {
  const [open, setOpen] = useState(false);
  const set = (patch: Partial<Identity>) => onChange({ ...identity, ...patch });
  const ready = Boolean(identity.tenant.trim() && identity.user.trim());
  const label = `${identity.user || 'User'} · ${identity.tenant || 'Tenant'}`;
  const initial = (identity.user.trim()[0] ?? '?').toUpperCase();

  const form = (
    <div className="identity-popover" aria-label="Danh tính gọi API">
      <div className="field">
        <label htmlFor="tenant">Tenant</label>
        <input id="tenant" aria-label="Tenant" placeholder="Tenant"
          value={identity.tenant} onChange={(e) => set({ tenant: e.target.value })} />
      </div>
      <div className="field">
        <label htmlFor="user">User</label>
        <input id="user" aria-label="User" placeholder="User"
          value={identity.user} onChange={(e) => set({ user: e.target.value })} />
      </div>
      <div className="field">
        <label htmlFor="groups">Groups</label>
        <input id="groups" aria-label="Groups" placeholder="group-a,group-b"
          value={identity.groups} onChange={(e) => set({ groups: e.target.value })} />
      </div>
    </div>
  );

  return (
    <div className="identity">
      <Popover content={form} trigger="click" placement="bottomRight"
        open={open} onOpenChange={setOpen}>
        <button type="button" className="identity-avatar"
          aria-label={`Danh tính: ${label}`} aria-haspopup="dialog"
          aria-expanded={open} title={label}>
          <span aria-hidden>{initial}</span>
          <span aria-hidden
            className={`status-dot ${ready ? 'clean' : 'new'} identity-dot`} />
        </button>
      </Popover>
    </div>
  );
}
