import { formatDateTime, t as tr } from '../i18n';
import { ReactNode, useCallback, useEffect, useRef, useState } from 'react';
import {
  ApartmentOutlined, CalendarOutlined, CheckCircleOutlined,
  ClockCircleOutlined, CloseOutlined, FlagOutlined, PauseCircleOutlined,
  PlayCircleOutlined, PlusOutlined, ProfileOutlined, ReloadOutlined,
  StopOutlined, TagOutlined, ThunderboltOutlined, UserOutlined,
  DeleteOutlined,
} from '@ant-design/icons';
import { Button, Dropdown, Input, Modal, Select, Tabs, Tooltip } from 'antd';
import type { Identity } from '../api/types';
import {
  modelingApi, type CasePlanItemKind, type CaseView,
  type CaseViewPlanItem,
} from '../api/modeling';
import { describeError, workApi } from '../formspike/api';
import { isRecord, type WorkInstance, type WorkTask } from '../formspike/normalize';
import { taskDocumentContentUrl } from '../formspike/constants';
import {
  buildCasePlanTree, canAddDiscretionary, canTriggerUserEvent,
  caseStateLabel, caseStateTone, caseVariableEntries,
  type CasePlanNode, type CaseStateTone,
} from './caseViewLogic';
import { EditorLoading, IconBtn, InlineError, toastApiError, toastError, toastSuccess } from './ui';
import { WorkActions } from './modeltypes/WorkActions';

// Work case view model-driven: stage/task/milestone theo trạng thái,
// quick menu trigger user event + thêm discretionary plan item,
// business status + variables. GET /api/modeling/cases/{id}/view,
// POST .../user-events | .../discretionary {planItemDefinitionId};
// sau action tải lại view và báo Work refresh task/instance.

const TONE_COLORS: Record<CaseStateTone, string> = {
  active: '#0e7490',
  available: '#d48806',
  completed: '#389e0d',
  terminated: '#cf1322',
  waiting: '#8c8c8c',
  unknown: '#8c8c8c',
};

function formatDate(value?: string): string {
  if (!value) return '—';
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value : formatDateTime(date);
}

function kindIcon(kind: CasePlanItemKind) {
  switch (kind) {
    case 'stage': return <ApartmentOutlined aria-hidden />;
    case 'task': return <ProfileOutlined aria-hidden />;
    case 'milestone': return <FlagOutlined aria-hidden />;
    case 'userEvent': return <ThunderboltOutlined aria-hidden />;
    default: return <PlayCircleOutlined aria-hidden />;
  }
}

function stateIcon(state?: string) {
  switch (caseStateTone(state)) {
    case 'active': return <PlayCircleOutlined aria-hidden />;
    case 'available': return <ClockCircleOutlined aria-hidden />;
    case 'completed': return <CheckCircleOutlined aria-hidden />;
    case 'terminated': return <StopOutlined aria-hidden />;
    case 'waiting': return <PauseCircleOutlined aria-hidden />;
    default: return <ClockCircleOutlined aria-hidden />;
  }
}

function StateBadge({ state }: { state?: string }) {
  const color = TONE_COLORS[caseStateTone(state)];
  return (
    <span className="badge" title={state ?? undefined}
      style={{ color, borderColor: color, whiteSpace: 'nowrap' }}>
      {stateIcon(state)} {caseStateLabel(state)}
    </span>
  );
}

type Row = Record<string, unknown>;
const rowsOf = (v: unknown): Row[] => Array.isArray(v) ? v.filter(isRecord) : [];
const textOf = (v: unknown): string => v == null || v === '' ? '—' : String(v);

