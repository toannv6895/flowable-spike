import { t as tr } from '../../i18n';
import { Fragment, useEffect, useMemo, useRef, useState } from 'react';
import {
  Button, Checkbox, Input, Modal, Popconfirm, Select, Skeleton, Tag,
} from 'antd';
import {
  DeleteOutlined, EyeOutlined, PlusOutlined, SaveOutlined,
  SearchOutlined, TeamOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { IconBtn, RefreshBtn, toastError, toastSuccess } from '../ui';
import { hubApi } from './api';
import { groupLabel, hubApiPending } from './logic';
import {
  HubRole, MOCK_DIRECTORY, PERMISSION_MODULES, PERM_ACTIONS,
  PermAction, countPermissions, moduleState, roleNameError, seedRoles,
  simulateUser, toggleModule, togglePermission,
} from './rbacLogic';
import { HubEmpty, HubError } from './shared';

// Bảo mật → Vai trò: danh sách vai, ma trận Xem/Sửa/Xoá theo
// module/màn hình, gán user/group, mô phỏng user thấy gì.
// API /api/hub/roles chưa hợp nhất thì dữ liệu mẫu tại chỗ +
// nhãn "Dữ liệu mẫu" (contract docs/hub-rbac-environment-contract.md).

interface DirectoryUser { id: string; label?: string; groups?: string[] }
interface DirectoryGroup { id: string; label?: string }

const ACTION_LABELS: Record<PermAction, () => string> = {
  view: () => tr('hub.permView'),
  edit: () => tr('hub.permEdit'),
  delete: () => tr('hub.permDelete'),
};

export function RolesPanel({ identity, canWrite }: {
  identity: Identity; canWrite: boolean;
}) {
  const [roles, setRoles] = useState<HubRole[]>([]);
  const [mock, setMock] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [query, setQuery] = useState('');
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [draft, setDraft] = useState<HubRole | null>(null);
  const [users, setUsers] = useState<DirectoryUser[]>([]);
  const [groups, setGroups] = useState<DirectoryGroup[]>([]);
  const [creating, setCreating] = useState(false);
  const [newName, setNewName] = useState('');
  const [busy, setBusy] = useState(false);
  const [simUser, setSimUser] = useState<string>('');
  const [nonce, setNonce] = useState(0);
  const mockRef = useRef(false);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    hubApi.listRoles(identity)
      .then((loaded) => {
        if (cancelled) return;
        setRoles(loaded); setMock(false); setError(null);
        setLoading(false);
      })
      .catch((loadError) => {
        if (cancelled) return;
        setLoading(false);
        if (hubApiPending(loadError)) {
          // Vai mẫu đi cùng danh bạ mẫu: mô phỏng mới khớp người.
          mockRef.current = true;
          setRoles(seedRoles()); setMock(true); setError(null);
          setUsers(MOCK_DIRECTORY.users);
          setGroups(MOCK_DIRECTORY.groups);
          setSimUser('tuan.audit');
        } else {
          setRoles([]); setMock(false);
          setError(describeError(loadError));
        }
      });
    hubApi.identity(identity)
      .then((loaded) => {
        if (cancelled || mockRef.current) return;
        setUsers(loaded.users);
        setGroups(loaded.groups);
      })
      .catch(() => {
        if (cancelled) return;
        setUsers(MOCK_DIRECTORY.users);
        setGroups(MOCK_DIRECTORY.groups);
      });
    return () => { cancelled = true; };
  }, [identity, nonce]);

  // Auto-select vai đầu tiên (không phải vai hệ thống nếu có lựa chọn).
  useEffect(() => {
    if (roles.length === 0) return;
    if (!roles.some((r) => r.id === selectedId)) {
      const first = roles.find((r) => !r.system) ?? roles[0];
      setSelectedId(first.id);
      setDraft(structuredClone(first));
    }
  }, [roles, selectedId]);

  useEffect(() => {
    if (!simUser && users.length > 0) {
      const preferred = users.find((u) => u.id === 'tuan.audit')
        ?? users.find((u) => !(u.groups ?? []).includes('admin'))
        ?? users[0];
      setSimUser(preferred.id);
    }
  }, [users, simUser]);

  const saved = roles.find((r) => r.id === selectedId) ?? null;
  const dirty = Boolean(draft && saved
    && JSON.stringify(draft) !== JSON.stringify(saved));
  const nameError = draft
    ? roleNameError(draft.name, roles, draft.id) : null;
  const locked = !canWrite || Boolean(draft?.system);

  const select = (role: HubRole) => {
    setSelectedId(role.id);
    setDraft(structuredClone(role));
  };

  const patchDraft = (part: Partial<HubRole>) =>
    setDraft((prev) => (prev ? { ...prev, ...part } : prev));

  const save = async () => {
    if (!draft || busy || nameError) return;
    setBusy(true);
    try {
      if (mock) {
        const next = { ...draft, version: draft.version + 1 };
        setRoles((prev) => prev.map(
          (r) => (r.id === next.id ? next : r)));
        setDraft(structuredClone(next));
      } else {
        const updated = await hubApi.updateRole(identity, draft);
        setRoles((prev) => prev.map(
          (r) => (r.id === updated.id ? updated : r)));
        setDraft(structuredClone(updated));
      }
      toastSuccess(tr('hub.roleSaved'));
    } catch (saveError) {
      toastError(describeError(saveError));
    } finally {
      setBusy(false);
    }
  };

  const create = async () => {
    const name = newName.trim();
    if (!name || roleNameError(name, roles) || busy) return;
    setBusy(true);
    try {
      const role: HubRole = mock
        ? {
          id: `role-${Date.now()}`, name, version: 1,
          permissions: {}, userIds: [], groupIds: [],
        }
        : await hubApi.createRole(identity, name);
      setRoles((prev) => [...prev, role]);
      select(role);
      setCreating(false);
      setNewName('');
      toastSuccess(tr('hub.roleCreated'));
    } catch (createError) {
      toastError(describeError(createError));
    } finally {
      setBusy(false);
    }
  };

  const remove = async (role: HubRole) => {
    try {
      if (!mock) await hubApi.deleteRole(identity, role.id);
      setRoles((prev) => prev.filter((r) => r.id !== role.id));
      if (selectedId === role.id) {
        setSelectedId(null);
        setDraft(null);
      }
      toastSuccess(tr('hub.roleDeleted'));
    } catch (deleteError) {
      toastError(describeError(deleteError));
    }
  };

  const rows = roles.filter((role) => !query.trim()
    || role.name.toLowerCase().includes(query.trim().toLowerCase()));

  const simRoles = useMemo(() => (draft
    ? roles.map((r) => (r.id === draft.id ? draft : r)) : roles),
  [roles, draft]);
  const simTarget = users.find((u) => u.id === simUser);
  const simulation = simTarget
    ? simulateUser(simRoles, simTarget.id, simTarget.groups ?? [])
    : null;

  return (
    <div data-region="hub.roles">
      <div className="hub-filters">
        <Input className="hub-search" value={query}
          aria-label={tr('hub.roleSearch')}
          placeholder={tr('hub.roleSearch')}
          prefix={<SearchOutlined aria-hidden />}
          onChange={(event) => setQuery(event.target.value)} />
        {mock && <Tag color="gold">{tr('hub.mockData')}</Tag>}
        {canWrite && (
          <Button type="primary" icon={<PlusOutlined aria-hidden />}
            onClick={() => setCreating(true)}>
            {tr('hub.roleCreate')}
          </Button>
        )}
        <RefreshBtn label={tr('hub.reload')}
          onClick={() => setNonce((n) => n + 1)} />
      </div>
      <HubError error={error} />
      {loading ? (
        <Skeleton active paragraph={{ rows: 5 }} />
      ) : (
        <div className="hub-rbac-grid">
          <div className="hub-rbac-list" role="listbox"
            aria-label={tr('hub.securityRoles')}>
            {rows.map((role) => (
              <div key={role.id}
                className={`hub-row hub-rbac-row${
                  role.id === selectedId ? ' selected' : ''}`}>
                <button type="button" className="hub-row-main"
                  aria-selected={role.id === selectedId}
                  onClick={() => select(role)}>
                  <strong>
                    <TeamOutlined aria-hidden /> {role.name}
                  </strong>
                  <span className="muted">
                    {tr('hub.roleMembers', [
                      role.userIds.length, role.groupIds.length,
                    ])}
                  </span>
                </button>
                {role.system && (
                  <Tag>{tr('hub.roleSystem')}</Tag>
                )}
              </div>
            ))}
            {rows.length === 0 && !error && (
              <HubEmpty text={tr('hub.roleEmpty')} />
            )}
          </div>

          {draft && (
            <div className="hub-rbac-detail">
              <div className="hub-detail-head">
                <Input className="hub-rbac-name" value={draft.name}
                  disabled={locked}
                  aria-label={tr('hub.roleName')}
                  status={nameError ? 'error' : undefined}
                  onChange={(event) => patchDraft({
                    name: event.target.value,
                  })} />
                <Tag>{tr('hub.rolePermCount', [
                  countPermissions(draft.permissions),
                ])}</Tag>
                {dirty && <Tag color="gold">{tr('hub.unsaved')}</Tag>}
                <span className="hub-row-actions">
                  {canWrite && !draft.system && (
                    <Popconfirm
                      title={tr('hub.roleDeleteConfirm', [draft.name])}
                      okText={tr('common.delete')}
                      cancelText={tr('common.cancel')}
                      okButtonProps={{ danger: true }}
                      onConfirm={() => { void remove(draft); }}>
                      <span>
                        <IconBtn label={tr('common.delete')} danger>
                          <DeleteOutlined aria-hidden />
                        </IconBtn>
                      </span>
                    </Popconfirm>
                  )}
                  {canWrite && !draft.system && (
                    <Button type="primary"
                      icon={<SaveOutlined aria-hidden />}
                      loading={busy} disabled={!dirty || Boolean(nameError)}
                      onClick={() => { void save(); }}>
                      {tr('common.save')}
                    </Button>
                  )}
                </span>
              </div>
              {nameError === 'taken' && (
                <p className="hub-error" role="alert">
                  {tr('hub.roleNameTaken')}
                </p>
              )}
              <Input className="hub-rbac-desc"
                value={draft.description ?? ''} disabled={locked}
                aria-label={tr('hub.roleDescription')}
                placeholder={tr('hub.roleDescription')}
                onChange={(event) => patchDraft({
                  description: event.target.value,
                })} />

              <div className="hub-rbac-matrix-wrap">
                <table className="hub-rbac-matrix">
                  <thead>
                    <tr>
                      <th scope="col">{tr('hub.permScreen')}</th>
                      {PERM_ACTIONS.map((action) => (
                        <th key={action} scope="col">
                          {ACTION_LABELS[action]()}
                        </th>
                      ))}
                    </tr>
                  </thead>
                  <tbody>
                    {PERMISSION_MODULES.map((module) => (
                      <Fragment key={module.id}>
                        <tr className="hub-rbac-module">
                          <th scope="row">{tr(module.labelKey)}</th>
                          {PERM_ACTIONS.map((action) => {
                            const state = moduleState(
                              draft.permissions, module, action);
                            return (
                              <td key={action}>
                                <Checkbox
                                  checked={state === 'all'}
                                  indeterminate={state === 'some'}
                                  disabled={locked}
                                  aria-label={`${tr(module.labelKey)} · ${
                                    ACTION_LABELS[action]()}`}
                                  onChange={(event) => patchDraft({
                                    permissions: toggleModule(
                                      draft.permissions, module, action,
                                      event.target.checked),
                                  })} />
                              </td>
                            );
                          })}
                        </tr>
                        {module.screens.map((screen) => (
                          <tr key={screen.id}>
                            <th scope="row" className="hub-rbac-screen">
                              {tr(screen.labelKey)}
                            </th>
                            {PERM_ACTIONS.map((action) => (
                              <td key={action}>
                                <Checkbox
                                  checked={(draft.permissions[screen.id]
                                    ?? []).includes(action)}
                                  disabled={locked}
                                  aria-label={`${tr(screen.labelKey)} · ${
                                    ACTION_LABELS[action]()}`}
                                  onChange={(event) => patchDraft({
                                    permissions: togglePermission(
                                      draft.permissions, screen.id, action,
                                      event.target.checked),
                                  })} />
                              </td>
                            ))}
                          </tr>
                        ))}
                      </Fragment>
                    ))}
                  </tbody>
                </table>
              </div>

              <div className="hub-rbac-columns">
                <section aria-label={tr('hub.roleAssign')}>
                  <h4>{tr('hub.roleAssign')}</h4>
                  <label className="hub-rbac-field">
                    <span className="muted">{tr('common.users')}</span>
                    <Select mode="multiple" value={draft.userIds}
                      disabled={locked} allowClear
                      aria-label={tr('common.users')}
                      placeholder={tr('common.users')}
                      options={users.map((u) => ({
                        value: u.id,
                        label: u.label && u.label !== u.id
                          ? `${u.label} (${u.id})` : u.id,
                      }))}
                      onChange={(userIds) => patchDraft({ userIds })} />
                  </label>
                  <label className="hub-rbac-field">
                    <span className="muted">{tr('common.groups')}</span>
                    <Select mode="multiple" value={draft.groupIds}
                      disabled={locked} allowClear
                      aria-label={tr('common.groups')}
                      placeholder={tr('common.groups')}
                      options={groups.map((g) => ({
                        value: g.id, label: groupLabel(g.id),
                      }))}
                      onChange={(groupIds) => patchDraft({ groupIds })} />
                  </label>
                </section>

                <section aria-label={tr('hub.simulate')}>
                  <h4>
                    <EyeOutlined aria-hidden /> {tr('hub.simulate')}
                  </h4>
                  <label className="hub-rbac-field">
                    <span className="muted">{tr('hub.simulateUser')}</span>
                    <Select value={simUser || undefined}
                      aria-label={tr('hub.simulateUser')}
                      placeholder={tr('hub.simulateUser')}
                      options={users.map((u) => ({
                        value: u.id,
                        label: u.label && u.label !== u.id
                          ? `${u.label} (${u.id})` : u.id,
                      }))}
                      onChange={setSimUser} />
                  </label>
                  {simulation && (
                    <>
                      <div className="hub-chips hub-rbac-sim-roles">
                        {simulation.roleNames.length > 0
                          ? simulation.roleNames.map((name) => (
                            <span key={name} className="hub-chip">
                              {name}
                            </span>
                          ))
                          : (
                            <span className="muted">
                              {tr('hub.simulateNoRole')}
                            </span>
                          )}
                      </div>
                      <ul className="hub-rbac-sim-list">
                        {simulation.screens.map(
                          ({ screen, module, actions }) => (
                            <li key={screen.id}>
                              <span>
                                {tr(module.labelKey)} ·{' '}
                                {tr(screen.labelKey)}
                              </span>
                              <span className="muted">
                                {actions.map(
                                  (a) => ACTION_LABELS[a](),
                                ).join(' · ')}
                              </span>
                            </li>
                          ))}
                      </ul>
                      <p className="muted hub-rbac-sim-hidden">
                        {tr('hub.simulateHidden', [
                          simulation.hiddenCount,
                        ])}
                      </p>
                    </>
                  )}
                </section>
              </div>
            </div>
          )}
        </div>
      )}

      <Modal open={creating} destroyOnHidden
        title={tr('hub.roleCreate')}
        okText={tr('common.create')} cancelText={tr('common.cancel')}
        confirmLoading={busy}
        okButtonProps={{
          disabled: Boolean(roleNameError(newName, roles)),
        }}
        onOk={() => { void create(); }}
        onCancel={() => { setCreating(false); setNewName(''); }}>
        <Input value={newName} autoFocus
          aria-label={tr('hub.roleName')}
          placeholder={tr('hub.roleName')}
          status={newName && roleNameError(newName, roles)
            ? 'error' : undefined}
          onChange={(event) => setNewName(event.target.value)}
          onPressEnter={() => { void create(); }} />
        {newName && roleNameError(newName, roles) === 'taken' && (
          <p className="hub-error" role="alert">
            {tr('hub.roleNameTaken')}
          </p>
        )}
      </Modal>
    </div>
  );
}
