import { useCallback, useEffect, useState } from 'react';
import {
  CalendarOutlined, DeleteOutlined, KeyOutlined, PlusOutlined,
  ReloadOutlined, SafetyCertificateOutlined, SaveOutlined,
  SyncOutlined, TeamOutlined,
} from '@ant-design/icons';
import { Identity } from '../api/types';
import { csrfHeaders } from '../api/identitySession';
import { IconBtn, toastError, toastSuccess } from './ui';

// Batch4 access admin: app group/role + permission, department->OrgUnit,
// availability/OOO (Organization) and deprovision/step-up/sync-schedule/
// SAML metadata (Identity admin). Icon-led, short labels only.

async function call<T>(identity: Identity, path: string,
  init: RequestInit = {}): Promise<T> {
  const response = await fetch(`/api/identity/access${path}`, {
    ...init, credentials: 'same-origin',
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
  if (!response.ok) throw new Error(body?.message ?? `HTTP ${response.status}`);
  return body as T;
}

const csv = (v: string) => v.split(/[,\s]+/).map((s) => s.trim()).filter(Boolean);
const join = (v?: string[] | null) => (v ?? []).join(', ');

interface GroupRow {
  kind: string; key: string; displayName: string; source?: string;
  local?: boolean; members?: string[]; permissions?: string[];
  externalId?: string | null;
}

export function AccessPanel({ identity, mode }:
  { identity: Identity; mode: 'org' | 'admin' }) {
  const [groups, setGroups] = useState<GroupRow[]>([]);
  const [knownPerms, setKnownPerms] = useState<string[]>([]);
  const [dept, setDept] = useState<{ id: number; department: string;
    orgUnitCode: string; enabled: boolean }[]>([]);
  const [ooo, setOoo] = useState<Record<string, unknown>[]>([]);
  const [policies, setPolicies] = useState<Record<string, unknown>[]>([]);
  const [incidents, setIncidents] = useState<Record<string, unknown>[]>([]);
  const [stepUp, setStepUp] = useState<Record<string, unknown>>({});
  const [schedule, setSchedule] = useState<Record<string, unknown>>({});
  const [saml, setSaml] = useState<Record<string, unknown>>({});
  const [form, setForm] = useState<Record<string, string>>({});
  const set = (k: string, v: string) => setForm((f) => ({ ...f, [k]: v }));

  const load = useCallback(async () => {
    try {
      if (mode === 'org') {
        const g = await call<{ items: GroupRow[]; knownPermissions: string[] }>(
          identity, '/groups');
        setGroups(g.items); setKnownPerms(g.knownPermissions ?? []);
        setDept((await call<{ items: typeof dept }>(
          identity, '/department-mappings')).items);
        setOoo((await call<{ items: Record<string, unknown>[] }>(
          identity, '/availability')).items);
      } else {
        const p = await call<{ items: Record<string, unknown>[];
          incidents: Record<string, unknown>[] }>(
          identity, '/deprovision-policies');
        setPolicies(p.items); setIncidents(p.incidents ?? []);
        setStepUp(await call(identity, '/step-up-policy'));
        setSchedule(await call(identity, '/sync-schedule'));
        setSaml(await call(identity, '/saml'));
      }
    } catch (e) { toastError(String(e)); }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity.tenant, mode]);

  useEffect(() => { void load(); }, [load]);

  const run = async (label: string, fn: () => Promise<void>) => {
    try { await fn(); toastSuccess(label); void load(); }
    catch (e) { toastError(String(e)); }
  };

  if (mode === 'org') {
    return (
      <div className="access-grid">
        <div className="card" aria-label="Groups and roles">
          <div className="identity-sync-head">
            <h3><TeamOutlined aria-hidden /> Groups / Roles</h3>
            <IconBtn label="Tải lại" onClick={() => void load()}>
              <ReloadOutlined />
            </IconBtn>
          </div>
          {groups.map((g) => (
            <p key={`${g.kind}-${g.key}`} className="access-row"
              title={`${g.source ?? ''}${g.externalId ? ` · ${g.externalId}` : ''}`}>
              <span className="org-count">{g.kind}</span>
              <strong>{g.key}</strong>
              <span className="muted">{g.displayName}</span>
              <span className="muted">{(g.members ?? []).length}👤</span>
              {g.permissions && g.permissions.length > 0 && (
                <span className="muted" title={join(g.permissions)}>
                  <KeyOutlined aria-hidden /> {g.permissions.length}
                </span>
              )}
              {g.local && (
                <IconBtn label={`Xoá ${g.key}`} onClick={() => void run(
                  'Đã xoá', async () => {
                    await call(identity,
                      `/groups/${g.kind}/${encodeURIComponent(g.key)}`,
                      { method: 'DELETE' });
                  })}><DeleteOutlined /></IconBtn>
              )}
            </p>
          ))}
          <div className="access-form">
            <select aria-label="Kind" value={form.kind ?? 'GROUP'}
              onChange={(e) => set('kind', e.target.value)}>
              <option value="GROUP">GROUP</option>
              <option value="ROLE">ROLE</option>
            </select>
            <input aria-label="Key" placeholder="key" value={form.key ?? ''}
              onChange={(e) => set('key', e.target.value)} />
            <input aria-label="Tên" placeholder="Tên"
              value={form.displayName ?? ''}
              onChange={(e) => set('displayName', e.target.value)} />
            <input aria-label="Members" placeholder="members: u1, u2"
              value={form.members ?? ''}
              onChange={(e) => set('members', e.target.value)} />
            <input aria-label="Permissions" placeholder="permissions (ROLE)"
              title={knownPerms.join(', ')} value={form.permissions ?? ''}
              onChange={(e) => set('permissions', e.target.value)} />
            <button type="button" onClick={() => void run('Đã lưu', async () => {
              await call(identity, '/groups', {
                method: 'PUT',
                body: JSON.stringify({
                  kind: form.kind ?? 'GROUP', key: form.key,
                  displayName: form.displayName,
                  members: csv(form.members ?? ''),
                  permissions: csv(form.permissions ?? ''),
                }),
              });
            })}><PlusOutlined aria-hidden /> Lưu</button>
          </div>
        </div>

        <div className="card" aria-label="Department mapping">
          <h3><TeamOutlined aria-hidden /> Department → Unit</h3>
          {dept.map((d) => (
            <p key={d.id} className="access-row">
              <span>{d.department}</span><span className="muted">→</span>
              <strong>{d.orgUnitCode}</strong>
              <IconBtn label="Xoá mapping" onClick={() => void run(
                'Đã xoá', async () => {
                  await call(identity, `/department-mappings/${d.id}`,
                    { method: 'DELETE' });
                })}><DeleteOutlined /></IconBtn>
            </p>
          ))}
          <div className="access-form">
            <input aria-label="Department" placeholder="Department"
              value={form.department ?? ''}
              onChange={(e) => set('department', e.target.value)} />
            <input aria-label="Org unit code" placeholder="Unit code"
              value={form.orgUnitCode ?? ''}
              onChange={(e) => set('orgUnitCode', e.target.value)} />
            <button type="button" onClick={() => void run('Đã lưu', async () => {
              await call(identity, '/department-mappings', {
                method: 'PUT',
                body: JSON.stringify({
                  department: form.department,
                  orgUnitCode: form.orgUnitCode, enabled: true,
                }),
              });
            })}><SaveOutlined aria-hidden /> Lưu</button>
          </div>
        </div>

        <div className="card" aria-label="Availability">
          <h3><CalendarOutlined aria-hidden /> OOO / Delegate</h3>
          {ooo.map((a) => (
            <p key={String(a.id)} className="access-row"
              title={`${String(a.startsAt)} → ${String(a.endsAt)}`}>
              <strong>{String(a.userId)}</strong>
              <span className="muted">→ {String(a.delegateUserId ?? '—')}</span>
              {a.oooNow ? <span className="org-count">OOO</span> : null}
              <IconBtn label="Xoá OOO" onClick={() => void run(
                'Đã xoá', async () => {
                  await call(identity, `/availability/${String(a.id)}`,
                    { method: 'DELETE' });
                })}><DeleteOutlined /></IconBtn>
            </p>
          ))}
          <div className="access-form">
            <input aria-label="User" placeholder="user"
              value={form.oooUser ?? ''}
              onChange={(e) => set('oooUser', e.target.value)} />
            <input aria-label="Delegate" placeholder="delegate"
              value={form.oooDelegate ?? ''}
              onChange={(e) => set('oooDelegate', e.target.value)} />
            <input aria-label="Từ" type="datetime-local"
              value={form.oooFrom ?? ''}
              onChange={(e) => set('oooFrom', e.target.value)} />
            <input aria-label="Đến" type="datetime-local"
              value={form.oooTo ?? ''}
              onChange={(e) => set('oooTo', e.target.value)} />
            <button type="button" onClick={() => void run('Đã lưu', async () => {
              await call(identity, '/availability', {
                method: 'PUT',
                body: JSON.stringify({
                  userId: form.oooUser, delegateUserId: form.oooDelegate,
                  startsAt: new Date(form.oooFrom).toISOString(),
                  endsAt: new Date(form.oooTo).toISOString(),
                  autoDelegate: true, active: true,
                }),
              });
            })}><PlusOutlined aria-hidden /> Lưu</button>
          </div>
        </div>
      </div>
    );
  }

  return (
    <div className="access-grid">
      <div className="card" aria-label="Deprovision policy">
        <h3><SafetyCertificateOutlined aria-hidden /> Deprovision</h3>
        {policies.map((p, i) => (
          <p key={i} className="access-row">
            <span className="org-count">{String(p.appKey ?? 'tenant')}</span>
            <strong>{String(p.strategy)}</strong>
            <span className="muted">{String(p.fallbackType ?? '')}
              {p.fallbackRef ? `:${String(p.fallbackRef)}` : ''}</span>
          </p>
        ))}
        {incidents.slice(0, 5).map((p, i) => (
          <p key={`inc-${i}`} className="access-row muted">
            ⚠ {String(p.userId)} · {String(p.taskId ?? '')} · {String(p.status)}
          </p>
        ))}
        <div className="access-form">
          <input aria-label="App" placeholder="app (trống=tenant)"
            value={form.appKey ?? ''} onChange={(e) => set('appKey', e.target.value)} />
          <select aria-label="Strategy" value={form.strategy ?? 'POOL'}
            onChange={(e) => set('strategy', e.target.value)}>
            <option>POOL</option><option>MANAGER</option><option>INCIDENT</option>
          </select>
          <select aria-label="Fallback" value={form.fallbackType ?? 'MANAGER'}
            onChange={(e) => set('fallbackType', e.target.value)}>
            <option>MANAGER</option><option>DELEGATE</option><option>POSITION</option>
          </select>
          <input aria-label="Fallback ref" placeholder="user/position"
            value={form.fallbackRef ?? ''}
            onChange={(e) => set('fallbackRef', e.target.value)} />
          <input aria-label="Notify" placeholder="notify: email/user"
            value={form.notify ?? ''} onChange={(e) => set('notify', e.target.value)} />
          <button type="button" onClick={() => void run('Đã lưu', async () => {
            await call(identity, '/deprovision-policies', {
              method: 'PUT',
              body: JSON.stringify({
                appKey: form.appKey || null,
                strategy: form.strategy ?? 'POOL',
                fallbackType: form.fallbackType ?? 'MANAGER',
                fallbackRef: form.fallbackRef || null,
                notifyTargets: csv(form.notify ?? ''),
                notifyEnabled: csv(form.notify ?? '').length > 0,
              }),
            });
          })}><SaveOutlined aria-hidden /> Lưu</button>
        </div>
      </div>

      <div className="card" aria-label="MFA step-up">
        <h3><KeyOutlined aria-hidden /> MFA step-up</h3>
        <div className="access-form">
          <label className="access-check">
            <input type="checkbox" aria-label="Bật step-up"
              checked={form.stepUpEnabled != null
                ? form.stepUpEnabled === '1' : Boolean(stepUp.enabled)}
              onChange={(e) => set('stepUpEnabled', e.target.checked ? '1' : '0')} />
            Bật
          </label>
          <input aria-label="ACR" placeholder="acr: urn:…:mfa"
            value={form.acr ?? join(stepUp.requiredAcr as string[])}
            onChange={(e) => set('acr', e.target.value)} />
          <input aria-label="AMR" placeholder="amr: mfa"
            value={form.amr ?? join(stepUp.requiredAmr as string[])}
            onChange={(e) => set('amr', e.target.value)} />
          <input aria-label="Max auth age" type="number" placeholder="max age (s)"
            value={form.maxAge ?? String(stepUp.maxAuthAgeSeconds ?? 900)}
            onChange={(e) => set('maxAge', e.target.value)} />
          <input aria-label="Actions" placeholder="deploy, identity-config"
            value={form.actions ?? join(stepUp.actions as string[])}
            onChange={(e) => set('actions', e.target.value)} />
          <button type="button" onClick={() => void run('Đã lưu', async () => {
            await call(identity, '/step-up-policy', {
              method: 'PUT',
              body: JSON.stringify({
                enabled: form.stepUpEnabled != null
                  ? form.stepUpEnabled === '1' : Boolean(stepUp.enabled),
                requiredAcr: csv(form.acr ?? join(stepUp.requiredAcr as string[])),
                requiredAmr: csv(form.amr ?? join(stepUp.requiredAmr as string[])),
                maxAuthAgeSeconds: Number(form.maxAge
                  ?? stepUp.maxAuthAgeSeconds ?? 900),
                actions: csv(form.actions ?? join(stepUp.actions as string[])),
              }),
            });
          })}><SaveOutlined aria-hidden /> Lưu</button>
        </div>
      </div>

      <div className="card" aria-label="Sync schedule">
        <h3><SyncOutlined aria-hidden /> Sync lịch</h3>
        <div className="access-form">
          <label className="access-check">
            <input type="checkbox" aria-label="Bật lịch sync"
              checked={form.schedEnabled != null
                ? form.schedEnabled === '1' : Boolean(schedule.enabled)}
              onChange={(e) => set('schedEnabled', e.target.checked ? '1' : '0')} />
            Bật
          </label>
          <input aria-label="Interval phút" type="number" placeholder="phút"
            value={form.interval ?? String(schedule.intervalMinutes ?? 15)}
            onChange={(e) => set('interval', e.target.value)} />
          <select aria-label="Mode" value={form.schedMode
            ?? String(schedule.mode ?? 'incremental')}
            onChange={(e) => set('schedMode', e.target.value)}>
            <option value="incremental">incremental</option>
            <option value="full">full</option>
          </select>
          <span className="muted" title={String(schedule.nextRunAt ?? '')}>
            {schedule.nextRunAt
              ? new Date(String(schedule.nextRunAt)).toLocaleString('vi-VN')
              : '—'}
          </span>
          <button type="button" onClick={() => void run('Đã lưu', async () => {
            await call(identity, '/sync-schedule', {
              method: 'PUT',
              body: JSON.stringify({
                enabled: form.schedEnabled != null
                  ? form.schedEnabled === '1' : Boolean(schedule.enabled),
                intervalMinutes: Number(form.interval
                  ?? schedule.intervalMinutes ?? 15),
                mode: form.schedMode ?? schedule.mode ?? 'incremental',
              }),
            });
          })}><SaveOutlined aria-hidden /> Lưu</button>
        </div>
      </div>

      <div className="card" aria-label="SAML">
        <h3><SafetyCertificateOutlined aria-hidden /> SAML
          {' '}<span className="org-count">{String(saml.preset ?? 'generic')}</span>
          {saml.enabled ? <span className="org-count">on</span> : null}
          {saml.jitEnabled ? <span className="org-count">JIT</span> : null}
        </h3>
        <p className="access-row muted">
          {String(saml.importedEntityId ?? '—')} · cert ×
          {String(saml.configuredCertCount ?? 0)}
        </p>
        <div className="access-form">
          <select aria-label="SAML preset" value={form.samlPreset ?? 'generic'}
            onChange={(e) => set('samlPreset', e.target.value)}>
            {['generic', 'adfs', 'okta', 'wso2', 'entra', 'keycloak']
              .map((p) => <option key={p} value={p}>{p}</option>)}
          </select>
          <textarea aria-label="IdP metadata XML" placeholder="IdP metadata XML"
            rows={4} value={form.samlMetadata ?? ''}
            onChange={(e) => set('samlMetadata', e.target.value)} />
          <button type="button" onClick={() => void run('Đã import', async () => {
            const result = await call<Record<string, unknown>>(
              identity, '/saml/metadata/import', {
                method: 'POST',
                body: JSON.stringify({
                  preset: form.samlPreset ?? 'generic',
                  metadataXml: form.samlMetadata, apply: true,
                }),
              });
            toastSuccess(`${String(result.entityId ?? '')} · cert ×${
              String(result.certificateCount ?? 0)}`);
          })}><SaveOutlined aria-hidden /> Import</button>
        </div>
      </div>
    </div>
  );
}
