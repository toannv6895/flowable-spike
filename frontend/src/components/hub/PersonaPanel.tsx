import { t as tr } from '../../i18n';
import { useCallback, useEffect, useState } from 'react';
import { Input, Popconfirm, Select, Tag } from 'antd';
import { PlusOutlined, SaveOutlined } from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError, requestJson } from '../../formspike/api';
import { IconBtn, RefreshBtn, toastError, toastSuccess } from '../ui';
import { Btn } from '../../ui';
import { HubEmpty } from './shared';
import {
  PersonaBinding, PersonaDiff, PersonaPreview, PersonaTestResult,
  PersonaView, bindingError, emptyBinding, formatContext,
  parseContext, parseCsv, slugPersonaKey,
} from './personaLogic';

// Bảo mật → Persona (P1): binding user/group/role/scope +
// ngữ cảnh, xem trước và thử như người dùng chỉ đọc (không tạo
// phiên), so sánh hai version. Dữ liệu thật từ /api/rbac/personas.

const enc = encodeURIComponent;

export function PersonaPanel({ identity, canWrite }: {
  identity: Identity; canWrite: boolean;
}) {
  const [personas, setPersonas] = useState<PersonaView[]>([]);
  const [loading, setLoading] = useState(true);
  const [selectedKey, setSelectedKey] = useState<string | null>(null);
  const [draftKey, setDraftKey] = useState('');
  const [binding, setBinding] = useState<PersonaBinding>(
    emptyBinding());
  const [groupsText, setGroupsText] = useState('');
  const [rolesText, setRolesText] = useState('');
  const [contextText, setContextText] = useState('');
  const [preview, setPreview] = useState<PersonaPreview | null>(null);
  const [testResult, setTestResult] =
    useState<PersonaTestResult | null>(null);
  const [diff, setDiff] = useState<PersonaDiff | null>(null);
  const [busy, setBusy] = useState(false);

  const select = useCallback((view: PersonaView | null) => {
    setPreview(null);
    setTestResult(null);
    setDiff(null);
    if (!view) {
      setSelectedKey(null);
      setDraftKey('');
      setBinding(emptyBinding());
      setGroupsText('');
      setRolesText('');
      setContextText('');
      return;
    }
    setSelectedKey(view.personaKey);
    setDraftKey(view.personaKey);
    setBinding(view.binding);
    setGroupsText(view.binding.groups.join(', '));
    setRolesText(view.binding.roleKeys.join(', '));
    setContextText(formatContext(view.binding.context));
  }, []);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const rows = await requestJson<PersonaView[]>(
        identity, '/api/rbac/personas');
      setPersonas(rows);
      select(rows[0] ?? null);
    } catch (error) {
      toastError(describeError(error));
    } finally {
      setLoading(false);
    }
  }, [identity, select]);

  useEffect(() => { void load(); }, [load]);

  const currentBinding = (): PersonaBinding => ({
    ...binding,
    userId: binding.userId?.trim() ? binding.userId.trim() : null,
    groups: parseCsv(groupsText),
    roleKeys: parseCsv(rolesText),
    context: parseContext(contextText),
    scope: binding.scope.type === 'tenant'
      ? { type: 'tenant', key: '' } : binding.scope,
    expectedVersion: personas.find(
      (row) => row.personaKey === draftKey)?.version ?? null,
  });

  const save = async () => {
    const payload = currentBinding();
    const key = draftKey || slugPersonaKey(payload.displayName);
    if (!key || bindingError(payload)) {
      toastError(tr('hub.personaInvalid'));
      return;
    }
    setBusy(true);
    try {
      const saved = await requestJson<PersonaView>(
        identity, `/api/rbac/personas/${enc(key)}`, {
          method: 'PUT', body: JSON.stringify(payload),
        });
      toastSuccess(tr('hub.personaSaved'));
      const rows = await requestJson<PersonaView[]>(
        identity, '/api/rbac/personas');
      setPersonas(rows);
      select(saved);
    } catch (error) {
      toastError(describeError(error));
    } finally {
      setBusy(false);
    }
  };

  const runPreview = async (test: boolean) => {
    if (!selectedKey) return;
    setBusy(true);
    try {
      if (test) {
        const result = await requestJson<PersonaTestResult>(
          identity,
          `/api/rbac/personas/${enc(selectedKey)}/test-as-user`,
          { method: 'POST', body: JSON.stringify({}) });
        setTestResult(result);
        setPreview(result.preview);
      } else {
        setTestResult(null);
        setPreview(await requestJson<PersonaPreview>(
          identity,
          `/api/rbac/personas/${enc(selectedKey)}/preview`,
          { method: 'POST', body: JSON.stringify({}) }));
      }
    } catch (error) {
      toastError(describeError(error));
    } finally {
      setBusy(false);
    }
  };

  const runDiff = async () => {
    const current = personas.find(
      (row) => row.personaKey === selectedKey);
    if (!current || current.version < 2) return;
    setBusy(true);
    try {
      setDiff(await requestJson<PersonaDiff>(
        identity, '/api/rbac/personas/diff', {
          method: 'POST',
          body: JSON.stringify({
            leftKey: current.personaKey,
            leftVersion: current.version - 1,
            rightKey: current.personaKey,
            rightVersion: current.version,
          }),
        }));
    } catch (error) {
      toastError(describeError(error));
    } finally {
      setBusy(false);
    }
  };

  const remove = async () => {
    if (!selectedKey) return;
    setBusy(true);
    try {
      await requestJson(identity,
        `/api/rbac/personas/${enc(selectedKey)}`,
        { method: 'DELETE' });
      toastSuccess(tr('hub.personaDeleted'));
      await load();
    } catch (error) {
      toastError(describeError(error));
    } finally {
      setBusy(false);
    }
  };

  const shownPreview = preview;
  return (
    <div style={{
      display: 'grid', gridTemplateColumns: '260px 1fr', gap: 16,
      minHeight: 'calc(100vh - 230px)',
    }}>
      <div className="hub-list" aria-label={tr('hub.personaList')}>
        <div style={{
          display: 'flex', justifyContent: 'space-between',
          alignItems: 'center', marginBottom: 8,
        }}>
          <strong>{tr('hub.securityPersonas')}</strong>
          <span style={{ display: 'inline-flex', gap: 4 }}>
            <RefreshBtn loading={loading} onClick={() => void load()} />
            {canWrite && (
              <IconBtn label={tr('hub.personaCreate')}
                onClick={() => select(null)}>
                <PlusOutlined aria-hidden />
              </IconBtn>
            )}
          </span>
        </div>
        {personas.length === 0 && !loading ? (
          <HubEmpty text={tr('hub.personaEmpty')} />
        ) : personas.map((row) => (
          <button key={row.personaKey} type="button"
            aria-pressed={row.personaKey === selectedKey}
            onClick={() => select(row)}
            style={{
              textAlign: 'left', padding: '8px 10px', border: 0,
              borderRadius: 8, cursor: 'pointer',
              background: row.personaKey === selectedKey
                ? 'var(--ant-color-primary-bg, #e6f4f8)'
                : 'transparent',
            }}>
            <div>{row.binding.displayName}</div>
            <div className="muted" style={{ fontSize: 12 }}>
              {row.personaKey} · v{row.version}
            </div>
          </button>
        ))}
      </div>
      <div style={{ minWidth: 0 }}>
        <div style={{
          display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 12,
        }}>
          <label>{tr('hub.personaName')}
            <Input value={binding.displayName} disabled={!canWrite}
              onChange={(event) => setBinding({
                ...binding, displayName: event.target.value,
              })} />
          </label>
          <label>{tr('hub.personaUser')}
            <Input value={binding.userId ?? ''} disabled={!canWrite}
              onChange={(event) => setBinding({
                ...binding, userId: event.target.value,
              })} />
          </label>
          <label>{tr('hub.personaGroups')}
            <Input value={groupsText} disabled={!canWrite}
              placeholder="sales-team, ops"
              onChange={(event) => setGroupsText(event.target.value)} />
          </label>
          <label>{tr('hub.personaRoles')}
            <Input value={rolesText} disabled={!canWrite}
              placeholder="sales, hub-writer"
              onChange={(event) => setRolesText(event.target.value)} />
          </label>
          <label>{tr('hub.personaScope')}
            <Select value={binding.scope.type} disabled={!canWrite}
              style={{ width: '100%' }}
              options={[
                { value: 'tenant', label: tr('hub.personaScopeTenant') },
                { value: 'workspace', label: 'workspace' },
                { value: 'app', label: 'app' },
                { value: 'resourceType', label: 'resourceType' },
              ]}
              onChange={(type) => setBinding({
                ...binding, scope: { type, key: binding.scope.key },
              })} />
          </label>
          <label>{tr('hub.personaScopeKey')}
            <Input value={binding.scope.key}
              disabled={!canWrite || binding.scope.type === 'tenant'}
              onChange={(event) => setBinding({
                ...binding,
                scope: { ...binding.scope, key: event.target.value },
              })} />
          </label>
        </div>
        <label style={{ display: 'block', marginTop: 12 }}>
          {tr('hub.personaContext')}
          <Input.TextArea value={contextText} rows={3}
            disabled={!canWrite} placeholder={'branch=HN\ndept=KD'}
            onChange={(event) => setContextText(event.target.value)} />
        </label>
        <div style={{
          display: 'flex', gap: 8, flexWrap: 'wrap', marginTop: 12,
        }}>
          {canWrite && (
            <Btn variant="primary" icon={<SaveOutlined aria-hidden />}
              dataIcon="save"
              loading={busy} onClick={() => void save()}>
              {tr('common.save')}
            </Btn>
          )}
          <Btn disabled={!selectedKey}
            loading={busy} onClick={() => void runPreview(false)}>
            {tr('hub.personaPreview')}
          </Btn>
          {canWrite && (
            <Btn disabled={!selectedKey} loading={busy}
              onClick={() => void runPreview(true)}>
              {tr('hub.personaTestAsUser')}
            </Btn>
          )}
          <Btn disabled={!selectedKey
              || (personas.find((row) => row.personaKey === selectedKey)
                ?.version ?? 0) < 2}
            loading={busy} onClick={() => void runDiff()}>
            {tr('hub.personaDiff')}
          </Btn>
          {canWrite && selectedKey && (
            <Popconfirm title={tr('hub.personaDeleteConfirm')}
              onConfirm={() => void remove()}>
              <Btn variant="danger">
                {tr('common.delete')}
              </Btn>
            </Popconfirm>
          )}
        </div>
        {shownPreview && (
          <div style={{ marginTop: 16 }}>
            <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
              <Tag color="blue">{tr('hub.personaReadOnly')}</Tag>
              {testResult?.adminPersona && (
                <Tag color="red">{tr('hub.personaAdmin')}</Tag>
              )}
              {shownPreview.visibleModules.map((module) => (
                <Tag key={module}>{module}</Tag>
              ))}
            </div>
            <p className="muted" style={{ margin: '8px 0 4px' }}>
              {tr('hub.personaEffective', [
                String(shownPreview.effectivePermissions.length),
              ])}
            </p>
            <div style={{
              display: 'flex', gap: 6, flexWrap: 'wrap',
              maxHeight: 160, overflowY: 'auto',
            }}>
              {shownPreview.effectivePermissions.map((permission) => (
                <Tag key={permission}>{permission}</Tag>
              ))}
              {shownPreview.effectivePermissions.length === 0 && (
                <span className="muted">
                  {tr('hub.personaNoPermission')}
                </span>
              )}
            </div>
          </div>
        )}
        {diff && (
          <div style={{ marginTop: 16 }}>
            <strong>
              v{diff.leftVersion} → v{diff.rightVersion}
            </strong>
            <div style={{
              display: 'flex', gap: 6, flexWrap: 'wrap',
              marginTop: 6,
            }}>
              {diff.permissionsAdded.map((permission) => (
                <Tag key={`+${permission}`} color="green">
                  +{permission}
                </Tag>
              ))}
              {diff.permissionsRemoved.map((permission) => (
                <Tag key={`-${permission}`} color="red">
                  -{permission}
                </Tag>
              ))}
              {diff.permissionsAdded.length === 0
                && diff.permissionsRemoved.length === 0 && (
                <span className="muted">
                  {tr('hub.personaDiffNone')}
                </span>
              )}
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
