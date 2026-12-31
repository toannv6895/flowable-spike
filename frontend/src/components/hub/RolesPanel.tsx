import { t as tr, useLocale } from '../../i18n';
import { useEffect, useMemo, useState } from 'react';
import {
  Button, Checkbox, Input, Modal, Popconfirm, Segmented, Select,
  Skeleton, Tag, Tooltip,
} from 'antd';
import {
  CheckOutlined, CloseOutlined, DeleteOutlined, EyeOutlined,
  LockOutlined, PlusOutlined, RollbackOutlined,
  SafetyCertificateOutlined, SaveOutlined, SearchOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { IconBtn, RefreshBtn, toastError, toastSuccess } from '../ui';
import {
  PermissionAccess, PermissionPreview, RbacDecision, hubApi,
} from './api';
import { formatDateTime, groupLabel, hubApiPending } from './logic';
import {
  GrantDiff, GrantEffect, HubRole, PermissionDef, PublishApproval,
  RoleVersion, approvalDiff, approvalRemainingHours, approvalState,
  cycleGrant, diffVersions, featureChanges, grantEffect,
  groupCatalog, isSensitivePermission, menuVisibility,
  nonMatrixGrants, permLabel, permissionLabel,
  removeGrant, roleNameError, slugRoleKey,
} from './rbacLogic';
import { RbacMatrixPanel } from './RbacMatrixPanel';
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
  const [pendingGrants, setPendingGrants] = useState<{
    id: number; approvalId: number; permission: string;
    subjectType: string; subjectId: string; effect: string;
    reason?: string | null; expiresAt?: string | null;
    requestedBy: string;
  }[]>([]);
  const [assignReason, setAssignReason] = useState('');
  const [assignDays, setAssignDays] = useState(90);
  // Feature-centric: xem/sửa theo tính năng thay vì theo vai.
  const [viewMode, setViewMode] =
    useState<'role' | 'feature' | 'matrix'>('role');
  const [featureKey, setFeatureKey] = useState('');
  const [access, setAccess] = useState<PermissionAccess | null>(null);
  const [accessLoading, setAccessLoading] = useState(false);
  const [accessError, setAccessError] = useState<string | null>(null);
  const [accessNonce, setAccessNonce] = useState(0);
  const [roleEdits, setRoleEdits] =
    useState<Record<string, GrantEffect>>({});
  const [pickedUsers, setPickedUsers] = useState<string[]>([]);
  const [pickedGroups, setPickedGroups] = useState<string[]>([]);
  const [featureReason, setFeatureReason] = useState('');
  const [featureTermsOpen, setFeatureTermsOpen] = useState(false);
  const [featureDays, setFeatureDays] =
    useState<number | undefined>(undefined);
  const [featureBusy, setFeatureBusy] = useState(false);
  const [previewUser, setPreviewUser] = useState('');
  const [preview, setPreview] =
    useState<PermissionPreview | null>(null);
  const [previewBusy, setPreviewBusy] = useState(false);
  const [approvalDiffs, setApprovalDiffs] =
    useState<Record<number, GrantDiff | null>>({});
  const [rejectTarget, setRejectTarget] =
    useState<PublishApproval | null>(null);
  const [rejectReason, setRejectReason] = useState('');
  const [pickerQuery, setPickerQuery] = useState('');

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
      const preferred = permissions.find(
        (p) => p.key === 'work:case:view')?.key
        || permissions[0]?.key || '';
      setSimPermission((prev) => prev || preferred);
      setFeatureKey((prev) => prev || preferred);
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
      hubApi.listPendingSubjectGrants(identity)
        .then((loaded) => {
          if (!cancelled) setPendingGrants(loaded);
        })
        .catch(() => { if (!cancelled) setPendingGrants([]); });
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

  // Feature view: tải access thật của permission đang chọn;
  // picker khởi tạo từ gán trực tiếp hiện tại.
  useEffect(() => {
    if (viewMode !== 'feature' || !featureKey) return undefined;
    let cancelled = false;
    setAccessLoading(true); setAccessError(null);
    hubApi.permissionAccess(identity, featureKey)
      .then((loaded) => {
        if (cancelled) return;
        setAccess(loaded); setAccessLoading(false);
        setRoleEdits(Object.fromEntries(
          loaded.roles.map((role) => [role.roleKey, role.effect])));
        setPickedUsers(loaded.subjects
          .filter((x) => x.direct && x.subjectType === 'user')
          .map((x) => x.subjectId));
        setPickedGroups(loaded.subjects
          .filter((x) => x.direct && x.subjectType === 'group')
          .map((x) => x.subjectId));
      })
      .catch((loadError) => {
        if (cancelled) return;
        setAccess(null); setAccessLoading(false);
        setAccessError(describeError(loadError));
      });
    return () => { cancelled = true; };
  }, [identity, viewMode, featureKey, accessNonce]);

  // Diff +/- cho từng thẻ chờ duyệt (roleVersions + diffVersions).
  useEffect(() => {
    if (approvals.length === 0) return undefined;
    let cancelled = false;
    approvals.forEach((item) => {
      hubApi.roleVersions(identity, item.roleKey)
        .then((versions) => {
          if (cancelled) return;
          setApprovalDiffs((prev) => ({
            ...prev,
            [item.id]: approvalDiff(versions, item.draftVersion),
          }));
        })
        .catch(() => {
          if (!cancelled) {
            setApprovalDiffs((prev) => ({ ...prev, [item.id]: null }));
          }
        });
    });
    return () => { cancelled = true; };
  }, [identity, approvals]);

  const directoryUsers = useMemo(() => {
    const merged = new Map<string, DirectoryUser>();
    [...orgUsers, ...users].forEach((user) => {
      if (!merged.has(user.id)) merged.set(user.id, user);
    });
    return [...merged.values()];
  }, [orgUsers, users]);

  useEffect(() => {
    if (!previewUser && directoryUsers.length > 0) {
      setPreviewUser(directoryUsers[0].id);
    }
  }, [directoryUsers, previewUser]);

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
        // Robert L06: a failed versions fetch must abort the save
        // (outer catch toasts), not bypass the conflict guard.
        const versions = await hubApi.roleVersions(
          identity, draft.id);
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
                                approve: boolean,
                                reason?: string) => {
    if (busy) return;
    if (!approve && !reason?.trim()) {
      toastError(tr('hub.approvalRejectReasonRequired'));
      return;
    }
    setBusy(true);
    try {
      if (approve) {
        await hubApi.approvePublish(identity, approval.id);
        toastSuccess(tr('hub.approvalApproved'));
      } else {
        await hubApi.rejectPublish(identity, approval.id,
          reason!.trim());
        toastSuccess(tr(identity.user === approval.requestedBy
          ? 'hub.approvalCancelled' : 'hub.approvalRejected'));
        setRejectTarget(null); setRejectReason('');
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

  const featureDiff = access
    ? featureChanges(access, roleEdits, pickedUsers, pickedGroups)
    : { roleChanges: [], subjectChanges: [] };
  const featureChangeCount = featureDiff.roleChanges.length
    + featureDiff.subjectChanges.length;
  const hasDirectAssign = featureDiff.subjectChanges
    .some((change) => change.action === 'assign');
  const hasSubjectChange = featureDiff.subjectChanges.length > 0;
  const featureSensitive = access != null
    && (access.sensitive ?? isSensitivePermission(
      access.permission,
      catalog.length > 0 ? catalogSensitive : undefined));
  const featureTermsRequired = hasSubjectChange
    && (featureSensitive || featureDiff.subjectChanges
      .some((change) => change.subjectType === 'user'));

  const applyFeature = async () => {
    if (!access || featureBusy || featureChangeCount === 0) return;
    if ((featureTermsRequired && !featureReason.trim())
        || (featureTermsRequired && hasDirectAssign
          && !featureDays)
        || (featureDays && !featureReason.trim())) {
      toastError(tr('hub.featureReasonExpiryRequired'));
      return;
    }
    setFeatureBusy(true);
    try {
      const result = await hubApi.applyPermissionChanges(
        identity, access.permission, {
          reason: featureReason.trim() || null,
          expiresAt: featureDays
            ? new Date(Date.now()
              + featureDays * 24 * 3600 * 1000).toISOString()
            : null,
          roleChanges: featureDiff.roleChanges,
          subjectChanges: featureDiff.subjectChanges,
        });
      toastSuccess(result.pendingApprovals.length > 0
        || !result.applied
        ? tr('hub.publishPendingApproval')
        : tr('hub.featureApplied'));
      setFeatureReason(''); setFeatureDays(undefined);
      setAccessNonce((n) => n + 1);
      setNonce((n) => n + 1);
    } catch (applyError) {
      toastError(describeError(applyError));
    } finally { setFeatureBusy(false); }
  };

  const runPreview = async () => {
    if (!previewUser || !featureKey || previewBusy) return;
    setPreviewBusy(true);
    try {
      setPreview(await hubApi.previewPermission(
        identity, previewUser, featureKey));
    } catch (previewError) {
      toastError(describeError(previewError));
    } finally { setPreviewBusy(false); }
  };

  const togglePicked = (
    list: string[], setList: (next: string[]) => void,
    id: string, checked: boolean,
  ) => setList(checked
    ? [...new Set([...list, id])]
    : list.filter((item) => item !== id));

  const rows = roles.filter((role) => !role.id.startsWith('feat-')).filter((role) => !query.trim()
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

  // Thẻ chờ duyệt: toàn chiều rộng, trên grid, thấy ngay mobile.
  const pendingCards = canWrite && approvals.length > 0 && (
    <section className="hub-rbac-pending"
      aria-label={tr('hub.approvalPendingList')}>
      <div className="hub-rbac-pending-head">
        <strong>{tr('hub.approvalPendingList')}</strong>
        <Tag color="gold">{approvals.length}</Tag>
      </div>
      <div className="hub-rbac-pending-grid">
        {approvals.map((item) => {
          const rawRoleName = roles.find((r) => r.id === item.roleKey)
            ?.name ?? item.roleKey;
          const roleName = rawRoleName
            .replace(/^Tính năng:\s*/i, '')
            .replace(/secret tenant/gi, 'bí mật tổ chức')
            .replace(/\bsecret\b/gi, 'bí mật')
            .replace(/\btenant\b/gi, 'tổ chức');
          const self = identity.user === item.requestedBy;
          const remaining = approvalRemainingHours(item.expiresAt);
          const diff = approvalDiffs[item.id];
          return (
            <article key={item.id} className="hub-rbac-pending-card">
              <div className="hub-rbac-pending-card-head">
                <strong>{roleName}</strong>
                <Tag color="red">
                  <LockOutlined aria-hidden /> {tr('hub.permSensitive')}
                </Tag>
                <Tag>{tr('hub.roleVersion', [item.draftVersion])}</Tag>
                <span className="muted">
                  {tr('hub.approvalRequestedBy', [item.requestedBy])}
                </span>
                {item.expiresAt && (
                  <span className="muted">
                    {tr('hub.approvalExpires', [
                      formatDateTime(item.expiresAt)])}
                    {remaining != null && (
                      <> · {remaining < 0
                        ? tr('hub.approvalExpired')
                        : remaining >= 48
                          ? tr('hub.approvalRemainingDays', [
                            Math.ceil(remaining / 24)])
                          : tr('hub.approvalRemainingHours', [
                            Math.max(remaining, 0)])}</>
                    )}
                  </span>
                )}
              </div>
              <div className="hub-chips">
                {diff === undefined && (
                  <span className="muted">
                    {tr('hub.approvalDiffLoading')}
                  </span>
                )}
                {diff?.added.map((g) => (
                  <span key={`+${g.permission}|${g.effect}`}
                    title={g.permission}
                    className="hub-chip hub-chip-add">
                    + {permissionLabel(g.permission, locale)}
                    {g.effect === 'deny'
                      ? ` (${tr('hub.permDeny')})` : ''}
                  </span>
                ))}
                {diff?.removed.map((g) => (
                  <span key={`-${g.permission}|${g.effect}`}
                    title={g.permission}
                    className="hub-chip hub-chip-remove">
                    − {permissionLabel(g.permission, locale)}
                    {g.effect === 'deny'
                      ? ` (${tr('hub.permDeny')})` : ''}
                  </span>
                ))}
                {diff && diff.added.length === 0
                  && diff.removed.length === 0 && (
                  <span className="muted">
                    {tr('hub.roleDiffNone')}
                  </span>
                )}
              </div>
              {pendingGrants
                .filter((grant) => grant.approvalId === item.id)
                .map((grant) => (
                  <p key={grant.id}
                    className="muted hub-rbac-pending-grant">
                    {grant.effect === 'deny'
                      ? tr('hub.permDeny') : tr('hub.permAllow')}
                    {' → '}
                    {grant.subjectType === 'group'
                      ? groupLabel(grant.subjectId)
                      : grant.subjectId}
                    {grant.reason && (
                      <> · {tr('hub.assignReason')}: {grant.reason}</>
                    )}
                    {grant.expiresAt && (
                      <> · {tr('hub.assignExpiry')}:{' '}
                        {formatDateTime(grant.expiresAt)}</>
                    )}
                  </p>
                ))}
              <div className="hub-rbac-pending-actions">
                <Popconfirm
                  title={tr('hub.approvalApproveConfirm', [roleName])}
                  okText={tr('hub.approvalApprove')}
                  cancelText={tr('common.cancel')}
                  disabled={self || busy}
                  onConfirm={() => {
                    void decideApproval(item, true);
                  }}>
                  <Tooltip title={self
                    ? tr('hub.approvalSelf') : undefined}>
                    <span>
                    <Button type="primary" loading={busy}
                      disabled={self}
                      aria-label={self
                        ? `${tr('hub.approvalApprove')}: ${
                          tr('hub.approvalSelf')}`
                        : tr('hub.approvalApprove')}>
                      {tr('hub.approvalApprove')}
                    </Button>
                    </span>
                  </Tooltip>
                </Popconfirm>
                <Button danger loading={busy}
                  onClick={() => {
                    setRejectTarget(item); setRejectReason('');
                  }}>
                  {self ? tr('hub.approvalCancelRequest')
                    : tr('hub.approvalReject')}
                </Button>
              </div>
            </article>
          );
        })}
      </div>
    </section>
  );

  const effectOptions = [
    { value: 'allow', label: tr('hub.permAllow') },
    { value: 'deny', label: tr('hub.permDeny') },
    { value: 'none', label: tr('hub.permNone') },
  ];

  const featureView = (
    <section className="hub-rbac-feature"
      aria-label={tr('hub.featurePermission')}>
      {accessLoading ? (
        <Skeleton active paragraph={{ rows: 5 }} />
      ) : accessError ? (
        <>
          <HubError error={accessError} />
          <HubEmpty text={tr('hub.featureAccessError')} />
          <Button onClick={() => setAccessNonce((n) => n + 1)}>
            {tr('hub.reload')}
          </Button>
        </>
      ) : access && (
        <>
          <div className="hub-rbac-feature-head">
            <strong>{access.permission}</strong>
            {(access.sensitive ?? isSensitivePermission(
              access.permission,
              catalog.length > 0 ? catalogSensitive : undefined)) && (
              <Tag color="red">
                <LockOutlined aria-hidden /> {tr('hub.permSensitive')}
              </Tag>
            )}
            {featureChangeCount > 0 && (
              <Tag color="gold">
                {tr('hub.featureChangeCount', [featureChangeCount])}
              </Tag>
            )}
            {access.description && (
              <span className="muted">{access.description}</span>
            )}
          </div>

          <div className="hub-rbac-columns">
            <section aria-label={tr('hub.featureRoles')}>
              <h4>{tr('hub.featureRoles')}</h4>
              <ul className="hub-rbac-feature-roles">
                {access.roles.filter((role) => !role.managed)
                  .map((role) => (
                  <li key={role.roleKey}
                    className="hub-rbac-feature-role">
                    <span className="hub-rbac-feature-role-main">
                      <strong>{role.displayName}</strong>
                      {role.system && (
                        <Tag>{tr('hub.roleSystem')}</Tag>
                      )}
                      {role.draftVersion != null
                        && role.draftEffect != null
                        && role.draftEffect
                          !== role.publishedEffect && (
                        <Tag color="gold">
                          {tr('hub.roleDraftPending', [
                            role.draftVersion])}
                        </Tag>
                      )}
                      {role.pendingApproval && (
                        <Tag color="gold">
                          {tr('hub.approvalPendingList')}
                        </Tag>
                      )}
                      <span className="muted">
                        {role.source
                          ? tr('hub.featureSource', [role.source])
                          : role.roleKey}
                        {role.locked && (
                          <> · {role.system
                            ? tr('hub.featureLockedSystem')
                            : tr('hub.featureLockedWildcard')}</>
                        )}
                      </span>
                    </span>
                    <Select className="hub-rbac-effect-select"
                      value={roleEdits[role.roleKey] ?? role.effect}
                      disabled={!canWrite || role.locked}
                      aria-label={`${role.displayName}: ${
                        tr('hub.featurePermission')}`}
                      options={effectOptions}
                      onChange={(effect: GrantEffect) =>
                        setRoleEdits((prev) => ({
                          ...prev, [role.roleKey]: effect,
                        }))} />
                  </li>
                ))}
              </ul>
              {access.roles.length === 0 && (
                <HubEmpty text={tr('hub.roleEmpty')} />
              )}
            </section>

            <section aria-label={tr('hub.featureSubjects')}>
              <h4>{tr('hub.featureSubjects')}</h4>
              {access.subjects.length === 0 ? (
                <p className="muted">
                  {tr('hub.featureSubjectsEmpty')}
                </p>
              ) : (
                <ul className="hub-rbac-sim-list">
                  {access.subjects.map((subject) => (
                    <li key={`${subject.subjectType}:${
                      subject.subjectId}`}>
                      <span>
                        {subject.subjectType === 'group'
                          ? groupLabel(subject.subjectId)
                          : subject.displayName ?? subject.subjectId}
                        {' '}
                        <Tag>
                          {subject.subjectType === 'group'
                            ? tr('common.groups')
                            : tr('common.users')}
                        </Tag>
                      </span>
                      <span className="muted">
                        {subject.via.length > 0
                          ? subject.via.map((via) => via === 'direct'
                            || via.startsWith('feat-')
                            ? tr('hub.featureDirect')
                            : tr('hub.featureVia', [
                              access.roles.find(
                                (r) => r.roleKey === via)
                                ?.displayName ?? via])).join(' · ')
                          : subject.direct
                            ? tr('hub.featureDirect') : ''}
                        {subject.expiresAt && (
                          <> · {tr('hub.assignmentExpires', [
                            formatDateTime(subject.expiresAt)])}</>
                        )}
                      </span>
                    </li>
                  ))}
                </ul>
              )}

              <h4>{tr('hub.featurePickUsers')}</h4>
              <Input value={pickerQuery}
                aria-label={tr('hub.roleSearch')}
                placeholder={tr('hub.roleSearch')}
                prefix={<SearchOutlined aria-hidden />}
                onChange={(event) =>
                  setPickerQuery(event.target.value)} />
              <div className="hub-rbac-picker">
                {directoryUsers.filter((user) => !pickerQuery.trim()
                  || user.id.toLowerCase().includes(
                    pickerQuery.trim().toLowerCase())
                  || (user.label ?? '').toLowerCase().includes(
                    pickerQuery.trim().toLowerCase()))
                  .map((user) => (
                  <Checkbox key={user.id}
                    checked={pickedUsers.includes(user.id)}
                    disabled={!canWrite}
                    onChange={(event) => togglePicked(
                      pickedUsers, setPickedUsers,
                      user.id, event.target.checked)}>
                    {user.label && user.label !== user.id
                      ? `${user.label} (${user.id})` : user.id}
                  </Checkbox>
                  ))}
              </div>
              <h4>{tr('hub.featurePickGroups')}</h4>
              <div className="hub-rbac-picker">
                {groups.filter((group) => !pickerQuery.trim()
                  || group.id.toLowerCase().includes(
                    pickerQuery.trim().toLowerCase())
                  || groupLabel(group.id).toLowerCase().includes(
                    pickerQuery.trim().toLowerCase()))
                  .map((group) => (
                  <Checkbox key={group.id}
                    checked={pickedGroups.includes(group.id)}
                    disabled={!canWrite}
                    onChange={(event) => togglePicked(
                      pickedGroups, setPickedGroups,
                      group.id, event.target.checked)}>
                    {groupLabel(group.id)}
                  </Checkbox>
                  ))}
              </div>
            </section>
          </div>

          <div className="hub-rbac-feature-apply">
            {!featureTermsRequired && !featureTermsOpen ? (
              <Button type="link" size="small"
                className="hub-rbac-terms-toggle"
                onClick={() => setFeatureTermsOpen(true)}>
                {tr('hub.assignTerms')}
              </Button>
            ) : (<>
            <label className="hub-rbac-field">
              <span className="muted">
                {tr('hub.assignReason')}
                {featureTermsRequired || featureDays
                  ? ' *' : ''}
              </span>
              <Input value={featureReason} disabled={!canWrite}
                aria-label={tr('hub.assignReason')}
                placeholder={tr('hub.assignReasonPlaceholder')}
                status={(featureTermsRequired || featureDays)
                  && !featureReason.trim()
                  ? 'error' : undefined}
                onChange={(event) =>
                  setFeatureReason(event.target.value)} />
            </label>
            <label className="hub-rbac-field">
              <span className="muted">
                {tr('hub.assignExpiry')}
                {featureTermsRequired && hasDirectAssign
                  ? ' *' : ''}
              </span>
              <Select value={featureDays} disabled={!canWrite}
                aria-label={tr('hub.assignExpiry')}
                placeholder={tr('hub.assignNoExpiry')}
                allowClear
                status={featureTermsRequired && hasDirectAssign
                  && !featureDays ? 'error' : undefined}
                options={[30, 90, 180, 365].map((days) => ({
                  value: days,
                  label: tr('hub.assignExpiryDays', [days]),
                }))}
                onChange={(days) => setFeatureDays(days)} />
            </label>
            </>)}
            <Button type="primary" data-primary="true"
              loading={featureBusy}
              disabled={!canWrite || featureChangeCount === 0}
              onClick={() => { void applyFeature(); }}>
              {tr('hub.featureApply')}
            </Button>
            <span className="muted">
              {featureChangeCount === 0
                ? tr('hub.featureNoChanges')
                : tr('hub.featureChangeCount', [
                  featureChangeCount])}
            </span>
          </div>

          <section className="hub-rbac-preview"
            aria-label={tr('hub.previewTitle')}>
            <h4>{tr('hub.previewTitle')}</h4>
            <div className="hub-rbac-preview-row">
              <Select className="hub-rbac-preview-user"
                value={previewUser || undefined} showSearch
                aria-label={tr('hub.previewUser')}
                placeholder={tr('hub.previewUser')}
                options={directoryUsers.map((user) => ({
                  value: user.id,
                  label: user.label && user.label !== user.id
                    ? `${user.label} (${user.id})` : user.id,
                }))}
                onChange={(value) => {
                  setPreviewUser(value); setPreview(null);
                }} />
              <Button icon={<EyeOutlined aria-hidden />}
                loading={previewBusy}
                disabled={!previewUser || !featureKey}
                onClick={() => { void runPreview(); }}>
                {tr('hub.previewCheck')}
              </Button>
              {preview && (
                <>
                  <Tag color={preview.allowed ? 'green' : 'red'}>
                    {preview.allowed
                      ? tr('hub.simulateAllowed')
                      : tr('hub.simulateDenied')}
                    {': '}{preview.permission}
                  </Tag>
                  <Tag color={preview.legacyBypass
                    ? 'orange' : 'default'}>
                    {preview.legacyBypass
                      ? tr('hub.previewLegacyBypass')
                      : tr('hub.previewNoLegacyBypass')}
                    {preview.legacyDetail
                      ? `: ${preview.legacyDetail}` : ''}
                  </Tag>
                </>
              )}
            </div>
            {preview && (
              <>
                <p className="muted">
                  <strong>{tr('hub.previewGroups')}:</strong>{' '}
                  {preview.groups.length > 0
                    ? preview.groups
                      .map((g) => groupLabel(g)).join(' · ')
                    : tr('hub.previewGroupsEmpty')}
                  {!preview.groupsResolved && (
                    <> · {tr('hub.previewGroupsUnresolved')}</>
                  )}
                  {' · '}
                  {tr('hub.previewEffective', [
                    preview.effectiveAllowed
                      ? tr('hub.simulateAllowed')
                      : tr('hub.simulateDenied')])}
                  {preview.legacyBypassGroups.length > 0 && (
                    <> · {preview.legacyBypassGroups
                      .map((g) => groupLabel(g)).join(' · ')}</>
                  )}
                  {preview.matchedRoleKey && (
                    <> · {tr('hub.simulateMatchedRole', [
                      preview.matchedRoleKey])}</>
                  )}
                  {preview.note && <> · {preview.note}</>}
                </p>
                <ul className="hub-rbac-sim-list hub-rbac-explain">
                  {preview.explanation.map((line) => (
                    <li key={line}><span>{line}</span></li>
                  ))}
                </ul>
              </>
            )}
          </section>
        </>
      )}
    </section>
  );

  return (
    <div data-region="hub.roles">
      {pendingCards}
      <div className="hub-filters">
        <Segmented value={viewMode}
          aria-label={tr('hub.securityRoles')}
          onChange={(value) =>
            setViewMode(value as 'role' | 'feature' | 'matrix')}
          options={[
            { value: 'role', label: tr('hub.viewByRole') },
            { value: 'feature', label: tr('hub.viewByFeature') },
            { value: 'matrix', label: tr('hub.viewByMatrix') },
          ]} />
        {viewMode === 'matrix' ? null : viewMode === 'role' ? (
          <Input className="hub-search" value={query}
            aria-label={tr('hub.roleSearch')}
            placeholder={tr('hub.roleSearch')}
            prefix={<SearchOutlined aria-hidden />}
            onChange={(event) => setQuery(event.target.value)} />
        ) : (
          <Select className="hub-feature-perm-select"
            value={featureKey || undefined} showSearch
            aria-label={tr('hub.featurePermission')}
            placeholder={tr('hub.permSearch')}
            optionFilterProp="label"
            options={catalog.map((perm) => ({
              value: perm.key,
              label: perm.description
                ? `${perm.key} — ${perm.description}` : perm.key,
            }))}
            onChange={(value) => {
              setFeatureKey(value); setPreview(null);
            }} />
        )}
        {!loading && roles.length > 0 && (
          <span className="muted hub-count-note">
            {tr('hub.roleCount', [roles.length])}
          </span>
        )}
        <Tag color={canWrite ? 'blue' : 'default'}>
          {canWrite ? tr('hub.roleLevelAdmin')
            : tr('hub.roleLevelRead')}
        </Tag>
        {canWrite && viewMode === 'role' && (
          <Button disabled={unavailable}
            icon={<PlusOutlined aria-hidden />}
            onClick={() => setCreating(true)}>
            {tr('hub.roleCreate')}
          </Button>
        )}
        <RefreshBtn label={tr('hub.reload')}
          onClick={() => {
            setNonce((n) => n + 1);
            setAccessNonce((n) => n + 1);
          }} />
      </div>
      <HubError error={error} />
      {unavailable && !loading && (
        <HubEmpty text={tr('common.unavailable')} />
      )}
      {loading ? (
        <Skeleton active paragraph={{ rows: 5 }} />
      ) : unavailable ? null : viewMode === 'matrix' ? (
        <RbacMatrixPanel identity={identity} canWrite={canWrite}
          catalog={catalog} roles={roles}
          users={directoryUsers} groups={groups}
          onChanged={() => {
            setNonce((n) => n + 1);
            setAccessNonce((n) => n + 1);
          }} />
      ) : viewMode === 'feature' ? featureView : (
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
                  <strong>{role.name}</strong>
                  <span className="muted">
                    {tr('hub.roleMembers', [
                      role.userIds.length, role.groupIds.length,
                    ])}
                    {' · v'}{role.version}
                    {(() => {
                      const count = catalog.length > 0
                        ? catalog.filter((def) => def.sensitive
                          && grantEffect(role.grants ?? [], def.key)
                            === 'allow').length
                        : (role.grants ?? []).filter((g) =>
                          g.effect === 'allow'
                          && isSensitivePermission(g.permission)).length;
                      return count > 0 ? (
                        <span className="hub-sensitive-count"
                          title={tr('hub.roleSensitiveCount', [count])}>
                          {' · '}<LockOutlined aria-hidden /> {count}
                        </span>
                      ) : null;
                    })()}
                  </span>
                </button>
                {role.status !== 'published'
                  && statusTag(role.status)}
                {role.draftVersion != null && (
                  <Tag color="gold">
                    {tr('hub.roleDraftPending', [role.draftVersion])}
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
                {locked ? (
                  <h3 className="hub-rbac-name-text">{draft.name}</h3>
                ) : (
                  <Input className="hub-rbac-name" value={draft.name}
                    aria-label={tr('hub.roleName')}
                    status={nameError ? 'error' : undefined}
                    onChange={(event) => patchDraft({
                      name: event.target.value,
                    })} />
                )}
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
              {locked ? (
                draft.description && (
                  <p className="hub-rbac-desc-text muted">
                    {draft.description}
                  </p>
                )
              ) : (
                <Input className="hub-rbac-desc"
                  value={draft.description ?? ''}
                  aria-label={tr('hub.roleDescription')}
                  placeholder={tr('hub.roleDescription')}
                  onChange={(event) => patchDraft({
                    description: event.target.value,
                  })} />
              )}

              {(approval.requiresTwoPerson
                || approval.sensitiveAdded.length > 0) && (
                <div className="hub-rbac-approval"
                  aria-label={tr('hub.approvalTwoPerson')}>
                  <Tag color="red">
                    <SafetyCertificateOutlined aria-hidden />{' '}
                    {tr('hub.approvalTwoPerson')}
                  </Tag>
                  {stepUpEnabled === false ? (
                    <Tag color="gold">
                      <LockOutlined aria-hidden />{' '}
                      {tr('hub.stepUpRequiredOff')}
                    </Tag>
                  ) : stepUpEnabled ? (
                    <Tag color="blue">
                      <LockOutlined aria-hidden /> {tr('hub.stepUp')}:{' '}
                      {tr('hub.stepUpOn')}
                    </Tag>
                  ) : null}
                  {approval.sensitiveAdded.length > 0 && (
                    <span className="muted">
                      {approval.sensitiveAdded.map((key) =>
                        permissionLabel(key, locale)).join(' · ')}
                    </span>
                  )}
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
                      label: tr('hub.roleTabHistory') },
                    { value: 'simulate',
                      label: tr('hub.roleTabSimulate') },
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
                    <span className="muted hub-rbac-legend-items">
                      <span><CheckOutlined aria-hidden />{' '}
                        {tr('hub.permAllow')}</span>
                      <span><CloseOutlined aria-hidden />{' '}
                        {tr('hub.permDeny')}</span>
                      <span>– {tr('hub.permNone')}</span>
                      <span><LockOutlined aria-hidden />{' '}
                        {tr('hub.permSensitive')}</span>
                    </span>
                  </div>
                  {catalogGroups.map((group) => {
                    const core = ['view', 'create', 'update',
                      'delete', 'export'];
                    const aliases: Record<string, string[]> = {
                      view: ['view', 'read'],
                      update: ['update', 'write'],
                    };
                    const extra = group.actions.filter((action) =>
                      !core.includes(action)
                      && action !== 'read' && action !== 'write');
                    const columns = [...core, ...extra];
                    return (
                      <div key={group.module}
                        className={`hub-rbac-matrix-wrap hub-rbac-module-table${
                          extra.length > 2 ? ' hub-rbac-wide' : ''}`}>
                        <table className="hub-rbac-matrix hub-rbac-catalog">
                          <colgroup>
                            <col className="hub-rbac-col-resource" />
                            {columns.map((action) => (
                              <col key={action}
                                className="hub-rbac-col-action" />
                            ))}
                            <col />
                          </colgroup>
                          <thead>
                            <tr>
                              <th scope="col">
                                {permLabel(group.module, locale)}
                              </th>
                              {columns.map((action) => (
                                <th key={action} scope="col">
                                  {permLabel(action, locale)}
                                </th>
                              ))}
                              <th aria-hidden />
                            </tr>
                          </thead>
                          <tbody>
                            {group.resources.map((row) => (
                              <tr key={`${group.module}:${row.resource}`}>
                                <th scope="row"
                                  className="hub-rbac-screen">
                                  {permLabel(row.resource, locale)}
                                </th>
                                {columns.map((action) => {
                                  const def = (aliases[action]
                                    ?? [action])
                                    .map((key) => row.permissions[key])
                                    .find(Boolean);
                                  if (!def) {
                                    return (
                                      <td key={action}
                                        className="hub-rbac-na">—</td>
                                    );
                                  }
                                  const effect = grantEffect(
                                    draft.grants ?? [], def.key);
                                  const label = effect === 'allow'
                                    ? tr('hub.permAllow')
                                    : effect === 'deny'
                                      ? tr('hub.permDeny')
                                      : tr('hub.permNone');
                                  const sensitive = def.sensitive
                                    ?? isSensitivePermission(def.key);
                                  return (
                                    <td key={action}>
                                      <button type="button"
                                        className={
                                          `hub-rbac-cell ${effect}`}
                                        disabled={locked}
                                        title={`${permissionLabel(
                                          def.key, locale)}${
                                          def.description
                                            ? ` — ${def.description}`
                                            : ''}`}
                                        aria-label={`${
                                          permissionLabel(def.key, locale)
                                        }: ${label}${
                                          sensitive
                                            ? `, ${tr('hub.permSensitive')}`
                                            : ''}`}
                                        onClick={() => patchDraft({
                                          grants: cycleGrant(
                                            draft.grants ?? [], def.key),
                                        })}>
                                        {effect === 'allow' && (
                                          <CheckOutlined aria-hidden />
                                        )}
                                        {effect === 'deny' && (
                                          <CloseOutlined aria-hidden />
                                        )}
                                        {effect === 'none' && '–'}
                                        {sensitive && (
                                          <LockOutlined aria-hidden />
                                        )}
                                      </button>
                                    </td>
                                  );
                                })}
                                <td aria-hidden />
                              </tr>
                            ))}
                          </tbody>
                        </table>
                      </div>
                    );
                  })}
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
                            <span title={grant.permission}>
                              {permissionLabel(grant.permission, locale)}
                            </span>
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

      <Modal open={Boolean(rejectTarget)} destroyOnHidden
        title={tr(rejectTarget
          && identity.user === rejectTarget.requestedBy
          ? 'hub.approvalCancelTitle' : 'hub.approvalRejectTitle')}
        okText={tr(rejectTarget
          && identity.user === rejectTarget.requestedBy
          ? 'hub.approvalCancelRequest' : 'hub.approvalReject')}
        cancelText={tr('common.cancel')}
        confirmLoading={busy}
        okButtonProps={{
          danger: true, disabled: !rejectReason.trim(),
        }}
        onOk={() => {
          if (rejectTarget) {
            void decideApproval(rejectTarget, false, rejectReason);
          }
        }}
        onCancel={() => {
          setRejectTarget(null); setRejectReason('');
        }}>
        <label className="hub-rbac-field">
          <span className="muted">
            {tr('hub.approvalRejectReasonLabel')} *
          </span>
          <Input.TextArea value={rejectReason} autoFocus rows={3}
            aria-label={tr('hub.approvalRejectReasonLabel')}
            placeholder={tr('hub.approvalRejectReasonLabel')}
            status={rejectReason && !rejectReason.trim()
              ? 'error' : undefined}
            onChange={(event) =>
              setRejectReason(event.target.value)} />
        </label>
        {!rejectReason.trim() && (
          <p className="muted" role="alert">
            {tr('hub.approvalRejectReasonRequired')}
          </p>
        )}
      </Modal>
    </div>
  );
}