export function CaseViewPanel({ identity, instance, tasks = [], onOpenTask,
  formContent, onClose, onChanged }: {
  identity: Identity;
  instance: WorkInstance;
  tasks?: WorkTask[];
  onOpenTask?: (task: WorkTask) => void;
  /** Scope form thật của case (WorkPanel render bằng form engine). */
  formContent?: ReactNode;
  onClose: () => void;
  onChanged?: () => void;
}) {
  const [view, setView] = useState<CaseView | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busyKey, setBusyKey] = useState<string | null>(null);
  const [taskDetails, setTaskDetails] = useState<Row[]>([]);
  const [comment, setComment] = useState('');
  const [auditType, setAuditType] = useState<string | undefined>();
  const loadSeq = useRef(0);

  const load = useCallback(async (manual = false) => {
    const seq = ++loadSeq.current;
    setLoading(true);
    try {
      const next = await modelingApi.getCaseView(identity, instance.id);
      if (seq !== loadSeq.current) return;
      setView(next);
      setError(null);
      if (manual) toastSuccess(tr('work.caseView'));
    } catch (loadError) {
      if (seq !== loadSeq.current) return;
      setError(describeError(loadError));
    } finally {
      if (seq === loadSeq.current) setLoading(false);
    }
  }, [identity, instance.id]);

  useEffect(() => {
    setView(null);
    void load();
  }, [load]);

  const taskIdsKey = tasks.map((t) => t.taskId).join(',');
  useEffect(() => {
    let cancelled = false;
    if (!taskIdsKey) { setTaskDetails([]); return undefined; }
    Promise.all(taskIdsKey.split(',').map((taskId) =>
      workApi.taskDetail(identity, taskId).catch(() => null)))
      .then((details) => {
        if (!cancelled) setTaskDetails(details.filter(isRecord));
      });
    return () => { cancelled = true; };
  }, [identity, taskIdsKey]);

  const runAction = async (
    kind: 'userEvent' | 'discretionary', item: CaseViewPlanItem,
  ) => {
    const key = `${kind}:${item.planItemDefinitionId}`;
    setBusyKey(key);
    try {
      if (kind === 'userEvent') {
        await modelingApi.triggerCaseUserEvent(
          identity, instance.id, item.planItemDefinitionId);
      } else {
        await modelingApi.addCaseDiscretionaryPlanItem(
          identity, instance.id, item.planItemDefinitionId);
      }
      toastSuccess(`✓ ${item.name}`);
      await load();
      onChanged?.();
    } catch (actionError) {
      toastError(`${item.name}: ${describeError(actionError)}`);
    } finally {
      setBusyKey(null);
    }
  };

  const userEvents = view?.userEvents ?? [];
  const discretionaryItems = view?.discretionaryItems ?? [];
  const variables = caseVariableEntries(view?.variables ?? {});
  const title = view?.name ?? instance.name;
  const definitionKey = view?.caseDefinitionKey ?? instance.definitionKey;
  const busy = busyKey !== null;

  const comments = taskDetails.flatMap((d) => rowsOf(d.comments));
  const documents = taskDetails.flatMap((d, i) => rowsOf(d.documents)
    .map((doc): Row => ({ ...doc, taskId: tasks[i]?.taskId })));
  const subtasks = taskDetails.flatMap((d) => rowsOf(d.subtasks));
  const history = taskDetails.flatMap((d) => rowsOf(d.history))
    .sort((a, b) => textOf(a.time).localeCompare(textOf(b.time)));
  const assignees = [...new Set(tasks.map((t) => t.assignee).filter(Boolean))];
  const candidates = [...new Set(tasks.flatMap(
    (t) => [...t.candidateUsers, ...t.candidateGroups]))];
  const watchers = [...new Set(taskDetails.flatMap((d) =>
    isRecord(d.people) && Array.isArray(d.people.watchers)
      ? d.people.watchers.map(String) : []))];
  const dueDate = tasks.map((t) => t.dueDate ?? t.sla?.completionDue)
    .filter(Boolean).sort()[0];
  const startedBy = view?.startedBy ?? instance.startedBy;

  // Một hành động hủy duy nhất: Abandon trong More Actions (Cancel
  // Case action seed cùng semantics terminate bị ẩn qua excludeKeys).
  const abandon = () => Modal.confirm({
    title: tr('work.abandonCase'),
    okText: tr('work.abandon'), okButtonProps: { danger: true },
    cancelText: tr('common.cancel'),
    onOk: async () => {
      try {
        await modelingApi.terminateCase(identity, instance.id);
      } catch (e) {
        toastApiError(e);
        throw e;
      }
      toastSuccess(tr('work.abandoned'));
      onChanged?.();
      onClose();
    },
  });

  const addComment = async () => {
    const target = tasks[0];
    if (!target || !comment.trim()) return;
    try {
      await workApi.addTaskComment(identity, target.taskId, comment.trim());
    } catch (e) {
      toastApiError(e);
      return;
    }
    setComment('');
    setTaskDetails(await Promise.all(tasks.map((t) =>
      workApi.taskDetail(identity, t.taskId).catch(() => null)))
      .then((d) => d.filter(isRecord)));
  };

  const uploadDocument = async (file: File) => {
    const target = tasks[0];
    if (!target) return;
    const buf = await file.arrayBuffer();
    let binary = '';
    new Uint8Array(buf).forEach((b) => { binary += String.fromCharCode(b); });
    try {
      await workApi.addTaskDocument(identity, target.taskId, {
        name: file.name, contentType: file.type || 'application/octet-stream',
        contentBase64: btoa(binary),
      });
    } catch (e) {
      toastApiError(e);
      return;
    }
    setTaskDetails(await Promise.all(tasks.map((t) =>
      workApi.taskDetail(identity, t.taskId).catch(() => null)))
      .then((d) => d.filter(isRecord)));
    onChanged?.();
  };

  const stages = view?.planItems.filter((item) => item.kind === 'stage') ?? [];
  const planTasks = view?.planItems.filter((item) => item.kind === 'task') ?? [];
  const variablesTable = variables.length === 0
    ? <p className="muted">{tr('work.noVariablesYet')}</p>
    : (
      <div style={{ overflowX: 'auto' }}>
        <table><tbody>
          {variables.map((entry) => (
            <tr key={entry.name}>
              <td style={{ width: '32%' }}><code>{entry.name}</code></td>
              <td title={entry.display} style={{ wordBreak: 'break-word' }}>{entry.display}</td>
            </tr>
          ))}
        </tbody></table>
      </div>
    );
  const auditTypes = [...new Set(history.map((h) => textOf(h.type)))];
  const historyList = (audit: boolean) => (
    <div>
      {audit && (
        <Select allowClear size="small" value={auditType}
          placeholder={tr('work.allTypes')} aria-label={tr('work.auditType')}
          style={{ minWidth: 220, marginBottom: 8 }}
          options={auditTypes.map((type) => ({ value: type, label: type }))}
          onChange={(value) => setAuditType(value)} />
      )}
      <p><span className="badge">started</span> {title}
        <span className="muted"> {textOf(startedBy)} · {formatDate(view?.startTime ?? instance.startTime ?? undefined)}</span></p>
      {history
        .filter((h) => !audit || !auditType || textOf(h.type) === auditType)
        .map((h, i) => (
        <p key={i}>{audit && <span className="badge">{textOf(h.type)}</span>}{' '}
          {textOf(h.detail)}
          <span className="muted"> {textOf(h.userId)} · {formatDate(textOf(h.time))}</span></p>
      ))}
      {(view?.planItems ?? []).map((item, i) => (
        <p key={`plan-${i}`}><span className="badge">{caseStateLabel(item.state)}</span>{' '}
          {item.name}</p>
      ))}
    </div>
  );

  return (
    <section className="card work-detail-card" style={{ marginBottom: 16 }}
      aria-label={tr('work.caseDetail')}>
      <div className="row" style={{ justifyContent: 'space-between', flexWrap: 'wrap' }}>
        <h2 style={{ margin: 0 }}>{title}</h2>
        <div className="row" style={{ gap: 4 }}>
          <IconBtn label={tr('common.refresh')} disabled={loading || busy}
            onClick={() => void load(true)}>
            <ReloadOutlined spin={loading} />
          </IconBtn>
          <IconBtn label={tr('common.close')} onClick={onClose}><CloseOutlined /></IconBtn>
        </div>
      </div>
      <div className="work-detail-meta">
        <span className="badge"><ApartmentOutlined aria-hidden /> {tr('common.case')}</span>
        <span title={tr('work.startedBy')}>
          <UserOutlined aria-hidden /> {textOf(startedBy)}
        </span>
        {dueDate && (
          <span title={tr('form.due')}>
            <CalendarOutlined aria-hidden /> {formatDate(dueDate)}
          </span>
        )}
        {view?.businessStatus && (
          <span className="badge"><TagOutlined aria-hidden /> {view.businessStatus}</span>
        )}
        {view?.state && <StateBadge state={view.state} />}
      </div>

      {stages.length > 0 && (
        <div className="work-stage-stepper" role="list" aria-label={tr('work.stages')}>
          {stages.map((item, index) => (
            <div key={`${item.planItemDefinitionId}-${index}`} role="listitem"
              className={`work-stage ${caseStateTone(item.state)}`}
              title={`${item.name}: ${caseStateLabel(item.state)}`}>
              <span className="work-stage-num">
                {caseStateTone(item.state) === 'completed'
                  ? <CheckCircleOutlined aria-hidden /> : index + 1}
              </span>
              <span>{item.name}</span>
            </div>
          ))}
        </div>
      )}

      <div className="row" style={{ flexWrap: 'wrap' }}>
        <Dropdown trigger={['click']} placement="bottomLeft" menu={{
          items: [
            ...userEvents.map((item, i) => ({
              key: `event-${i}`, icon: <ThunderboltOutlined aria-hidden />,
              label: item.name, disabled: busy || !canTriggerUserEvent(item),
            })),
            ...discretionaryItems.map((item, i) => ({
              key: `plan-${i}`, icon: <PlusOutlined aria-hidden />,
              label: `Plan: ${item.name}`,
              disabled: busy || !canAddDiscretionary(item),
            })),
            { key: 'refresh', icon: <ReloadOutlined aria-hidden />, label: tr('common.refresh') },
            { type: 'divider' },
            {
              key: 'abandon', icon: <DeleteOutlined aria-hidden />,
              label: tr('work.abandonCase7412'), danger: true, disabled: loading || busy,
            },
          ],
          onClick: ({ key }) => {
            if (key.startsWith('event-')) {
              const item = userEvents[Number(key.split('-').pop())];
              if (item) void runAction('userEvent', item);
            } else if (key.startsWith('plan-')) {
              const item = discretionaryItems[Number(key.split('-').pop())];
              if (item) void runAction('discretionary', item);
            } else if (key === 'refresh') void load(true);
            else if (key === 'abandon') abandon();
          },
        }}>
          <Button>{tr('work.moreActions')}</Button>
        </Dropdown>
        <WorkActions identity={identity} locale="vi" scopeType="cmmn"
          scopeId={instance.id} definitionKey={definitionKey}
          excludeKeys={['cancelCaseAction']}
          onExecuted={() => { void load(); onChanged?.(); }} />
      </div>

      {error && (
        <InlineError error={error} onRetry={() => void load(true)}
          onDismiss={() => setError(null)} />
      )}
      {loading && !view && <EditorLoading />}

      {view && (
        <Tabs className="work-detail-tabs" items={[
          { key: 'open-tasks', label: `Open tasks (${tasks.length})`, children: (
            <div>
              {tasks.map((task) => (
                <button key={task.taskId} type="button" className="work-listcard"
                  style={{ width: '100%', marginBottom: 8 }}
                  onClick={() => onOpenTask?.(task)}>
                  <strong>{task.name}</strong>
                  <span>{task.assignee ?? 'Unassigned'}{task.dueDate ? ` · ${formatDate(task.dueDate)}` : ''}</span>
                </button>
              ))}
              {tasks.length === 0 && planTasks.map((item, i) => (
                <p key={i}><ProfileOutlined aria-hidden /> {item.name}{' '}
                  <StateBadge state={item.state} /></p>
              ))}
              {tasks.length === 0 && planTasks.length === 0
                && <p className="muted">{tr('work.noOpenTasks')}</p>}
            </div>) },
          { key: 'form', label: tr('common.form'), children: (
            <div>
              {formContent}
              <details className="work-variables">
                <summary>{tr('common.variables')}</summary>
                {variablesTable}
              </details>
            </div>) },
          { key: 'comments', label: `Comments (${comments.length})`, children: (
            <div>
              {comments.map((c, i) => (
                <p key={i}><b>{textOf(c.userId)}</b> · {textOf(c.message)}
                  <span className="muted"> {formatDate(textOf(c.time))}</span></p>
              ))}
              {comments.length === 0 && <p className="muted">{tr('work.noCommentsYet')}</p>}
              {tasks.length > 0 && (
                <div className="row">
                  <Input value={comment} onChange={(e) => setComment(e.target.value)}
                    placeholder={tr('work.user')} aria-label={tr('work.comment')} />
                  <Button icon={<PlusOutlined />} disabled={!comment.trim()}
                    onClick={() => void addComment()}>{tr('common.add9b1c')}</Button>
                </div>
              )}
            </div>) },
          { key: 'people', label: tr('work.people'), children: (
            <div className="work-people-grid">
              <p><b>{tr('work.startedByc5a7')}</b><br />{textOf(startedBy)}</p>
              <p><b>{tr('common.assignee')}</b><br />{assignees.join(', ') || '—'}</p>
              <p><b>{tr('work.candidate')}</b><br />{candidates.join(', ') || '—'}</p>
              <p><b>{tr('work.watchers')}</b><br />{watchers.join(', ') || '—'}</p>
            </div>) },
          { key: 'sub-items', label: tr('work.subItems'), children: (
            <div>
              {buildCasePlanTree(view.planItems).map((node, index) => (
                <PlanNode key={`${node.item.id ?? node.item.planItemDefinitionId}-${index}`}
                  node={node} depth={0} busy={busy}
                  triggerable={userEvents}
                  onTrigger={(item) => void runAction('userEvent', item)} />
              ))}
              {subtasks.map((task, i) => (
                <p key={`sub-${i}`}><ProfileOutlined aria-hidden /> {textOf(task.name)}
                  <span className="muted"> {textOf(task.assignee)}</span></p>
              ))}
              {view.planItems.length === 0 && subtasks.length === 0
                && <p className="muted">{tr('work.noSubItemsYet')}</p>}
            </div>) },
          { key: 'documents', label: `Documents (${documents.length})`, children: (
            <div>
              {documents.map((doc, i) => (
                <p key={i}>
                  <a href={taskDocumentContentUrl(textOf(doc.taskId), textOf(doc.id))}
                    target="_blank" rel="noreferrer">{textOf(doc.name)}</a>
                  <span className="muted"> {textOf(doc.type)} · {textOf(doc.userId)}</span>
                </p>
              ))}
              {documents.length === 0 && <p className="muted">{tr('work.noDocumentsYet')}</p>}
              {tasks.length > 0 && (
                <label className="btn">
                  <PlusOutlined /> {tr('form.upload')}
                  <input type="file" hidden aria-label={tr('work.uploadDocument')}
                    onChange={(e) => {
                      const file = e.target.files?.[0];
                      if (file) void uploadDocument(file);
                    }} />
                </label>
              )}
            </div>) },
          { key: 'audit', label: tr('work.auditTrail'), children: historyList(true) },
          { key: 'history', label: tr('common.history'), children: historyList(false) },
        ]} />
      )}
    </section>
  );
}

