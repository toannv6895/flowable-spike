import { Identity } from '../api/types';

interface Props {
  identity: Identity;
  onChange: (identity: Identity) => void;
}

export function IdentityBar({ identity, onChange }: Props) {
  const set = (patch: Partial<Identity>) => onChange({ ...identity, ...patch });
  return (
    <div className="identity" aria-label="Danh tính gọi API">
      <div className="field">
        <label htmlFor="tenant">Tenant</label>
        <input id="tenant" value={identity.tenant} onChange={(e) => set({ tenant: e.target.value })} />
      </div>
      <div className="field">
        <label htmlFor="user">User</label>
        <input id="user" value={identity.user} onChange={(e) => set({ user: e.target.value })} />
      </div>
      <div className="field">
        <label htmlFor="groups">Groups</label>
        <input
          id="groups"
          value={identity.groups}
          placeholder="finance,sales"
          onChange={(e) => set({ groups: e.target.value })}
        />
      </div>
    </div>
  );
}
