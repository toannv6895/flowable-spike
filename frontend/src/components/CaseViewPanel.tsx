import { formatDateTime, t as tr } from '../i18n';
import { ReactNode, useCallback, useEffect, useRef, useState } from 'react';
import {
  ApartmentOutlined, CalendarOutlined, CheckCircleOutlined,
  ClockCircleOutlined, CloseOutlined, FlagOutlined, PauseCircleOutlined,
  PlayCircleOutlined, PlusOutlined, ProfileOutlined, ReloadOutlined,
  MoreOutlined, StopOutlined, TagOutlined, ThunderboltOutlined,
  UserOutlined,
  DeleteOutlined,
} from '@ant-design/icons';
import { Button, Dropdown, Input, Modal, Tabs, Tooltip } from 'antd';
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
  displayPersonName, sortCaseStages, stageDisplayLabel, stageDisplayTone,
  openCasePlanTasks, openCaseTaskCount,
  type CasePlanNode, type CaseStateTone,
} from './caseViewLogic';
import { EditorLoading, IconBtn, InlineError, tabsMoreProps, toastApiError, toastError, toastSuccess } from './ui';
import { WorkActions } from './modeltypes/WorkActions';
import { AuditTrailPanel } from './audittrail/AuditTrailPanel';
import { HistoryPanel } from './audittrail/HistoryPanel';
import type { AuditTarget } from './audittrail/logic';
import { SlaChip } from './sla/SlaIndicator';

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
  return Number.isNaN(Date.parse(value)) ? value : formatDateTime(value);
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

function StateBadge({ state, item }: {
  state?: string; item?: CaseViewPlanItem;
}) {
  const waitingEntry = item && item.kind === 'task'
    && (item.state ?? '').toLowerCase() === 'available'
    && item.discretionary !== true;
  const tone = item?.kind === 'stage'
    ? stageDisplayTone(item) : caseStateTone(state);
  const color = TONE_COLORS[tone];
  const label = waitingEntry ? tr('work.waitingEntry')
    : item?.kind === 'stage' ? stageDisplayLabel(item)
      : caseStateLabel(state);
  return (
    <span className="badge" title={label}
      style={{ color, borderColor: color, whiteSpace: 'nowrap' }}>
      {stateIcon(state)} {label}
    </span>
  );
}

type Row = Record<string, unknown>;
const rowsOf = (v: unknown): Row[] => Array.isArray(v) ? v.filter(isRecord) : [];
const textOf = (v: unknown): string => v == null || v === '' ? '—' : String(v);