function PlanNode({ node, depth, busy, triggerable, onTrigger }: {
  node: CasePlanNode;
  depth: number;
  busy: boolean;
  triggerable: CaseViewPlanItem[];
  onTrigger: (item: CaseViewPlanItem) => void;
}) {
  const { item } = node;
  const color = TONE_COLORS[caseStateTone(item.state)];
  const action = item.kind === 'userEvent'
    ? triggerable.find((candidate) =>
      candidate.planItemDefinitionId === item.planItemDefinitionId
      && canTriggerUserEvent(candidate))
    : undefined;
  return (
    <div>
      <div className="row" style={{
        gap: 8,
        padding: '7px 10px',
        marginLeft: depth * 20,
        marginBottom: 6,
        border: '1px solid var(--border)',
        borderLeft: `3px solid ${color}`,
        borderRadius: 6,
        background: item.kind === 'stage' ? 'var(--surface-2)' : undefined,
        opacity: caseStateTone(item.state) === 'completed' ? 0.75 : 1,
      }}>
        <Tooltip title={item.rawType ?? item.kind}>
          <span aria-hidden style={{ color }}>{kindIcon(item.kind)}</span>
        </Tooltip>
        <span style={{ fontWeight: item.kind === 'stage' ? 700 : 500 }}>
          {item.name}
        </span>
        {item.lifecyclePreset === 'email' && (
          <span className="badge">{tr('common.email')}</span>
        )}
        {item.lifecyclePreset === 'approval' && (
          <span className="badge">{tr('common.approval')}</span>
        )}
        {item.discretionary && (
          <span className="badge" title={tr('common.discretionary')}>
            <PlusOutlined aria-hidden />
          </span>
        )}
        <span style={{ marginLeft: 'auto' }} className="row">
          {item.assignee && (
            <span className="muted" title={tr('common.assignee')}>
              <UserOutlined aria-hidden /> {item.assignee}
            </span>
          )}
          {item.dueDate && (
            <span className="muted" title={tr('form.due')}>
              <CalendarOutlined aria-hidden /> {formatDate(item.dueDate)}
            </span>
          )}
          <StateBadge state={item.state} />
          {action && (
            <IconBtn label={`Trigger ${item.name}`} disabled={busy}
              onClick={() => onTrigger(action)}>
              <ThunderboltOutlined />
            </IconBtn>
          )}
        </span>
      </div>
      {node.children.map((child, index) => (
        <PlanNode key={`${child.item.id ?? child.item.planItemDefinitionId}-${index}`}
          node={child} depth={depth + 1} busy={busy}
          triggerable={triggerable} onTrigger={onTrigger} />
      ))}
    </div>
  );
}
