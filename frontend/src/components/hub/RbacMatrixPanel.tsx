import { t as tr } from '../../i18n';
import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Button, Checkbox, Input, Modal, Select, Skeleton, Tabs, Tag,
} from 'antd';
import {
  CheckOutlined, CloseOutlined, EyeOutlined, LockOutlined,
  SearchOutlined, TeamOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { RefreshBtn, toastError, toastSuccess } from '../ui';
import {
  PermissionAccess, PermissionPreview, hubApi,
} from './api';
import { groupLabel } from './logic';
import {
  GrantEffect, HubRole, PermissionDef,
} from './rbacLogic';
import {
  MATRIX_ACTIONS, MATRIX_ROWS, MatrixRow, PickerState,
  cellSummary, matrixPermissions, matrixToAccess,
  needsAssignTerms, pickerCells, pickerChanges,
  pickerInitialState, rowPermissions,
} from './rbacMatrixLogic';
import { HubEmpty, HubError } from './shared';

// Ma trận phân quyền khu vực × hành động (Nhật ký/Tổng quan/
// SLA/Work/Design/Hub/Inspect × Tạo/Sửa/Xoá/Xem/Xuất/Duyệt/
// Quản trị). Ô hiện số vai/người-nhóm được phép và số vai bị
// chặn từ access thật; bấm ô hoặc nút theo hàng mở picker
// vai/nhóm/người dùng (checkbox Cho phép/Chặn cho cả vai và
// gán trực tiếp người/nhóm). Đọc/ghi một lượt qua API ma
// trận backend. Xem trước chạy preview thật cho một người
// dùng trên mọi permission của ma trận.

export interface MatrixDirectoryUser {
  id: string; label?: string; groups?: string[];
}
export interface MatrixDirectoryGroup {
  id: string; label?: string;
}

interface PickerTarget {
  title: string;
  permissions: string[];
}

async function mapLimit<T, R>(
  items: T[], limit: number,
  run: (item: T) => Promise<R>,
): Promise<PromiseSettledResult<R>[]> {
  const results: PromiseSettledResult<R>[] = new Array(items.length);
  let next = 0;
  const workers = Array.from(
    { length: Math.min(limit, items.length) }, async () => {
      while (next < items.length) {
        const index = next;
        next += 1;
        try {
          results[index] = {
            status: 'fulfilled', value: await run(items[index]),
          };
        } catch (reason) {
          results[index] = { status: 'rejected', reason };
        }
      }
    });
  await Promise.all(workers);
  return results;
}

export function RbacMatrixPanel({
  identity, canWrite, catalog, roles, users, groups, onChanged,
}: {
  identity: Identity;
  canWrite: boolean;
  catalog: PermissionDef[];
  roles: HubRole[];
  users: MatrixDirectoryUser[];
  groups: MatrixDirectoryGroup[];
  onChanged: () => void;
}) {
  const [accessByPermission, setAccessByPermission] =
    useState<Record<string, PermissionAccess>>({});
  const [loading, setLoading] = useState(true);
  const [failedCount, setFailedCount] = useState(0);
  const [nonce, setNonce] = useState(0);
  const [rowQuery, setRowQuery] = useState('');
  const [target, setTarget] = useState<PickerTarget | null>(null);
  const [picker, setPicker] = useState<PickerState | null>(null);
  const [pickerQuery, setPickerQuery] = useState('');
  const [pickerTab, setPickerTab] = useState('roles');
  const [termsOpen, setTermsOpen] = useState(false);
  const [reason, setReason] = useState('');
  const [days, setDays] = useState<number | undefined>(undefined);
  const [busy, setBusy] = useState(false);
  const [previewUser, setPreviewUser] = useState('');
  const [previewByPermission, setPreviewByPermission] =
    useState<Record<string, PermissionPreview>>({});
  const [previewBusy, setPreviewBusy] = useState(false);

  const permissions = useMemo(() => matrixPermissions(), []);
  const catalogByKey = useMemo(() => new Map(
    catalog.map((def) => [def.key, def])), [catalog]);
  // Chỉ giữ permission thật có trong catalog; catalog chưa nạp
  // xong thì giữ nguyên danh sách ma trận.
  const known = useCallback((permission: string) =>
    catalog.length === 0 || catalogByKey.has(permission),
  [catalog, catalogByKey]);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    // Một lượt GET /api/rbac/matrix cho toàn bộ ma trận.
    hubApi.rbacMatrix(identity)
      .then((raw) => {
        if (cancelled) return;
        setAccessByPermission(matrixToAccess(raw));
        setFailedCount(0);
        setLoading(false);
      })
      .catch(() => {
        if (cancelled) return;
        setAccessByPermission({});
        setFailedCount(permissions.length);
        setLoading(false);
      });
    return () => { cancelled = true; };
  }, [identity, permissions, nonce]);

  useEffect(() => {
    if (!previewUser && users.length > 0) {
      setPreviewUser(users[0].id);
    }
  }, [users, previewUser]);

  const visibleRows = MATRIX_ROWS.filter((item) =>
    !rowQuery.trim()
    || tr(item.labelKey).toLowerCase()
      .includes(rowQuery.trim().toLowerCase())
    || item.id.includes(rowQuery.trim().toLowerCase()));

  const openPicker = (title: string, perms: string[]) => {
    const usable = perms.filter(known);
    setTarget({ title, permissions: usable });
    setPicker(pickerInitialState(usable, accessByPermission));
    setPickerQuery('');
    setPickerTab('roles');
    setTermsOpen(false);
    setReason('');
    setDays(undefined);
  };

  const changes = target && picker
    ? pickerChanges(target.permissions, accessByPermission, picker)
    : [];
  const changeCount = changes.reduce((sum, change) =>
    sum + change.roleChanges.length
    + change.subjectChanges.length, 0);
  const hasAssign = changes.some((change) =>
    change.subjectChanges.some(
      (subject) => subject.effect !== 'none'));
  // Lý do/hạn chỉ bắt buộc cấp trực tiếp người dùng hoặc
  // quyền nhạy cảm; vai/nhóm thường ẩn sau nút mở tuỳ chọn.
  const termsRequired = needsAssignTerms(changes, new Set(
    (target?.permissions ?? []).filter((permission) =>
      catalogByKey.get(permission)?.sensitive
      ?? accessByPermission[permission]?.sensitive)));

  const apply = async () => {
    if (!target || busy || changeCount === 0) return;
    if ((termsRequired && !reason.trim())
        || (termsRequired && hasAssign && !days)
        || (days && !reason.trim())) {
      toastError(tr('hub.featureReasonExpiryRequired'));
      return;
    }
    setBusy(true);
    try {
      // Một lượt POST /api/rbac/matrix/cells cho cả lô ô.
      const result = await hubApi.applyMatrixCells(identity, {
        reason: reason.trim() || null,
        expiresAt: days
          ? new Date(Date.now()
            + days * 24 * 3600 * 1000).toISOString()
          : null,
        cells: pickerCells(changes),
      });
      const pending = result.pending;
      toastSuccess(pending
        ? tr('hub.publishPendingApproval')
        : tr('hub.featureApplied'));
      setTarget(null);
      setPicker(null);
      setNonce((value) => value + 1);
      onChanged();
    } catch (applyError) {
      toastError(describeError(applyError));
    } finally {
      setBusy(false);
    }
  };

  const runPreview = async () => {
    if (!previewUser || previewBusy) return;
    setPreviewBusy(true);
    try {
      const results = await mapLimit(
        permissions.filter(known), 6, (permission) =>
          hubApi.previewPermission(
            identity, previewUser, permission));
      const loaded: Record<string, PermissionPreview> = {};
      results.forEach((result) => {
        if (result.status === 'fulfilled') {
          loaded[result.value.permission] = result.value;
        }
      });
      setPreviewByPermission(loaded);
      if (Object.keys(loaded).length === 0) {
        toastError(tr('hub.matrixPreviewError'));
      }
    } catch (previewError) {
      toastError(describeError(previewError));
    } finally {
      setPreviewBusy(false);
    }
  };

  const roleName = (roleKey: string) =>
    roles.find((role) => role.id === roleKey)?.name ?? roleKey;

  const pickerRoles = useMemo(() => {
    if (!target) return [];
    const byKey = new Map<string, {
      roleKey: string; displayName: string; system?: boolean;
    }>();
    for (const permission of target.permissions) {
      const access = accessByPermission[permission];
      access?.roles.forEach((role) => {
        if (!role.managed && !byKey.has(role.roleKey)) {
          byKey.set(role.roleKey, {
            roleKey: role.roleKey,
            displayName: role.displayName,
            system: role.system,
          });
        }
      });
    }
    return [...byKey.values()]
      .sort((a, b) => a.displayName.localeCompare(b.displayName));
  }, [target, accessByPermission]);

  const matches = (text: string) => !pickerQuery.trim()
    || text.toLowerCase()
      .includes(pickerQuery.trim().toLowerCase());

  const setRoleEffect = (roleKey: string, effect: GrantEffect) =>
    setPicker((prev) => (prev ? {
      ...prev,
      roleEdits: { ...prev.roleEdits, [roleKey]: effect },
      touchedRoles: new Set([...prev.touchedRoles, roleKey]),
    } : prev));

  const setSubjectEffect = (
    kind: 'user' | 'group', id: string, effect: GrantEffect,
  ) => setPicker((prev) => {
    if (!prev) return prev;
    if (kind === 'user') {
      return {
        ...prev,
        userEdits: { ...prev.userEdits, [id]: effect },
        touchedUsers: new Set([...prev.touchedUsers, id]),
      };
    }
    return {
      ...prev,
      groupEdits: { ...prev.groupEdits, [id]: effect },
      touchedGroups: new Set([...prev.touchedGroups, id]),
    };
  });

  const selectedChips = picker ? [
    ...Object.entries(picker.roleEdits)
      .filter(([, effect]) => effect !== 'none')
      .map(([id, effect]) => ({
        key: `role:${id}`, effect,
        label: roleName(id),
        clear: () => setRoleEffect(id, 'none'),
      })),
    ...Object.entries(picker.userEdits)
      .filter(([, effect]) => effect !== 'none')
      .map(([id, effect]) => ({
        key: `user:${id}`, effect, label: id,
        clear: () => setSubjectEffect('user', id, 'none'),
      })),
    ...Object.entries(picker.groupEdits)
      .filter(([, effect]) => effect !== 'none')
      .map(([id, effect]) => ({
        key: `group:${id}`, effect,
        label: groupLabel(id),
        clear: () => setSubjectEffect('group', id, 'none'),
      })),
  ] : [];
  const selectedCounts = {
    roles: selectedChips
      .filter((chip) => chip.key.startsWith('role:')).length,
    users: selectedChips
      .filter((chip) => chip.key.startsWith('user:')).length,
    groups: selectedChips
      .filter((chip) => chip.key.startsWith('group:')).length,
  };

  const subjectEffectBoxes = (
    kind: 'user' | 'group', id: string, label: string,
  ) => {
    const effect = (kind === 'user'
      ? picker?.userEdits[id] : picker?.groupEdits[id]) ?? 'none';
    return (
      <span className="hub-rbac-matrix-effect">
        <Checkbox checked={effect === 'allow'}
          disabled={!canWrite}
          aria-label={`${label}: ${tr('hub.permAllow')}`}
          onChange={(event) => setSubjectEffect(kind, id,
            event.target.checked ? 'allow' : 'none')}>
          {tr('hub.permAllow')}
        </Checkbox>
        <Checkbox checked={effect === 'deny'}
          disabled={!canWrite}
          aria-label={`${label}: ${tr('hub.permDeny')}`}
          onChange={(event) => setSubjectEffect(kind, id,
            event.target.checked ? 'deny' : 'none')}>
          {tr('hub.permDeny')}
        </Checkbox>
      </span>
    );
  };

  const cellTitle = (perms: string[]) => perms.map((permission) => {
    const def = catalogByKey.get(permission);
    return def?.description
      ? `${permission} — ${def.description}` : permission;
  }).join('\n');

  const renderCell = (item: MatrixRow, action: string) => {
    const perms = item.cells[
      action as keyof MatrixRow['cells']].filter(known);
    if (perms.length === 0) {
      return (
        <td key={action} className="hub-rbac-matrix-na"
          title={tr('hub.matrixNoPermission')}>—</td>
      );
    }
    const summary = cellSummary(perms, accessByPermission);
    const actionLabel = tr(MATRIX_ACTIONS.find(
      (entry) => entry.action === action)!.labelKey);
    return (
      <td key={action}>
        <button type="button"
          className="hub-rbac-matrix-cell"
          title={cellTitle(perms)}
          aria-label={`${tr(item.labelKey)} · ${actionLabel}: ${
            tr('hub.matrixCellSummary', [
              summary.allowRoles, summary.denyRoles,
              summary.allowSubjects])}`}
          onClick={() => openPicker(
            `${tr(item.labelKey)} · ${actionLabel}`, perms)}>
          <span className="hub-rbac-matrix-allow">
            <CheckOutlined aria-hidden /> {summary.allowRoles}
          </span>
          {summary.denyRoles > 0 && (
            <span className="hub-rbac-matrix-deny">
              <CloseOutlined aria-hidden /> {summary.denyRoles}
            </span>
          )}
          {summary.allowSubjects > 0 && (
            <span className="hub-rbac-matrix-subjects">
              <TeamOutlined aria-hidden /> {summary.allowSubjects}
            </span>
          )}
          {summary.incomplete && (
            <span className="muted">…</span>
          )}
        </button>
      </td>
    );
  };

  const previewCell = (item: MatrixRow, action: string) => {
    const perms = item.cells[
      action as keyof MatrixRow['cells']].filter(known);
    if (perms.length === 0) {
      return <td key={action} className="hub-rbac-matrix-na">—</td>;
    }
    const results = perms
      .map((permission) => previewByPermission[permission])
      .filter(Boolean);
    if (results.length === 0) {
      return <td key={action} className="muted">…</td>;
    }
    const allowed = results.filter(
      (result) => result.effectiveAllowed).length;
    const state = allowed === results.length
      ? 'allow' : allowed === 0 ? 'deny' : 'partial';
    return (
      <td key={action}>
        <span className={`hub-rbac-matrix-preview-cell ${state}`}
          title={results.map((result) =>
            `${result.permission}: ${result.effectiveAllowed
              ? tr('hub.simulateAllowed')
              : tr('hub.simulateDenied')}`).join('\n')}>
          {state === 'allow' && <CheckOutlined aria-hidden />}
          {state === 'deny' && <CloseOutlined aria-hidden />}
          {state === 'partial' && `${allowed}/${results.length}`}
        </span>
      </td>
    );
  };

  const hasPreview = Object.keys(previewByPermission).length > 0;
  const previewLegacy = Object.values(previewByPermission)
    .some((result) => result.legacyBypass);

  return (
    <section className="hub-rbac-matrix-panel"
      aria-label={tr('hub.viewByMatrix')}>
      <div className="hub-rbac-legend">
        <Input className="hub-search" value={rowQuery}
          aria-label={tr('hub.matrixRowSearch')}
          placeholder={tr('hub.matrixRowSearch')}
          prefix={<SearchOutlined aria-hidden />}
          onChange={(event) => setRowQuery(event.target.value)} />
        <RefreshBtn label={tr('hub.reload')}
          onClick={() => setNonce((value) => value + 1)} />
        <span className="muted">
          <CheckOutlined aria-hidden /> {tr('hub.matrixLegendAllow')}
          {' · '}
          <CloseOutlined aria-hidden /> {tr('hub.matrixLegendDeny')}
          {' · '}
          <TeamOutlined aria-hidden />{' '}
          {tr('hub.matrixLegendSubjects')}
        </span>
      </div>
      {failedCount > 0 && !loading && (
        <HubError error={tr('hub.matrixLoadPartial', [failedCount])} />
      )}
      {loading ? (
        <Skeleton active paragraph={{ rows: 6 }} />
      ) : (
        <div className="hub-rbac-matrix-wrap hub-rbac-matrix-scroll">
          <table className="hub-rbac-matrix hub-rbac-area-matrix">
            <thead>
              <tr>
                <th scope="col">{tr('hub.permScreen')}</th>
                {MATRIX_ACTIONS.map(({ action, labelKey }) => (
                  <th key={action} scope="col">{tr(labelKey)}</th>
                ))}
              </tr>
            </thead>
            <tbody>
              {visibleRows.map((item) => (
                <tr key={item.id}>
                  <th scope="row" className="hub-rbac-matrix-rowhead">
                    <span>{tr(item.labelKey)}</span>
                    <button type="button"
                      className="hub-rbac-matrix-rowpick"
                      aria-label={`${tr('hub.matrixPickRow')}: ${
                        tr(item.labelKey)}`}
                      onClick={() => openPicker(
                        `${tr(item.labelKey)} · ${
                          tr('hub.matrixPickRow')}`,
                        rowPermissions(item))}>
                      <TeamOutlined aria-hidden />{' '}
                      {tr('hub.matrixPickRow')}
                    </button>
                  </th>
                  {MATRIX_ACTIONS.map(({ action }) =>
                    renderCell(item, action))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {!loading && visibleRows.length === 0 && (
        <HubEmpty text={tr('hub.matrixRowEmpty')} />
      )}
      <section className="hub-rbac-preview"
        aria-label={tr('hub.previewTitle')}>
        <h4>{tr('hub.previewTitle')}</h4>
        <div className="hub-rbac-preview-row">
          <Select className="hub-rbac-preview-user"
            value={previewUser || undefined} showSearch
            aria-label={tr('hub.previewUser')}
            placeholder={tr('hub.previewUser')}
            options={users.map((user) => ({
              value: user.id,
              label: user.label && user.label !== user.id
                ? `${user.label} (${user.id})` : user.id,
            }))}
            onChange={(value) => {
              setPreviewUser(value);
              setPreviewByPermission({});
            }} />
          <Button icon={<EyeOutlined aria-hidden />}
            loading={previewBusy}
            disabled={!previewUser}
            onClick={() => { void runPreview(); }}>
            {tr('hub.previewCheck')}
          </Button>
          {hasPreview && (
            <Tag color={previewLegacy ? 'orange' : 'default'}>
              {previewLegacy
                ? tr('hub.previewLegacyBypass')
                : tr('hub.previewNoLegacyBypass')}
            </Tag>
          )}
        </div>
        {hasPreview && (
          <div className="hub-rbac-matrix-wrap hub-rbac-matrix-scroll">
            <table className="hub-rbac-matrix hub-rbac-area-matrix">
              <thead>
                <tr>
                  <th scope="col">{tr('hub.permScreen')}</th>
                  {MATRIX_ACTIONS.map(({ action, labelKey }) => (
                    <th key={action} scope="col">{tr(labelKey)}</th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {MATRIX_ROWS.map((item) => (
                  <tr key={item.id}>
                    <th scope="row"
                      className="hub-rbac-matrix-rowhead">
                      <span>{tr(item.labelKey)}</span>
                    </th>
                    {MATRIX_ACTIONS.map(({ action }) =>
                      previewCell(item, action))}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>

      <Modal open={Boolean(target && picker)}
        title={target?.title}
        width={780}
        okText={tr('hub.featureApply')}
        cancelText={tr('common.cancel')}
        okButtonProps={{
          disabled: !canWrite || changeCount === 0,
          loading: busy,
        }}
        onOk={() => { void apply(); }}
        onCancel={() => { setTarget(null); setPicker(null); }}>
        {target && picker && (
          <div className="hub-rbac-matrix-picker">
            <div className="hub-chips">
              {target.permissions.map((permission) => (
                <span key={permission} className="hub-chip"
                  title={catalogByKey.get(permission)?.description}>
                  {permission}
                  {catalogByKey.get(permission)?.sensitive && (
                    <> <LockOutlined aria-hidden /></>
                  )}
                </span>
              ))}
            </div>
            <Input value={pickerQuery}
              aria-label={tr('hub.roleSearch')}
              placeholder={tr('hub.roleSearch')}
              prefix={<SearchOutlined aria-hidden />}
              onChange={(event) =>
                setPickerQuery(event.target.value)} />
            {selectedChips.length > 0 && (
              <div className="hub-chips hub-rbac-selected-chips">
                {selectedChips.map((chip) => (
                  <Tag key={chip.key} closable={canWrite}
                    color={chip.effect === 'deny'
                      ? 'red' : 'green'}
                    onClose={(event) => {
                      event.preventDefault();
                      chip.clear();
                    }}>
                    {chip.label}
                  </Tag>
                ))}
              </div>
            )}
            <Tabs activeKey={pickerTab}
              onChange={setPickerTab}
              items={[
                {
                  key: 'roles',
                  label: `${tr('hub.pickerRoles')} (${
                    selectedCounts.roles})`,
                  children: (
                    <>
            <ul className="hub-rbac-feature-roles">
              {pickerRoles
                .filter((role) => matches(
                  `${role.displayName} ${role.roleKey}`))
                .map((role) => {
                  const effect = picker.roleEdits[role.roleKey]
                    ?? 'none';
                  const locked = !canWrite
                    || picker.lockedRoles.has(role.roleKey);
                  return (
                    <li key={role.roleKey}
                      className="hub-rbac-feature-role">
                      <span className="hub-rbac-feature-role-main">
                        <strong>
                          {roleName(role.roleKey) !== role.roleKey
                            ? roleName(role.roleKey)
                            : role.displayName}
                        </strong>
                        {role.system && (
                          <Tag>{tr('hub.roleSystem')}</Tag>
                        )}
                        {picker.lockedRoles.has(role.roleKey) && (
                          <span className="muted">
                            <LockOutlined aria-hidden />{' '}
                            {role.system
                              ? tr('hub.featureLockedSystem')
                              : tr('hub.featureLockedWildcard')}
                          </span>
                        )}
                      </span>
                      <span className="hub-rbac-matrix-effect">
                        <Checkbox checked={effect === 'allow'}
                          disabled={locked}
                          aria-label={`${role.displayName}: ${
                            tr('hub.permAllow')}`}
                          onChange={(event) => setRoleEffect(
                            role.roleKey,
                            event.target.checked
                              ? 'allow' : 'none')}>
                          {tr('hub.permAllow')}
                        </Checkbox>
                        <Checkbox checked={effect === 'deny'}
                          disabled={locked}
                          aria-label={`${role.displayName}: ${
                            tr('hub.permDeny')}`}
                          onChange={(event) => setRoleEffect(
                            role.roleKey,
                            event.target.checked
                              ? 'deny' : 'none')}>
                          {tr('hub.permDeny')}
                        </Checkbox>
                      </span>
                    </li>
                  );
                })}
            </ul>
            {pickerRoles.length === 0 && (
              <HubEmpty text={tr('hub.roleEmpty')} />
            )}

                    </>
                  ),
                },
                {
                  key: 'users',
                  label: `${tr('common.users')} (${
                    selectedCounts.users})`,
                  children: (
              <section aria-label={tr('hub.featurePickUsers')}>
                <div className="hub-rbac-picker">
                  {users.filter((user) => matches(
                    `${user.label ?? ''} ${user.id}`)).length === 0
                    && <HubEmpty text={tr('hub.emptyUsers')} />}
                  {users
                    .filter((user) => matches(
                      `${user.label ?? ''} ${user.id}`))
                    .map((user) => (
                      <div key={user.id}
                        className="hub-rbac-matrix-subject">
                        <span>
                          {user.label && user.label !== user.id
                            ? `${user.label} (${user.id})`
                            : user.id}
                        </span>
                        {subjectEffectBoxes('user', user.id,
                          user.id)}
                      </div>
                    ))}
                </div>
              </section>
                  ),
                },
                {
                  key: 'groups',
                  label: `${tr('common.groups')} (${
                    selectedCounts.groups})`,
                  children: (
              <section aria-label={tr('hub.featurePickGroups')}>
                <div className="hub-rbac-picker">
                  {groups.filter((group) => matches(
                    `${groupLabel(group.id)} ${group.id}`))
                    .length === 0
                    && <HubEmpty text={tr('hub.emptyGroups')} />}
                  {groups
                    .filter((group) => matches(
                      `${groupLabel(group.id)} ${group.id}`))
                    .map((group) => (
                      <div key={group.id}
                        className="hub-rbac-matrix-subject">
                        <span>{groupLabel(group.id)}</span>
                        {subjectEffectBoxes('group', group.id,
                          groupLabel(group.id))}
                      </div>
                    ))}
                </div>
              </section>
                  ),
                },
              ]} />

            {!termsRequired && !termsOpen ? (
              <Button type="link" size="small"
                className="hub-rbac-terms-toggle"
                onClick={() => setTermsOpen(true)}>
                {tr('hub.assignTerms')}
              </Button>
            ) : (
            <div className="hub-rbac-feature-apply">
              <label className="hub-rbac-field">
                <span className="muted">
                  {tr('hub.assignReason')}
                  {termsRequired || days ? ' *' : ''}
                </span>
                <Input value={reason} disabled={!canWrite}
                  aria-label={tr('hub.assignReason')}
                  placeholder={tr('hub.assignReasonPlaceholder')}
                  status={(termsRequired || days)
                    && !reason.trim() ? 'error' : undefined}
                  onChange={(event) =>
                    setReason(event.target.value)} />
              </label>
              <label className="hub-rbac-field">
                <span className="muted">
                  {tr('hub.assignExpiry')}
                  {termsRequired && hasAssign ? ' *' : ''}
                </span>
                <Select value={days} disabled={!canWrite}
                  aria-label={tr('hub.assignExpiry')}
                  placeholder={tr('hub.assignNoExpiry')}
                  allowClear
                  status={termsRequired && hasAssign && !days
                    ? 'error' : undefined}
                  options={[30, 90, 180, 365].map((value) => ({
                    value,
                    label: tr('hub.assignExpiryDays', [value]),
                  }))}
                  onChange={(value) => setDays(value)} />
              </label>
            </div>
            )}

            <section className="hub-rbac-matrix-pending"
              aria-label={tr('hub.matrixPendingTitle')}>
              <strong>{tr('hub.matrixPendingTitle')}</strong>
              {changeCount === 0 ? (
                <span className="muted">
                  {tr('hub.featureNoChanges')}
                </span>
              ) : (
                <ul className="hub-rbac-sim-list">
                  {changes.map((change) => (
                    <li key={change.permission}>
                      <span>{change.permission}</span>
                      <span className="muted">
                        {[
                          ...change.roleChanges.map((role) =>
                            `${roleName(role.roleKey)}: ${
                              role.effect === 'allow'
                                ? tr('hub.permAllow')
                                : role.effect === 'deny'
                                  ? tr('hub.permDeny')
                                  : tr('hub.permNone')}`),
                          ...change.subjectChanges.map((subject) =>
                            `${subject.effect === 'allow'
                              ? '+'
                              : subject.effect === 'deny'
                                ? '✕' : '−'} ${
                              subject.subjectType === 'group'
                                ? groupLabel(subject.subjectId)
                                : subject.subjectId}`),
                        ].join(' · ')}
                      </span>
                    </li>
                  ))}
                </ul>
              )}
            </section>
          </div>
        )}
      </Modal>
    </section>
  );
}
