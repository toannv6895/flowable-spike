import { fetchWithTimeout } from '../api/http';
import { formatDateTime, t as tr } from '../i18n';
import { Fragment, useCallback, useEffect, useState } from 'react';
import {
  ApiOutlined, EyeOutlined, CheckCircleOutlined, ClockCircleOutlined, CloseCircleOutlined,
  KeyOutlined, LinkOutlined, LoadingOutlined, ReloadOutlined, RetweetOutlined,
  RocketOutlined, RollbackOutlined, SafetyCertificateOutlined, SaveOutlined,
  SyncOutlined, TeamOutlined, UserOutlined, WarningOutlined,
} from '@ant-design/icons';
import { Identity } from '../api/types';
import { csrfHeaders } from '../api/identitySession';
import { IconBtn, toastError, toastSuccess, toastWarning } from './ui';
import { friendlyErrorText } from './errorText';
import { AuditPanel } from './AuditPanel';
import { AccessPanel } from './AccessPanel';
import { EnvironmentAdminPanel } from './EnvironmentPanel';
import { Btn, CheckboxField, SelectField, TextAreaField, TextField } from '../ui';
type Settings = Record<string, string | boolean | null>;
interface Check { name: string; ok: boolean; detail?: string }
interface View {
  tenantId: string; draft: Settings; active: Settings | null;
  source: string; runtimeSource: string; status: string;
  version: number; hasPrevious: boolean;
  lastTest?: { ok: boolean; checks: Check[] } | null;
}
interface SyncRun {
  id: number | string; trigger: string; mode: string; status: string;
  startedAt?: string | null; finishedAt?: string | null;
  usersSeen?: number | null; groupsSeen?: number | null;
  membersSeen?: number | null; upserted?: number | null;
  tombstoned?: number | null; deprovisioned?: number | null;
  warnings?: string[] | null; error?: string | null;
}
interface SyncStatus {
  enabled: boolean; source?: string | null; tenantId?: string | null;
  running: boolean; lastRun: SyncRun | null;
  lastSuccessfulAt?: string | null; watermark?: string | null;
  counts?: { users?: number | null; groups?: number | null;
    roles?: number | null; members?: number | null } | null;
}

const shortTime = (value?: string | null): string => {
  if (!value) return '—';
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value
    : formatDateTime(date, {
      day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit',
    });
};

function SyncRunIcon({ status }: { status: string }) {
  const s = status.toLowerCase();
  if (['success', 'succeeded', 'completed', 'ok'].includes(s)) {
    return <CheckCircleOutlined aria-hidden className="identity-sync-ok" />;
  }
  if (['failed', 'error'].includes(s)) {
    return <CloseCircleOutlined aria-hidden className="identity-sync-no" />;
  }
  if (s === 'running') {
    return <LoadingOutlined aria-hidden spin className="identity-sync-warn" />;
  }
  if (['partial', 'warning', 'warnings'].includes(s)) {
    return <WarningOutlined aria-hidden className="identity-sync-warn" />;
  }
  return <ClockCircleOutlined aria-hidden className="muted" />;
}

