import { fetchWithTimeout } from '../api/http';
import { formatDateTime, t as tr } from '../i18n';
import { useCallback, useEffect, useState } from 'react';
import {
  CalendarOutlined, DeleteOutlined, KeyOutlined,   ReloadOutlined, SafetyCertificateOutlined, SaveOutlined, UploadOutlined,
  SyncOutlined, TeamOutlined,
} from '@ant-design/icons';
import { Identity } from '../api/types';
import { sanitizeApiErrorMessage } from '../api/errorSanitize';
import { csrfHeaders } from '../api/identitySession';
import { IconBtn, toastError, toastSuccess } from './ui';
import { CanonicalIcon } from '../icons';
import { displayPersonName } from './caseViewLogic';
import { Btn, CheckboxField, SelectField, TextAreaField, TextField } from '../ui';
// Batch4 access admin: app group/role + permission, department->OrgUnit,
// availability/OOO (Organization) and deprovision/step-up/sync-schedule/
// SAML metadata (Identity admin). Icon-led, short labels only.

async function call<T>(identity: Identity, path: string,
  init: RequestInit = {}): Promise<T> {
  const response = await fetchWithTimeout(`/api/identity/access${path}`, {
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
  let body: unknown = null;
  try {
    body = text ? JSON.parse(text) : null;
  } catch {
    body = text;
  }
  if (!response.ok) {
    // HTML/statusText trần từ proxy không lên toast; chi tiết gốc
    // chỉ vào console (sanitizer dùng chung, F5-D).
    const record = (body && typeof body === 'object' ? body : {}) as
      Record<string, unknown>;
    const rawMessage = typeof record.message === 'string'
      ? record.message : text;
    const message = sanitizeApiErrorMessage(rawMessage, response.status);
    if (rawMessage && rawMessage !== message) {
      console.debug('[api-error]', response.status, rawMessage);
    }
    throw new Error(message);
  }
  return body as T;
}

const csv = (v: string) => v.split(/[,\s]+/).map((s) => s.trim()).filter(Boolean);

// Tên người cho hàng OOO/incident: ưu tiên tên hiển thị nếu API có
// (userName/displayName…), không thì nhãn rút gọn từ userId —
// không render id thô (F5-D; API availability hiện chưa trả tên).
function personRef(row: Record<string, unknown>, idKey: string,
  nameKeys: string[]): string {
  for (const key of nameKeys) {
    const name = row[key];
    if (typeof name === 'string' && name.trim()) return name.trim();
  }
  return displayPersonName(row[idKey]);
}

function incidentStatusLabel(status: unknown): string {
  switch (String(status ?? '').trim().toUpperCase()) {
    case 'OPEN': return tr('identity.incidentOpen');
    case 'RESOLVED':
    case 'CLOSED': return tr('identity.incidentResolved');
    default: return tr('identity.incidentStatusUnknown');
  }
}

/** Nhãn việc cho incident: id ngắn giữ kèm, UUID chỉ còn nhãn. */
function taskRef(taskId: unknown): string {
  const id = String(taskId ?? '').trim();
  if (!id) return tr('common.task');
  if (/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
    .test(id)) return tr('common.task');
  return `${tr('common.task')} · ${id}`;
}
const join = (v?: string[] | null) => (v ?? []).join(', ');

interface GroupRow {
  kind: string; key: string; displayName: string; source?: string;
  local?: boolean; members?: string[]; permissions?: string[];
  externalId?: string | null;
}

export function AccessPanel({ identity, mode, readOnly = false }:
  { identity: Identity; mode: 'org' | 'admin'; readOnly?: boolean }) {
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
    } catch (e) { if (!readOnly) toastError(String(e)); }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity.tenant, mode]);

  useEffect(() => { void load(); }, [load]);

  const run = async (label: string, fn: () => Promise<void>) => {
    try { await fn(); toastSuccess(label); void load(); }
    catch (e) { toastError(String(e)); }
  };

  if (mode === 'org' && readOnly) {
    return (
      <div className="access-grid">
        <div className="card" data-row="true"
          aria-label={tr('identity.groupsAndRoles')}>
          <div className="identity-sync-head">
            <h3><TeamOutlined aria-hidden /> {tr('identity.groupsRoles')}</h3>
            <IconBtn label={tr('common.refresh')}
              onClick={() => void load()}>
              <ReloadOutlined />
            </IconBtn>
          </div>
          {groups.length === 0 && (
            <p className="muted">{tr('common.unavailable')}</p>)}
          {groups.map((g) => (
            <p key={`${g.kind}-${g.key}`} className="access-row">
              <span className="org-count">{g.kind}</span>
              <strong>{g.key}</strong>
              <span className="muted">{g.displayName}</span>
              <span className="muted">{(g.members ?? []).length}</span>
            </p>
          ))}
        </div>
      </div>
    );
  }
  if (mode === 'org') {
    return (
      <div className="access-grid">
        <div className="card" data-row="true" aria-label={tr('identity.groupsAndRoles')}>
          <div className="identity-sync-head">
            <h3><TeamOutlined aria-hidden /> {tr('identity.groupsRoles')}</h3>
            <IconBtn label={tr('common.refresh')} onClick={() => void load()}>
              <ReloadOutlined />
            </IconBtn>
          </div>
          {groups.length === 0 && (
            <div className="empty-state" role="status"
              style={{ padding: '12px', gap: 6 }}>
              <TeamOutlined aria-hidden />
              <span className="muted">{tr('common.noData')}</span>
            </div>
          )}
          {groups.map((g) => (
            <p key={`${g.kind}-${g.key}`} className="access-row"
              title={`${g.source ?? ''}${g.externalId ? ` · ${g.externalId}` : ''}`}>
              <span className="org-count">{g.kind}</span>
              <strong>{g.key}</strong>
              <span className="muted">{g.displayName}</span>
              <span className="muted">{(g.members ?? []).length}{' '}
                <CanonicalIcon action="user" context="inline" /></span>
              {g.permissions && g.permissions.length > 0 && (
                <span className="muted" title={join(g.permissions)}>
                  <KeyOutlined aria-hidden /> {g.permissions.length}
                </span>
              )}
              {g.local && (
                <IconBtn label={tr('common.delete0034', [g.key])} onClick={() => void run(
                  tr('common.deleted'), async () => {
                    await call(identity,
                      `/groups/${g.kind}/${encodeURIComponent(g.key)}`,
                      { method: 'DELETE' });
                  })}><DeleteOutlined /></IconBtn>
              )}
            </p>
          ))}
          <div className="access-form">
            <SelectField aria-label={tr('common.kind')} value={form.kind ?? 'GROUP'}
              onChange={(e) => set('kind', e.target.value)}>
              <option value="GROUP">GROUP</option>
              <option value="ROLE">ROLE</option>
            </SelectField>
            <TextField aria-label={tr('common.key')}
              placeholder={tr('identity.vdGroupKey')} value={form.key ?? ''}
              onChange={(e) => set('key', e.target.value)} />
            <TextField aria-label={tr('common.name60f6')}
              placeholder={tr('identity.vdGroupName')}
              value={form.displayName ?? ''}
              onChange={(e) => set('displayName', e.target.value)} />
            <TextField aria-label={tr('common.members')} placeholder={tr('identity.membersU1U2')}
              value={form.members ?? ''}
              onChange={(e) => set('members', e.target.value)} />
            <TextField aria-label={tr('identity.permissions')} placeholder={tr('identity.permissionsROLE')}
              title={knownPerms.join(', ')} value={form.permissions ?? ''}
              onChange={(e) => set('permissions', e.target.value)} />
            <Btn variant="secondary" type="button" onClick={() => void run(tr('common.saved'), async () => {
              await call(identity, '/groups', {
                method: 'PUT',
                body: JSON.stringify({
                  kind: form.kind ?? 'GROUP', key: form.key,
                  displayName: form.displayName,
                  members: csv(form.members ?? ''),
                  permissions: csv(form.permissions ?? ''),
                }),
              });
            })}><SaveOutlined aria-hidden /> {tr('common.save')}</Btn>
          </div>
        </div>

        <div className="card" data-row="true" aria-label={tr('identity.departmentMapping')}>
          <h3><TeamOutlined aria-hidden /> {tr('identity.departmentUnit')}</h3>
          {dept.length === 0 && (
            <div className="empty-state" role="status"
              style={{ padding: '12px', gap: 6 }}>
              <TeamOutlined aria-hidden />
              <span className="muted">{tr('common.noData')}</span>
            </div>
          )}
          {dept.map((d) => (
            <p key={d.id} className="access-row">
              <span>{d.department}</span><span className="muted">→</span>
              <strong>{d.orgUnitCode}</strong>
              <IconBtn label={tr('common.deleteMapping')} onClick={() => void run(
                tr('common.deleted'), async () => {
                  await call(identity, `/department-mappings/${d.id}`,
                    { method: 'DELETE' });
                })}><DeleteOutlined /></IconBtn>
            </p>
          ))}
          <div className="access-form">
            <TextField aria-label={tr('identity.department')}
              placeholder={tr('identity.vdDepartment')}
              value={form.department ?? ''}
              onChange={(e) => set('department', e.target.value)} />
            <TextField aria-label={tr('identity.orgUnitCode')} placeholder={tr('identity.unitCode')}
              value={form.orgUnitCode ?? ''}
              onChange={(e) => set('orgUnitCode', e.target.value)} />
            <Btn variant="secondary" type="button" onClick={() => void run(tr('common.saved'), async () => {
              await call(identity, '/department-mappings', {
                method: 'PUT',
                body: JSON.stringify({
                  department: form.department,
                  orgUnitCode: form.orgUnitCode, enabled: true,
                }),
              });
            })}><SaveOutlined aria-hidden /> {tr('common.save')}</Btn>
          </div>
        </div>

        <div className="card" data-row="true" aria-label={tr('identity.availability')}>
          <h3><CalendarOutlined aria-hidden /> {tr('identity.oOODelegate')}</h3>
          {ooo.length === 0 && (
            <div className="empty-state" role="status"
              style={{ padding: '12px', gap: 6 }}>
              <CalendarOutlined aria-hidden />
              <span className="muted">{tr('common.noData')}</span>
            </div>
          )}
          {ooo.map((a) => (
            <p key={String(a.id)} className="access-row"
              title={`${String(a.startsAt)} → ${String(a.endsAt)}`}>
              <strong>{personRef(a, 'userId',
                ['userName', 'displayName', 'fullName', 'name'])}</strong>
              <span className="muted">→ {a.delegateUserId
                ? personRef(a, 'delegateUserId',
                  ['delegateName', 'delegateDisplayName'])
                : '—'}</span>
              {a.oooNow ? <span className="org-count">OOO</span> : null}
              <IconBtn label={tr('identity.deleteOOO')} onClick={() => void run(
                tr('common.deleted'), async () => {
                  await call(identity, `/availability/${String(a.id)}`,
                    { method: 'DELETE' });
                })}><DeleteOutlined /></IconBtn>
            </p>
          ))}
          <div className="access-form">
            <TextField aria-label={tr('common.user')}
              placeholder={tr('identity.vdUsername')}
              value={form.oooUser ?? ''}
              onChange={(e) => set('oooUser', e.target.value)} />
            <TextField aria-label={tr('common.delegate')}
              placeholder={tr('identity.vdUsername')}
              value={form.oooDelegate ?? ''}
              onChange={(e) => set('oooDelegate', e.target.value)} />
            <TextField aria-label={tr('common.from')} type="datetime-local"
              value={form.oooFrom ?? ''}
              onChange={(e) => set('oooFrom', e.target.value)} />
            <TextField aria-label={tr('common.to')} type="datetime-local"
              value={form.oooTo ?? ''}
              onChange={(e) => set('oooTo', e.target.value)} />
            <Btn variant="secondary" type="button" onClick={() => void run(tr('common.saved'), async () => {
              await call(identity, '/availability', {
                method: 'PUT',
                body: JSON.stringify({
                  userId: form.oooUser, delegateUserId: form.oooDelegate,
                  startsAt: new Date(form.oooFrom).toISOString(),
                  endsAt: new Date(form.oooTo).toISOString(),
                  autoDelegate: true, active: true,
                }),
              });
            })}><SaveOutlined aria-hidden /> {tr('common.save')}</Btn>
          </div>
        </div>
      </div>
    );
  }

  return (
    <div data-region="access.panel" className="access-grid">
      <div className="card" data-row="true" aria-label={tr('identity.deprovisionPolicy')}>
        <h3><SafetyCertificateOutlined aria-hidden /> {tr('identity.deprovision')}</h3>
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
            <CanonicalIcon action="warning" context="inline" />{' '}
            {personRef(p, 'userId',
              ['userName', 'displayName', 'fullName', 'name'])}
            {' · '}{taskRef(p.taskId)}
            {' · '}{incidentStatusLabel(p.status)}
          </p>
        ))}
        <div className="access-form">
          <TextField aria-label={tr('common.app')} placeholder={tr('identity.appBlankTenant')}
            value={form.appKey ?? ''} onChange={(e) => set('appKey', e.target.value)} />
          <SelectField aria-label={tr('identity.strategy')} value={form.strategy ?? 'POOL'}
            onChange={(e) => set('strategy', e.target.value)}>
            <option>POOL</option><option>MANAGER</option><option>INCIDENT</option>
          </SelectField>
          <SelectField aria-label={tr('identity.fallback')} value={form.fallbackType ?? 'MANAGER'}
            onChange={(e) => set('fallbackType', e.target.value)}>
            <option>MANAGER</option><option>DELEGATE</option><option>POSITION</option>
          </SelectField>
          <TextField aria-label={tr('identity.fallbackRef')} placeholder={tr('identity.userPosition')}
            value={form.fallbackRef ?? ''}
            onChange={(e) => set('fallbackRef', e.target.value)} />
          <TextField aria-label={tr('identity.notify')} placeholder={tr('identity.notifyEmailUser')}
            value={form.notify ?? ''} onChange={(e) => set('notify', e.target.value)} />
          <Btn variant="secondary" type="button" onClick={() => void run(tr('common.saved'), async () => {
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
          })}><SaveOutlined aria-hidden /> {tr('common.save')}</Btn>
        </div>
      </div>

      <div className="card" data-row="true" aria-label={tr('identity.mFAStepUp')}>
        <h3><KeyOutlined aria-hidden /> {tr('identity.mFAStepUp')}</h3>
        <div className="access-form">
          <CheckboxField label={tr('common.on')}
            aria-label={tr('identity.enableStepUp')}
            checked={form.stepUpEnabled != null
              ? form.stepUpEnabled === '1' : Boolean(stepUp.enabled)}
            onChange={(e) => set('stepUpEnabled', e.target.checked ? '1' : '0')} />
          <TextField aria-label="ACR" placeholder={tr('identity.acrUrnMfa')}
            value={form.acr ?? join(stepUp.requiredAcr as string[])}
            onChange={(e) => set('acr', e.target.value)} />
          <TextField aria-label="AMR" placeholder={tr('identity.amrMfa')}
            value={form.amr ?? join(stepUp.requiredAmr as string[])}
            onChange={(e) => set('amr', e.target.value)} />
          <TextField aria-label={tr('identity.maxAuthAge')} type="number" placeholder={tr('identity.maxAgeS')}
            value={form.maxAge ?? String(stepUp.maxAuthAgeSeconds ?? 900)}
            onChange={(e) => set('maxAge', e.target.value)} />
          <TextField aria-label={tr('common.actions')} placeholder={tr('identity.deployIdentityConfig')}
            value={form.actions ?? join(stepUp.actions as string[])}
            onChange={(e) => set('actions', e.target.value)} />
          <Btn variant="secondary" type="button" onClick={() => void run(tr('common.saved'), async () => {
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
          })}><SaveOutlined aria-hidden /> {tr('common.save')}</Btn>
        </div>
      </div>

      <div className="card" data-row="true" aria-label={tr('identity.syncSchedule')}>
        <h3><SyncOutlined aria-hidden /> {tr('identity.syncSchedule70d6')}</h3>
        <div className="access-form">
          <CheckboxField label={tr('common.on')}
            aria-label={tr('identity.enableSyncSchedule')}
            checked={form.schedEnabled != null
              ? form.schedEnabled === '1' : Boolean(schedule.enabled)}
            onChange={(e) => set('schedEnabled', e.target.checked ? '1' : '0')} />
          <TextField aria-label={tr('identity.intervalMinutes')} type="number" placeholder={tr('identity.minutes')}
            value={form.interval ?? String(schedule.intervalMinutes ?? 15)}
            onChange={(e) => set('interval', e.target.value)} />
          <SelectField aria-label={tr('common.mode')} value={form.schedMode
            ?? String(schedule.mode ?? 'incremental')}
            onChange={(e) => set('schedMode', e.target.value)}>
            <option value="incremental">incremental</option>
            <option value="full">full</option>
          </SelectField>
          <span className="muted" title={String(schedule.nextRunAt ?? '')}>
            {schedule.nextRunAt
              ? formatDateTime(String(schedule.nextRunAt))
              : '—'}
          </span>
          <Btn variant="secondary" type="button" onClick={() => void run(tr('common.saved'), async () => {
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
          })}><SaveOutlined aria-hidden /> {tr('common.save')}</Btn>
        </div>
      </div>

      <div className="card" data-row="true" aria-label="SAML">
        <h3><SafetyCertificateOutlined aria-hidden /> SAML
          {' '}<span className="org-count">{String(saml.preset ?? 'generic')}</span>
          {saml.enabled ? <span className="org-count">on</span> : null}
          {saml.jitEnabled ? <span className="org-count">JIT</span> : null}
        </h3>
        <p className="access-row muted">
          {String(saml.importedEntityId ?? '—')} {tr('identity.cert')}
          {String(saml.configuredCertCount ?? 0)}
        </p>
        <div className="access-form">
          <SelectField aria-label={tr('identity.sAMLPreset')} value={form.samlPreset ?? 'generic'}
            onChange={(e) => set('samlPreset', e.target.value)}>
            {['generic', 'adfs', 'okta', 'wso2', 'entra', 'keycloak']
              .map((p) => <option key={p} value={p}>{p}</option>)}
          </SelectField>
          <TextAreaField mono aria-label={tr('identity.idPMetadataXML')}
              placeholder="<EntityDescriptor …>"
            rows={4} value={form.samlMetadata ?? ''}
            onChange={(e) => set('samlMetadata', e.target.value)} />
          <Btn variant="secondary" type="button" onClick={() => void run(tr('identity.imported'), async () => {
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
          })}><UploadOutlined aria-hidden /> {tr('common.import')}</Btn>
        </div>
      </div>
    </div>
  );
}
