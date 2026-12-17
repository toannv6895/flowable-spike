import { useCallback, useEffect, useState } from 'react';
import {
  ApiOutlined, CheckCircleOutlined, CloseCircleOutlined,
  KeyOutlined, ReloadOutlined, RocketOutlined, RollbackOutlined,
  SafetyCertificateOutlined, SaveOutlined,
} from '@ant-design/icons';
import { Identity } from '../api/types';
import { csrfHeaders } from '../api/identitySession';
import { IconBtn, toastError, toastSuccess } from './ui';

type Settings = Record<string, string | boolean | null>;
interface Check { name: string; ok: boolean; detail?: string }
interface View {
  tenantId: string; draft: Settings; active: Settings | null;
  source: string; runtimeSource: string; status: string;
  version: number; hasPrevious: boolean;
  lastTest?: { ok: boolean; checks: Check[] } | null;
}
interface Audit { id: number; action: string; actor: string; detail?: string; createdAt: string }

const PRESETS = ['generic', 'entra', 'keycloak', 'okta', 'wso2', 'cognito'];
const FIELDS: { key: string; label: string; ph?: string }[] = [
  { key: 'issuerUri', label: 'Issuer', ph: 'https://…' },
  { key: 'discoveryUri', label: 'Discovery' },
  { key: 'clientId', label: 'Client ID' },
  { key: 'clientSecretRef', label: 'Secret ref', ph: 'secret://…' },
  { key: 'redirectUri', label: 'Redirect URI' },
  { key: 'postLogoutRedirectUri', label: 'Post-logout URI' },
  { key: 'scopes', label: 'Scopes', ph: 'openid profile email' },
  { key: 'defaultTenant', label: 'Default tenant' },
  { key: 'audience', label: 'Audience' },
  { key: 'jwkSetUri', label: 'JWKS URI' },
  { key: 'authorizationUri', label: 'Authorization URI' },
  { key: 'tokenUri', label: 'Token URI' },
  { key: 'userInfoUri', label: 'UserInfo URI' },
  { key: 'endSessionUri', label: 'End-session URI' },
  { key: 'introspectionUri', label: 'Introspection URI' },
];
const CLAIMS: { key: string; label: string }[] = [
  { key: 'userClaim', label: 'User' },
  { key: 'groupsClaim', label: 'Groups' },
  { key: 'rolesClaim', label: 'Roles' },
  { key: 'tenantClaim', label: 'Tenant' },
  { key: 'nameClaim', label: 'Name' },
  { key: 'emailClaim', label: 'Email' },
];

async function call<T>(identity: Identity, path: string,
  init: RequestInit = {}): Promise<T> {
  const response = await fetch(`/api/identity/admin/provider${path}`, {
    ...init,
    credentials: 'same-origin',
    headers: {
      'X-Tenant': identity.tenant || 'default',
      'X-User': identity.user || 'anonymous',
      ...(identity.groups ? { 'X-Groups': identity.groups } : {}),
      ...csrfHeaders(),
      ...(init.body ? { 'Content-Type': 'application/json' } : {}),
    },
  });
  const text = await response.text();
  const body = text ? JSON.parse(text) : null;
  if (!response.ok) {
    throw new Error(body?.message ?? `HTTP ${response.status}`);
  }
  return body as T;
}