const PRESETS = ['generic', 'entra', 'keycloak', 'okta', 'wso2', 'cognito'];
const FIELDS: { key: string; label: string; ph?: string }[] = [
  { key: 'issuerUri', get label() { return tr('identity.issuer'); }, ph: 'https://…' },
  { key: 'discoveryUri', get label() { return tr('identity.discovery'); } },
  { key: 'clientId', get label() { return tr('common.clientID'); } },
  { key: 'clientSecretRef', get label() { return tr('common.secretRef'); }, ph: 'secret://…' },
  { key: 'redirectUri', get label() { return tr('identity.redirectURI'); } },
  { key: 'postLogoutRedirectUri', get label() { return tr('identity.postLogoutURI'); } },
  { key: 'scopes', get label() { return tr('identity.scopes'); }, ph: 'openid profile email' },
  { key: 'defaultTenant', get label() { return tr('identity.defaultTenant'); } },
  { key: 'audience', get label() { return tr('common.audience'); } },
  { key: 'jwkSetUri', get label() { return tr('identity.jWKSURI'); } },
  { key: 'authorizationUri', get label() { return tr('identity.authorizationURI'); } },
  { key: 'tokenUri', get label() { return tr('identity.tokenURI'); } },
  { key: 'userInfoUri', get label() { return tr('identity.userInfoURI'); } },
  { key: 'endSessionUri', get label() { return tr('identity.endSessionURI'); } },
  { key: 'introspectionUri', get label() { return tr('identity.introspectionURI'); } },
  { key: 'emailDomains', get label() { return tr('identity.emailDomains'); }, ph: 'company.com, corp.vn' },
  { key: 'orgHandle', get label() { return tr('identity.orgHandle'); }, ph: 'acme' },
];
// Nhóm trường: mặc định chỉ thấy kết nối cơ bản; URI kỹ thuật +
// claims nằm trong mục Nâng cao gập lại (S9-O4).
const BASIC_FIELD_KEYS = new Set([
  'issuerUri', 'discoveryUri', 'clientId', 'clientSecretRef',
  'redirectUri', 'scopes', 'defaultTenant',
]);
const DIRECTORY_TYPES = ['', 'local', 'microsoft-graph', 'wso2-scim', 'ldap',
  'scim', 'keycloak', 'okta', 'cognito'];
interface GroupMapping {
  id: number; source: string; externalId: string; groupKey: string;
  displayName?: string | null; enabled: boolean; autoCreated: boolean;
}
// Per-tenant directory connection: required when directoryType is
// external and this tenant is not the global directory tenant.
const DIRECTORY_FIELDS: { key: string; label: string; ph?: string }[] = [
  { key: 'directoryBaseUrl', get label() { return tr('identity.directoryBaseUrl'); }, ph: 'https://…' },
  { key: 'directoryRealm', get label() { return tr('identity.directoryRealm'); } },
  { key: 'directoryTokenUrl', get label() { return tr('identity.directoryTokenUrl'); }, ph: 'https://…' },
  { key: 'directoryClientId', get label() { return tr('identity.directoryClientId'); } },
  { key: 'directoryClientSecretRef', get label() { return tr('identity.directoryClientSecretRef'); }, ph: 'secret://…' },
  { key: 'directoryUsername', get label() { return tr('identity.directoryUsername'); } },
  { key: 'directoryPasswordRef', get label() { return tr('identity.directoryPasswordRef'); }, ph: 'secret://…' },
  { key: 'directoryApiTokenRef', get label() { return tr('identity.directoryApiTokenRef'); }, ph: 'secret://…' },
  { key: 'directoryRegion', get label() { return tr('identity.directoryRegion'); } },
  { key: 'directoryUserPoolId', get label() { return tr('identity.directoryUserPoolId'); } },
  { key: 'directoryAccessKeyRef', get label() { return tr('identity.directoryAccessKeyRef'); }, ph: 'secret://…' },
  { key: 'directorySecretKeyRef', get label() { return tr('identity.directorySecretKeyRef'); }, ph: 'secret://…' },
];
const CLAIMS: { key: string; label: string }[] = [
  { key: 'userClaim', get label() { return tr('common.user'); } },
  { key: 'groupsClaim', get label() { return tr('common.groups'); } },
  { key: 'rolesClaim', get label() { return tr('identity.roles'); } },
  { key: 'tenantClaim', get label() { return tr('common.tenant'); } },
  { key: 'nameClaim', get label() { return tr('common.name60f6'); } },
  { key: 'emailClaim', get label() { return tr('common.email'); } },
];

