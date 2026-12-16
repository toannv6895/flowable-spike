import { useCallback, useEffect, useRef, useState } from 'react';
import {
  ApartmentOutlined, CalendarOutlined, CheckCircleOutlined,
  ClockCircleOutlined, CloseOutlined, FlagOutlined, PauseCircleOutlined,
  PlayCircleOutlined, PlusOutlined, ProfileOutlined, ReloadOutlined,
  StopOutlined, TagOutlined, ThunderboltOutlined, UserOutlined,
} from '@ant-design/icons';
import { Dropdown, Tooltip } from 'antd';
import type { Identity } from '../api/types';
import {
  modelingApi, type CasePlanItemKind, type CaseView,
  type CaseViewPlanItem,
} from '../api/modeling';
import { describeError } from '../formspike/api';
import type { WorkInstance } from '../formspike/normalize';
import {
  buildCasePlanTree, canAddDiscretionary, canTriggerUserEvent,
  caseStateLabel, caseStateTone, caseVariableEntries,
  type CasePlanNode, type CaseStateTone,
} from './caseViewLogic';
import { Hint, IconBtn, toastError, toastSuccess } from './ui';

// Work case view model-driven: stage/task/milestone theo trạng thái,
// quick menu trigger user event + thêm discretionary plan item,
// business status + variables. GET /api/modeling/cases/{id}/view,
// POST .../user-events | .../discretionary {planItemDefinitionId};
// sau action tải lại view và báo Work refresh task/instance.

const TONE_COLORS: Record<CaseStateTone, string> = {
  active: '#1677ff',
  available: '#d48806',
  completed: '#389e0d',
  terminated: '#cf1322',
  waiting: '#8c8c8c',
  unknown: '#8c8c8c',
};

