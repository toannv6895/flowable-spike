import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  ApartmentOutlined, ArrowRightOutlined, BranchesOutlined,
  CaretDownOutlined, CaretRightOutlined, CheckCircleOutlined,
  CloseCircleOutlined, CloseOutlined, DeleteOutlined, EditOutlined,
  IdcardOutlined, PlusOutlined, ReloadOutlined, SafetyCertificateOutlined,
  SearchOutlined, SwapOutlined, TeamOutlined, UserOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { IconBtn, toastError, toastInfo, toastSuccess, toastWarning } from '../ui';
import { orgApi, OrgApiError } from './api';
import {
  approvalLocal, buildTree, formatAmount, resolveLocal, seedOrgData,
} from './logic';
import {
  ApprovalResult, OrgData, OrgResource, OrgTreeNode, ResolveStep,
  RESOLVE_RULES,
} from './types';
import { AccessPanel } from '../AccessPanel';

// Organization: cây unit · bảng position/user/delegate · resolve/approval.
// Gọi API thật trước; API chưa có thì seed fallback (dot vàng) để xem/sửa
// tại chỗ, mỗi mutation vẫn thử API lại trước khi áp local.

type View = OrgResource | 'resolve' | 'access';

const VIEW_TABS: { view: View; label: string; icon: React.ReactNode }[] = [
  { view: 'units', label: 'Units', icon: <ApartmentOutlined aria-hidden /> },
  { view: 'positions', label: 'Positions', icon: <IdcardOutlined aria-hidden /> },
  { view: 'users', label: 'Users', icon: <TeamOutlined aria-hidden /> },
  { view: 'delegates', label: 'Delegates', icon: <SwapOutlined aria-hidden /> },
  { view: 'resolve', label: 'Resolve', icon: <BranchesOutlined aria-hidden /> },
  { view: 'access', label: 'Groups/Roles', icon: <SafetyCertificateOutlined aria-hidden /> },
];

interface FormState {
  kind: OrgResource;
  id: string | null;
  values: Record<string, string>;
}

interface FieldDef {
  name: string;
  label: string;
  type: 'text' | 'number' | 'date' | 'select';
  options?: { value: string; label: string }[];
  required?: boolean;
}

function describe(error: unknown): string {
  return error instanceof OrgApiError
    ? `${error.errorCode}: ${error.message}` : String(error);
}