export function CaseViewPanel({ identity, instance, tasks = [], onOpenTask,
  formContent, onClose, onChanged, onOpenAuditTarget }: {
  identity: Identity;
  instance: WorkInstance;
  tasks?: WorkTask[];
  onOpenTask?: (task: WorkTask) => void;
  onOpenAuditTarget?: (target: AuditTarget) => void;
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
  const [auditForbidden, setAuditForbidden] = useState(false);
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
    kind: 'userEvent' | 'discretionary' | 'start', item: CaseViewPlanItem,
  ) => {
    const key = `${kind}:${item.planItemDefinitionId}`;
    setBusyKey(key);
    try {
      if (kind === 'userEvent') {
        await modelingApi.triggerCaseUserEvent(
          identity, instance.id, item.planItemDefinitionId);
      } else if (kind === 'start') {
        await modelingApi.startCasePlanItem(
          identity, instance.id, item.planItemDefinitionId);
      } else {
        await modelingApi.addCaseDiscretionaryPlanItem(
          identity, instance.id, item.planItemDefinitionId);
      }
      toastSuccess(`${tr('work.taskUpdated')} · ${item.name}`);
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
  const startableItems = view?.startableItems ?? [];
  const variables = caseVariableEntries(view?.variables ?? {});
  const title = view?.name
    ?? (instance.name && instance.name !== instance.definitionKey
      ? instance.name : view?.caseDefinitionName ?? instance.name);
  const definitionKey = view?.caseDefinitionKey ?? instance.definitionKey;
  const busy = busyKey !== null;

  const comments = taskDetails.flatMap((d) => rowsOf(d.comments));
  const documents = taskDetails.flatMap((d, i) => rowsOf(d.documents)
    .map((doc): Row => ({ ...doc, taskId: tasks[i]?.taskId })));
  const subtasks = taskDetails.flatMap((d) => rowsOf(d.subtasks));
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
    centered: true,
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

  const stageItems = sortCaseStages(
    view?.planItems.filter((item) => item.kind === 'stage') ?? []);
  // Flat cases (no stage plan items) still show progress: the
  // top-level tasks/milestones in plan order act as the stepper.
  const stages = stageItems.length > 0 ? stageItems
    : (view?.planItems ?? []).filter((item) =>
        !item.parentRef && !item.discretionary
        && (item.kind === 'task' || item.kind === 'milestone'));
  const planTasks = openCasePlanTasks(view?.planItems);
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
  return (
    <section className="card work-detail-card"
      aria-label={tr('work.caseDetail')}>
      <div className="row work-detail-head">
        <h2 className="work-detail-title" title={title}>{title}</h2>
        <div className="row" style={{ gap: 4 }}>
          <IconBtn label={tr('common.refresh')} disabled={loading || busy}
            onClick={() => void load(true)}>
            <ReloadOutlined spin={loading} />
          </IconBtn>
        <Dropdown trigger={['click']} placement="bottomLeft" menu={{
          items: [
            ...userEvents.map((item, i) => ({
              key: `event-${i}`, icon: <ThunderboltOutlined aria-hidden />,
              label: item.name, disabled: busy || !canTriggerUserEvent(item),
            })),
            ...startableItems.map((item, i) => ({
              key: `start-${i}`, icon: <PlayCircleOutlined aria-hidden />,
              label: tr('work.startPlanItem', [item.name]),
              disabled: busy,
            })),
            ...discretionaryItems.map((item, i) => ({
              key: `plan-${i}`, icon: <PlusOutlined aria-hidden />,
              label: tr('work.planItem', [item.name]),
              disabled: busy || !canAddDiscretionary(item),
            })),
            // Không lặp Tải lại trong ⋯: icon refresh ngay cạnh
            // là lối duy nhất (wave1b ui-2, sổ tay §5.3 không
            // action trùng lặp). Divider chỉ khi có mục phụ trên.
            ...(userEvents.length + startableItems.length
                + discretionaryItems.length > 0
              ? [{ type: 'divider' as const }] : []),
            {
              key: 'abandon', icon: <DeleteOutlined aria-hidden />,
              label: tr('work.abandonCase7412'), danger: true, disabled: loading || busy,
            },
          ],
          onClick: ({ key }) => {
            if (key.startsWith('event-')) {
              const item = userEvents[Number(key.split('-').pop())];
              if (item) void runAction('userEvent', item);
            } else if (key.startsWith('start-')) {
              const item = startableItems[Number(key.split('-').pop())];
              if (item) void runAction('start', item);
            } else if (key.startsWith('plan-')) {
              const item = discretionaryItems[Number(key.split('-').pop())];
              if (item) void runAction('discretionary', item);
            } else if (key === 'abandon') abandon();
          },
        }}>
          <Button icon={<MoreOutlined />}
            aria-label={tr('work.moreActions')}
            title={tr('work.moreActions')} />
        </Dropdown>
        <WorkActions identity={identity} locale="vi" scopeType="cmmn"
          scopeId={instance.id} definitionKey={definitionKey}
          excludeKeys={['cancelCaseAction']}
          onExecuted={() => { void load(); onChanged?.(); }} />
          <IconBtn label={tr('common.close')} onClick={onClose}><CloseOutlined /></IconBtn>
        </div>
      </div>
      <div className="work-detail-meta">
        {displayPersonName(startedBy) !== '—' && (
          <span title={tr('work.startedBy')}>
            <UserOutlined aria-hidden /> {displayPersonName(startedBy)}
          </span>
        )}
        {dueDate && (
          <span title={tr('form.due')}>
            <CalendarOutlined aria-hidden /> {formatDate(dueDate)}
          </span>
        )}
        {view?.businessStatus && (
          <span className="badge"><TagOutlined aria-hidden /> {view.businessStatus}</span>
        )}
        {view?.state && <StateBadge state={view.state} />}
        <span title={tr('work.createdAt')}>
          <CalendarOutlined aria-hidden />
          {' '}{formatDate(view?.startTime ?? instance.startTime ?? undefined)}
        </span>
        {(view?.businessKey ?? instance.businessKey) && (
          <span title={tr('work.businessKey')}>
            {textOf(view?.businessKey ?? instance.businessKey)}
          </span>
        )}
        {instance.sla && <SlaChip sla={instance.sla} />}
      </div>

      {stages.length > 0 && (
        <div className="work-stage-stepper" role="list" aria-label={tr('work.stages')}>
          {stages.map((item, index) => (
            <div key={`${item.planItemDefinitionId}-${index}`} role="listitem"
              className={`work-stage ${stageDisplayTone(item, view?.planItems, view?.state)}`}
              title={`${item.name}: ${stageDisplayLabel(item, view?.planItems, view?.state)}`}>
              <span className="work-stage-num">
                {stageDisplayTone(item, view?.planItems, view?.state) === 'completed'
                  ? <CheckCircleOutlined aria-hidden /> : index + 1}
              </span>
              <span className="work-stage-name">{item.name}</span>
              <span className="muted"> · {stageDisplayLabel(item, view?.planItems, view?.state)}</span>
            </div>
          ))}
        </div>
      )}

      {error && (
        <InlineError error={error} onRetry={() => void load(true)}
          onDismiss={() => setError(null)} />
      )}
      {loading && !view && <EditorLoading />}

      {view && (
        <Tabs className="work-detail-tabs"
          locale={{ dropdownAriaLabel: tr('work.tabsMore') }}
          more={tabsMoreProps(tr('work.tabsMore'))} items={[
          { key: 'open-tasks', label: tr('work.openTasks', [openCaseTaskCount(tasks.length, view.planItems)]), children: (
            <div>
              <div className="work-open-tasks">
              {tasks.map((task) => (
                <button key={task.taskId} type="button" className="work-listcard"
                  onClick={() => onOpenTask?.(task)}>
                  <strong>{task.name}</strong>
                  <span>{task.assignee ? displayPersonName(task.assignee) : tr('work.unassigned')}{task.dueDate ? ` · ${formatDate(task.dueDate)}` : ''}</span>
                </button>
              ))}
              </div>
              {tasks.length === 0 && planTasks.length > 0 && (
                <div className="work-open-tasks">
                  {planTasks.map((item, i) => (
                    <div key={i} className="work-listcard">
                      <strong><ProfileOutlined aria-hidden /> {item.name}</strong>
                      <span><StateBadge state={item.state} item={item} /></span>
                    </div>
                  ))}
                </div>
              )}
              {startableItems.map((item, i) => (
                <p key={`start-${i}`}>
                  <Button size="small" disabled={busy}
                    icon={<PlayCircleOutlined aria-hidden />}
                    onClick={() => void runAction('start', item)}>
                    {tr('work.startPlanItem', [item.name])}
                  </Button>
                </p>
              ))}
              {tasks.length === 0 && planTasks.length === 0
                && startableItems.length === 0 && (
                <div className="work-empty-state" role="status">
                  <p className="muted">{tr('work.noOpenTasks')}</p>
                  {view.state && (
                    <p><StateBadge state={view.state} />
                      {' · '}{view.planItems.filter(
                        (item) => item.state === 'completed').length}
                      /{view.planItems.length} {tr('common.completed').toLowerCase()}
                    </p>
                  )}
                </div>
              )}
            </div>) },
          { key: 'form', label: tr('common.form'), children: (
            <div>
              {formContent}
              <details className="work-variables">
                <summary>{tr('common.variables')}</summary>
                {variablesTable}
              </details>
            </div>) },
          { key: 'comments', label: tr('work.commentsCount', [comments.length]), children: (
            <div>
              {comments.map((c, i) => (
                <p key={i}><b>{displayPersonName(c.userId)}</b> · {textOf(c.message)}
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
              <p><b>{tr('work.startedByc5a7')}</b><br />{displayPersonName(startedBy)}</p>
              <p><b>{tr('common.assignee')}</b><br />{assignees.map(displayPersonName).join(', ') || '—'}</p>
              <p><b>{tr('work.candidate')}</b><br />{candidates.map(displayPersonName).join(', ') || '—'}</p>
              <p><b>{tr('work.watchers')}</b><br />{watchers.map(displayPersonName).join(', ') || '—'}</p>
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
                  <span className="muted"> {task.assignee ? displayPersonName(task.assignee) : ''}</span></p>
              ))}
              {view.planItems.length === 0 && subtasks.length === 0
                && <p className="muted">{tr('work.noSubItemsYet')}</p>}
            </div>) },
          { key: 'documents', label: `${tr('common.documents')} (${documents.length})`, children: (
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
          ...(!auditForbidden ? [{
            key: 'audit', label: tr('work.auditTrail'),
            children: (
              <AuditTrailPanel identity={identity} scopeType="cmmn"
                scopeId={instance.id}
                onForbidden={() => setAuditForbidden(true)}
                onOpenTarget={onOpenAuditTarget} />
            ),
          }] : []),
          { key: 'history', label: tr('common.history'), children: (
            <HistoryPanel identity={identity} scope="case"
              scopeId={instance.id} />
          ) },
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
              <UserOutlined aria-hidden /> {displayPersonName(item.assignee)}
            </span>
          )}
          {item.dueDate && (
            <span className="muted" title={tr('form.due')}>
              <CalendarOutlined aria-hidden /> {formatDate(item.dueDate)}
            </span>
          )}
          <StateBadge state={item.state} item={item} />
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
