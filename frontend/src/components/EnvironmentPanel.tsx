import { fetchWithTimeout } from '../api/http';
import { t as tr } from '../i18n';
import { useCallback, useEffect, useState } from 'react';
import { Identity } from '../api/types';
import { csrfHeaders } from '../api/identitySession';
import { toastError, toastSuccess } from './ui';
import { Btn, CheckboxField, TextAreaField, TextField } from '../ui';

// Deployment environment (dev/test/prod subdomain + SSO per
// environment): the banner shows which environment this host is;
// the admin panel registers environments and their OIDC client.
// The client secret is write-only: the form sends it once and the
// API only ever returns whether one is configured.

interface CurrentEnvironment {
  routingActive: boolean;
  resolved: boolean;
  envKey?: string;
  displayName?: string | null;
  host?: string;
  production?: boolean;
}

export function EnvironmentBanner() {
  const [current, setCurrent] = useState<CurrentEnvironment | null>(
    null);
  useEffect(() => {
    let alive = true;
    fetchWithTimeout('/api/identity/environment/current', {
      credentials: 'same-origin',
    })
      .then((r) => (r.ok ? r.json() : null))
      .then((body) => {
        if (alive && body) setCurrent(body as CurrentEnvironment);
      })
      .catch(() => undefined);
    return () => {
      alive = false;
    };
  }, []);
  if (!current?.resolved) return null;
  const label = current.displayName || current.envKey || '';
  const kind = current.production
    ? 'prod'
    : current.envKey === 'test'
      ? 'test'
      : 'dev';
  return (
    <span
      className={`env-banner env-banner-${kind}`}
      data-region="shell.environment"
      title={current.host}
      role="status"
      aria-label={`${tr('environment.current')}: ${label}`}
    >
      {label}
    </span>
  );
}

interface EnvironmentRow {
  envKey: string;
  displayName?: string | null;
  hostPrefix: string;
  baseDomain: string;
  host: string;
  production: boolean;
  enabled: boolean;
  oidcIssuer?: string | null;
  oidcClientId?: string | null;
  clientSecretConfigured: boolean;
  oidcRedirectUri?: string | null;
  oidcScopes?: string | null;
  oidcAudience?: string | null;
  roleMapping: Record<string, string[]>;
  accessGroups: string[];
  adminGroups: string[];
  version: number;
  lastTest?: { ok: boolean; detail?: string } | null;
}

const EMPTY = {
  envKey: '', displayName: '', hostPrefix: '', baseDomain: '',
  production: false, enabled: true, oidcIssuer: '',
  oidcClientId: '', clientSecret: '', oidcRedirectUri: '',
  oidcScopes: 'openid profile', oidcAudience: '',
  roleMapping: '{}', accessGroups: '', adminGroups: '',
};

async function call<T>(identity: Identity, path: string,
  init: RequestInit = {}): Promise<T> {
  const response = await fetchWithTimeout(
    `/api/identity/admin/environments${path}`, {
      ...init,
      credentials: 'same-origin',
      headers: {
        'X-Tenant': identity.tenant || 'default',
        'X-User': identity.user || 'anonymous',
        ...(identity.groups
          ? { 'X-Groups': identity.groups }
          : {}),
        ...csrfHeaders(),
        ...(init.body
          ? { 'Content-Type': 'application/json' }
          : {}),
      },
    });
  const text = await response.text();
  const body = text ? JSON.parse(text) : null;
  if (!response.ok) {
    throw new Error(body?.message ?? `HTTP ${response.status}`);
  }
  return body as T;
}

const splitGroups = (value: string): string[] =>
  value.split(',').map((g) => g.trim()).filter(Boolean);