export function IdentityAdminPanel({ identity }: { identity: Identity }) {
  const [view, setView] = useState<View | null>(null);
  const [form, setForm] = useState<Settings>({});
  const [checks, setChecks] = useState<Check[]>([]);
  const [audit, setAudit] = useState<Audit[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    try {
      const loaded = await call<View>(identity, '');
      setView(loaded);
      setForm({ ...loaded.draft });
      setChecks(loaded.lastTest?.checks ?? []);
      setError(null);
      setAudit(await call<Audit[]>(identity, '/audit'));
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity.tenant, identity.user, identity.groups]);

  useEffect(() => { void load(); }, [load]);

  const set = (key: string, value: string | boolean) =>
    setForm((f) => ({ ...f, [key]: value }));

  const run = async (label: string, fn: () => Promise<void>) => {
    setBusy(true);
    try {
      await fn();
      toastSuccess(label);
    } catch (e) {
      toastError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  };

  if (error) {
    return (
      <section className="card empty-state">
        <SafetyCertificateOutlined aria-hidden />
        <span>{error}</span>
        <span className="muted">admin / access-identity-admin</span>
      </section>
    );
  }
  if (!view) {
    return <section className="card empty-state">
      <SafetyCertificateOutlined aria-hidden /><span>Loading…</span>
    </section>;
  }

  const active = view.active ?? view.draft;
  const oidc = form.mode === 'oidc';

  return (
    <section className="identity-admin" aria-label="Identity provider">
      <div className="identity-admin-head">
        <h2><SafetyCertificateOutlined aria-hidden /> Identity</h2>
        <span className="org-count" title="Active">
          <span aria-hidden className="status-dot clean" />
          {String(active.preset ?? 'generic')} · {String(active.mode ?? 'dev-header')}
          {' · '}{view.source} v{view.version}
        </span>
        <span className="identity-admin-actions">
          <IconBtn label="Tải lại" disabled={busy} onClick={() => void load()}>
            <ReloadOutlined spin={busy} />
          </IconBtn>
          <IconBtn label="Lưu draft" disabled={busy} onClick={() => void run('Đã lưu draft', async () => {
            setView(await call<View>(identity, '', {
              method: 'PUT', body: JSON.stringify(form),
            }));
          })}><SaveOutlined /></IconBtn>
          <button type="button" disabled={busy || !oidc}
            onClick={() => void run('Test xong', async () => {
              const result = await call<{ ok: boolean; checks: Check[] }>(
                identity, '/test',
                { method: 'POST', body: JSON.stringify(form) });
              setChecks(result.checks);
              if (!result.ok) throw new Error('Test failed');
            })}>
            <ApiOutlined aria-hidden /> Test
          </button>
          <button type="button" className="primary" disabled={busy}
            onClick={() => void run('Đã activate', async () => {
              const next = await call<View & { test?: { checks: Check[] } }>(
                identity, '/activate',
                { method: 'POST', body: JSON.stringify(form) });
              setView(next);
              setForm({ ...next.draft });
              setChecks(next.test?.checks ?? []);
              setAudit(await call<Audit[]>(identity, '/audit'));
            })}>
            <RocketOutlined aria-hidden /> Activate
          </button>
          <IconBtn label="Rollback" disabled={busy} onClick={() => void run('Đã rollback', async () => {
            const next = await call<View>(identity, '/rollback',
              { method: 'POST' });
            setView(next);
            setForm({ ...next.draft });
            setAudit(await call<Audit[]>(identity, '/audit'));
          })}><RollbackOutlined /></IconBtn>
        </span>
      </div>

      <div className="identity-admin-grid">
        <div className="card">
          <div className="identity-admin-row">
            <label>Mode
              <select aria-label="Mode" value={String(form.mode ?? 'dev-header')}
                onChange={(e) => set('mode', e.target.value)}>
                <option value="dev-header">dev-header</option>
                <option value="oidc">oidc</option>
              </select>
            </label>
            <label>Preset
              <select aria-label="Preset" value={String(form.preset ?? 'generic')}
                onChange={(e) => set('preset', e.target.value)}>
                {PRESETS.map((p) => <option key={p} value={p}>{p}</option>)}
              </select>
            </label>
            <label className="identity-admin-check">
              <input type="checkbox"
                checked={Boolean(form.opaqueTokenIntrospection)}
                onChange={(e) => set('opaqueTokenIntrospection', e.target.checked)} />
              Opaque introspection
            </label>
          </div>
          <div className="identity-admin-fields">
            {FIELDS.map((f) => (
              <label key={f.key}>{f.label}
                <input aria-label={f.label} placeholder={f.ph ?? ''}
                  value={String(form[f.key] ?? '')}
                  onChange={(e) => set(f.key, e.target.value)} />
              </label>
            ))}
          </div>
          <h3><KeyOutlined aria-hidden /> Claims</h3>
          <div className="identity-admin-fields claims">
            {CLAIMS.map((f) => (
              <label key={f.key}>{f.label}
                <input aria-label={`${f.label} claim`}
                  placeholder="preset"
                  value={String(form[f.key] ?? '')}
                  onChange={(e) => set(f.key, e.target.value)} />
              </label>
            ))}
          </div>
        </div>

        <div className="identity-admin-side">
          <div className="card">
            <h3>Test</h3>
            {checks.length === 0
              ? <p className="muted">—</p>
              : checks.map((c, i) => (
                <p key={`${c.name}-${i}`} className="identity-admin-checkrow">
                  {c.ok
                    ? <CheckCircleOutlined aria-hidden className="ok" />
                    : <CloseCircleOutlined aria-hidden className="no" />}
                  <strong>{c.name}</strong>
                  <span className="muted">{c.detail ?? ''}</span>
                </p>
              ))}
          </div>
          <div className="card">
            <h3>Audit</h3>
            {audit.length === 0
              ? <p className="muted">—</p>
              : audit.slice(0, 8).map((a) => (
                <p key={a.id} className="identity-admin-audit">
                  <strong>{a.action}</strong>
                  <span className="muted">{a.actor} · {a.detail ?? ''}</span>
                </p>
              ))}
          </div>
        </div>
      </div>
    </section>
  );
}
