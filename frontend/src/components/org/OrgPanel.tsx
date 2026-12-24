import { t as tr } from '../../i18n';
import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  ApartmentOutlined, ArrowRightOutlined, BranchesOutlined,
  CaretDownOutlined, CaretRightOutlined, CheckCircleOutlined,
  CloseCircleOutlined, CloseOutlined, DeleteOutlined, EditOutlined,
  IdcardOutlined, PlusOutlined, ReloadOutlined, SafetyCertificateOutlined,
  SearchOutlined, SwapOutlined, TeamOutlined, UserOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { IconBtn, Pager, toastError, toastInfo, toastSuccess, toastWarning } from '../ui';
import { PAGE_SIZE, clampPage, pageSlice } from '../pagination';
import { isOrgFallbackError, orgApi, OrgApiError } from './api';
import {
  approvalLocal, buildOrgPayload, buildTree, formatAmount, positionOf,
  resolveLocal, seedOrgData,
} from './logic';
import {
  ApprovalResult, OrgData, OrgResource, OrgTreeNode, ResolveStep,
  RESOLVE_RULES,
} from './types';
import { AccessPanel } from '../AccessPanel';
import { canWriteDesignGroups } from '../../api/rbacPermissions';
import { friendlyErrorText } from '../errorText';
import { Btn, SelectField, TextField } from '../../ui';
// Organization: cây unit · bảng position/user/delegate · resolve/approval.
// Gọi API thật trước; API chưa có thì seed fallback (dot vàng) để xem/sửa
// tại chỗ, mỗi mutation vẫn thử API lại trước khi áp local.

type View = OrgResource | 'resolve' | 'access';

