import { useState } from 'react';
import { Popover } from 'antd';
import { LoginOutlined, LogoutOutlined } from '@ant-design/icons';
import { Identity } from '../api/types';
import {
  IdentitySession,
  logout,
  startLogin,
  startSamlLogin,
} from '../api/identitySession';

interface Props {
  identity: Identity;
  onChange: (identity: Identity) => void;
  /** BFF session state; null/undefined = dev-header stand-in. */
  session?: IdentitySession | null;
}

/**
 * Identity gọn header: avatar + chấm trạng thái.
 * - dev-header: sửa tenant/user/groups trong popover (stand-in cũ).
 * - oidc + session: read-only name/email/user/tenant/groups + logout.
 * - oidc chưa login: nút login (redirect IdP qua BFF).
 */
export function IdentityBar({ identity, onChange, session }: Props) {
  const [open, setOpen] = useState(false);
  const set = (patch: Partial<Identity>) => onChange({ ...identity, ...patch });
  const oidc = session?.mode === 'oidc';

  const [hint, setHint] = useState('');
  if (oidc && !session.authenticated) {
    const loginForm = (
      <div className="identity-popover" aria-label="Đăng nhập">
        <div className="field">
          <label htmlFor="login-hint">Email / tổ chức</label>
          <input id="login-hint" aria-label="Email hoặc tổ chức"
            placeholder="name@company.com"
            value={hint} onChange={(e) => setHint(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter') {
                startLogin(window.location.pathname, hint);
              }
            }} />
        </div>
        <button type="button" aria-label="Tiếp tục đăng nhập"
          disabled={!session.bffLogin}
          onClick={() => startLogin(window.location.pathname, hint)}>
          <LoginOutlined aria-hidden /> Đăng nhập
        </button>
        {session.samlLogin && (
          <button type="button" aria-label="Đăng nhập SAML"
            onClick={() => startSamlLogin(window.location.pathname)}>
            <LoginOutlined aria-hidden /> SAML
          </button>
        )}
      </div>
    );
    return (
      <div className="identity">
        <Popover content={loginForm} trigger="click" placement="bottomRight"
          open={open} onOpenChange={setOpen}>
          <button
            type="button"
            className="identity-avatar"
            aria-label="Đăng nhập"
            title="Đăng nhập"
            aria-haspopup="dialog"
            aria-expanded={open}
          >
            <LoginOutlined aria-hidden />
            <span aria-hidden className="status-dot new identity-dot" />
          </button>
        </Popover>
      </div>
    );
  }

  const ready = oidc
    ? Boolean(session?.authenticated)
    : Boolean(identity.tenant.trim() && identity.user.trim());
  const displayName = oidc
    ? session?.name || session?.userId || identity.user
    : identity.user;
  const label = `${displayName || 'User'} · ${identity.tenant || 'Tenant'}`;
  const initial = ((displayName || '?').trim()[0] ?? '?').toUpperCase();

  const form = oidc ? (
    <div className="identity-popover" aria-label="Danh tính đăng nhập">
      <div className="field">
        <span>{session?.name || session?.userId}</span>
        {session?.email && <span className="muted">{session.email}</span>}
      </div>
      <div className="field">
        <span className="muted">
          {session?.userId} · {session?.tenantId}
        </span>
        <span className="muted">{session?.groups.join(', ')}</span>
      </div>
      <button
        type="button"
        aria-label="Đăng xuất"
        title="Đăng xuất"
        onClick={() => void logout()}
      >
        <LogoutOutlined aria-hidden /> Đăng xuất
      </button>
    </div>
  ) : (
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