function formatDate(value?: string): string {
  if (!value) return '—';
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString('vi-VN');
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

export function CaseViewPanel({ identity, instance, onClose, onChanged }: {
  identity: Identity;
  instance: WorkInstance;
  onClose: () => void;
  onChanged?: () => void;
}) {
  const [view, setView] = useState<CaseView | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busyKey, setBusyKey] = useState<string | null>(null);
  const loadSeq = useRef(0);

  const load = useCallback(async (manual = false) => {
    const seq = ++loadSeq.current;
    setLoading(true);
    try {
      const next = await modelingApi.getCaseView(identity, instance.id);
      if (seq !== loadSeq.current) return;
      setView(next);
      setError(null);
      if (manual) toastSuccess('✓ Case view');
    } catch (loadError) {
      if (seq !== loadSeq.current) return;
      const message = `Case view ${instance.id}: ${describeError(loadError)}`;
      setError(message);
      toastError(message);
    } finally {
      if (seq === loadSeq.current) setLoading(false);
    }
  }, [identity, instance.id]);

  useEffect(() => {
    setView(null);
    void load();
  }, [load]);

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
      const message = `${item.name}: ${describeError(actionError)}`;
      setError(message);
      toastError(message);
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

  const actionMenu = (
    kind: 'userEvent' | 'discretionary',
    items: CaseViewPlanItem[],
    canAct: (item: CaseViewPlanItem) => boolean,
  ) => ({
    items: items.length > 0
      ? items.map((item, index) => ({
        key: `${kind}-${index}`,
        icon: kind === 'userEvent'
          ? <ThunderboltOutlined aria-hidden />
          : <PlusOutlined aria-hidden />,
        label: (
          <span title={item.planItemDefinitionId}>
            {item.name}
            {item.state && (
              <span className="muted"> · {caseStateLabel(item.state)}</span>
            )}
          </span>
        ),
        disabled: busy || !canAct(item),
      }))
      : [{ key: 'empty', label: '—', disabled: true }],
    onClick: ({ key }: { key: string }) => {
      const item = items[Number(key.split('-').pop())];
      if (item && canAct(item)) void runAction(kind, item);
    },
  });

  return (
    <section className="card" style={{ marginBottom: 16 }}
      aria-label={`Case view ${instance.id}`}>
      <div className="row" style={{ justifyContent: 'space-between' }}>
        <h2 style={{ margin: 0 }}>
          <ApartmentOutlined aria-hidden /> {title}{' '}
          <code className="muted">{instance.id}</code>
          <Hint text={`GET /api/modeling/cases/${instance.id}/view · `
            + 'POST …/user-events | …/discretionary {planItemDefinitionId}'} />
        </h2>
        <div className="row" style={{ gap: 4 }}>
          <Dropdown trigger={['click']} placement="bottomRight"
            menu={actionMenu('userEvent', userEvents, canTriggerUserEvent)}>
            <button type="button" className="btn secondary"
              disabled={loading || busy || userEvents.length === 0}
              aria-label="Trigger user event"
              title={userEvents.length === 0
                ? 'Không có user event' : 'Trigger user event'}>
              <ThunderboltOutlined aria-hidden /> Event
              {userEvents.length > 0 ? ` (${userEvents.length})` : ''}
            </button>
          </Dropdown>
          <Dropdown trigger={['click']} placement="bottomRight"
            menu={actionMenu(
              'discretionary', discretionaryItems, canAddDiscretionary)}>
            <button type="button" className="btn secondary"
              disabled={loading || busy || discretionaryItems.length === 0}
              aria-label="Thêm discretionary plan item"
              title={discretionaryItems.length === 0
                ? 'Không có discretionary plan item'
                : 'Thêm discretionary plan item'}>
              <PlusOutlined aria-hidden /> Plan
              {discretionaryItems.length > 0
                ? ` (${discretionaryItems.length})` : ''}
            </button>
          </Dropdown>
          <IconBtn label="Tải lại case view" disabled={loading || busy}
            onClick={() => void load(true)}>
            <ReloadOutlined spin={loading} />
          </IconBtn>
          <IconBtn label="Đóng case view" onClick={onClose}>
            <CloseOutlined />
          </IconBtn>
        </div>
      </div>

      <div className="row" style={{ marginTop: 10 }}>
        {view?.businessStatus && (
          <span className="badge" title="Business status">
            <TagOutlined aria-hidden /> {view.businessStatus}
          </span>
        )}
        {view?.state && <StateBadge state={view.state} />}
        {definitionKey && <code className="muted">{definitionKey}</code>}
        {view?.businessKey && (
          <span className="muted" title="Business key">
            <TagOutlined aria-hidden /> {view.businessKey}
          </span>
        )}
        {(view?.startTime ?? instance.startTime) && (
          <span className="muted" title="Bắt đầu">
            <CalendarOutlined aria-hidden />{' '}
            {formatDate(view?.startTime ?? instance.startTime ?? undefined)}
          </span>
        )}
      </div>

      {error && (
        <div className="alert error" style={{ marginTop: 12 }}>
          {error}{' '}
          <button type="button" className="btn secondary" disabled={loading}
            onClick={() => void load(true)}>
            <ReloadOutlined spin={loading} aria-hidden /> Thử lại
          </button>
        </div>
      )}
      {loading && !view && <p className="muted">Loading…</p>}

      {view && (
        <>
          {view.planItems.some((item) => item.kind === 'stage') && (
            <div className="lifecycle-chevrons work" role="list"
              aria-label="Stage runtime" style={{ marginTop: 14 }}>
              {view.planItems.filter((item) => item.kind === 'stage')
                .map((item, index) => (
                  <span key={`${item.planItemDefinitionId}-${index}`}
                    role="listitem"
                    className={`lifecycle-chevron runtime ${caseStateTone(item.state)}`}
                    title={`${item.name}: ${caseStateLabel(item.state)}${item.lifecycleTransition ? ` · ${item.lifecycleTransition}` : ''}`}>
                    <span className="lifecycle-chevron-num">
                      {caseStateTone(item.state) === 'completed'
                        ? <CheckCircleOutlined aria-hidden /> : index + 1}
                    </span>
                    {item.name}{item.lifecycleTransition && item.lifecycleTransition !== 'auto' ? ` · ${item.lifecycleTransition}` : ''}
                  </span>
                ))}
            </div>
          )}
          <div style={{ marginTop: 14 }}>
            {view.planItems.length === 0 && (
              <p className="muted">Chưa có plan item.</p>
            )}
            {buildCasePlanTree(view.planItems).map((node, index) => (
              <PlanNode key={`${node.item.id ?? node.item.planItemDefinitionId}-${index}`}
                node={node} depth={0} busy={busy}
                triggerable={userEvents}
                onTrigger={(item) => void runAction('userEvent', item)} />
            ))}
          </div>

          <details style={{ marginTop: 14 }} open={variables.length > 0}>
            <summary style={{ cursor: 'pointer' }}>
              <ProfileOutlined aria-hidden /> Variables ({variables.length})
            </summary>
            {variables.length === 0
              ? <p className="muted">—</p>
              : (
                <div style={{ overflowX: 'auto' }}>
                  <table>
                    <tbody>
                      {variables.map((entry) => (
                        <tr key={entry.name}>
                          <td style={{ width: '32%' }}>
                            <code>{entry.name}</code>
                          </td>
                          <td title={entry.display}
                            style={{ wordBreak: 'break-word' }}>
                            {entry.display}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
          </details>
        </>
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
        <code className="muted">{item.planItemDefinitionId}</code>
        {item.lifecyclePreset === 'email' && (
          <span className="badge" title="Chưa gửi SMTP thật">Email · chưa SMTP</span>
        )}
        {item.lifecyclePreset === 'approval' && (
          <span className="badge">Approval</span>
        )}
        {item.discretionary && (
          <span className="badge" title="Discretionary">
            <PlusOutlined aria-hidden />
          </span>
        )}
        <span style={{ marginLeft: 'auto' }} className="row">
          {item.assignee && (
            <span className="muted" title="Assignee">
              <UserOutlined aria-hidden /> {item.assignee}
            </span>
          )}
          {item.dueDate && (
            <span className="muted" title="Due">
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
