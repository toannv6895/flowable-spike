import { t as tr } from '../../i18n';
import { DS_TOKENS } from '../../designSystem';
import { useCallback, useEffect, useRef, useState } from 'react';
import {
  Button, Checkbox, DatePicker, Input, Modal, Popconfirm, Segmented,
  Select, Skeleton, Tag,
} from 'antd';
import dayjs from 'dayjs';
import {
  DeleteOutlined, EditOutlined, PlusOutlined,
  SearchOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { can, usePermissions } from '../../api/rbacPermissions';
import { CommentsPanel } from '../comments/CommentsPanel';
import { describeError } from '../../formspike/api';
import { IconBtn, toastError, toastSuccess, toastWarning, RefreshBtn } from '../ui';
import {
  HubInstance, HubInstanceDetail, hubApi,
} from './api';
import {
  INSTANCE_STATUS_OPTIONS, INSTANCE_TYPE_FILTERS, VariableType,
  activityLabel, bulkToastKind, formatBytes, formatDateTime,
  instanceActions,
  instanceSubtitle, instanceTitle, isHubReadOnly, shortTechId,
  isSecretVariableName, parseVariableInput, statusLabel, typeLabel,
  variableText, variableTypeOf,
} from './logic';
import {
  ACTION_ICONS, ACTION_LABELS, HubEmpty, HubError, HubPager, MetaRow,
  StatusTag, confirmWithReason,
} from './shared';
import { Btn } from '../../ui';
import { MigrationPanel } from './MigrationPanel';
const PER_PAGE = 20;

export function InstancesPanel({ identity }: { identity: Identity }) {
  const { permissions } = usePermissions(identity);
  const canMigrate = can(permissions, 'hubInstanceMigrate');
  // Tất cả mặc định (ui-9): process không bị giấu sau tab Case.
  const [type, setType] = useState('all');
  const [status, setStatus] = useState('');
  const [definitionKey, setDefinitionKey] = useState('');
  const [query, setQuery] = useState('');
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [page, setPage] = useState(0);
  const [items, setItems] = useState<HubInstance[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [detail, setDetail] = useState<HubInstanceDetail | null>(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const detailSeq = useRef(0);
  const [selectedKey, setSelectedKey] = useState<string | null>(null);
  const selectedKeyRef = useRef<string | null>(null);
  const [varName, setVarName] = useState('');
  const [varValue, setVarValue] = useState('');
  const [varType, setVarType] = useState<VariableType>('text');
  const readOnly = isHubReadOnly(identity.groups);
  const [nonce, setNonce] = useState(0);
  const [narrow, setNarrow] = useState(
    () => window.matchMedia('(max-width: 640px)').matches);
  useEffect(() => {
    const mq = window.matchMedia('(max-width: 640px)');
    const onChange = () => setNarrow(mq.matches);
    mq.addEventListener('change', onChange);
    return () => mq.removeEventListener('change', onChange);
  }, []);
  const [checked, setChecked] = useState<Set<string>>(new Set());
  // Busy guard (ui-5, §7.2): one submit = one effect + one
  // audit row; a second click while sending is ignored and the
  // button is disabled, so no contradictory toasts.
  const [busy, setBusy] = useState(false);
  const busyRef = useRef(false);
  const beginBusy = () => {
    if (busyRef.current) return false;
    busyRef.current = true;
    setBusy(true);
    return true;
  };
  const endBusy = () => {
    busyRef.current = false;
    setBusy(false);
  };
  const [fullVar, setFullVar] = useState<
    { name: string; value: string } | null>(null);
  const rowKey = (item: HubInstance) => `${item.type}-${item.id}`;

  const openDetail = useCallback(async (item: HubInstance) => {
    const key = `${item.type}-${item.id}`;
    setSelectedKey(key);
    selectedKeyRef.current = key;
    const seq = ++detailSeq.current;
    setDetailLoading(true);
    try {
      const loaded = await hubApi.instanceDetail(
        identity, item.type, item.id);
      if (seq === detailSeq.current) setDetail(loaded);
    } catch (detailError) {
      if (seq === detailSeq.current) {
        setDetail(null);
        toastError(describeError(detailError));
      }
    } finally {
      if (seq === detailSeq.current) setDetailLoading(false);
    }
  }, [identity]);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const result = await hubApi.listInstances(identity, {
        type: type === 'all' ? undefined : type,
        status: status || undefined,
        definitionKey: definitionKey.trim() || undefined,
        q: query.trim() || undefined,
        from: from || undefined, to: to || undefined,
        page, perPage: PER_PAGE,
      });
      setItems(result.items);
      setChecked(new Set());
      setTotal(result.total);
      setError(null);
      // Auto-select mục đầu: panel chi tiết không ngồi trống.
      // Nạp chi tiết ngay trong load (không chờ effect phụ thuộc
      // selectedKey/items — effect đó từng để panel trống khi
      // danh sách đổi mà key giữ nguyên).
      const keep = result.items.find(
        (item) => `${item.type}-${item.id}` === selectedKeyRef.current);
      const target = keep ?? result.items[0];
      if (target) {
        setSelectedKey(`${target.type}-${target.id}`);
        selectedKeyRef.current = `${target.type}-${target.id}`;
        void openDetail(target);
      } else {
        setSelectedKey(null);
        selectedKeyRef.current = null;
        setDetail(null);
      }
    } catch (loadError) {
      setError(describeError(loadError));
    } finally {
      setLoading(false);
    }
  }, [identity, type, status, definitionKey, query, from, to, page,
    openDetail]);

  useEffect(() => {
    const timer = setTimeout(() => { void load(); }, 250);
    return () => clearTimeout(timer);
  }, [load, nonce]);


  const expectedVersionOf = (name: string) =>
    detail?.variableVersions?.[name] ?? 'absent';

  const saveVariable = async (name: string, value: string) => {
    if (!detail || !name.trim() || !beginBusy()) return;
    try {
      if ((detail.truncatedVariables ?? []).includes(name.trim())) {
        toastError(tr('hub.variableTruncated'));
        return;
      }
      const parsed = parseVariableInput(value, varType);
      if (!parsed.ok) { toastError(parsed.error); return; }
      setDetail(await hubApi.instanceVariable(
        identity, detail.type, detail.id,
        { action: 'set', name: name.trim(), value: parsed.value,
          expectedVersion: expectedVersionOf(name.trim()) }));
      setVarName('');
      setVarValue('');
      setVarType('text');
      toastSuccess(tr('hub.variableSaved'));
    } catch (saveError) {
      toastError(describeError(saveError));
      if ((saveError as { errorCode?: string })?.errorCode
        === 'HUB_VARIABLE_CONFLICT') {
        void openDetail(detail);
      }
    } finally {
      endBusy();
    }
  };

  const removeVariable = async (name: string) => {
    if (!detail || !beginBusy()) return;
    try {
      setDetail(await hubApi.instanceVariable(
        identity, detail.type, detail.id,
        { action: 'delete', name,
          expectedVersion: expectedVersionOf(name) }));
      toastSuccess(`${tr('hub.variableDelete')}`);
    } catch (removeError) {
      toastError(describeError(removeError));
      if ((removeError as { errorCode?: string })?.errorCode
        === 'HUB_VARIABLE_CONFLICT') {
        void openDetail(detail);
      }
    } finally {
      endBusy();
    }
  };

  const editVariable = (name: string, value: unknown) => {
    setVarName(name);
    setVarType(variableTypeOf(value));
    setVarValue(value == null ? '' : String(value));
  };
  const detailReadOnly = readOnly || detail?.status === 'completed'
    || detail?.status === 'terminated' || detail?.status === 'deleted';

  const runBulk = (action: 'terminate' | 'delete') => {
    const selected = items.filter((item) => checked.has(rowKey(item)));
    if (selected.length === 0) return;
    confirmWithReason({
      title: `${action === 'terminate'
        ? tr('hub.bulkTerminate') : tr('hub.bulkDelete')}`
        + ` (${selected.length})?`,
      danger: true,
      okText: ACTION_LABELS[action],
      onOk: async (reason) => {
        if (!beginBusy()) return;
        try {
          const result = await hubApi.instancesBulk(identity, action,
            selected.map((item) => ({ type: item.type, id: item.id })),
            reason || undefined);
          const bulkText = result.succeeded === 0
            ? tr('hub.bulkAllFailed')
            : `${tr('hub.bulkDone')} ${result.succeeded}`
              + (result.failed > 0
                ? ` · ${result.failed} ${tr('hub.bulkFailed')}` : '');
          const kind = bulkToastKind(result.succeeded, result.failed);
          if (kind === 'error') toastError(bulkText);
          else if (kind === 'warning') toastWarning(bulkText);
          else toastSuccess(bulkText);
          setChecked(new Set());
          setNonce((n) => n + 1);
        } catch (bulkError) {
          toastError(describeError(bulkError));
          throw bulkError;
        } finally {
          endBusy();
        }
      },
    });
  };

  const viewFullVariable = async (name: string) => {
    if (!detail) return;
    try {
      const loaded = await hubApi.instanceVariableFull(
        identity, detail.type, detail.id, name);
      setFullVar({ name, value: variableText(loaded.value) });
    } catch (loadError) {
      toastError(describeError(loadError));
    }
  };

  const runAction = (item: HubInstance, action: string) => {
    const dangerous = action === 'terminate' || action === 'delete';
    confirmWithReason({
      title: `${ACTION_LABELS[action]} ${instanceTitle(item)}?`,
      danger: dangerous,
      okText: ACTION_LABELS[action],
      onOk: async (reason) => {
        if (!beginBusy()) return;
        try {
          await hubApi.instanceAction(identity, item.type, item.id, action,
            reason || undefined);
          toastSuccess(`${ACTION_LABELS[action]}`);
          setNonce((n) => n + 1);
        } catch (actionError) {
          toastError(describeError(actionError));
          throw actionError;
        } finally {
          endBusy();
        }
      },
    });
  };

  return (
    <section data-region="hub.instances" className="hub-panel" aria-label={tr('common.instances')}>
      <div className="hub-filters">
        <Segmented value={type}
          options={INSTANCE_TYPE_FILTERS.map((o) => ({ ...o }))}
          onChange={(value) => { setType(String(value)); setPage(0); }} />
        <Select className="hub-filter" value={status}
          options={INSTANCE_STATUS_OPTIONS.map((o) => ({ ...o }))} aria-label={tr('common.status')}
          onChange={(value) => { setStatus(value); setPage(0); }} />
        <Input className="hub-filter" placeholder={tr('common.definition')}
          aria-label={tr('common.definition')} value={definitionKey}
          onChange={(event) => { setDefinitionKey(event.target.value); setPage(0); }} />
        <Input className="hub-search" placeholder={tr('hub.searchInstances')} aria-label={tr('hub.searchInstances')}
          style={{ flex: '2 1 220px', maxWidth: 420 }}
          prefix={<SearchOutlined aria-hidden />} value={query}
          onChange={(event) => { setQuery(event.target.value); setPage(0); }} />
        <span style={{ display: 'inline-flex', gap: 8, alignItems: 'center', flex: '1 1 240px', minWidth: 0 }}>
        <DatePicker className="hub-date" format="DD/MM/YYYY" style={{ flex: '1 1 0', minWidth: 0 }}
          placeholder={tr('common.from')} aria-label={tr('common.from')}
          value={from ? dayjs(from) : null}
          onChange={(date) => {
            setFrom(date ? date.format('YYYY-MM-DD') : ''); setPage(0);
          }} />
        <DatePicker className="hub-date" format="DD/MM/YYYY" style={{ flex: '1 1 0', minWidth: 0 }}
          placeholder={tr('common.to')} aria-label={tr('common.to')}
          value={to ? dayjs(to) : null}
          onChange={(date) => {
            setTo(date ? date.format('YYYY-MM-DD') : ''); setPage(0);
          }} />
        <RefreshBtn label={tr('hub.reload')} onClick={() => setNonce((n) => n + 1)} />
        </span>
      </div>
      <HubError error={error} />
      {!readOnly && items.length > 0 && (
        <div className="hub-bulk-bar">
          <Checkbox aria-label={tr('hub.selectAll')}
            checked={checked.size === items.length}
            indeterminate={checked.size > 0
              && checked.size < items.length}
            onChange={(event) => setChecked(event.target.checked
              ? new Set(items.map(rowKey)) : new Set())}>
            {tr('hub.selectAll')}
          </Checkbox>
          <span className="muted hub-count-note">
            {tr('hub.instanceTotal', [total])}
          </span>
          {checked.size > 0 && (
            <>
              <span className="muted">
                {tr('hub.selectedCount')} {checked.size}
              </span>
              <Button size="small" disabled={busy}
                onClick={() => runBulk('terminate')}>
                {ACTION_LABELS.terminate}
              </Button>
              <Button size="small" danger disabled={busy}
                onClick={() => runBulk('delete')}>
                {ACTION_LABELS.delete}
              </Button>
            </>
          )}
        </div>
      )}
      <div className="hub-split">
      <div>
      <div className="hub-list" aria-busy={loading}>
        {loading && items.length === 0 && (
          <div className="hub-loading" aria-busy="true">
            <Skeleton active paragraph={{ rows: 4 }} />
          </div>
        )}
        {items.map((item) => (
          <div key={`${item.type}-${item.id}`} data-row="true"
            className={`hub-row${selectedKey === `${item.type}-${item.id}`
              ? ' selected' : ''}`}
            style={narrow
              ? { flexWrap: 'nowrap', gap: 8, padding: '7px 6px' }
              : { flexWrap: 'wrap', rowGap: 2 }}>
            {!readOnly && (
              <Checkbox
                aria-label={`${tr('hub.selectAll')} ${instanceTitle(item)}`}
                checked={checked.has(rowKey(item))}
                onChange={(event) => setChecked((prev) => {
                  const next = new Set(prev);
                  if (event.target.checked) next.add(rowKey(item));
                  else next.delete(rowKey(item));
                  return next;
                })} />
            )}
            <Btn variant="ghost" type="button" className="hub-row-main"
              style={{ flex: narrow ? '1 1 auto' : '1 1 170px', minWidth: 0 }}
              onClick={() => { void openDetail(item); }}>
              <strong title={instanceTitle(item)}>{instanceTitle(item)}</strong>
              <span className="muted" title={instanceSubtitle(item)}>{narrow
                ? `${formatDateTime(item.startTime).slice(0, 11)} · ${instanceSubtitle(item)}`
                : instanceSubtitle(item)}</span>
            </Btn>
            <span className="hub-row-meta muted" aria-hidden={narrow} style={{
              flex: '0 0 auto', marginLeft: 'auto', whiteSpace: 'nowrap',
              display: narrow ? 'none' : undefined,
            }}>
              {formatDateTime(item.startTime)}
            </span>
            <StatusTag status={item.status} />
            <span className="hub-row-actions">
              {(readOnly || narrow ? [] : instanceActions(item.type, item.status)
                .filter((action) => action !== 'terminate'
                  && action !== 'delete')).map((action) => (
                <IconBtn key={action} label={ACTION_LABELS[action]}
                  onClick={() => runAction(item, action)}>
                  {ACTION_ICONS[action]}
                </IconBtn>
              ))}
            </span>
          </div>
        ))}
        {!loading && items.length === 0 && (() => {
          const filtered = Boolean(status || definitionKey.trim()
            || query.trim() || from || to);
          return (
            <HubEmpty
              text={tr(filtered
                ? 'hub.emptyInstances' : 'hub.emptyInstancesFirst')}
              actionLabel={filtered
                ? tr('hub.clearFilters') : undefined}
              onAction={filtered ? () => {
                setStatus(''); setDefinitionKey(''); setQuery('');
                setFrom(''); setTo(''); setPage(0);
              } : undefined} />
          );
        })()}
      </div>
      <HubPager page={page} perPage={PER_PAGE} total={total}
        onPage={setPage} />
      </div>
      <aside className="hub-detail-panel"
        aria-label={detail ? instanceTitle(detail) : tr('hub.detailPick')}>
        {!detail && (detailLoading || loading || items.length > 0
          ? (
            <div className="hub-loading" aria-busy="true">
              <Skeleton active paragraph={{ rows: 5 }} />
            </div>
          )
          : <HubEmpty text={tr('hub.detailPick')} />)}
        {detail && (
          <div className="hub-detail">
            <div className="hub-detail-head">
              <strong>{instanceTitle(detail)}</strong>
              <StatusTag status={detail.status} />
              <span className="muted">{instanceSubtitle(detail)}</span>
              <span className="hub-row-actions">
                {(readOnly ? [] : instanceActions(detail.type, detail.status)).map((action) => (
                  <Button key={action} size="small"
                    danger={action === 'delete'}
                    icon={ACTION_ICONS[action]}
                    onClick={() => runAction(detail, action)}>
                    {ACTION_LABELS[action]}
                  </Button>
                ))}
              </span>
            </div>
            <MetaRow label={tr('common.type')}>
              {typeLabel(detail.type)}
              {detail.definitionName
                && detail.definitionName !== detail.name
                ? ` · ${detail.definitionName}` : ''}
              {detail.definitionVersion != null
                ? ` v${detail.definitionVersion}` : ''}
            </MetaRow>
            <MetaRow label={tr('common.started')}>
              {formatDateTime(detail.startTime)}
              {detail.startedBy ? ` · ${detail.startedBy}` : ''}
            </MetaRow>
            {detail.assignee && (
              <MetaRow label={tr('common.assignee')}>
                {detail.assignee}
              </MetaRow>
            )}
            {detail.dueDate && (
              <MetaRow label={tr('hub.dueAt')}>
                {formatDateTime(detail.dueDate)}
              </MetaRow>
            )}
            {detail.endTime && (
              <MetaRow label={tr('hub.ended')}>{formatDateTime(detail.endTime)}</MetaRow>
            )}
            {detail.businessStatus && (
              <MetaRow label={tr('hub.businessStatus')}>{detail.businessStatus}</MetaRow>
            )}
            {(detail.currentActivities?.length ?? 0) > 0 && (
              <MetaRow label={tr('common.current')}>
                {detail.currentActivities!.map((name) => (
                  <Tag key={name} color={DS_TOKENS.color.primary}>{activityLabel(name)}</Tag>
                ))}
              </MetaRow>
            )}
            <h4>{tr('common.variables')}</h4>
            {Object.keys(detail.variables ?? {}).length === 0
              ? <p className="muted">{tr('hub.noVariables')}</p>
              : Object.entries(detail.variables ?? {}).map(([key, value]) => (
                <div key={key} className="hub-var-row" style={narrow ? {
                  gridTemplateColumns: 'minmax(0,96px) minmax(0,1fr) auto auto',
                } : undefined}>
                  <span className="muted hub-var-name" title={key}>{key}</span>
                  <span className="hub-meta-value" title={variableText(value)}>
                    {variableText(value)}
                  </span>
                  {(detail.truncatedVariables ?? []).includes(key) && (
                    <>
                      <span className="hub-var-long-note">
                        {tr('hub.variableLongNoEdit')}
                      </span>
                      <Button size="small" type="link"
                        onClick={() => { void viewFullVariable(key); }}>
                        {tr('hub.variableViewFull')}
                      </Button>
                    </>
                  )}
                  {!detailReadOnly && !isSecretVariableName(key)
                    && !(detail.truncatedVariables ?? [])
                      .includes(key) && (
                    <IconBtn label={tr('common.edit')}
                      onClick={() => editVariable(key, value)}>
                      <EditOutlined aria-hidden />
                    </IconBtn>
                  )}
                  {!detailReadOnly && (
                    <Popconfirm
                      title={tr('hub.variableDeleteConfirm', [key])}
                      okText={tr('hub.variableDelete')}
                      cancelText={tr('common.cancel')}
                      okButtonProps={{ danger: true }}
                      onConfirm={() => { void removeVariable(key); }}>
                      <span>
                        <IconBtn label={tr('hub.variableDelete')} danger>
                          <DeleteOutlined aria-hidden />
                        </IconBtn>
                      </span>
                    </Popconfirm>
                  )}
                </div>
              ))}
            {!detailReadOnly && (
            <div className="hub-var-form">
              <Input placeholder={tr('hub.variableName')}
                aria-label={tr('hub.variableName')} value={varName}
                onChange={(event) => setVarName(event.target.value)} />
              <Input placeholder={tr('hub.variableValue')}
                aria-label={tr('hub.variableValue')} value={varValue}
                onChange={(event) => setVarValue(event.target.value)} />
              <Select value={varType} aria-label={tr('common.type')}
                style={{ width: 110 }}
                options={[
                  { value: 'text', label: tr('hub.variableTypeText') },
                  { value: 'number', label: tr('hub.variableTypeNumber') },
                  { value: 'boolean',
                    label: tr('hub.variableTypeBoolean') },
                ]}
                onChange={(value) => setVarType(value as VariableType)} />
              <Button icon={<PlusOutlined aria-hidden />}
                loading={busy}
                disabled={!varName.trim() || busy}
                title={!varName.trim() ? tr('hub.variableName') : undefined}
                onClick={() => { void saveVariable(varName, varValue); }}>
                {tr('hub.variableAdd')}
              </Button>
            </div>
            )}
            {canMigrate && detail.type !== 'task'
              && !['completed', 'terminated', 'deleted']
                .includes(detail.status ?? '') && (
              <MigrationPanel identity={identity} detail={detail}
                onMigrated={() => { void load(); }} />
            )}
            {(detail.tasks?.length ?? 0) > 0 && (
              <>
                <h4>{tr('common.tasks')}</h4>
                {detail.tasks!.map((task) => (
                  <div key={task.id} className="hub-mini-row">
                    <span>{instanceTitle(task)}</span>
                    <span className="muted">{task.assignee ?? '—'}</span>
                    <StatusTag status={task.status} />
                  </div>
                ))}
              </>
            )}
            {(detail.documents?.length ?? 0) > 0 && (
              <>
                <h4>{tr('common.documents')}</h4>
                {detail.documents!.map((doc) => (
                  <div key={doc.id} className="hub-mini-row">
                    <span>{doc.name}</span>
                    <span className="muted">
                      v{doc.version ?? 1} · {formatBytes(doc.size)}
                    </span>
                  </div>
                ))}
              </>
            )}
            {(detail.history?.length ?? 0) > 0 && (
              <>
                <h4>{tr('common.history')}</h4>
                {detail.history!.map((activity) => (
                  <div key={activity.id} className="hub-mini-row">
                    <span>{activityLabel(activity.name)}</span>
                    <span className="muted">
                      {activity.state ? statusLabel(activity.state) : ''}
                      {' · '}{formatDateTime(activity.startTime)}
                    </span>
                  </div>
                ))}
              </>
            )}
            {detail.type === 'process' && (
              <>
                <CommentsPanel key={detail.id} identity={identity}
                  scopeType="PROCESS" scopeId={detail.id}
                  readOnly={readOnly} />
              </>
            )}
            <details className="hub-tech">
              <summary>{typeLabel(detail.type)} ID</summary>
              <span className="hub-tech-row">
                <code>{shortTechId(detail.id)}</code>
                <Button size="small" type="link"
                  aria-label={`${tr('documents.copy')} ${typeLabel(detail.type)} ID`}
                  onClick={() => {
                    void navigator.clipboard?.writeText(detail.id);
                  }}>{tr('documents.copy')}</Button>
              </span>
              {detail.definitionId && (
                <span className="hub-tech-row">
                  <code>{shortTechId(detail.definitionId)}</code>
                  <Button size="small" type="link"
                    aria-label={`${tr('documents.copy')} ${tr('common.definition')} ID`}
                    onClick={() => {
                      void navigator.clipboard?.writeText(
                        detail.definitionId ?? '');
                    }}>{tr('documents.copy')}</Button>
                </span>
              )}
            </details>
          </div>
        )}
      </aside>
      </div>
      <Modal open={fullVar != null} footer={null}
        title={fullVar?.name}
        onCancel={() => setFullVar(null)}>
        <pre className="hub-code">{fullVar?.value}</pre>
      </Modal>
    </section>
  );
}
