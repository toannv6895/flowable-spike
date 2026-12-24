import { t as tr, useLocale } from '../../i18n';
import { useEffect, useMemo, useState } from 'react';
import {
  Button, Input, Modal, Popconfirm, Segmented, Select, Skeleton, Tag,
} from 'antd';
import {
  CheckOutlined, CloseOutlined, DeleteOutlined, EyeOutlined,
  HistoryOutlined, LockOutlined, PlusOutlined, RollbackOutlined,
  SafetyCertificateOutlined, SaveOutlined, SearchOutlined,
  TeamOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { IconBtn, RefreshBtn, toastError, toastSuccess } from '../ui';
import { RbacDecision, hubApi } from './api';
import { formatDateTime, groupLabel, hubApiPending } from './logic';
import {
  HubRole, PermissionDef, PublishApproval, RoleVersion,
  approvalState, cycleGrant,
  diffVersions, grantEffect, groupCatalog, isSensitivePermission,
  menuVisibility, nonMatrixGrants, permLabel, removeGrant,
  roleNameError, slugRoleKey,
} from './rbacLogic';
import { HubEmpty, HubError } from './shared';

// Bảo mật → Vai trò (lát 2): cấp quản trị/chỉ đọc, ma trận
// permission theo catalog thật /api/rbac/permissions
// (cho phép/chặn/không cấp), gán user/group, lịch sử
// version/diff/rollback, mô phỏng qua /api/rbac/simulate +
// effective-permissions (menu ẩn theo quyền Xem), trạng thái
// duyệt hai người + xác thực tăng cường hiển thị.
// Không dữ liệu mẫu; mọi số liệu từ API thật.

interface DirectoryUser { id: string; label?: string; groups?: string[] }
interface DirectoryGroup { id: string; label?: string }

type RoleTab = 'permissions' | 'assign' | 'history' | 'simulate';

function statusTag(status?: string) {
  if (status === 'draft') {
    return <Tag color="gold">{tr('hub.roleStatusDraft')}</Tag>;
  }
  if (status === 'retired') {
    return <Tag>{tr('hub.roleStatusRetired')}</Tag>;
  }
  return <Tag color="green">{tr('hub.roleStatusPublished')}</Tag>;
}

export function RolesPanel({ identity, canWrite }: {
  identity: Identity; canWrite: boolean;
}) {
  const locale = useLocale();
  const [roles, setRoles] = useState<HubRole[]>([]);
  const [catalog, setCatalog] = useState<PermissionDef[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [unavailable, setUnavailable] = useState(false);
  const [query, setQuery] = useState('');
  const [permQuery, setPermQuery] = useState('');
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [draft, setDraft] = useState<HubRole | null>(null);
  const [users, setUsers] = useState<DirectoryUser[]>([]);
  const [orgUsers, setOrgUsers] = useState<DirectoryUser[]>([]);
  const [groups, setGroups] = useState<DirectoryGroup[]>([]);
  const [creating, setCreating] = useState(false);
  const [newName, setNewName] = useState('');
  const [busy, setBusy] = useState(false);
  const [tab, setTab] = useState<RoleTab>('permissions');
  const [versions, setVersions] = useState<RoleVersion[]>([]);
  const [versionsLoading, setVersionsLoading] = useState(false);
  const [stepUpEnabled, setStepUpEnabled] =
    useState<boolean | null>(null);
  const [simUser, setSimUser] = useState('');
  const [simPermission, setSimPermission] = useState<string>('');
  const [decision, setDecision] = useState<RbacDecision | null>(null);
  const [effective, setEffective] = useState<string[] | null>(null);
  const [simBusy, setSimBusy] = useState(false);
  const [nonce, setNonce] = useState(0);
  const [approvals, setApprovals] = useState<PublishApproval[]>([]);
  const [assignReason, setAssignReason] = useState('');
  const [assignDays, setAssignDays] = useState(90);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    Promise.all([
      hubApi.listRoles(identity),
      hubApi.listPermissions(identity),
    ]).then(([loaded, permissions]) => {
      if (cancelled) return;
      setRoles(loaded); setCatalog(permissions);
      setError(null); setUnavailable(false); setLoading(false);
      setSimPermission((prev) => prev
        || permissions.find((p) => p.key === 'work:case:view')?.key
        || permissions[0]?.key || '');
    }).catch((loadError) => {
      if (cancelled) return;
      setLoading(false); setRoles([]);
      if (hubApiPending(loadError)) {
        setUnavailable(true); setError(null);
      } else {
        setUnavailable(false); setError(describeError(loadError));
      }
    });
    hubApi.orgUsers(identity)
      .then((loaded) => { if (!cancelled) setOrgUsers(loaded); })
      .catch(() => { if (!cancelled) setOrgUsers([]); });
    hubApi.identity(identity)
      .then((loaded) => {
        if (cancelled) return;
        setUsers(loaded.users); setGroups(loaded.groups);
      })
      .catch(() => { /* danh bạ trống khi API lỗi */ });
    if (canWrite) {
      hubApi.listPublishApprovals(identity)
        .then((loaded) => { if (!cancelled) setApprovals(loaded); })
        .catch(() => { if (!cancelled) setApprovals([]); });
    }
    hubApi.stepUpPolicy(identity)
      .then((policy) => {
        if (!cancelled) setStepUpEnabled(Boolean(policy.enabled));
      })
      .catch(() => { if (!cancelled) setStepUpEnabled(null); });
    return () => { cancelled = true; };
  }, [identity, nonce, canWrite]);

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
        ?? users.find((u) => !(u.groups ?? []).some(
          (g) => g === 'admin' || g === 'access-hub'))
        ?? users[0];
      setSimUser(preferred.id);
    }
  }, [users, simUser]);

  // Lịch sử version của vai đang chọn (API thật).
  useEffect(() => {
    if (!selectedId) { setVersions([]); return undefined; }
    let cancelled = false;
    setVersionsLoading(true);
    hubApi.roleVersions(identity, selectedId)
      .then((loaded) => {
        if (!cancelled) {
          setVersions([...loaded].sort(
            (a, b) => b.version - a.version));
          setVersionsLoading(false);
        }
      })
      .catch(() => {
        if (!cancelled) { setVersions([]); setVersionsLoading(false); }
      });
    return () => { cancelled = true; };
  }, [identity, selectedId, nonce]);

  const saved = roles.find((r) => r.id === selectedId) ?? null;
  const dirty = Boolean(draft && saved
    && JSON.stringify(draft) !== JSON.stringify(saved));
  const nameError = draft
    ? roleNameError(draft.name, roles, draft.id) : null;
  const locked = !canWrite || Boolean(draft?.system);
  const catalogSensitive = useMemo(() => new Set(
    catalog.filter((p) => p.sensitive).map((p) => p.key)),
  [catalog]);
  const approval = useMemo(() => approvalState(
    draft?.grants ?? [], saved?.grants ?? [],
    catalog.length > 0 ? catalogSensitive : undefined),
  [draft, saved, catalog, catalogSensitive]);
  const catalogGroups = useMemo(() => {
    const needle = permQuery.trim().toLowerCase();
    const filtered = needle
      ? catalog.filter((p) => p.key.toLowerCase().includes(needle)
        || (p.description ?? '').toLowerCase().includes(needle))
      : catalog;
    return groupCatalog(filtered);
  }, [catalog, permQuery]);
  const extraGrants = useMemo(() => nonMatrixGrants(
    draft?.grants ?? [], new Set(catalog.map((c) => c.key))),
  [draft, catalog]);
  const menus = useMemo(
    () => (effective ? menuVisibility(effective) : null), [effective]);

  const select = (role: HubRole) => {
    setSelectedId(role.id);
    setDraft(structuredClone(role));
    setDecision(null); setEffective(null);
  };
  const patchDraft = (part: Partial<HubRole>) =>
    setDraft((prev) => (prev ? { ...prev, ...part } : prev));

  const save = async () => {
    if (!draft || busy || nameError) return;
    setBusy(true);
    try {
      // QA D-09: chặn lost-update ở UI — bản published đã đổi
      // từ lúc mở thì tải lại thay vì ghi đè lặng.
      if (saved) {
        const versions = await hubApi.roleVersions(
          identity, draft.id).catch(() => []);
        const published = versions.find(
          (v) => v.status === 'published');
        if (published && published.version !== saved.version) {
          toastError(tr('hub.roleConflict'));
          setNonce((n) => n + 1);
          return;
        }
      }
      const newUsers = draft.userIds.filter(
        (id) => !(saved?.userIds ?? []).includes(id));
      if (newUsers.length > 0 && !assignReason.trim()) {
        toastError(tr('hub.assignReasonRequired'));
        setTab('assign');
        return;
      }
      const updated = await hubApi.updateRole(identity, draft,
        assignReason.trim() ? {
          reason: assignReason.trim(),
          expiresAt: new Date(Date.now()
            + assignDays * 24 * 3600 * 1000).toISOString(),
        } : undefined);
      setRoles((prev) => prev.map(
        (r) => (r.id === updated.id ? updated : r)));
      setDraft(structuredClone(updated));
      setNonce((n) => n + 1);
      toastSuccess(updated.pendingApproval
        ? tr('hub.publishPendingApproval')
        : tr('hub.roleSaved'));
    } catch (saveError) {
      toastError(describeError(saveError));
    } finally { setBusy(false); }
  };

  const create = async () => {
    const name = newName.trim();
    if (!name || roleNameError(name, roles) || busy) return;
    if (roles.some((r) => r.id === slugRoleKey(name))) {
      toastError(tr('hub.roleNameTaken'));
      return;
    }
    setBusy(true);
    try {
      const role = await hubApi.createRole(identity, name);
      setRoles((prev) => [...prev, role]);
      select(role); setCreating(false); setNewName('');
      toastSuccess(tr('hub.roleCreated'));
    } catch (createError) {
      toastError(describeError(createError));
    } finally { setBusy(false); }
  };

  const remove = async (role: HubRole) => {
    try {
      await hubApi.deleteRole(identity, role.id);
      setRoles((prev) => prev.filter((r) => r.id !== role.id));
      if (selectedId === role.id) {
        setSelectedId(null); setDraft(null);
      }
      toastSuccess(tr('hub.roleDeleted'));
    } catch (deleteError) {
      toastError(describeError(deleteError));
    }
  };

  const rollback = async (version: RoleVersion) => {
    if (!draft || busy) return;
    setBusy(true);
    try {
      const updated = await hubApi.rollbackRole(
        identity, draft.id, version);
      setRoles((prev) => prev.map(
        (r) => (r.id === updated.id ? updated : r)));
      setDraft(structuredClone(updated));
      setNonce((n) => n + 1);
      toastSuccess(updated.pendingApproval
        ? tr('hub.publishPendingApproval')
        : tr('hub.roleRolledBack'));
    } catch (rollbackError) {
      toastError(describeError(rollbackError));
    } finally { setBusy(false); }
  };

  const decideApproval = async (approval: PublishApproval,
                                approve: boolean) => {
    if (busy) return;
    setBusy(true);
    try {
      if (approve) {
        await hubApi.approvePublish(identity, approval.id);
        toastSuccess(tr('hub.approvalApproved'));
      } else {
        await hubApi.rejectPublish(identity, approval.id,
          tr('hub.approvalRejectReason'));
        toastSuccess(tr('hub.approvalRejected'));
      }
      setNonce((n) => n + 1);
    } catch (decideError) {
      toastError(describeError(decideError));
    } finally { setBusy(false); }
  };

  const simulate = async () => {
    const target = users.find((u) => u.id === simUser);
    if (!target || !simPermission || simBusy) return;
    setSimBusy(true);
    try {
      const [result, permissions] = await Promise.all([
        hubApi.simulatePermission(identity, target.id,
          target.groups ?? [], simPermission),
        hubApi.effectivePermissions(identity, target.id,
          target.groups ?? []),
      ]);
      setDecision(result); setEffective(permissions);
    } catch (simError) {
      toastError(describeError(simError));
    } finally { setSimBusy(false); }
  };

  const rows = roles.filter((role) => !query.trim()
    || role.name.toLowerCase().includes(query.trim().toLowerCase()));

  const saveButton = canWrite && draft && !draft.system && (
    approval.requiresTwoPerson ? (
      <Popconfirm
        title={tr('hub.publishSensitiveConfirm', [
          approval.sensitiveAdded.join(', '),
        ])}
        okText={tr('common.save')} cancelText={tr('common.cancel')}
        onConfirm={() => { void save(); }}>
        <Button type="primary" icon={<SaveOutlined aria-hidden />}
          loading={busy} disabled={!dirty || Boolean(nameError)}>
          {tr('common.save')}
        </Button>
      </Popconfirm>
    ) : (
      <Button type="primary" icon={<SaveOutlined aria-hidden />}
        loading={busy} disabled={!dirty || Boolean(nameError)}
        onClick={() => { void save(); }}>
        {tr('common.save')}
      </Button>
    )
  );

  return (
    <div data-region="hub.roles">
      <div className="hub-filters">
        <Input className="hub-search" value={query}
          aria-label={tr('hub.roleSearch')}
          placeholder={tr('hub.roleSearch')}
          prefix={<SearchOutlined aria-hidden />}
          onChange={(event) => setQuery(event.target.value)} />
        <Tag color={canWrite ? 'blue' : 'default'}>
          {canWrite ? tr('hub.roleLevelAdmin')
            : tr('hub.roleLevelRead')}
        </Tag>
        {canWrite && (
          <Button type="primary" data-primary="true" disabled={unavailable}
            icon={<PlusOutlined aria-hidden />}
            onClick={() => setCreating(true)}>
            {tr('hub.roleCreate')}
          </Button>
        )}
        <RefreshBtn label={tr('hub.reload')}
          onClick={() => setNonce((n) => n + 1)} />
      </div>
      <HubError error={error} />
      {unavailable && !loading && (
        <HubEmpty text={tr('common.unavailable')} />
      )}
      {loading ? (
        <Skeleton active paragraph={{ rows: 5 }} />
      ) : unavailable ? null : (
        <div className="hub-rbac-grid">
          <div className="hub-rbac-list" role="listbox"
            aria-label={tr('hub.securityRoles')}>
            {rows.map((role) => (
              <div key={role.id}
                data-row="true"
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
                    {' · '}
                    {tr('hub.roleVersion', [role.version])}
                  </span>
                </button>
                {role.status !== 'published'
                  && statusTag(role.status)}
                {role.draftVersion != null && (
                  <Tag color="gold">
                    {tr('hub.roleDraftPending', [role.draftVersion])}
                  </Tag>
                )}
                {(role.grants ?? []).some((g) => g.effect === 'allow'
                  && isSensitivePermission(g.permission,
                    catalog.length > 0
                      ? catalogSensitive : undefined)) && (
                  <Tag color="red">
                    <LockOutlined aria-hidden />{' '}
                    {tr('hub.permSensitive')}
                  </Tag>
                )}
                {role.system && <Tag>{tr('hub.roleSystem')}</Tag>}
              </div>
            ))}
            {rows.length === 0 && !error && !unavailable && (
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
                {statusTag(draft.status)}
                <Tag>{tr('hub.rolePermCount', [
                  catalog.length > 0
                    ? catalog.filter((def) => grantEffect(
                      draft.grants ?? [], def.key) === 'allow').length
                    : (draft.grants ?? []).filter(
                      (g) => g.effect === 'allow').length,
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
                  {saveButton}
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

              {/* Trạng thái duyệt hai người + step-up */}
              <div className="hub-rbac-approval"
                aria-label={tr('hub.approvalTwoPerson')}>
                <Tag color={approval.requiresTwoPerson
                  ? 'red' : 'default'}>
                  <SafetyCertificateOutlined aria-hidden />{' '}
                  {tr('hub.approvalTwoPerson')}:{' '}
                  {approval.requiresTwoPerson
                    ? tr('hub.approvalRequired')
                    : tr('hub.approvalNotRequired')}
                </Tag>
                <Tag color={stepUpEnabled ? 'blue' : 'default'}>
                  <LockOutlined aria-hidden /> {tr('hub.stepUp')}:{' '}
                  {stepUpEnabled === null
                    ? tr('hub.stepUpUnknown')
                    : stepUpEnabled
                      ? tr('hub.stepUpOn') : tr('hub.stepUpOff')}
                  {approval.requiresStepUp
                    ? ` · ${tr('hub.approvalRequired')}` : ''}
                </Tag>
                {approval.sensitiveAdded.length > 0 && (
                  <span className="muted">
                    {approval.sensitiveAdded.join(' · ')}
                  </span>
                )}
              </div>

              {canWrite && approvals.length > 0 && (
                <div className="hub-rbac-approval"
                  aria-label={tr('hub.approvalPendingList')}>
                  <strong>{tr('hub.approvalPendingList')}</strong>
                  {approvals.map((item) => (
                    <span key={item.id} className="muted">
                      {item.roleKey} · {tr('hub.roleVersion', [
                        item.draftVersion])} ·{' '}
                      {tr('hub.approvalRequestedBy', [
                        item.requestedBy])}
                      {item.expiresAt && (
                        <> · {tr('hub.approvalExpires', [
                          formatDateTime(item.expiresAt)])}</>
                      )}{' '}
                      <Popconfirm
                        title={tr('hub.approvalApproveConfirm', [
                          item.roleKey])}
                        okText={tr('hub.approvalApprove')}
                        cancelText={tr('common.cancel')}
                        onConfirm={() => {
                          void decideApproval(item, true);
                        }}>
                        <Button size="small" loading={busy}>
                          {tr('hub.approvalApprove')}
                        </Button>
                      </Popconfirm>{' '}
                      <Popconfirm
                        title={tr('hub.approvalRejectConfirm', [
                          item.roleKey])}
                        okText={tr('hub.approvalReject')}
                        cancelText={tr('common.cancel')}
                        onConfirm={() => {
                          void decideApproval(item, false);
                        }}>
                        <Button size="small" danger loading={busy}>
                          {tr('hub.approvalReject')}
                        </Button>
                      </Popconfirm>
                    </span>
                  ))}
                </div>
              )}

              <div className="hub-rbac-tabs">
                <Segmented value={tab}
                  aria-label={tr('hub.securityRoles')}
                  onChange={(value) => setTab(value as RoleTab)}
                  options={[
                    { value: 'permissions',
                      label: tr('hub.roleTabPermissions') },
                    { value: 'assign',
                      label: tr('hub.roleTabAssign') },
                    { value: 'history',
                      label: (
                        <span>
                          <HistoryOutlined aria-hidden />{' '}
                          {tr('hub.roleTabHistory')}
                        </span>
                      ) },
                    { value: 'simulate',
                      label: (
                        <span>
                          <EyeOutlined aria-hidden />{' '}
                          {tr('hub.roleTabSimulate')}
                        </span>
                      ) },
                  ]} />
              </div>

              {tab === 'permissions' && (
                <>
                  <div className="hub-rbac-legend">
                    <Input className="hub-search" value={permQuery}
                      aria-label={tr('hub.permSearch')}
                      placeholder={tr('hub.permSearch')}
                      prefix={<SearchOutlined aria-hidden />}
                      onChange={(event) =>
                        setPermQuery(event.target.value)} />
                    <span className="muted">
                      <CheckOutlined aria-hidden />{' '}
                      {tr('hub.permAllow')} ·{' '}
                      <CloseOutlined aria-hidden />{' '}
                      {tr('hub.permDeny')}
                    </span>
                  </div>
                  {catalogGroups.map((group) => (
                    <div key={group.module}
                      className="hub-rbac-matrix-wrap hub-rbac-module-table">
                      <table className="hub-rbac-matrix hub-rbac-catalog">
                        <thead>
                          <tr>
                            <th scope="col">
                              {permLabel(group.module, locale)}
                            </th>
                            {group.actions.map((action) => (
                              <th key={action} scope="col">
                                {permLabel(action, locale)}
                              </th>
                            ))}
                          </tr>
                        </thead>
                        <tbody>
                          {group.resources.map((row) => (
                            <tr key={`${group.module}:${row.resource}`}>
                              <th scope="row"
                                className="hub-rbac-screen">
                                {permLabel(row.resource, locale)}
                              </th>
                              {group.actions.map((action) => {
                                const def = row.permissions[action];
                                if (!def) {
                                  return <td key={action}>—</td>;
                                }
                                const effect = grantEffect(
                                  draft.grants ?? [], def.key);
                                const label = effect === 'allow'
                                  ? tr('hub.permAllow')
                                  : effect === 'deny'
                                    ? tr('hub.permDeny')
                                    : tr('hub.permNone');
                                return (
                                  <td key={action}>
                                    <button type="button"
                                      className={
                                        `hub-rbac-cell ${effect}`}
                                      disabled={locked}
                                      title={`${def.key}${
                                        def.description
                                          ? ` — ${def.description}`
                                          : ''}`}
                                      aria-label={
                                        `${def.key}: ${label}`}
                                      onClick={() => patchDraft({
                                        grants: cycleGrant(
                                          draft.grants ?? [],
                                          def.key),
                                      })}>
                                      {effect === 'allow' && (
                                        <CheckOutlined aria-hidden />
                                      )}
                                      {effect === 'deny' && (
                                        <CloseOutlined aria-hidden />
                                      )}
                                      {effect === 'none' && '–'}
                                      {(def.sensitive
                                        ?? isSensitivePermission(
                                          def.key)) && (
                                        <LockOutlined aria-hidden />
                                      )}
                                    </button>
                                  </td>
                                );
                              })}
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    </div>
                  ))}
                  {extraGrants.length > 0 && (
                    <div className="hub-rbac-extra">
                      <h4>{tr('hub.roleExtraGrants')}</h4>
                      <div className="hub-chips">
                        {extraGrants.map((grant) => (
                          <span key={`${grant.permission}|${grant.effect}|${
                            grant.scope?.type}|${grant.scope?.key}`}
                            className="hub-chip">
                            {grant.effect === 'deny'
                              ? `${tr('hub.permDeny')}: ` : ''}
                            {grant.permission}
                            {grant.scope
                              && grant.scope.type !== 'tenant'
                              ? ` · ${grant.scope.type}:${grant.scope.key}`
                              : ''}
                            {!locked && (
                              <button type="button"
                                className="hub-rbac-chip-x"
                                aria-label={`${tr('common.delete')} ${
                                  grant.permission}`}
                                onClick={() => patchDraft({
                                  grants: removeGrant(
                                    draft.grants ?? [], grant),
                                })}>
                                <CloseOutlined aria-hidden />
                              </button>
                            )}
                          </span>
                        ))}
                      </div>
                    </div>
                  )}
                </>
              )}

              {tab === 'assign' && (
                <div className="hub-rbac-columns">
                  <section aria-label={tr('hub.roleAssign')}>
                    <h4>{tr('hub.roleAssign')}</h4>
                    <label className="hub-rbac-field">
                      <span className="muted">{tr('common.users')}</span>
                      <Select mode="multiple" value={draft.userIds}
                        disabled={locked} allowClear
                        aria-label={tr('common.users')}
                        placeholder={tr('common.users')}
                        options={[
                          ...orgUsers,
                          ...draft.userIds
                            .filter((id) => !orgUsers.some(
                              (u) => u.id === id))
                            .map((id): DirectoryUser => ({ id })),
                        ].map((u) => ({
                          value: u.id,
                          label: u.label && u.label !== u.id
                            ? `${u.label} (${u.id})` : u.id,
                        }))}
                        onChange={(userIds) =>
                          patchDraft({ userIds })} />
                    </label>
                    <label className="hub-rbac-field">
                      <span className="muted">
                        {tr('common.groups')}
                      </span>
                      <Select mode="multiple" value={draft.groupIds}
                        disabled={locked} allowClear
                        aria-label={tr('common.groups')}
                        placeholder={tr('common.groups')}
                        options={groups.map((g) => ({
                          value: g.id, label: groupLabel(g.id),
                        }))}
                        onChange={(groupIds) =>
                          patchDraft({ groupIds })} />
                    </label>
                    <label className="hub-rbac-field">
                      <span className="muted">
                        {tr('hub.assignReason')}
                      </span>
                      <Input value={assignReason} disabled={locked}
                        aria-label={tr('hub.assignReason')}
                        placeholder={tr('hub.assignReasonPlaceholder')}
                        onChange={(event) =>
                          setAssignReason(event.target.value)} />
                    </label>
                    <label className="hub-rbac-field">
                      <span className="muted">
                        {tr('hub.assignExpiry')}
                      </span>
                      <Select value={assignDays} disabled={locked}
                        aria-label={tr('hub.assignExpiry')}
                        options={[30, 90, 180, 365].map((days) => ({
                          value: days,
                          label: tr('hub.assignExpiryDays', [days]),
                        }))}
                        onChange={(days) => setAssignDays(days)} />
                    </label>
                  </section>
                  <section aria-label={tr('hub.roleAssign')}>
                    <h4>{tr('hub.roleScopeTenant')}</h4>
                    <ul className="hub-rbac-sim-list">
                      {(draft.assignments ?? []).map((item) => (
                        <li key={item.id}>
                          <span>
                            {item.subjectType === 'group'
                              ? groupLabel(item.subjectId)
                              : item.subjectId}
                          </span>
                          <span className="muted">
                            {!item.scope
                              || item.scope.type === 'tenant'
                              ? tr('hub.roleScopeTenant')
                              : `${item.scope.type}: ${item.scope.key}`}
                            {item.expiresAt && (
                              <> · {tr('hub.assignmentExpires', [
                                formatDateTime(item.expiresAt)])}</>
                            )}
                            {item.reason && <> · {item.reason}</>}
                          </span>
                        </li>
                      ))}
                    </ul>
                  </section>
                </div>
              )}

              {tab === 'history' && (
                <div aria-label={tr('hub.roleTabHistory')}>
                  {versionsLoading
                    ? <Skeleton active paragraph={{ rows: 3 }} />
                    : versions.length === 0
                      ? <HubEmpty text={tr('hub.roleHistoryEmpty')} />
                      : (
                        <ul className="hub-rbac-history">
                          {versions.map((version, index) => {
                            const previous = versions[index + 1]
                              ?? null;
                            const diff = diffVersions(
                              previous, version);
                            const twoPerson = version.publishedBy
                              && version.createdBy
                              && version.publishedBy
                                !== version.createdBy;
                            return (
                              <li key={version.version}
                                className="hub-rbac-version">
                                <div className="hub-rbac-version-head">
                                  <strong>
                                    {tr('hub.roleVersion', [
                                      version.version,
                                    ])}
                                  </strong>
                                  {statusTag(version.status)}
                                  {version.contentHash && (
                                    <span className="muted">
                                      #{version.contentHash.slice(0, 8)}
                                    </span>
                                  )}
                                  <span className="muted">
                                    {formatDateTime(
                                      version.publishedAt
                                        ?? version.updatedAt)}
                                  </span>
                                  {canWrite
                                    && version.status !== 'published'
                                    && (
                                      <Popconfirm
                                        title={tr(
                                          'hub.roleRollbackConfirm',
                                          [version.version])}
                                        okText={tr('hub.roleRollback')}
                                        cancelText={tr('common.cancel')}
                                        onConfirm={() => {
                                          void rollback(version);
                                        }}>
                                        <Button size="small"
                                          icon={(
                                            <RollbackOutlined
                                              aria-hidden />
                                          )}
                                          loading={busy}>
                                          {tr('hub.roleRollback')}
                                        </Button>
                                      </Popconfirm>
                                    )}
                                </div>
                                <div className="muted hub-rbac-version-meta">
                                  {version.createdBy && (
                                    <span>
                                      {tr('hub.roleCreatedBy', [
                                        version.createdBy,
                                      ])}
                                    </span>
                                  )}
                                  {version.publishedBy && (
                                    <span>
                                      {tr('hub.rolePublishedBy', [
                                        version.publishedBy,
                                      ])}
                                    </span>
                                  )}
                                  <Tag color={twoPerson
                                    ? 'green' : 'default'}>
                                    {tr('hub.approvalTwoPerson')}:{' '}
                                    {twoPerson
                                      ? tr('hub.approvalTwoDone')
                                      : tr('hub.approvalOnePerson')}
                                  </Tag>
                                </div>
                                <div className="hub-chips">
                                  {diff.added.map((g) => (
                                    <span key={`+${g.permission}`}
                                      className="hub-chip">
                                      {tr('hub.roleDiffAdded')}:{' '}
                                      {g.permission}
                                      {g.effect === 'deny'
                                        ? ` (${tr('hub.permDeny')})`
                                        : ''}
                                    </span>
                                  ))}
                                  {diff.removed.map((g) => (
                                    <span key={`-${g.permission}`}
                                      className="hub-chip">
                                      {tr('hub.roleDiffRemoved')}:{' '}
                                      {g.permission}
                                    </span>
                                  ))}
                                  {diff.added.length === 0
                                    && diff.removed.length === 0 && (
                                    <span className="muted">
                                      {tr('hub.roleDiffNone')}
                                    </span>
                                  )}
                                </div>
                              </li>
                            );
                          })}
                        </ul>
                      )}
                </div>
              )}

              {tab === 'simulate' && (
                <section aria-label={tr('hub.simulate')}>
                  <div className="hub-rbac-columns">
                    <div>
                      <label className="hub-rbac-field">
                        <span className="muted">
                          {tr('hub.simulateUser')}
                        </span>
                        <Select value={simUser || undefined}
                          aria-label={tr('hub.simulateUser')}
                          placeholder={tr('hub.simulateUser')}
                          options={users.map((u) => ({
                            value: u.id,
                            label: u.label && u.label !== u.id
                              ? `${u.label} (${u.id})` : u.id,
                          }))}
                          onChange={(value) => {
                            setSimUser(value);
                            setDecision(null); setEffective(null);
                          }} />
                      </label>
                      <label className="hub-rbac-field">
                        <span className="muted">
                          {tr('hub.simulatePermission')}
                        </span>
                        <Select value={simPermission || undefined}
                          showSearch
                          aria-label={tr('hub.simulatePermission')}
                          placeholder={tr('hub.simulatePermission')}
                          options={catalog.map((p) => ({
                            value: p.key,
                            label: p.description
                              ? `${p.key} — ${p.description}` : p.key,
                          }))}
                          onChange={setSimPermission} />
                      </label>
                      <Button type="primary"
                        icon={<EyeOutlined aria-hidden />}
                        loading={simBusy}
                        disabled={!simUser || !simPermission}
                        onClick={() => { void simulate(); }}>
                        {tr('hub.simulateCheck')}
                      </Button>
                    </div>
                    <div>
                      {decision && (
                        <>
                          <Tag color={decision.allowed
                            ? 'green' : 'red'}>
                            {decision.allowed
                              ? tr('hub.simulateAllowed')
                              : tr('hub.simulateDenied')}
                            {': '}{decision.permission}
                          </Tag>
                          {decision.matchedRoleKey && (
                            <p className="muted">
                              {tr('hub.simulateMatchedRole', [
                                decision.matchedRoleKey,
                              ])}
                            </p>
                          )}
                          <ul className="hub-rbac-sim-list hub-rbac-explain">
                            {(decision.explanation ?? []).map(
                              (line) => (
                                <li key={line}><span>{line}</span></li>
                              ))}
                          </ul>
                        </>
                      )}
                    </div>
                  </div>
                  {effective && menus && (
                    <div className="hub-rbac-sim-menus">
                      <h4>
                        {tr('hub.simulateEffective', [
                          effective.length,
                        ])}
                      </h4>
                      <div className="hub-chips">
                        {effective.map((key) => (
                          <span key={key} className="hub-chip">
                            {key}
                          </span>
                        ))}
                      </div>
                      <p>
                        <strong>{tr('hub.simulateMenuVisible')}:</strong>{' '}
                        {menus.visible.map(
                          (s) => tr(s.labelKey)).join(' · ') || '—'}
                      </p>
                      <p className="muted">
                        <strong>{tr('hub.simulateMenuHidden')}:</strong>{' '}
                        {menus.hidden.map(
                          (s) => tr(s.labelKey)).join(' · ') || '—'}
                      </p>
                    </div>
                  )}
                </section>
              )}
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