export function OrgPanel({ identity }: { identity: Identity }) {
  const [data, setData] = useState<OrgData | null>(null);
  const [source, setSource] = useState<'api' | 'seed'>('api');
  const [loading, setLoading] = useState(false);
  const [view, setView] = useState<View>('units');
  const [query, setQuery] = useState('');
  const [selectedUnitId, setSelectedUnitId] = useState('');
  const [collapsed, setCollapsed] = useState<Set<string>>(new Set());
  const [form, setForm] = useState<FormState | null>(null);
  const [busy, setBusy] = useState(false);

  const [rule, setRule] = useState<string>('escalation');
  const [resolveUserId, setResolveUserId] = useState('');
  const [steps, setSteps] = useState<ResolveStep[] | null>(null);
  const [stepsSource, setStepsSource] = useState<'api' | 'seed'>('api');
  const [approvalUserId, setApprovalUserId] = useState('');
  const [amount, setAmount] = useState('100000000');
  const [currency, setCurrency] = useState('VND');
  const [approval, setApproval] = useState<ApprovalResult | null>(null);
  const [approvalSource, setApprovalSource] = useState<'api' | 'seed'>('api');

  const tenant = identity.tenant;
  const load = useCallback(async () => {
    setLoading(true);
    try {
      const { data: partial, failures } = await orgApi.loadAll(identity);
      const core: OrgResource[] = ['units', 'positions', 'users', 'delegates'];
      if (core.every((key) => failures.includes(key))) {
        setData(seedOrgData());
        setSource('seed');
      } else {
        setData({
          units: partial.units ?? [], positions: partial.positions ?? [],
          users: partial.users ?? [], delegates: partial.delegates ?? [],
          tree: partial.tree ?? null,
        });
        setSource('api');
        if (failures.length > 0) toastWarning(`Thiếu: ${failures.join(', ')}`);
      }
    } finally {
      setLoading(false);
    }
    // identity đổi theo từng phím ở IdentityBar; chỉ reload theo tenant.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [tenant]);

  useEffect(() => { void load(); }, [load]);

  useEffect(() => {
    if (!data) return;
    if (!selectedUnitId || !data.units.some((u) => u.id === selectedUnitId)) {
      setSelectedUnitId(data.units[0]?.id ?? '');
    }
    const fallback = data.users.some((u) => u.id === identity.user)
      ? identity.user : data.users[0]?.id ?? '';
    if (!resolveUserId) setResolveUserId(fallback);
    if (!approvalUserId) setApprovalUserId(fallback);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [data]);

  const tree = useMemo(
    () => data ? data.tree ?? buildTree(data.units) : [], [data]);
  const unitName = useCallback(
    (id?: string | null) => data?.units.find((u) => u.id === id)?.name ?? '—',
    [data]);
  const positionName = useCallback(
    (id?: string | null) => data?.positions.find((p) => p.id === id)?.name ?? '—',
    [data]);
  const userLabel = useCallback((id?: string | null) => {
    const user = data?.users.find((u) => u.id === id);
    return user ? `${user.name} (${user.id})` : id ?? '—';
  }, [data]);

  if (!data) {
    return <section className="card empty-state"><ApartmentOutlined aria-hidden />
      <span>Loading…</span></section>;
  }

  const matches = (text: string) => text.toLowerCase()
    .includes(query.trim().toLowerCase());

  const openForm = (kind: OrgResource, id: string | null,
    values: Record<string, string>) => setForm({ kind, id, values });

  const newUnit = (parentId = '') => openForm('units', null, {
    key: '', name: '', code: '', parentId, managerUserId: '',
  });
  const editUnit = (id: string) => {
    const unit = data.units.find((u) => u.id === id);
    if (unit) openForm('units', id, {
      key: unit.key ?? unit.id, name: unit.name, code: unit.code ?? '',
      parentId: unit.parentId ?? '', managerUserId: unit.managerUserId ?? '',
    });
  };

  const payloadOf = (current: FormState): Record<string, unknown> => {
    const v = current.values;
    const orNull = (value: string) => value.trim() || null;
    const numberOrNull = (value: string) => value.trim() === ''
      ? null : Number(value);
    switch (current.kind) {
      case 'units': return {
        id: current.id ?? (v.key.trim() || undefined), key: v.key.trim() || undefined,
        name: v.name.trim(), code: v.code.trim() || undefined,
        parentId: orNull(v.parentId), managerUserId: orNull(v.managerUserId),
      };
      case 'positions': return {
        id: current.id ?? (v.key.trim() || undefined), key: v.key.trim() || undefined,
        name: v.name.trim(), title: v.name.trim(), unitId: orNull(v.unitId),
        level: numberOrNull(v.level), approvalLimit: numberOrNull(v.approvalLimit),
      };
      case 'users': return {
        id: v.id.trim(), userId: v.id.trim(), name: v.name.trim(),
        displayName: v.name.trim(), email: v.email.trim() || undefined,
        unitId: orNull(v.unitId), positionId: orNull(v.positionId),
        managerUserId: orNull(v.managerUserId),
      };
      case 'delegates': return {
        id: current.id ?? undefined, userId: v.userId,
        delegateUserId: v.delegateUserId, delegateId: v.delegateUserId,
        fromDate: orNull(v.fromDate), toDate: orNull(v.toDate),
        startDate: orNull(v.fromDate), endDate: orNull(v.toDate),
        reason: v.reason.trim() || undefined,
      };
    }
  };

  /** Áp mutation lên seed khi API chưa có. */
  const applyLocal = (current: FormState) => {
    const v = current.values;
    const slug = (value: string) => value.trim().toLowerCase()
      .replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');
    setData((prev) => {
      if (!prev) return prev;
      const next = { ...prev, tree: null };
      const upsert = <T extends { id: string }>(rows: T[], row: T) => {
        const index = rows.findIndex((r) => r.id === row.id);
        return index >= 0
          ? rows.map((r, i) => (i === index ? row : r)) : [...rows, row];
      };
      if (current.kind === 'units') {
        const id = current.id ?? (v.key.trim() || slug(v.name));
        next.units = upsert(prev.units, {
          id, key: v.key.trim() || id, name: v.name.trim(),
          code: v.code.trim() || undefined,
          parentId: v.parentId || null, managerUserId: v.managerUserId || null,
        });
        setSelectedUnitId(id);
      } else if (current.kind === 'positions') {
        const id = current.id ?? (v.key.trim() || slug(v.name));
        next.positions = upsert(prev.positions, {
          id, key: v.key.trim() || id, name: v.name.trim(),
          unitId: v.unitId || null,
          level: v.level.trim() === '' ? null : Number(v.level),
          approvalLimit: v.approvalLimit.trim() === ''
            ? null : Number(v.approvalLimit),
        });
      } else if (current.kind === 'users') {
        next.users = upsert(prev.users, {
          id: v.id.trim(), name: v.name.trim(),
          email: v.email.trim() || undefined, unitId: v.unitId || null,
          positionId: v.positionId || null,
          managerUserId: v.managerUserId || null, active: true,
        });
      } else {
        const id = current.id ?? `${v.userId}-${v.delegateUserId}`;
        next.delegates = upsert(prev.delegates, {
          id, userId: v.userId, delegateUserId: v.delegateUserId,
          fromDate: v.fromDate || null, toDate: v.toDate || null,
          reason: v.reason.trim() || undefined, active: true,
        });
      }
      return next;
    });
  };

  const saveForm = async () => {
    if (!form || busy) return;
    setBusy(true);
    try {
      const payload = payloadOf(form);
      if (form.id) await orgApi.update(identity, form.kind, form.id, payload);
      else await orgApi.create(identity, form.kind, payload);
      toastSuccess('Đã lưu');
      setForm(null);
      await load();
    } catch (error) {
      if (source === 'seed') {
        applyLocal(form);
        toastInfo('Đã lưu · seed');
        setForm(null);
      } else {
        toastError(describe(error));
      }
    } finally {
      setBusy(false);
    }
  };

  const removeRow = async (kind: OrgResource, id: string, label: string) => {
    if (!window.confirm(`Xóa ${label}?`)) return;
    try {
      await orgApi.remove(identity, kind, id);
      toastSuccess('Đã xóa');
      if (form?.id === id) setForm(null);
      await load();
    } catch (error) {
      if (source !== 'seed') {
        toastError(describe(error));
        return;
      }
      setData((prev) => {
        if (!prev) return prev;
        const next = { ...prev, tree: null };
        if (kind === 'units') {
          next.units = prev.units.filter((u) => u.id !== id)
            .map((u) => (u.parentId === id ? { ...u, parentId: null } : u));
        } else if (kind === 'positions') {
          next.positions = prev.positions.filter((p) => p.id !== id);
        } else if (kind === 'users') {
          next.users = prev.users.filter((u) => u.id !== id);
        } else {
          next.delegates = prev.delegates.filter((d) => d.id !== id);
        }
        return next;
      });
      if (form?.id === id) setForm(null);
      toastInfo('Đã xóa · seed');
    }
  };

  const runResolve = async () => {
    if (!resolveUserId) return;
    setBusy(true);
    try {
      setSteps(await orgApi.resolve(identity, rule.trim(), resolveUserId));
      setStepsSource('api');
    } catch {
      setSteps(resolveLocal(data, rule, resolveUserId));
      setStepsSource('seed');
    } finally {
      setBusy(false);
    }
  };

  const runApproval = async () => {
    const value = Number(amount);
    if (!approvalUserId || !Number.isFinite(value)) return;
    setBusy(true);
    try {
      setApproval(await orgApi.approvalCheck(
        identity, approvalUserId, value, currency.trim() || undefined));
      setApprovalSource('api');
    } catch {
      setApproval(approvalLocal(data, approvalUserId, value));
      setApprovalSource('seed');
    } finally {
      setBusy(false);
    }
  };

  const unitOptions = data.units.map((u) => ({
    value: u.id, label: `${u.name} (${u.id})`,
  }));
  const userOptions = data.users.map((u) => ({
    value: u.id, label: `${u.name} (${u.id})`,
  }));
  const positionOptions = data.positions.map((p) => ({
    value: p.id, label: `${p.name} (${p.id})`,
  }));

  const fieldsOf = (current: FormState): FieldDef[] => {
    switch (current.kind) {
      case 'units': return [
        { name: 'key', label: 'Key', type: 'text' },
        { name: 'name', label: 'Tên', type: 'text', required: true },
        { name: 'code', label: 'Code', type: 'text' },
        { name: 'parentId', label: 'Parent unit', type: 'select', options: unitOptions },
        { name: 'managerUserId', label: 'Manager', type: 'select', options: userOptions },
      ];
      case 'positions': return [
        { name: 'key', label: 'Key', type: 'text' },
        { name: 'name', label: 'Tên', type: 'text', required: true },
        { name: 'unitId', label: 'Unit', type: 'select', options: unitOptions },
        { name: 'level', label: 'Level', type: 'number' },
        { name: 'approvalLimit', label: 'Approval limit', type: 'number' },
      ];
      case 'users': return [
        { name: 'id', label: 'User ID', type: 'text', required: true },
        { name: 'name', label: 'Tên', type: 'text', required: true },
        { name: 'email', label: 'Email', type: 'text' },
        { name: 'unitId', label: 'Unit', type: 'select', options: unitOptions },
        { name: 'positionId', label: 'Position', type: 'select', options: positionOptions },
        { name: 'managerUserId', label: 'Manager', type: 'select', options: userOptions },
      ];
      case 'delegates': return [
        { name: 'userId', label: 'User', type: 'select', options: userOptions, required: true },
        { name: 'delegateUserId', label: 'Delegate', type: 'select', options: userOptions, required: true },
        { name: 'fromDate', label: 'Từ', type: 'date' },
        { name: 'toDate', label: 'Đến', type: 'date' },
        { name: 'reason', label: 'Lý do', type: 'text' },
      ];
    }
  };

  const formTitle = form
    ? `${form.id ? 'Sửa' : 'Thêm'} ${{
      units: 'unit', positions: 'position', users: 'user', delegates: 'delegate',
    }[form.kind]}`
    : '';
  const formValid = form != null && fieldsOf(form)
    .every((field) => !field.required || (form.values[field.name] ?? '').trim() !== '');

  const renderTree = (nodes: OrgTreeNode[], depth: number): React.ReactNode => (
    <ul className="org-tree" role={depth === 0 ? 'tree' : 'group'}>
      {nodes.map((node) => {
        const isCollapsed = collapsed.has(node.id);
        const memberCount = data.users.filter((u) => u.unitId === node.id).length;
        return (
          <li key={node.id}>
            <div className={`org-tree-row${selectedUnitId === node.id ? ' selected' : ''}`}
              style={{ paddingLeft: 6 + depth * 18 }}>
              {node.children.length > 0 ? (
                <button type="button" className="org-tree-toggle"
                  aria-label={isCollapsed ? `Mở ${node.name}` : `Thu ${node.name}`}
                  aria-expanded={!isCollapsed}
                  onClick={() => setCollapsed((prev) => {
                    const next = new Set(prev);
                    if (next.has(node.id)) next.delete(node.id);
                    else next.add(node.id);
                    return next;
                  })}>
                  {isCollapsed ? <CaretRightOutlined /> : <CaretDownOutlined />}
                </button>
              ) : <span className="org-tree-toggle" aria-hidden />}
              <button type="button" className="org-tree-label" role="treeitem"
                aria-selected={selectedUnitId === node.id}
                onClick={() => setSelectedUnitId(node.id)}>
                <ApartmentOutlined aria-hidden />
                <span>{node.name}</span>
                {node.code && <code>{node.code}</code>}
                {memberCount > 0 && (
                  <span className="org-count"><UserOutlined aria-hidden />{memberCount}</span>
                )}
              </button>
              {selectedUnitId === node.id && (
                <span className="org-row-actions">
                  <IconBtn label={`Thêm unit con của ${node.name}`}
                    onClick={() => newUnit(node.id)}><PlusOutlined /></IconBtn>
                  <IconBtn label={`Sửa ${node.name}`}
                    onClick={() => editUnit(node.id)}><EditOutlined /></IconBtn>
                  <IconBtn label={`Xóa ${node.name}`} danger
                    onClick={() => void removeRow('units', node.id, node.name)}>
                    <DeleteOutlined /></IconBtn>
                </span>
              )}
            </div>
            {!isCollapsed && node.children.length > 0
              && renderTree(node.children, depth + 1)}
          </li>
        );
      })}
    </ul>
  );

  const selectedUnit = data.units.find((u) => u.id === selectedUnitId);
  const chainView = (chain: ResolveStep[]) => chain.length === 0
    ? <p className="muted">—</p>
    : (
      <div className="org-chain">
        {chain.map((stepRow, index) => (
          <span key={`${stepRow.userId}-${index}`} className="org-chain-item">
            {index > 0 && <ArrowRightOutlined aria-hidden className="org-chain-arrow" />}
            <span className="org-chip" title={stepRow.via ?? ''}>
              <UserOutlined aria-hidden />
              <strong>{stepRow.name ?? userLabel(stepRow.userId)}</strong>
              <span className="muted">
                {[stepRow.positionName ?? positionName(
                  data.users.find((u) => u.id === stepRow.userId)?.positionId),
                stepRow.unitName].filter((part) => part && part !== '—').join(' · ')}
              </span>
            </span>
          </span>
        ))}
      </div>
    );

  const rowActions = (kind: OrgResource, id: string, label: string,
    onEdit: () => void) => (
    <span className="org-row-actions">
      <IconBtn label={`Sửa ${label}`} onClick={onEdit}><EditOutlined /></IconBtn>
      <IconBtn label={`Xóa ${label}`} danger
        onClick={() => void removeRow(kind, id, label)}><DeleteOutlined /></IconBtn>
    </span>
  );

  const addButton = view !== 'resolve' && view !== 'access' && (
    <button type="button" className="btn org-add" onClick={() => {
      if (view === 'units') newUnit(selectedUnitId);
      else if (view === 'positions') openForm('positions', null, {
        key: '', name: '', unitId: selectedUnitId, level: '', approvalLimit: '',
      });
      else if (view === 'users') openForm('users', null, {
        id: '', name: '', email: '', unitId: selectedUnitId,
        positionId: '', managerUserId: '',
      });
      else openForm('delegates', null, {
        userId: '', delegateUserId: '', fromDate: '', toDate: '', reason: '',
      });
    }}><PlusOutlined aria-hidden /> {VIEW_TABS.find((t) => t.view === view)?.label.slice(0, -1)}</button>
  );

  return (
    <div className="org-panel">
      <div className="org-toolbar">
        <div className="tabs org-tabs" role="tablist" aria-label="Organization">
          {VIEW_TABS.map(({ view: tabView, label, icon }) => (
            <button key={tabView} type="button" role="tab"
              aria-selected={view === tabView}
              className={`tab${view === tabView ? ' active' : ''}`}
              onClick={() => setView(tabView)}>
              {icon} {label}
              {tabView !== 'resolve' && tabView !== 'access' && (
                <span className="org-count">{data[tabView].length}</span>
              )}
            </button>
          ))}
        </div>
        {view !== 'resolve' && view !== 'access' && (
          <span className="org-search">
            <SearchOutlined aria-hidden />
            <input aria-label="Tìm" placeholder="Tìm…" value={query}
              onChange={(e) => setQuery(e.target.value)} />
          </span>
        )}
        <span className="org-source" title={source === 'api' ? 'API' : 'Seed'}>
          <span aria-hidden className={`status-dot ${source === 'api' ? 'clean' : 'dirty'}`} />
          {source === 'api' ? 'API' : 'seed'}
        </span>
        <IconBtn label="Tải lại" disabled={loading} onClick={() => void load()}>
          <ReloadOutlined spin={loading} />
        </IconBtn>
        {addButton}
      </div>

      <div className={`org-layout${form ? ' has-form' : ''}`}>
        <div className="org-main">
          {view === 'access' && (
            <AccessPanel identity={identity} mode="org" />
          )}

          {view === 'units' && (
            <div className="org-units">
              <section className="card org-tree-card" aria-label="Org unit tree">
                {tree.length === 0
                  ? <p className="muted">—</p> : renderTree(tree, 0)}
              </section>
              <section className="card org-unit-detail">
                {selectedUnit ? (
                  <>
                    <h2>{selectedUnit.name}
                      {selectedUnit.code && <> <code>{selectedUnit.code}</code></>}
                    </h2>
                    <div className="props-grid">
                      <div><label>Manager</label>
                        <div>{userLabel(selectedUnit.managerUserId)}</div></div>
                      <div><label>Parent</label>
                        <div>{unitName(selectedUnit.parentId)}</div></div>
                    </div>
                    <h3><IdcardOutlined aria-hidden /> Positions</h3>
                    <div className="org-chips">
                      {data.positions.filter((p) => p.unitId === selectedUnit.id)
                        .map((p) => (
                          <span key={p.id} className="org-chip">{p.name}
                            <span className="muted">L{p.level ?? '—'} · {formatAmount(p.approvalLimit)}</span>
                          </span>
                        ))}
                      {data.positions.every((p) => p.unitId !== selectedUnit.id)
                        && <span className="muted">—</span>}
                    </div>
                    <h3><TeamOutlined aria-hidden /> Users</h3>
                    <table aria-label="Users in unit">
                      <tbody>
                        {data.users.filter((u) => u.unitId === selectedUnit.id)
                          .map((u) => (
                            <tr key={u.id}>
                              <td><strong>{u.name}</strong> <code>{u.id}</code></td>
                              <td>{positionName(u.positionId)}</td>
                              <td className="muted">{userLabel(u.managerUserId)}</td>
                            </tr>
                          ))}
                      </tbody>
                    </table>
                    {data.users.every((u) => u.unitId !== selectedUnit.id)
                      && <p className="muted">—</p>}
                  </>
                ) : <p className="muted">—</p>}
              </section>
            </div>
          )}

          {view === 'positions' && (
            <section className="card org-table-card">
              <table aria-label="Positions">
                <thead><tr>
                  <th>Position</th><th>Unit</th><th>Level</th>
                  <th>Approval limit</th><th aria-label="Actions" />
                </tr></thead>
                <tbody>
                  {data.positions
                    .filter((p) => matches(`${p.name} ${p.id} ${unitName(p.unitId)}`))
                    .map((p) => (
                      <tr key={p.id}>
                        <td><strong>{p.name}</strong> <code>{p.id}</code></td>
                        <td>{unitName(p.unitId)}</td>
                        <td>{p.level ?? '—'}</td>
                        <td>{formatAmount(p.approvalLimit)}</td>
                        <td>{rowActions('positions', p.id, p.name, () => openForm(
                          'positions', p.id, {
                            key: p.key ?? p.id, name: p.name,
                            unitId: p.unitId ?? '',
                            level: p.level == null ? '' : String(p.level),
                            approvalLimit: p.approvalLimit == null
                              ? '' : String(p.approvalLimit),
                          }))}</td>
                      </tr>
                    ))}
                </tbody>
              </table>
            </section>
          )}

          {view === 'users' && (
            <section className="card org-table-card">
              <table aria-label="Users">
                <thead><tr>
                  <th>User</th><th>Email</th><th>Unit</th><th>Position</th>
                  <th>Manager</th><th aria-label="Actions" />
                </tr></thead>
                <tbody>
                  {data.users
                    .filter((u) => matches(
                      `${u.name} ${u.id} ${u.email ?? ''} ${unitName(u.unitId)}`))
                    .map((u) => (
                      <tr key={u.id}>
                        <td>
                          <span aria-hidden className={`status-dot ${u.active === false ? 'new' : 'clean'}`} />{' '}
                          <strong>{u.name}</strong> <code>{u.id}</code>
                        </td>
                        <td className="muted">{u.email ?? '—'}</td>
                        <td>{unitName(u.unitId)}</td>
                        <td>{positionName(u.positionId)}</td>
                        <td>{userLabel(u.managerUserId)}</td>
                        <td>{rowActions('users', u.id, u.name, () => openForm(
                          'users', u.id, {
                            id: u.id, name: u.name, email: u.email ?? '',
                            unitId: u.unitId ?? '', positionId: u.positionId ?? '',
                            managerUserId: u.managerUserId ?? '',
                          }))}</td>
                      </tr>
                    ))}
                </tbody>
              </table>
            </section>
          )}

          {view === 'delegates' && (
            <section className="card org-table-card">
              <table aria-label="Delegates">
                <thead><tr>
                  <th>User</th><th aria-label="Delegate to" /><th>Delegate</th>
                  <th>Từ</th><th>Đến</th><th>Lý do</th><th aria-label="Actions" />
                </tr></thead>
                <tbody>
                  {data.delegates
                    .filter((d) => matches(
                      `${userLabel(d.userId)} ${userLabel(d.delegateUserId)}`))
                    .map((d) => (
                      <tr key={d.id}>
                        <td>{userLabel(d.userId)}</td>
                        <td><ArrowRightOutlined aria-hidden className="muted" /></td>
                        <td><strong>{userLabel(d.delegateUserId)}</strong></td>
                        <td>{d.fromDate?.slice(0, 10) ?? '—'}</td>
                        <td>{d.toDate?.slice(0, 10) ?? '—'}</td>
                        <td className="muted">{d.reason ?? '—'}</td>
                        <td>{rowActions('delegates', d.id,
                          `${d.userId} → ${d.delegateUserId}`, () => openForm(
                            'delegates', d.id, {
                              userId: d.userId, delegateUserId: d.delegateUserId,
                              fromDate: d.fromDate?.slice(0, 10) ?? '',
                              toDate: d.toDate?.slice(0, 10) ?? '',
                              reason: d.reason ?? '',
                            }))}</td>
                      </tr>
                    ))}
                </tbody>
              </table>
            </section>
          )}

          {view === 'resolve' && (
            <div className="grid-2 org-resolve">
              <section className="card">
                <h2><BranchesOutlined aria-hidden /> Resolve
                  {steps && <span className="org-source">
                    <span aria-hidden className={`status-dot ${stepsSource === 'api' ? 'clean' : 'dirty'}`} />
                    {stepsSource === 'api' ? 'API' : 'seed'}</span>}
                </h2>
                <div className="field">
                  <label htmlFor="org-rule">Rule</label>
                  <input id="org-rule" list="org-rules" value={rule}
                    onChange={(e) => setRule(e.target.value)} />
                  <datalist id="org-rules">
                    {RESOLVE_RULES.map((r) => <option key={r} value={r} />)}
                  </datalist>
                </div>
                <div className="field">
                  <label htmlFor="org-resolve-user">User</label>
                  <select id="org-resolve-user" value={resolveUserId}
                    onChange={(e) => setResolveUserId(e.target.value)}>
                    {userOptions.map((option) => (
                      <option key={option.value} value={option.value}>
                        {option.label}</option>
                    ))}
                  </select>
                </div>
                <button type="button" className="btn" disabled={busy || !resolveUserId}
                  onClick={() => void runResolve()}>
                  <BranchesOutlined aria-hidden /> Resolve
                </button>
                {steps && <div className="org-result">{chainView(steps)}</div>}
              </section>

              <section className="card">
                <h2><SafetyCertificateOutlined aria-hidden /> Approval
                  {approval && <span className="org-source">
                    <span aria-hidden className={`status-dot ${approvalSource === 'api' ? 'clean' : 'dirty'}`} />
                    {approvalSource === 'api' ? 'API' : 'seed'}</span>}
                </h2>
                <div className="field">
                  <label htmlFor="org-approval-user">User</label>
                  <select id="org-approval-user" value={approvalUserId}
                    onChange={(e) => setApprovalUserId(e.target.value)}>
                    {userOptions.map((option) => (
                      <option key={option.value} value={option.value}>
                        {option.label}</option>
                    ))}
                  </select>
                </div>
                <div className="grid-2">
                  <div className="field">
                    <label htmlFor="org-amount">Amount</label>
                    <input id="org-amount" type="number" min="0" value={amount}
                      onChange={(e) => setAmount(e.target.value)} />
                  </div>
                  <div className="field">
                    <label htmlFor="org-currency">Currency</label>
                    <input id="org-currency" value={currency}
                      onChange={(e) => setCurrency(e.target.value)} />
                  </div>
                </div>
                <button type="button" className="btn" disabled={busy || !approvalUserId}
                  onClick={() => void runApproval()}>
                  <SafetyCertificateOutlined aria-hidden /> Check
                </button>
                {approval && (
                  <div className="org-result">
                    <p className={`org-approval-verdict ${approval.allowed ? 'ok' : 'no'}`}>
                      {approval.allowed
                        ? <CheckCircleOutlined aria-hidden />
                        : <CloseCircleOutlined aria-hidden />}
                      <strong>{formatAmount(Number(amount) || 0)} {currency}</strong>
                      {(approval.approverName || approval.approverUserId) && (
                        <span>{approval.approverName
                          ?? userLabel(approval.approverUserId)}</span>
                      )}
                      {approval.requiredLevel != null
                        && <span className="muted">L{approval.requiredLevel}</span>}
                    </p>
                    {Object.entries(approval.extra).map(([key, value]) => (
                      <p key={key} className="org-kv">
                        <span className="muted">{key}</span><span>{value}</span>
                      </p>
                    ))}
                    {approval.chain.length > 0 && chainView(approval.chain)}
                  </div>
                )}
              </section>
            </div>
          )}
        </div>

        {form && (
          <section className="card org-form" aria-label={formTitle}>
            <div className="org-form-head">
              <h2>{formTitle}</h2>
              <IconBtn label="Đóng" onClick={() => setForm(null)}>
                <CloseOutlined /></IconBtn>
            </div>
            {fieldsOf(form).map((field) => (
              <div className="field" key={field.name}>
                <label htmlFor={`org-form-${field.name}`}>{field.label}</label>
                {field.type === 'select' ? (
                  <select id={`org-form-${field.name}`}
                    value={form.values[field.name] ?? ''}
                    onChange={(e) => setForm({
                      ...form,
                      values: { ...form.values, [field.name]: e.target.value },
                    })}>
                    <option value="">—</option>
                    {(field.options ?? [])
                      .filter((option) => !(form.kind === 'units'
                        && field.name === 'parentId' && option.value === form.id))
                      .map((option) => (
                        <option key={option.value} value={option.value}>
                          {option.label}</option>
                      ))}
                  </select>
                ) : (
                  <input id={`org-form-${field.name}`} type={field.type}
                    value={form.values[field.name] ?? ''}
                    disabled={form.kind === 'users' && field.name === 'id'
                      && form.id != null}
                    onChange={(e) => setForm({
                      ...form,
                      values: { ...form.values, [field.name]: e.target.value },
                    })} />
                )}
              </div>
            ))}
            <div className="row">
              <button type="button" className="btn" disabled={busy || !formValid}
                onClick={() => void saveForm()}>Lưu</button>
              <button type="button" className="btn secondary"
                onClick={() => setForm(null)}>Hủy</button>
            </div>
          </section>
        )}
      </div>
    </div>
  );
}