const VIEW_TABS: { view: View; label: string; icon: React.ReactNode }[] = [
  { view: 'units', get label() { return tr('org.units'); }, icon: <ApartmentOutlined aria-hidden /> },
  { view: 'positions', get label() { return tr('org.positions'); }, icon: <IdcardOutlined aria-hidden /> },
  { view: 'users', get label() { return tr('common.users'); }, icon: <TeamOutlined aria-hidden /> },
  { view: 'delegates', get label() { return tr('org.delegates'); }, icon: <SwapOutlined aria-hidden /> },
  { view: 'resolve', get label() { return tr('common.resolve'); }, icon: <BranchesOutlined aria-hidden /> },
  { view: 'access', get label() { return tr('org.groupsRoles'); }, icon: <SafetyCertificateOutlined aria-hidden /> },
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

// Empty-state chung Tổ chức: icon + một dòng + hành động chính,
// không dấu gạch trần trình bày như lỗi (S9-O1). Bản compact nằm
// trong chi tiết đơn vị: một hàng ngang gọn, không khối trống lớn
// đẩy nội dung thật xuống (UI9C Org many).
function OrgEmpty({ icon, text, actionLabel, onAction, compact }: {
  icon: React.ReactNode; text: string;
  actionLabel?: string; onAction?: () => void; compact?: boolean;
}) {
  if (compact) {
    return (
      <div className="org-empty-compact" role="status">
        {icon}
        <span className="muted">{text}</span>
        {actionLabel && onAction && (
          <Btn variant="secondary" size="sm" type="button"
            onClick={onAction}>
            <PlusOutlined aria-hidden /> {actionLabel}
          </Btn>
        )}
      </div>
    );
  }
  return (
    <div className="empty-state" role="status"
      style={{ padding: '12px', width: '100%', boxSizing: 'border-box', gap: 6 }}>
      {icon}
      <span className="muted">{text}</span>
      {actionLabel && onAction && (
        <Btn variant="secondary" size="sm" type="button" onClick={onAction}>
          <PlusOutlined aria-hidden /> {actionLabel}
        </Btn>
      )}
    </div>
  );
}

// Placeholder tìm kiếm nêu đúng phạm vi của tab đang mở (UI9C:
// "Tìm…" trần không nói tìm trong đơn vị/vị trí/người dùng).
const SEARCH_PLACEHOLDER: Partial<Record<View, string>> = {
  get units() { return tr('org.searchUnits'); },
  get positions() { return tr('org.searchPositions'); },
  get users() { return tr('org.searchUsers'); },
  get delegates() { return tr('org.searchDelegates'); },
};

function describe(error: unknown): string {
  return error instanceof OrgApiError
    ? `${error.errorCode}: ${error.message}` : String(error);
}

export function OrgPanel({ identity }: { identity: Identity }) {
  const canWrite = canWriteDesignGroups(identity.groups);
  const [data, setData] = useState<OrgData | null>(null);
  const [source, setSource] = useState<'api' | 'seed'>('api');
  const [loading, setLoading] = useState(false);
  const [view, setView] = useState<View>('units');
  const [query, setQuery] = useState('');
  const [orgPage, setOrgPage] = useState(0);
  const [selectedUnitId, setSelectedUnitId] = useState('');
  const [collapsed, setCollapsed] = useState<Set<string>>(new Set());
  const [form, setForm] = useState<FormState | null>(null);
  const [busy, setBusy] = useState(false);
  const [narrow, setNarrow] = useState(
    () => window.matchMedia('(max-width: 640px)').matches);
  useEffect(() => {
    const mq = window.matchMedia('(max-width: 640px)');
    const onChange = () => setNarrow(mq.matches);
    mq.addEventListener('change', onChange);
    return () => mq.removeEventListener('change', onChange);
  }, []);

  const [rule, setRule] = useState<string>('assigneeManager');
  const [resolveUserId, setResolveUserId] = useState('');
  const [resolvePositionCode, setResolvePositionCode] = useState('');
  const [resolveAmount, setResolveAmount] = useState('100000000');
  const [steps, setSteps] = useState<ResolveStep[] | null>(null);
  const [stepsSource, setStepsSource] = useState<'api' | 'seed'>('api');
  const [approverId, setApproverId] = useState('');
  const [initiatorId, setInitiatorId] = useState('');
  const [amount, setAmount] = useState('100000000');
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
        if (failures.length > 0) toastWarning(tr('org.missing', [failures.join(', ')]));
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
    if (!resolvePositionCode) {
      setResolvePositionCode(
        data.positions[0]?.code ?? data.positions[0]?.id ?? '');
    }
    if (!initiatorId) setInitiatorId(fallback);
    if (!approverId) {
      // Approver mặc định: manager của initiator (khác initiator, tránh SoD).
      const initiator = data.users.find((u) => u.id === (initiatorId || fallback));
      setApproverId(initiator?.managerUserId
        ?? data.users.find((u) => u.id !== (initiatorId || fallback))?.id
        ?? fallback);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [data]);

  const tree = useMemo(
    () => data ? data.tree ?? buildTree(data.units) : [], [data]);
  const unitName = useCallback(
    (id?: string | null) => data?.units.find((u) => u.id === id)?.name ?? '—',
    [data]);
  const positionName = useCallback(
    (code?: string | null) => (data && code
      ? positionOf(data, code)?.name : undefined) ?? '—',
    [data]);
  const userLabel = useCallback((id?: string | null) => {
    const user = data?.users.find((u) => u.id === id);
    return user ? user.name : id ?? '—';
  }, [data]);

  if (!data) {
    return <section className="card empty-state"><ApartmentOutlined aria-hidden />
      <span>{tr('common.loading01fc')}</span></section>;
  }

  const matches = (text: string) => text.toLowerCase()
    .includes(query.trim().toLowerCase());
  const filteredPositions = data.positions.filter((p) =>
    matches(`${p.name} ${p.code ?? p.id} ${unitName(p.unitId)}`));
  const filteredUsers = data.users.filter((u) =>
    matches(`${u.name} ${u.id} ${u.email ?? ''} ${unitName(u.unitId)}`));
  const filteredDelegates = data.delegates.filter((d) =>
    matches(`${userLabel(d.delegatorUserId)} ${userLabel(d.delegateUserId)}`));
  const orgTotal = view === 'positions' ? filteredPositions.length
    : view === 'users' ? filteredUsers.length
    : view === 'delegates' ? filteredDelegates.length : 0;
  const safeOrgPage = clampPage(orgPage, orgTotal, PAGE_SIZE);

  const openForm = (kind: OrgResource, id: string | null,
    values: Record<string, string>) => setForm({ kind, id, values });

  const newUnit = (parentId = '') => openForm('units', null, {
    code: '', name: '', parentId, managerUserId: '',
  });
  const editUnit = (id: string) => {
    const unit = data.units.find((u) => u.id === id);
    if (unit) openForm('units', id, {
      code: unit.code ?? '', name: unit.name,
      parentId: unit.parentId ?? '', managerUserId: unit.managerUserId ?? '',
    });
  };

  const payloadOf = (current: FormState): Record<string, unknown> =>
    buildOrgPayload(current.kind, current.values, data.units);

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
        const id = current.id ?? (slug(v.code) || slug(v.name));
        next.units = upsert(prev.units, {
          id, name: v.name.trim(), code: v.code.trim() || undefined,
          parentId: v.parentId || null, managerUserId: v.managerUserId || null,
        });
        setSelectedUnitId(id);
      } else if (current.kind === 'positions') {
        const id = current.id ?? (slug(v.code) || slug(v.name));
        next.positions = upsert(prev.positions, {
          id, code: v.code.trim() || id, name: v.name.trim(),
          unitId: v.unitId || null,
          level: v.level.trim() === '' ? null : Number(v.level),
          authorityLimit: v.authorityLimit.trim() === ''
            ? null : Number(v.authorityLimit),
        });
      } else if (current.kind === 'users') {
        next.users = upsert(prev.users, {
          id: v.id.trim(), name: v.name.trim(),
          email: v.email.trim() || undefined, unitId: v.unitId || null,
          positionCode: v.positionCode || null,
          positionCodes: v.positionCode ? [v.positionCode] : [],
          managerUserId: v.managerUserId || null, active: true,
        });
      } else {
        const id = current.id ?? `${v.delegatorUserId}-${v.delegateUserId}`;
        next.delegates = upsert(prev.delegates, {
          id, delegatorUserId: v.delegatorUserId,
          delegateUserId: v.delegateUserId, scope: v.scope || 'ALL',
          startsAt: v.startsAt || null, endsAt: v.endsAt || null,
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
      toastSuccess(tr('common.saved'));
      setForm(null);
      await load();
    } catch (error) {
      if (source === 'seed' && isOrgFallbackError(error)) {
        applyLocal(form);
        toastInfo(tr('org.savedSeed'));
        setForm(null);
      } else {
        toastError(describe(error));
      }
    } finally {
      setBusy(false);
    }
  };

  const removeRow = async (kind: OrgResource, id: string, label: string) => {
    if (!window.confirm(tr('org.delete', [label]))) return;
    try {
      await orgApi.remove(identity, kind, id);
      toastSuccess(tr('org.deleted'));
      if (form?.id === id) setForm(null);
      await load();
    } catch (error) {
      if (source !== 'seed' || !isOrgFallbackError(error)) {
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
      toastInfo(tr('org.deletedSeed'));
    }
  };

  const runResolve = async () => {
    if (!resolveUserId) return;
    const options = {
      positionCode: rule === 'position' ? resolvePositionCode : undefined,
      amount: rule === 'authority' ? Number(resolveAmount) : undefined,
    };
    setBusy(true);
    try {
      setSteps(await orgApi.resolve(identity, rule, resolveUserId, options));
      setStepsSource('api');
    } catch (error) {
      if (!isOrgFallbackError(error)) {
        // 4xx (rule/position/amount sai...): hiện lỗi, không seed che.
        setSteps(null);
        toastError(describe(error));
        return;
      }
      setSteps(resolveLocal(data, rule, resolveUserId, options));
      setStepsSource('seed');
    } finally {
      setBusy(false);
    }
  };

  const runApproval = async () => {
    const value = Number(amount);
    if (!approverId || !initiatorId || !Number.isFinite(value)) return;
    setBusy(true);
    try {
      setApproval(await orgApi.approvalCheck(
        identity, approverId, initiatorId, value));
      setApprovalSource('api');
    } catch (error) {
      if (!isOrgFallbackError(error)) {
        setApproval(null);
        toastError(describe(error));
        return;
      }
      setApproval(approvalLocal(data, approverId, initiatorId, value));
      setApprovalSource('seed');
    } finally {
      setBusy(false);
    }
  };

  const unitOptions = data.units.map((u) => ({
    value: u.id, label: `${u.name} (${u.code ?? u.id})`,
  }));
  const userOptions = data.users.map((u) => ({
    value: u.id, label: `${u.name} (${u.id})`,
  }));
  const positionOptions = data.positions.map((p) => ({
    value: p.code ?? p.id, label: `${p.name} (${p.code ?? p.id})`,
  }));

  const fieldsOf = (current: FormState): FieldDef[] => {
    switch (current.kind) {
      case 'units': return [
        { name: 'code', label: tr('org.code'), type: 'text', required: true },
        { name: 'name', label: tr('common.name60f6'), type: 'text', required: true },
        { name: 'parentId', label: tr('org.parentUnit'), type: 'select', options: unitOptions },
        { name: 'managerUserId', label: tr('org.manager'), type: 'select', options: userOptions },
      ];
      case 'positions': return [
        { name: 'code', label: tr('org.code'), type: 'text', required: true },
        { name: 'name', label: tr('common.name60f6'), type: 'text', required: true },
        { name: 'unitId', label: tr('common.unit'), type: 'select', options: unitOptions },
        { name: 'level', label: tr('common.level'), type: 'number' },
        { name: 'authorityLimit', label: tr('org.authorityLimit'), type: 'number', required: true },
      ];
      case 'users': return [
        { name: 'id', label: tr('org.userID'), type: 'text', required: true },
        { name: 'name', label: tr('common.name60f6'), type: 'text', required: true },
        { name: 'email', label: tr('common.email'), type: 'text' },
        { name: 'unitId', label: tr('common.unit'), type: 'select', options: unitOptions },
        { name: 'positionCode', label: tr('common.position893e'), type: 'select', options: positionOptions },
        { name: 'managerUserId', label: tr('org.manager'), type: 'select', options: userOptions },
        { name: 'employeeId', label: tr('org.employeeId'), type: 'text' },
      ];
      case 'delegates': return [
        { name: 'delegatorUserId', label: tr('common.user'), type: 'select', options: userOptions, required: true },
        { name: 'delegateUserId', label: tr('common.delegate'), type: 'select', options: userOptions, required: true },
        { name: 'scope', label: tr('common.scope'), type: 'select', options: [
          { value: 'ALL', label: 'ALL' },
          { value: 'APPROVAL', label: 'APPROVAL' },
          { value: 'ASSIGNMENT', label: 'ASSIGNMENT' },
        ] },
        { name: 'startsAt', label: tr('common.from'), type: 'date' },
        { name: 'endsAt', label: tr('common.to'), type: 'date' },
        { name: 'reason', label: tr('common.reason'), type: 'text' },
      ];
    }
  };

  const formTitle = form
    ? `${form.id ? tr('common.edit') : tr('common.add9b1c')} ${{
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
            <div data-row="true" className={`org-tree-row${selectedUnitId === node.id ? ' selected' : ''}`}
              style={{ paddingLeft: 6 + depth * 18 }}>
              {node.children.length > 0 ? (
                <Btn variant="ghost" type="button" className="org-tree-toggle"
                  aria-label={isCollapsed ? tr('org.open', [node.name]) : `Thu ${node.name}`}
                  title={isCollapsed ? tr('org.open', [node.name]) : `Thu ${node.name}`}
                  aria-expanded={!isCollapsed}
                  onClick={() => setCollapsed((prev) => {
                    const next = new Set(prev);
                    if (next.has(node.id)) next.delete(node.id);
                    else next.add(node.id);
                    return next;
                  })}>
                  {isCollapsed ? <CaretRightOutlined /> : <CaretDownOutlined />}
                </Btn>
              ) : <span className="org-tree-toggle" aria-hidden />}
              <Btn variant="ghost" type="button" className="org-tree-label" role="treeitem" title={node.name}
                aria-selected={selectedUnitId === node.id}
                onClick={() => setSelectedUnitId(node.id)}>
                <ApartmentOutlined aria-hidden />
                <span title={node.name} style={{ flex: '0 1 auto', minWidth: 0 }}>{node.name}</span>
                {node.code && (
                  <code style={{
                    display: 'inline-flex', alignItems: 'center', flex: '0 0 auto',
                    height: 20, lineHeight: 1, alignSelf: 'center',
                  }}>{node.code}</code>
                )}
                {memberCount > 0 && selectedUnitId !== node.id && (
                  <span className="org-count" style={{ alignSelf: 'center' }}><UserOutlined aria-hidden />{memberCount}</span>
                )}
              </Btn>
              {canWrite && selectedUnitId === node.id && (
                <span className="org-row-actions">
                  <IconBtn label={tr('org.addChildUnitOf', [node.name])}
                    onClick={() => newUnit(node.id)}><PlusOutlined /></IconBtn>
                  <IconBtn label={tr('common.edit6d35', [node.name])}
                    onClick={() => editUnit(node.id)}><EditOutlined /></IconBtn>
                  <IconBtn label={tr('common.delete0514', [node.name])} danger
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
  const chainView = (chain: ResolveStep[]) => {
    const targets = chain.filter((stepRow) => stepRow.userId !== '');
    const audits = chain.map((stepRow) => stepRow.audit).filter(Boolean);
    return (
      <>
        {targets.length === 0
          ? <p className="muted">{tr('common.noData')}</p>
          : (
            <div className="org-chain">
              {targets.map((stepRow, index) => (
                <span key={`${stepRow.userId}-${index}`} className="org-chain-item">
                  {index > 0 && <ArrowRightOutlined aria-hidden className="org-chain-arrow" />}
                  <span className="org-chip" title={stepRow.via ?? ''}>
                    <UserOutlined aria-hidden />
                    <strong>{stepRow.name ?? userLabel(stepRow.userId)}</strong>
                    <span className="muted">
                      {[stepRow.positionName ?? positionName(
                        data.users.find((u) => u.id === stepRow.userId)?.positionCode),
                      stepRow.unitName].filter((part) => part && part !== '—').join(' · ')}
                    </span>
                  </span>
                </span>
              ))}
            </div>
          )}
        {audits.map((audit, index) => (
          <p key={index} className="muted org-audit">{audit}</p>
        ))}
      </>
    );
  };

  const rowActions = (kind: OrgResource, id: string, label: string,
    onEdit: () => void) => !canWrite ? null : (
    <span className="org-row-actions">
      <IconBtn label={tr('common.edit6d35', [label])} onClick={onEdit}><EditOutlined /></IconBtn>
      <IconBtn label={tr('common.delete0514', [label])} danger
        onClick={() => void removeRow(kind, id, label)}><DeleteOutlined /></IconBtn>
    </span>
  );

  const addButton = canWrite && view !== 'resolve' && view !== 'access' && (
    <Btn variant="primary" type="button" className="org-add" onClick={() => {
      if (view === 'units') newUnit(selectedUnitId);
      else if (view === 'positions') openForm('positions', null, {
        code: '', name: '', unitId: selectedUnitId, level: '', authorityLimit: '',
      });
      else if (view === 'users') openForm('users', null, {
        id: '', name: '', email: '', unitId: selectedUnitId,
        positionCode: '', managerUserId: '', employeeId: '',
      });
      else openForm('delegates', null, {
        delegatorUserId: '', delegateUserId: '', scope: 'ALL',
        startsAt: '', endsAt: '', reason: '',
      });
    }}><PlusOutlined aria-hidden /> {tr(view === 'units' ? 'org.unitOne' : view === 'positions' ? 'org.positionOne' : view === 'users' ? 'org.userOne' : 'org.delegateOne')}</Btn>
  );

  return (
    <div data-region="org.panel" className="org-panel">
      <div className="org-toolbar">
        <div className="tabs org-tabs" role="tablist" aria-label={tr('common.organization')}
          style={{
            flexWrap: 'nowrap', overflowX: 'auto', maxWidth: '100%',
            flex: '1 1 auto', minWidth: 0,
            scrollbarWidth: 'thin', paddingBottom: 2,
          }}>
          {VIEW_TABS.map(({ view: tabView, label, icon }) => (
            <Btn variant="ghost" key={tabView} type="button" role="tab"
              aria-selected={view === tabView}
              className={`tab${view === tabView ? ' active' : ''}`}
              style={{ flex: '0 0 auto', whiteSpace: 'nowrap' }}
              onClick={() => { setView(tabView); setOrgPage(0); }}>
              {icon} {label}
              {tabView !== 'resolve' && tabView !== 'access' && (
                <span className="org-count" style={data[tabView].length === 0
                  ? { opacity: 0.55, borderColor: 'transparent' }
                  : undefined}>{data[tabView].length}</span>
              )}
            </Btn>
          ))}
        </div>
        {view !== 'resolve' && view !== 'access' && (
          <span className="org-search" style={{ flex: '1 1 140px', minWidth: 0, marginLeft: 0 }}>
            <SearchOutlined aria-hidden />
            <TextField aria-label={SEARCH_PLACEHOLDER[view] ?? tr('common.search')}
              placeholder={SEARCH_PLACEHOLDER[view] ?? tr('common.search7bed')} value={query}
              style={{ width: '100%', minWidth: 0 }}
              onChange={(e) => { setQuery(e.target.value); setOrgPage(0); }} />
          </span>
        )}
        <span className="org-source"
          title={source === 'api' ? tr('org.sourceLive') : tr('org.sourceSample')}>
          <span aria-hidden className={`status-dot ${source === 'api' ? 'clean' : 'dirty'}`} />
          {source === 'api' ? tr('org.sourceLive') : tr('org.sourceSample')}
        </span>
        <IconBtn label={tr('common.refresh')} disabled={loading} onClick={() => void load()}>
          <ReloadOutlined spin={loading} />
        </IconBtn>
        {addButton}
      </div>

      <div className={`org-layout${form ? ' has-form' : ''}`}>
        <div className="org-main">
          {view === 'access' && (
            <AccessPanel identity={identity} mode="org" readOnly={!canWrite} />
          )}

          {view === 'units' && (
            <div className="org-units">
              <section className="card org-tree-card" aria-label={tr('org.orgUnitTree')}>
                {tree.length === 0
                  ? (
                    <OrgEmpty icon={<ApartmentOutlined aria-hidden />}
                      text={tr('common.noData')} />
                  ) : renderTree(tree, 0)}
              </section>
              <section className="card org-unit-detail">
                {selectedUnit ? (
                  <>
                    <h2 style={{
                      display: 'flex', alignItems: 'center', gap: 6,
                    }}><span style={{ flex: '0 1 auto', minWidth: 0 }}>
                      {selectedUnit.name}</span>
                      {selectedUnit.code && (
                        <code style={{
                          display: 'inline-flex', alignItems: 'center',
                          height: 20, lineHeight: 1, marginLeft: 6,
                          verticalAlign: 'middle', flex: '0 0 auto',
                        }}>{selectedUnit.code}</code>
                      )}
                      {canWrite && (
                      <span style={{ marginLeft: 'auto', flex: '0 0 auto' }}>
                        <IconBtn label={tr('common.edit6d35', [selectedUnit.name])}
                          onClick={() => editUnit(selectedUnit.id)}>
                          <EditOutlined /></IconBtn>
                      </span>)}
                    </h2>
                    <div className="props-grid">
                      <div><label>{tr('org.manager')}</label>
                        <div>{selectedUnit.managerUserId
                          ? userLabel(selectedUnit.managerUserId)
                          : (
                            <span className="muted">
                              {tr('common.noData')}
                            </span>
                          )}</div></div>
                      <div><label>{tr('org.parent')}</label>
                        <div>{selectedUnit.parentId
                          ? unitName(selectedUnit.parentId)
                          : <span className="muted">{tr('common.noData')}</span>}</div></div>
                    </div>
                    {(() => {
                      const childUnits = data.units.filter(
                        (u) => u.parentId === selectedUnit.id);
                      const unitPositions = data.positions.filter(
                        (p) => p.unitId === selectedUnit.id);
                      const unitUsers = data.users.filter(
                        (u) => u.unitId === selectedUnit.id);
                      return (
                        <>
                          <div className="org-detail-stats">
                            <span><strong>{childUnits.length}</strong>{' '}
                              {tr('org.childUnits')}</span>
                            <span><strong>{unitPositions.length}</strong>{' '}
                              {tr('org.positions')}</span>
                            <span><strong>{unitUsers.length}</strong>{' '}
                              {tr('common.users')}</span>
                          </div>
                          {childUnits.length > 0 && (
                            <div className="org-chips org-child-chips">
                              {childUnits.map((child) => (
                                <Btn key={child.id} variant="ghost"
                                  type="button" className="org-chip"
                                  title={child.name}
                                  onClick={() => setSelectedUnitId(child.id)}>
                                  <ApartmentOutlined aria-hidden />
                                  {child.name}
                                  {child.code && (
                                    <code>{child.code}</code>)}
                                </Btn>
                              ))}
                            </div>
                          )}
                        </>
                      );
                    })()}
                    <div style={narrow ? undefined : {
                      display: 'grid', gap: '0 24px', alignItems: 'start',
                      gridTemplateColumns: 'minmax(0,1fr) minmax(0,1.4fr)',
                    }}>
                    <div>
                    <h3 style={{ marginTop: narrow ? undefined : 14 }}>
                      <IdcardOutlined aria-hidden /> {tr('org.positions')}</h3>
                    <div className="org-chips">
                      {data.positions.filter((p) => p.unitId === selectedUnit.id)
                        .map((p) => (
                          <span key={p.id} className="org-chip">{p.name}
                            <span className="muted">L{p.level ?? '—'} · {formatAmount(p.authorityLimit)}</span>
                          </span>
                        ))}
                      {data.positions.every((p) => p.unitId !== selectedUnit.id)
                        && (
                          <OrgEmpty compact icon={<IdcardOutlined aria-hidden />}
                            text={tr('common.noData')}
                            actionLabel={canWrite ? tr('org.positionOne') : undefined}
                            onAction={() => openForm('positions', null, {
                              code: '', name: '', unitId: selectedUnit.id,
                              level: '', authorityLimit: '',
                            })} />
                        )}
                    </div>
                    </div>
                    <div>
                    <h3 style={{ marginTop: narrow ? undefined : 14 }}>
                      <TeamOutlined aria-hidden /> {tr('common.users')}</h3>
                    {data.users.some((u) => u.unitId === selectedUnit.id) && (
                    <table aria-label={tr('org.usersInUnit')}>
                      <tbody>
                        {data.users.filter((u) => u.unitId === selectedUnit.id)
                          .map((u) => (
                            <tr key={u.id}>
                              <td><strong>{u.name}</strong></td>
                              <td>{positionName(u.positionCode)}</td>
                              <td className="muted">{u.managerUserId
                                ? userLabel(u.managerUserId)
                                : tr('common.noData')}</td>
                            </tr>
                          ))}
                      </tbody>
                    </table>
                    )}
                    {data.users.every((u) => u.unitId !== selectedUnit.id)
                      && (
                        <OrgEmpty compact icon={<TeamOutlined aria-hidden />}
                          text={tr('common.noData')}
                          actionLabel={canWrite ? tr('org.userOne') : undefined}
                          onAction={() => openForm('users', null, {
                            id: '', name: '', email: '',
                            unitId: selectedUnit.id, positionCode: '',
                            managerUserId: '', employeeId: '',
                          })} />
                      )}
                    </div>
                    </div>
                  </>
                ) : (
                  <OrgEmpty icon={<ApartmentOutlined aria-hidden />}
                    text={tr('common.noData')} />
                )}
              </section>
            </div>
          )}

          {view === 'positions' && (
            <section className="card org-table-card">
              <table aria-label={tr('org.positions')}>
                <thead><tr>
                  <th>{tr('common.position893e')}</th><th>{tr('common.unit')}</th><th>{tr('common.level')}</th>
                  <th>{tr('org.authorityLimit')}</th><th aria-label={tr('common.actions')} />
                </tr></thead>
                <tbody>
                  {pageSlice(filteredPositions, safeOrgPage, PAGE_SIZE).map((p) => (
                      <tr key={p.id}>
                        <td><strong>{p.name}</strong> <code>{p.code ?? p.id}</code></td>
                        <td>{unitName(p.unitId)}</td>
                        <td>{p.level ?? '—'}</td>
                        <td>{formatAmount(p.authorityLimit)}</td>
                        <td>{rowActions('positions', p.id, p.name, () => openForm(
                          'positions', p.id, {
                            code: p.code ?? '', name: p.name,
                            unitId: p.unitId ?? '',
                            level: p.level == null ? '' : String(p.level),
                            authorityLimit: p.authorityLimit == null
                              ? '' : String(p.authorityLimit),
                          }))}</td>
                      </tr>
                    ))}
                </tbody>
              </table>
              <Pager page={safeOrgPage} perPage={PAGE_SIZE} total={orgTotal} onPage={setOrgPage} />
            </section>
          )}

          {view === 'users' && (
            <section className="card org-table-card">
              <table aria-label={tr('common.users')}>
                <thead><tr>
                  <th>{tr('common.user')}</th><th>{tr('org.employeeId')}</th><th>{tr('common.email')}</th><th>{tr('common.unit')}</th><th>{tr('common.position893e')}</th>
                  <th>{tr('org.manager')}</th><th aria-label={tr('common.actions')} />
                </tr></thead>
                <tbody>
                  {pageSlice(filteredUsers, safeOrgPage, PAGE_SIZE).map((u) => (
                      <tr key={u.id}>
                        <td>
                          <span aria-hidden className={`status-dot ${u.active === false ? 'new' : 'clean'}`} />{' '}
                          <strong>{u.name}</strong> <code>{u.id}</code>
                        </td>
                        <td>{u.employeeId ? <code>{u.employeeId}</code> : <span className="muted">—</span>}</td>
                        <td className="muted">{u.email ?? '—'}</td>
                        <td>{unitName(u.unitId)}</td>
                        <td>{positionName(u.positionCode)}</td>
                        <td>{userLabel(u.managerUserId)}</td>
                        <td>{rowActions('users', u.id, u.name, () => openForm(
                          'users', u.id, {
                            id: u.id, name: u.name, email: u.email ?? '',
                            unitId: u.unitId ?? '', positionCode: u.positionCode ?? '',
                            managerUserId: u.managerUserId ?? '',
                            employeeId: u.employeeId ?? '',
                          }))}</td>
                      </tr>
                    ))}
                </tbody>
              </table>
              <Pager page={safeOrgPage} perPage={PAGE_SIZE} total={orgTotal} onPage={setOrgPage} />
            </section>
          )}

          {view === 'delegates' && (
            <section className="card org-table-card">
              <table aria-label={tr('org.delegates')}>
                <thead><tr>
                  <th>{tr('common.user')}</th><th aria-label={tr('org.delegateTo')} /><th>{tr('common.delegate')}</th>
                  <th>{tr('common.scope')}</th><th>{tr('common.from')}</th><th>{tr('common.to')}</th><th>{tr('common.reason')}</th><th aria-label={tr('common.actions')} />
                </tr></thead>
                <tbody>
                  {pageSlice(filteredDelegates, safeOrgPage, PAGE_SIZE).map((d) => (
                      <tr key={d.id}>
                        <td>{userLabel(d.delegatorUserId)}</td>
                        <td><ArrowRightOutlined aria-hidden className="muted" /></td>
                        <td><strong>{userLabel(d.delegateUserId)}</strong></td>
                        <td className="muted">{d.scope ?? 'ALL'}</td>
                        <td>{d.startsAt?.slice(0, 10) ?? '—'}</td>
                        <td>{d.endsAt?.slice(0, 10) ?? '—'}</td>
                        <td className="muted">{d.reason ?? '—'}</td>
                        <td>{rowActions('delegates', d.id,
                          `${d.delegatorUserId} → ${d.delegateUserId}`, () => openForm(
                            'delegates', d.id, {
                              delegatorUserId: d.delegatorUserId,
                              delegateUserId: d.delegateUserId,
                              scope: d.scope ?? 'ALL',
                              startsAt: d.startsAt?.slice(0, 10) ?? '',
                              endsAt: d.endsAt?.slice(0, 10) ?? '',
                              reason: d.reason ?? '',
                            }))}</td>
                      </tr>
                    ))}
                </tbody>
              </table>
              <Pager page={safeOrgPage} perPage={PAGE_SIZE} total={orgTotal} onPage={setOrgPage} />
            </section>
          )}

          {view === 'resolve' && (
            <div className="grid-2 org-resolve">
              <section className="card">
                <h2><BranchesOutlined aria-hidden /> {tr('common.resolve')}
                  {steps && <span className="org-source">
                    <span aria-hidden className={`status-dot ${stepsSource === 'api' ? 'clean' : 'dirty'}`} />
                    {stepsSource === 'api' ? tr('org.sourceLive') : tr('org.sourceSample')}</span>}
                </h2>
                <div className="field">
                  <label htmlFor="org-rule">{tr('common.rule')}</label>
                  <SelectField id="org-rule" value={rule}
                    onChange={(e) => setRule(e.target.value)}>
                    {RESOLVE_RULES.map((r) => (
                      <option key={r} value={r}>{r}</option>
                    ))}
                  </SelectField>
                </div>
                <div className="field">
                  <label htmlFor="org-resolve-user">{tr('common.user')}</label>
                  <SelectField id="org-resolve-user" value={resolveUserId}
                    onChange={(e) => setResolveUserId(e.target.value)}>
                    {userOptions.map((option) => (
                      <option key={option.value} value={option.value}>
                        {option.label}</option>
                    ))}
                  </SelectField>
                </div>
                {rule === 'position' && (
                  <div className="field">
                    <label htmlFor="org-resolve-position">{tr('common.position893e')}</label>
                    <SelectField id="org-resolve-position" value={resolvePositionCode}
                      onChange={(e) => setResolvePositionCode(e.target.value)}>
                      {positionOptions.map((option) => (
                        <option key={option.value} value={option.value}>
                          {option.label}</option>
                      ))}
                    </SelectField>
                  </div>
                )}
                {rule === 'authority' && (
                  <div className="field">
                    <label htmlFor="org-resolve-amount">{tr('org.amount')}</label>
                    <TextField id="org-resolve-amount" type="number" min="0"
                      value={resolveAmount}
                      onChange={(e) => setResolveAmount(e.target.value)} />
                  </div>
                )}
                <Btn variant="primary" type="button"
                  disabled={busy || !resolveUserId
                    || (rule === 'position' && !resolvePositionCode)
                    || (rule === 'authority' && (resolveAmount.trim() === ''
                      || !Number.isFinite(Number(resolveAmount))))}
                  onClick={() => void runResolve()}>
                  <BranchesOutlined aria-hidden /> {tr('common.resolve')}
                </Btn>
                {steps && <div className="org-result">{chainView(steps)}</div>}
              </section>

              <section className="card">
                <h2><SafetyCertificateOutlined aria-hidden /> {tr('common.approval')}
                  {approval && <span className="org-source">
                    <span aria-hidden className={`status-dot ${approvalSource === 'api' ? 'clean' : 'dirty'}`} />
                    {approvalSource === 'api' ? tr('org.sourceLive') : tr('org.sourceSample')}</span>}
                </h2>
                <div className="field">
                  <label htmlFor="org-approver">{tr('org.approver')}</label>
                  <SelectField id="org-approver" value={approverId}
                    onChange={(e) => setApproverId(e.target.value)}>
                    {userOptions.map((option) => (
                      <option key={option.value} value={option.value}>
                        {option.label}</option>
                    ))}
                  </SelectField>
                </div>
                <div className="field">
                  <label htmlFor="org-initiator">{tr('org.initiator')}</label>
                  <SelectField id="org-initiator" value={initiatorId}
                    onChange={(e) => setInitiatorId(e.target.value)}>
                    {userOptions.map((option) => (
                      <option key={option.value} value={option.value}>
                        {option.label}</option>
                    ))}
                  </SelectField>
                </div>
                <div className="field">
                  <label htmlFor="org-amount">{tr('org.amount')}</label>
                  <TextField id="org-amount" type="number" min="0" value={amount}
                    onChange={(e) => setAmount(e.target.value)} />
                </div>
                <Btn variant="primary" type="button"
                  disabled={busy || !approverId || !initiatorId || amount.trim() === ''}
                  onClick={() => void runApproval()}>
                  <SafetyCertificateOutlined aria-hidden /> {tr('org.check')}
                </Btn>
                {approval && (
                  <div className="org-result">
                    <p className={`org-approval-verdict ${approval.allowed ? 'ok' : 'no'}`}>
                      {approval.allowed
                        ? <CheckCircleOutlined aria-hidden />
                        : <CloseCircleOutlined aria-hidden />}
                      <strong>{formatAmount(Number(amount) || 0)}</strong>
                      {(approval.approverName || approval.approverUserId) && (
                        <span>{approval.approverName
                          ?? userLabel(approval.approverUserId)}</span>
                      )}
                      {approval.requiredLevel != null
                        && <span className="muted">L{approval.requiredLevel}</span>}
                    </p>
                    {approval.limit != null && (
                      <p className="org-kv">
                        <span className="muted">limit</span>
                        <span>{formatAmount(approval.limit)}</span>
                      </p>
                    )}
                    {approval.suggestedApproverId && (
                      <p className="org-kv">
                        <span className="muted">suggested</span>
                        <span>{userLabel(approval.suggestedApproverId)}</span>
                      </p>
                    )}
                    {approval.reasons.map((reason, index) => (
                      <p key={index} className="muted org-audit">{friendlyErrorText(reason)}</p>
                    ))}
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

        {canWrite && form && (
          <section className="card org-form" aria-label={formTitle}>
            <div className="org-form-head">
              <h2>{formTitle}</h2>
              <IconBtn label={tr('common.close')} onClick={() => setForm(null)}>
                <CloseOutlined /></IconBtn>
            </div>
            {fieldsOf(form).map((field) => (
              <div className="field" key={field.name}>
                <label htmlFor={`org-form-${field.name}`}>{field.label}</label>
                {field.type === 'select' ? (
                  <SelectField id={`org-form-${field.name}`}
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
                  </SelectField>
                ) : (
                  <TextField id={`org-form-${field.name}`} type={field.type}
                    value={form.values[field.name] ?? ''}
                    disabled={form.id != null && (
                      (form.kind === 'users' && field.name === 'id')
                      || ((form.kind === 'units' || form.kind === 'positions')
                        && field.name === 'code'))}
                    onChange={(e) => setForm({
                      ...form,
                      values: { ...form.values, [field.name]: e.target.value },
                    })} />
                )}
              </div>
            ))}
            <div className="row">
              <Btn variant="primary" type="button" disabled={busy || !formValid}
                onClick={() => void saveForm()}>{tr('common.save')}</Btn>
              <Btn variant="secondary" type="button"
                onClick={() => setForm(null)}>{tr('common.cancel')}</Btn>
            </div>
          </section>
        )}
      </div>
    </div>
  );
}