export function EnvironmentAdminPanel(
  { identity }: { identity: Identity }) {
  const [rows, setRows] = useState<EnvironmentRow[]>([]);
  const [form, setForm] = useState({ ...EMPTY });
  const [busy, setBusy] = useState(false);

  const load = useCallback(async () => {
    try {
      setRows(await call<EnvironmentRow[]>(identity, ''));
    } catch {
      setRows([]);
    }
  }, [identity]);

  useEffect(() => {
    void load();
  }, [load]);

  const set = (key: string, value: string | boolean) =>
    setForm((f) => ({ ...f, [key]: value }));

  const edit = (row: EnvironmentRow) => setForm({
    envKey: row.envKey,
    displayName: row.displayName ?? '',
    hostPrefix: row.hostPrefix,
    baseDomain: row.baseDomain,
    production: row.production,
    enabled: row.enabled,
    oidcIssuer: row.oidcIssuer ?? '',
    oidcClientId: row.oidcClientId ?? '',
    clientSecret: '',
    oidcRedirectUri: row.oidcRedirectUri ?? '',
    oidcScopes: row.oidcScopes ?? 'openid profile',
    oidcAudience: row.oidcAudience ?? '',
    roleMapping: JSON.stringify(row.roleMapping ?? {}, null, 2),
    accessGroups: (row.accessGroups ?? []).join(', '),
    adminGroups: (row.adminGroups ?? []).join(', '),
  });

  const run = async (action: () => Promise<void>) => {
    setBusy(true);
    try {
      await action();
      await load();
    } catch (error) {
      toastError(error instanceof Error ? error.message : '');
    } finally {
      setBusy(false);
    }
  };

  const save = () => run(async () => {
    let roleMapping: Record<string, string[]>;
    try {
      roleMapping = JSON.parse(form.roleMapping || '{}');
    } catch {
      throw new Error(tr('environment.roleMappingInvalid'));
    }
    await call(identity, `/${encodeURIComponent(form.envKey)}`, {
      method: 'PUT',
      body: JSON.stringify({
        displayName: form.displayName || null,
        hostPrefix: form.hostPrefix || null,
        baseDomain: form.baseDomain,
        production: form.production,
        enabled: form.enabled,
        oidcIssuer: form.oidcIssuer || null,
        oidcClientId: form.oidcClientId || null,
        clientSecret: form.clientSecret || null,
        clientSecretClear: false,
        oidcRedirectUri: form.oidcRedirectUri || null,
        oidcScopes: form.oidcScopes || null,
        oidcAudience: form.oidcAudience || null,
        roleMapping,
        accessGroups: splitGroups(form.accessGroups),
        adminGroups: splitGroups(form.adminGroups),
        expectedVersion: null,
      }),
    });
    setForm((f) => ({ ...f, clientSecret: '' }));
    toastSuccess(tr('environment.saved'));
  });

  return (
    <div className="environment-admin"
      data-region="identity-admin.environments">
      <h3>{tr('environment.title')}</h3>
      {rows.length === 0 ? (
        <p className="muted">{tr('environment.empty')}</p>
      ) : (
        <ul className="environment-list">
          {rows.map((row) => (
            <li key={row.envKey} className="environment-row">
              <span className={`env-banner env-banner-${
                row.production ? 'prod'
                  : row.envKey === 'test' ? 'test' : 'dev'}`}>
                {row.displayName || row.envKey}
              </span>
              <span>{row.host}</span>
              <span className="muted">
                {row.enabled
                  ? tr('environment.enabled')
                  : tr('environment.disabled')}
                {row.clientSecretConfigured
                  ? ` · ${tr('environment.secretConfigured')}`
                  : ''}
                {row.lastTest
                  ? ` · ${row.lastTest.ok
                    ? tr('environment.testOk')
                    : tr('environment.testFailed')}`
                  : ''}
              </span>
              <Btn size="sm" disabled={busy}
                onClick={() => edit(row)}>
                {tr('common.edit')}
              </Btn>
              <Btn size="sm" disabled={busy}
                onClick={() => void run(async () => {
                  const result = await call<{
                    ok: boolean; detail?: string;
                  }>(identity,
                    `/${encodeURIComponent(row.envKey)}/test`,
                    { method: 'POST' });
                  if (result.ok) {
                    toastSuccess(tr('environment.testOk'));
                  } else {
                    toastError(result.detail
                      ?? tr('environment.testFailed'));
                  }
                })}>
                {tr('environment.testConnection')}
              </Btn>
              <Btn size="sm" variant="danger" disabled={busy}
                onClick={() => void run(async () => {
                  await call(identity,
                    `/${encodeURIComponent(row.envKey)}`,
                    { method: 'DELETE' });
                  toastSuccess(tr('environment.deleted'));
                })}>
                {tr('common.delete')}
              </Btn>
            </li>
          ))}
        </ul>
      )}
      <div className="environment-form">
        <TextField label={tr('environment.envKey')}
          value={form.envKey} placeholder="dev / test / prod"
          onChange={(e) => set('envKey', e.target.value)} />
        <TextField label={tr('common.name60f6')}
          value={form.displayName}
          onChange={(e) => set('displayName', e.target.value)} />
        <TextField label={tr('environment.hostPrefix')}
          value={form.hostPrefix}
          onChange={(e) => set('hostPrefix', e.target.value)} />
        <TextField label={tr('environment.baseDomain')}
          value={form.baseDomain} placeholder="example.com"
          onChange={(e) => set('baseDomain', e.target.value)} />
        <TextField label={tr('identity.issuer')}
          value={form.oidcIssuer} placeholder="https://…"
          onChange={(e) => set('oidcIssuer', e.target.value)} />
        <TextField label={tr('common.clientID')}
          value={form.oidcClientId}
          onChange={(e) => set('oidcClientId', e.target.value)} />
        <TextField label={tr('environment.clientSecret')}
          type="password" value={form.clientSecret}
          hint={tr('environment.clientSecretHint')}
          onChange={(e) => set('clientSecret', e.target.value)} />
        <TextField label={tr('identity.redirectURI')}
          value={form.oidcRedirectUri}
          onChange={(e) => set('oidcRedirectUri',
            e.target.value)} />
        <TextField label={tr('identity.scopes')}
          value={form.oidcScopes}
          onChange={(e) => set('oidcScopes', e.target.value)} />
        <TextField label={tr('common.audience')}
          value={form.oidcAudience}
          onChange={(e) => set('oidcAudience', e.target.value)} />
        <TextField label={tr('environment.accessGroups')}
          value={form.accessGroups}
          onChange={(e) => set('accessGroups', e.target.value)} />
        <TextField label={tr('environment.adminGroups')}
          value={form.adminGroups}
          onChange={(e) => set('adminGroups', e.target.value)} />
        <TextAreaField label={tr('environment.roleMapping')}
          value={form.roleMapping}
          onChange={(e) => set('roleMapping', e.target.value)} />
        <CheckboxField label={tr('environment.production')}
          checked={form.production}
          onChange={(e) => set('production', e.target.checked)} />
        <CheckboxField label={tr('environment.enabled')}
          checked={form.enabled}
          onChange={(e) => set('enabled', e.target.checked)} />
        <Btn variant="primary" disabled={busy || !form.envKey}
          onClick={() => void save()}>
          {tr('common.save')}
        </Btn>
      </div>
    </div>
  );
}
