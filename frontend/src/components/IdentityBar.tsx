import { Identity } from '../api/types';

interface Props {
  identity: Identity;
  onChange: (identity: Identity) => void;
}

/** Identity gọn trên header: placeholder + aria-label thay label trên,
 * mọi input cao 36px thẳng hàng với brand/nav. */
export function IdentityBar({ identity, onChange }: Props) {
  const set = (patch: Partial<Identity>) => onChange({ ...identity, ...patch });
  return (
    <div className="identity" aria-label="Danh tính gọi API">
      <input id="tenant" aria-label="Tenant" title="Tenant" placeholder="Tenant"
        value={identity.tenant} onChange={(e) => set({ tenant: e.target.value })} />
      <input id="user" aria-label="User" title="User" placeholder="User"
        value={identity.user} onChange={(e) => set({ user: e.target.value })} />
      <input id="groups" aria-label="Groups" title="Groups" placeholder="Groups"
        value={identity.groups} onChange={(e) => set({ groups: e.target.value })} />
    </div>
  );
}
