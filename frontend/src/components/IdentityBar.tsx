import { t as tr } from '../i18n';
import { useEffect, useState } from 'react';
import { Popover } from 'antd';
import {
  ApartmentOutlined, LoginOutlined, LogoutOutlined, MailOutlined,
} from '@ant-design/icons';
import { Identity } from '../api/types';
import {
  IdentitySession,
  logout,
  startLogin,
  startSamlLogin,
} from '../api/identitySession';
import { assignmentApi } from './assignment/api';
import { Btn, TextField } from '../ui';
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
  // Tên hiển thị của nhóm: session chỉ có mã thô, danh bạ nhóm
  // (assignment options -> /api/identity/groups) có label. Nạp lười
  // khi mở popover; không có label/lỗi thì chip giữ mã như cũ.
  const [groupLabels, setGroupLabels] = useState<Record<string, string>>({});
  const sessionGroups = oidc && session.authenticated
    ? session.groups : [];
  const groupsKey = sessionGroups.join(',');
  useEffect(() => {
    if (!open || !groupsKey) return undefined;
    let cancelled = false;
    assignmentApi.options(identity, 'group')
      .then((options) => {
        if (cancelled) return;
        const labels: Record<string, string> = {};
        for (const option of options) {
          if (option.key && option.label
            && option.label !== option.key) {
            labels[option.key] = option.label;
          }
        }
        setGroupLabels(labels);
      })
      .catch(() => { /* chip giữ mã nhóm */ });
    return () => { cancelled = true; };
    // identity đổi mỗi render ở host; chỉ nạp lại khi mở/đổi nhóm.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, groupsKey]);
  if (oidc && !session.authenticated) {
    const loginForm = (
      <div className="identity-popover" aria-label={tr('identity.signIn')}
        style={{
          width: 280, maxWidth: 'calc(100vw - 32px)',
          display: 'flex', flexDirection: 'column', gap: 12,
        }}>
        <strong style={{ fontSize: 15, lineHeight: 1.4 }}>
          {tr('identity.signIn')}
        </strong>
        {/* Hai đường đăng nhập phân biệt rõ: email (chính, kèm ô nhập)
            và tổ chức (phụ, sau divider) — icon/nhãn/gợi ý khác nhau. */}
        <div style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
          <div className="field" style={{ marginBottom: 0 }}>
            <label htmlFor="login-hint">{tr('identity.emailOrganization')}</label>
            <TextField id="login-hint" aria-label={tr('identity.emailOrOrganization')}
              placeholder={tr('identity.nameCompanyCom')}
              autoComplete="email" autoFocus
              style={{ height: 40, marginTop: 4 }}
              value={hint} onChange={(e) => setHint(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Enter' && session.bffLogin) {
                  startLogin(window.location.pathname, hint);
                }
              }} />
          </div>
          <Btn variant="primary" type="button"
            aria-label={tr('identity.continueWithEmail')}
            disabled={!session.bffLogin}
            style={{
              minHeight: 40, width: '100%', marginTop: 8,
              display: 'inline-flex', alignItems: 'center',
              justifyContent: 'center', gap: 8,
            }}
            onClick={() => startLogin(window.location.pathname, hint)}>
            <MailOutlined aria-hidden /> {tr('identity.continueWithEmail')}
          </Btn>
          <span className="muted" style={{ fontSize: 12, lineHeight: 1.4 }}>
            {session.bffLogin
              ? tr('identity.emailSignInHint')
              : tr('identity.signInUnavailable')}
          </span>
        </div>
        {session.samlLogin && (
          <>
            <div aria-hidden style={{
              display: 'flex', alignItems: 'center', gap: 10,
            }}>
              <span style={{
                flex: 1, borderTop: '1px solid var(--border)',
              }} />
              <span className="muted" style={{ fontSize: 12, lineHeight: 1.4 }}>
                {tr('identity.or')}
              </span>
              <span style={{
                flex: 1, borderTop: '1px solid var(--border)',
              }} />
            </div>
            <div style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
              <Btn variant="secondary" type="button"
                aria-label={tr('identity.organizationSignIn')}
                style={{
                  minHeight: 40, width: '100%',
                  display: 'inline-flex', alignItems: 'center',
                  justifyContent: 'center', gap: 8,
                }}
                onClick={() => startSamlLogin(window.location.pathname)}>
                <ApartmentOutlined aria-hidden />
                {tr('identity.organizationSignIn')}
              </Btn>
              <span className="muted" style={{ fontSize: 12, lineHeight: 1.4 }}>
                {tr('identity.organizationSignInHint')}
              </span>
            </div>
          </>
        )}
      </div>
    );
    return (
      <div className="identity">
        <Popover content={loginForm} trigger="click" placement="bottomRight"
          open={open} onOpenChange={setOpen}>
          <Btn variant="ghost"
            type="button"
            className="identity-avatar"
            aria-label={tr('identity.signIn')}
            title={tr('identity.signIn')}
            aria-haspopup="dialog"
            aria-expanded={open}
            style={{
              width: 'auto', height: 36, borderRadius: 999,
              padding: '0 12px', gap: 6, whiteSpace: 'nowrap',
            }}
          >
            <LoginOutlined aria-hidden />
            <span>{tr('identity.signIn')}</span>
          </Btn>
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

  const ellipsis = {
    display: 'block', overflow: 'hidden',
    textOverflow: 'ellipsis', whiteSpace: 'nowrap',
  } as const;
  const form = oidc ? (
    <div className="identity-popover" aria-label={tr('identity.signInIdentity')}
      style={{
        width: 280, maxWidth: 'calc(100vw - 32px)',
        display: 'flex', flexDirection: 'column', gap: 12,
      }}>
      <div style={{
        display: 'flex', alignItems: 'center', gap: 12, minWidth: 0,
      }}>
        <span aria-hidden style={{
          width: 40, height: 40, borderRadius: '50%', flexShrink: 0,
          display: 'inline-flex', alignItems: 'center',
          justifyContent: 'center', fontWeight: 700, fontSize: 16,
          background: 'var(--ds-primary-tint, var(--surface))',
          color: 'var(--accent)', position: 'relative',
        }}>
          {initial}
          <span className="status-dot clean" style={{
            position: 'absolute', right: 0, bottom: 0,
          }} />
        </span>
        <div style={{ minWidth: 0, flex: '1 1 auto' }}>
          <strong style={{ ...ellipsis, fontSize: 15, lineHeight: 1.4 }}>
            {session?.name || session?.userId}
          </strong>
          {session?.email && (
            <span className="muted" style={{ ...ellipsis, lineHeight: 1.4 }}>
              {session.email}
            </span>
          )}
          <span className="muted" style={{
            ...ellipsis, fontSize: 12, lineHeight: 1.4,
          }}>
            {tr('identity.signedInAs')}
            {identity.tenant ? ` · ${identity.tenant}` : ''}
          </span>
        </div>
      </div>
      {session && session.groups.length > 0 && (
        <div style={{
          display: 'flex', flexDirection: 'column', gap: 6,
        }}>
          <span className="muted" style={{ fontSize: 12, lineHeight: 1.4 }}>
            {tr('common.groups')}
          </span>
          <div style={{ display: 'flex', flexWrap: 'wrap', gap: 4 }}>
          {session.groups.map((group) => (
            <span key={group}
              title={groupLabels[group] ? group : undefined}
              style={{
                display: 'inline-flex', alignItems: 'center',
                minHeight: 20, padding: '0 8px', borderRadius: 999,
                border: '1px solid var(--border)', fontSize: 12,
                lineHeight: 1.4, maxWidth: '100%',
                overflow: 'hidden', textOverflow: 'ellipsis',
                whiteSpace: 'nowrap',
              }}>{groupLabels[group] ?? group}</span>
          ))}
          </div>
        </div>
      )}
      <div style={{ borderTop: '1px solid var(--border)' }} />
      <Btn variant="secondary"
        type="button"
       
        aria-label={tr('identity.signOut')}
        title={tr('identity.signOut')}
        style={{
          minHeight: 40, width: '100%',
          display: 'inline-flex', alignItems: 'center',
          justifyContent: 'center', gap: 8,
        }}
        onClick={() => void logout()}
      >
        <LogoutOutlined aria-hidden /> {tr('identity.signOut')}
      </Btn>
    </div>
  ) : (
    <div className="identity-popover" aria-label={tr('identity.aPICallerIdentity')}
      style={{ width: 280, maxWidth: 'calc(100vw - 32px)' }}>
      <div className="field" style={{ marginBottom: 12 }}>
        <label htmlFor="tenant">{tr('common.tenant')}</label>
        <TextField id="tenant" aria-label={tr('common.tenant')} placeholder={tr('common.tenant')}
          value={identity.tenant} onChange={(e) => set({ tenant: e.target.value })} />
      </div>
      <div className="field" style={{ marginBottom: 12 }}>
        <label htmlFor="user">{tr('common.user')}</label>
        <TextField id="user" aria-label={tr('common.user')} placeholder={tr('common.user')}
          value={identity.user} onChange={(e) => set({ user: e.target.value })} />
      </div>
      <div className="field" style={{ marginBottom: 0 }}>
        <label htmlFor="groups">{tr('common.groups')}</label>
        <TextField id="groups" aria-label={tr('common.groups')} placeholder={tr('identity.groupAGroupB')}
          value={identity.groups} onChange={(e) => set({ groups: e.target.value })} />
      </div>
    </div>
  );

  return (
    <div className="identity">
      <Popover content={form} trigger="click" placement="bottomRight"
        open={open} onOpenChange={setOpen}>
        <Btn variant="ghost" type="button" className="identity-avatar"
          aria-label={tr('identity.identity', [label])} aria-haspopup="dialog"
          aria-expanded={open} title={label}
          style={{ width: 36, height: 36, flexShrink: 0 }}>
          <span aria-hidden>{initial}</span>
          <span aria-hidden
            className={`status-dot ${ready ? 'clean' : 'new'} identity-dot`} />
        </Btn>
      </Popover>
    </div>
  );
}
