import { t as tr } from '../i18n';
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
      <div className="identity-popover" aria-label={tr('identity.signIn')}>
        <div className="field">
          <label htmlFor="login-hint">{tr('identity.emailOrganization')}</label>
          <input id="login-hint" aria-label={tr('identity.emailOrOrganization')}
            placeholder={tr('identity.nameCompanyCom')}
            value={hint} onChange={(e) => setHint(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter') {
                startLogin(window.location.pathname, hint);
              }
            }} />
        </div>
        <button type="button" className="btn" aria-label={tr('identity.continueSignIn')}
          disabled={!session.bffLogin}
          onClick={() => startLogin(window.location.pathname, hint)}>
          <LoginOutlined aria-hidden /> {tr('identity.signIn')}
        </button>
        {session.samlLogin && (
          <button type="button" className="btn secondary" aria-label={tr('identity.sAMLSignIn')}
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
            aria-label={tr('identity.signIn')}
            title={tr('identity.signIn')}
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
    <div className="identity-popover" aria-label={tr('identity.signInIdentity')}>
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
        className="btn secondary"
        aria-label={tr('identity.signOut')}
        title={tr('identity.signOut')}
        onClick={() => void logout()}
      >
        <LogoutOutlined aria-hidden /> {tr('identity.signOut')}
      </button>
    </div>
  ) : (
    <div className="identity-popover" aria-label={tr('identity.aPICallerIdentity')}>
      <div className="field">
        <label htmlFor="tenant">{tr('common.tenant')}</label>
        <input id="tenant" aria-label={tr('common.tenant')} placeholder={tr('common.tenant')}
          value={identity.tenant} onChange={(e) => set({ tenant: e.target.value })} />
      </div>
      <div className="field">
        <label htmlFor="user">{tr('common.user')}</label>
        <input id="user" aria-label={tr('common.user')} placeholder={tr('common.user')}
          value={identity.user} onChange={(e) => set({ user: e.target.value })} />
      </div>
      <div className="field">
        <label htmlFor="groups">{tr('common.groups')}</label>
        <input id="groups" aria-label={tr('common.groups')} placeholder={tr('identity.groupAGroupB')}
          value={identity.groups} onChange={(e) => set({ groups: e.target.value })} />
      </div>
    </div>
  );

  return (
    <div className="identity">
      <Popover content={form} trigger="click" placement="bottomRight"
        open={open} onOpenChange={setOpen}>
        <button type="button" className="identity-avatar"
          aria-label={tr('identity.identity', [label])} aria-haspopup="dialog"
          aria-expanded={open} title={label}>
          <span aria-hidden>{initial}</span>
          <span aria-hidden
            className={`status-dot ${ready ? 'clean' : 'new'} identity-dot`} />
        </button>
      </Popover>
    </div>
  );
}