async function callBase<T>(identity: Identity, base: string, path: string,
  init: RequestInit = {}): Promise<T> {
  const response = await fetchWithTimeout(`${base}${path}`, {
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

function call<T>(identity: Identity, path: string,
  init: RequestInit = {}): Promise<T> {
  return callBase<T>(identity, '/api/identity/admin/provider', path, init);
}

function syncCall<T>(identity: Identity, path: string,
  init: RequestInit = {}): Promise<T> {
  return callBase<T>(identity, '/api/identity/admin/sync', path, init);
}

function mappingCall<T>(identity: Identity, path: string,
  init: RequestInit = {}): Promise<T> {
  return callBase<T>(identity, '/api/identity/admin/group-mappings', path, init);
}

export function IdentityAdminPanel({ identity }: { identity: Identity }) {
  const [view, setView] = useState<View | null>(null);
  const [form, setForm] = useState<Settings>({});
  const [checks, setChecks] = useState<Check[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [sync, setSync] = useState<SyncStatus | null>(null);
  const [syncRuns, setSyncRuns] = useState<SyncRun[]>([]);
  const [syncBusy, setSyncBusy] = useState(false);
  const [syncError, setSyncError] = useState<string | null>(null);
  const [mappings, setMappings] = useState<GroupMapping[]>([]);
  const [mappingDraft, setMappingDraft] = useState<Record<number, string>>({});
  const [dryClaims, setDryClaims] = useState(
    '{"sub":"u1","preferred_username":"u1","groups":["admin"],"tenant_id":"default","acr":"mfa","amr":["mfa"]}');
  const [dryResult, setDryResult] = useState<Record<string, unknown> | null>(null);
  const [narrow, setNarrow] = useState(
    () => window.matchMedia('(max-width: 640px)').matches);
  useEffect(() => {
    const mq = window.matchMedia('(max-width: 640px)');
    const onChange = () => setNarrow(mq.matches);
    mq.addEventListener('change', onChange);
    return () => mq.removeEventListener('change', onChange);
  }, []);

  const load = useCallback(async () => {
    try {
      const loaded = await call<View>(identity, '');
      setView(loaded);
      setForm({ ...loaded.draft });
      setChecks(loaded.lastTest?.checks ?? []);
      setError(null);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity.tenant, identity.user, identity.groups]);

  useEffect(() => { void load(); }, [load]);

  // Sync load độc lập: endpoint lỗi không chặn panel provider.
  const loadSync = useCallback(async () => {
    const [status, runs] = await Promise.allSettled([
      syncCall<SyncStatus>(identity, ''),
      syncCall<SyncRun[]>(identity, '/runs'),
    ]);
    if (status.status === 'fulfilled') {
      setSync(status.value);
      setSyncError(null);
    } else {
      setSyncError(status.reason instanceof Error
        ? status.reason.message : String(status.reason));
    }
    if (runs.status === 'fulfilled') setSyncRuns(runs.value ?? []);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity.tenant, identity.user, identity.groups]);

  useEffect(() => { void loadSync(); }, [loadSync]);

  const loadMappings = useCallback(async () => {
    try {
      setMappings(await mappingCall<GroupMapping[]>(identity, ''));
    } catch {
      setMappings([]);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity.tenant, identity.user, identity.groups]);

  useEffect(() => { void loadMappings(); }, [loadMappings]);

  useEffect(() => {
    if (!sync?.running) return undefined;
    const timer = window.setInterval(() => { void loadSync(); }, 3000);
    return () => window.clearInterval(timer);
  }, [sync?.running, loadSync]);

  const runSync = async (mode: 'incremental' | 'full') => {
    setSyncBusy(true);
    try {
      const result = await syncCall<SyncRun>(identity, '/run', {
        method: 'POST', body: JSON.stringify({ mode }),
      });
      const s = (result.status ?? '').toLowerCase();
      if (['failed', 'error'].includes(s)) {
        throw new Error(result.error ?? `Sync ${result.status}`);
      }
      if (result.warnings?.length) {
        toastWarning(`Sync xong · ${result.warnings.length} warning`);
      } else {
        toastSuccess(tr('identity.syncXong'));
      }
    } catch (e) {
      toastError(e instanceof Error ? e.message : String(e));
    } finally {
      setSyncBusy(false);
      void loadSync();
    }
  };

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
        <span>{friendlyErrorText(error)}</span>
        <span className="muted">{tr('identity.adminAccessIdentityAdmin')}</span>
      </section>
    );
  }
  if (!view) {
    return <section className="card empty-state">
      <SafetyCertificateOutlined aria-hidden /><span>{tr('common.loading01fc')}</span>
    </section>;
  }

  const active = view.active ?? view.draft;
  const oidc = form.mode === 'oidc';
  const syncRunning = Boolean(sync?.running) || syncBusy;
  const syncDot = !sync?.enabled ? 'identity-sync-dot off'
    : sync.running ? 'status-dot dirty'
    : ['failed', 'error'].includes((sync.lastRun?.status ?? '').toLowerCase())
      ? 'status-dot new' : 'status-dot clean';
  const syncWarnings = sync?.lastRun?.warnings ?? [];
  const counts = sync?.counts ?? {};

  return (
    <section data-region="identity-admin.panel" className="identity-admin" aria-label={tr('identity.identityProvider')}>
      <div className="identity-admin-head">
        <h2><SafetyCertificateOutlined aria-hidden /> {tr('common.identity')}</h2>
        <span className="org-count" title={tr('common.active')}>
          <span aria-hidden className="status-dot clean" />
          {String(active.preset ?? 'generic') === 'generic'
            ? tr('identity.presetGeneric')
            : String(active.preset)}
          {' · '}{String(active.mode ?? 'dev-header') === 'oidc'
            ? 'OIDC' : String(active.mode ?? 'dev-header')}
          {' · v'}{view.version}
        </span>
        <span className="identity-admin-actions" style={{
          display: 'inline-flex', gap: 6, alignItems: 'center',
          flexWrap: 'nowrap', marginLeft: 'auto',
          flex: '1 1 320px', justifyContent: 'flex-end', minWidth: 0,
        }}>
          <IconBtn label={tr('common.refresh')} disabled={busy}
            onClick={() => { void load(); void loadSync(); }}>
            <ReloadOutlined spin={busy} />
          </IconBtn>
          <IconBtn label={tr('identity.saveDraft')} disabled={busy} onClick={() => void run(tr('identity.draftSaved'), async () => {
            setView(await call<View>(identity, '', {
              method: 'PUT', body: JSON.stringify(form),
            }));
          })}><SaveOutlined /></IconBtn>
          <Btn variant="secondary" type="button" disabled={busy || !oidc}
            style={{ whiteSpace: 'nowrap', flex: '0 1 auto', minWidth: 0,
              overflow: 'hidden', textOverflow: 'ellipsis' }}
            onClick={() => void run('Test xong', async () => {
              const result = await call<{ ok: boolean; checks: Check[] }>(
                identity, '/test',
                { method: 'POST', body: JSON.stringify(form) });
              setChecks(result.checks);
              if (!result.ok) throw new Error('Test failed');
            })}>
            <ApiOutlined aria-hidden /> {tr('common.test')}
          </Btn>
          <Btn variant="primary" type="button" disabled={busy}
            style={{ whiteSpace: 'nowrap', flex: '0 1 auto', minWidth: 0,
              overflow: 'hidden', textOverflow: 'ellipsis' }}
            onClick={() => void run(tr('identity.activated'), async () => {
              const next = await call<View & { test?: { checks: Check[] } }>(
                identity, '/activate',
                { method: 'POST', body: JSON.stringify(form) });
              setView(next);
              setForm({ ...next.draft });
              setChecks(next.test?.checks ?? []);
            })}>
            <RocketOutlined aria-hidden /> {tr('common.activate')}
          </Btn>
          <IconBtn label={tr('identity.rollback')} disabled={busy} onClick={() => void run(tr('identity.rolledBack'), async () => {
            const next = await call<View>(identity, '/rollback',
              { method: 'POST' });
            setView(next);
            setForm({ ...next.draft });
          })}><RollbackOutlined /></IconBtn>
        </span>
      </div>

      <div className="identity-admin-grid">
        <div className="card">
          <div className="identity-admin-row">
            <label>{tr('common.mode')}
              <SelectField aria-label={tr('common.mode')} value={String(form.mode ?? 'dev-header')}
                onChange={(e) => set('mode', e.target.value)}>
                <option value="dev-header">{tr('identity.devHeader')}</option>
                <option value="oidc">OIDC</option>
              </SelectField>
            </label>
            <label>{tr('identity.preset')}
              <SelectField aria-label={tr('identity.preset')} value={String(form.preset ?? 'generic')}
                onChange={(e) => set('preset', e.target.value)}>
                {PRESETS.map((p) => <option key={p} value={p}>{p}</option>)}
              </SelectField>
            </label>
            <label>{tr('identity.directory')}
              <SelectField aria-label={tr('identity.directorySource')}
                value={String(form.directoryType ?? '')}
                onChange={(e) => set('directoryType', e.target.value)}>
                {DIRECTORY_TYPES.map((t) => (
                  <option key={t} value={t}>{t || 'global'}</option>))}
              </SelectField>
            </label>
            <CheckboxField label={tr('identity.opaqueIntrospection')}
              checked={Boolean(form.opaqueTokenIntrospection)}
              onChange={(e) => set('opaqueTokenIntrospection', e.target.checked)} />
          </div>
          <h3 style={{ marginTop: 0 }}>
            <SafetyCertificateOutlined aria-hidden />{' '}
            {tr('identity.identityProvider')}
          </h3>
          <div className="identity-admin-fields" style={narrow ? {
            gridTemplateColumns: 'repeat(2, minmax(0,1fr))', gap: '10px 12px',
          } : undefined}>
            {FIELDS.filter((f) => BASIC_FIELD_KEYS.has(f.key)).map((f) => (
              <label key={f.key} style={narrow && [
                'issuerUri', 'discoveryUri', 'redirectUri', 'scopes',
              ].includes(f.key) ? { gridColumn: '1 / -1' } : undefined}>
                {f.label}
                <TextField aria-label={f.label} placeholder={f.ph ?? ''}
                  value={String(form[f.key] ?? '')}
                  onChange={(e) => set(f.key, e.target.value)} />
              </label>
            ))}
          </div>
          <details className="ds-disclosure" style={{ marginTop: 12 }}>
            <summary>{tr('common.advanced')}</summary>
            <div className="identity-admin-fields" style={{ marginTop: 8 }}>
              {FIELDS.filter((f) => !BASIC_FIELD_KEYS.has(f.key)).map((f) => (
                <label key={f.key}>{f.label}
                  <TextField aria-label={f.label} placeholder={f.ph ?? ''}
                    value={String(form[f.key] ?? '')}
                    onChange={(e) => set(f.key, e.target.value)} />
                </label>
              ))}
            </div>
            <h3><TeamOutlined aria-hidden /> {tr('identity.directoryConnection')}</h3>
            <div className="identity-admin-fields">
              {DIRECTORY_FIELDS.map((f) => (
                <label key={f.key}>{f.label}
                  <TextField aria-label={f.label} placeholder={f.ph ?? ''}
                    value={String(form[f.key] ?? '')}
                    onChange={(e) => set(f.key, e.target.value)} />
                </label>
              ))}
            </div>
            <h3><KeyOutlined aria-hidden /> {tr('identity.claims')}</h3>
            <div className="identity-admin-fields claims">
              {CLAIMS.map((f) => (
                <label key={f.key}>{f.label}
                  <TextField aria-label={`${f.label} claim`}
                    placeholder="preset"
                    value={String(form[f.key] ?? '')}
                    onChange={(e) => set(f.key, e.target.value)} />
                </label>
              ))}
            </div>
          </details>
        </div>

        <div className="identity-admin-side">
          <div className="card">
            <h3>{tr('common.test')}</h3>
            {checks.length === 0
              ? (
                <div className="empty-state" role="status"
                  style={{ padding: '12px', gap: 6 }}>
                  <ApiOutlined aria-hidden />
                  <span className="muted">{tr('common.noData')}</span>
                </div>
              )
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
          <div className="card" aria-label={tr('identity.dryRunLogin')}>
            <h3><ApiOutlined aria-hidden /> {tr('identity.dryRun')}</h3>
            <details className="ds-disclosure">
              <summary>{tr('identity.sampleClaims')}</summary>
              <TextAreaField mono aria-label={tr('identity.sampleClaims')} rows={3} value={dryClaims}
                onChange={(e) => setDryClaims(e.target.value)}
                style={{ width: '100%', boxSizing: 'border-box' }} />
            </details>
            <Btn variant="secondary" type="button" disabled={busy}
              onClick={() => void run('Dry-run xong', async () => {
                setDryResult(await call<Record<string, unknown>>(
                  identity, '/dry-run', {
                    method: 'POST',
                    body: JSON.stringify({
                      settings: form,
                      sampleClaims: JSON.parse(dryClaims),
                    }),
                  }));
              })}><EyeOutlined aria-hidden /> {tr('common.preview')}</Btn>
            {dryResult && (() => {
              const result = (dryResult.identity ?? dryResult) as
                Record<string, unknown>;
              return (
                <>
                  <dl style={{
                    display: 'grid', gap: '4px 12px', margin: '10px 0',
                    gridTemplateColumns: 'auto minmax(0,1fr)',
                    fontSize: 13,
                  }}>
                    {Object.entries(result).slice(0, 8).map(([k, v]) => (
                      <Fragment key={k}>
                        <dt className="muted">{k}</dt>
                        <dd style={{
                          margin: 0, overflowWrap: 'anywhere',
                        }}>
                          {Array.isArray(v) ? v.join(', ')
                            : typeof v === 'object' && v !== null
                              ? JSON.stringify(v) : String(v ?? '—')}
                        </dd>
                      </Fragment>
                    ))}
                  </dl>
                  <details className="ds-disclosure">
                    <summary>{tr('common.details')}</summary>
                    <pre className="access-pre">{JSON.stringify(
                      result, null, 1)}</pre>
                  </details>
                </>
              );
            })()}
            {Array.isArray(dryResult?.diff)
              && (dryResult.diff as unknown[]).length > 0 && (
              <p className="muted" title={JSON.stringify(dryResult.diff)}>
                Δ {(dryResult.diff as { field: string }[])
                  .map((d) => d.field).join(', ')}
              </p>
            )}
          </div>
          <div className="card" style={{ minWidth: 0, overflowX: 'auto' }}>
            <AuditPanel identity={identity} />
          </div>
          <div className="card identity-sync" aria-label={tr('identity.directorySync')}>
            <div className="identity-sync-head">
              <h3><SyncOutlined aria-hidden /> {tr('identity.sync')}</h3>
              <span className="identity-sync-actions">
                <Btn variant="secondary" type="button"
                  disabled={!sync?.enabled || syncRunning}
                  onClick={() => void runSync('incremental')}>
                  <SyncOutlined aria-hidden spin={syncRunning} /> {tr('identity.sync')}
                </Btn>
                <IconBtn label={tr('identity.fullReconcile')}
                  disabled={!sync?.enabled || syncRunning}
                  onClick={() => void runSync('full')}>
                  <RetweetOutlined />
                </IconBtn>
              </span>
            </div>
            <p className="identity-sync-meta"
              title={sync?.watermark ? `watermark: ${sync.watermark}` : undefined}>
              <span aria-hidden className={syncDot} />
              <strong>{sync?.source ?? '—'}</strong>
              <span className="muted" title={sync?.lastSuccessfulAt ?? undefined}>
                <CheckCircleOutlined aria-hidden />{' '}
                {shortTime(sync?.lastSuccessfulAt)}
              </span>
            </p>
            {syncError && (
              <p className="identity-sync-error" title={syncError}>
                <CloseCircleOutlined aria-hidden />
                <span className="identity-sync-msg">{syncError}</span>
                <IconBtn label={tr('identity.refreshSync')} onClick={() => void loadSync()}>
                  <ReloadOutlined />
                </IconBtn>
              </p>
            )}
            <p className="identity-sync-counts">
              {[
                { label: tr('common.users'), icon: <UserOutlined aria-hidden />, value: counts.users },
                { label: tr('common.groups'), icon: <TeamOutlined aria-hidden />, value: counts.groups },
                { label: tr('identity.roles'), icon: <KeyOutlined aria-hidden />, value: counts.roles },
                { label: tr('common.members'), icon: <LinkOutlined aria-hidden />, value: counts.members },
              ].map((c) => (
                <span key={c.label} className="identity-sync-count"
                  title={c.label} aria-label={`${c.label}: ${c.value ?? 0}`}>
                  {c.icon} {c.value ?? 0}
                </span>
              ))}
            </p>
            {sync?.lastRun?.error && (
              <p className="identity-sync-error" title={sync.lastRun.error}>
                <CloseCircleOutlined aria-hidden />
                <span className="identity-sync-msg">{sync.lastRun.error}</span>
              </p>
            )}
            {syncWarnings.slice(0, 3).map((w, i) => (
              <p key={`${i}-${w}`} className="identity-sync-warning" title={w}>
                <WarningOutlined aria-hidden />
                <span className="identity-sync-msg">{w}</span>
              </p>
            ))}
            {syncWarnings.length > 3 && (
              <p className="identity-sync-warning muted">
                +{syncWarnings.length - 3}
              </p>
            )}
            {syncRuns.length === 0
              ? (
                <div className="empty-state" role="status"
                  style={{ padding: '12px', gap: 6 }}>
                  <SyncOutlined aria-hidden />
                  <span className="muted">{tr('common.noData')}</span>
                </div>
              )
              : syncRuns.slice(0, 5).map((r) => (
                <p key={r.id} className="identity-sync-run"
                  title={`${r.status}${r.error ? ` · ${r.error}` : ''}`}>
                  <SyncRunIcon status={r.status} />
                  <strong>{r.trigger}</strong>
                  <span className="muted">{r.mode}</span>
                  <span className="muted" title={r.startedAt ?? undefined}>
                    {shortTime(r.startedAt)}
                  </span>
                  <span className="identity-sync-nums"
                    title={tr('identity.usersGroupsMembersSeenUpsertedTombstonedDeprovisione')}>
                    U{r.usersSeen ?? 0} G{r.groupsSeen ?? 0} M{r.membersSeen ?? 0}
                    {' '}+{r.upserted ?? 0}
                    {(r.tombstoned ?? 0) > 0 && ` −${r.tombstoned}`}
                    {(r.deprovisioned ?? 0) > 0 && ` ⊘${r.deprovisioned}`}
                  </span>
                </p>
              ))}
          </div>
          <div className="card identity-mapping" aria-label={tr('identity.groupMapping')}>
            <div className="identity-sync-head">
              <h3><TeamOutlined aria-hidden /> {tr('identity.groupMapping')}</h3>
              <IconBtn label={tr('identity.refreshMapping')} onClick={() => void loadMappings()}>
                <ReloadOutlined />
              </IconBtn>
            </div>
            {mappings.length === 0
              ? (
                <div className="empty-state" role="status"
                  style={{ padding: '12px', gap: 6 }}>
                  <TeamOutlined aria-hidden />
                  <span className="muted">{tr('common.noData')}</span>
                </div>
              )
              : <div className="identity-mapping-list">{mappings.map((m) => (
                <p key={m.id} className="identity-mapping-row"
                  title={`${m.source} · ${m.externalId}`}>
                  <span className="muted identity-mapping-name">
                    {m.displayName ?? m.externalId}
                  </span>
                  <TextField aria-label={`Group key ${m.displayName ?? m.externalId}`}
                    value={mappingDraft[m.id] ?? m.groupKey}
                    onChange={(e) => setMappingDraft((d) => ({
                      ...d, [m.id]: e.target.value }))} />
                  <input type="checkbox" aria-label={tr('identity.enabled')}
                    checked={m.enabled}
                    onChange={(e) => void run(tr('identity.mappingSaved'), async () => {
                      await mappingCall(identity, '', {
                        method: 'PUT',
                        body: JSON.stringify({ ...m, enabled: e.target.checked }),
                      });
                      void loadMappings();
                    })} />
                  <IconBtn label={tr('identity.saveMapping')} onClick={() => void run(
                    tr('identity.mappingSaved'), async () => {
                      await mappingCall(identity, '', {
                        method: 'PUT',
                        body: JSON.stringify({
                          ...m,
                          groupKey: mappingDraft[m.id] ?? m.groupKey,
                        }),
                      });
                      void loadMappings();
                    })}><SaveOutlined /></IconBtn>
                </p>
              ))}</div>}
          </div>
        </div>
        <EnvironmentAdminPanel identity={identity} />
        <AccessPanel identity={identity} mode="admin" />
      </div>
    </section>
  );
}
