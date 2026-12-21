// Case simulation thuần logic (test không cần canvas): plan item
// waiting -> available (manual/discretionary chờ kích hoạt, user/timer
// event chờ trigger) -> active -> completed/terminated. Entry sentry
// xét standardEvent của source + ifPart condition theo biến; exit
// sentry kết thúc target; completionCondition kết thúc stage/fragment.
// Không chạy service/process/case/decision thật.
import { MessageKey, t as tr } from '../../i18n';
import { CmmnGraph, CmmnNode, isContainer } from './model';

export type CmmnSimStatus =
  | 'waiting' | 'available' | 'active' | 'completed' | 'terminated';

export interface CmmnSimLogEntry {
  nodeId: string;
  label: string;
  /** Rendered at creation (tests/logs); UI renders from noteKey so a
   * locale switch re-languages entries already in the log. */
  note: string;
  noteKey?: MessageKey;
  noteParams?: readonly unknown[];
  status?: CmmnSimStatus;
}

interface SimNote {
  key: MessageKey;
  params?: readonly unknown[];
}

const STATUS_LABEL_KEYS: Record<CmmnSimStatus, MessageKey> = {
  available: 'caseViewLogic.ready',
  active: 'common.running',
  completed: 'common.done',
  terminated: 'caseViewLogic.stopped',
  waiting: 'caseViewLogic.waiting',
};

/** Log note in the current locale (status suffix included). */
export function renderSimLogNote(entry: CmmnSimLogEntry): string {
  if (!entry.noteKey) return entry.note;
  const note = tr(entry.noteKey, entry.noteParams);
  return entry.status
    ? `${note} → ${tr(STATUS_LABEL_KEYS[entry.status])}` : note;
}

export interface CmmnSimTrigger {
  nodeId: string;
  label: string;
  kind: 'timer' | 'event';
}

export interface CmmnSimState {
  status: Record<string, CmmnSimStatus>;
  /** User/timer/signal event đang available chờ trigger. */
  triggers: CmmnSimTrigger[];
  /** Sentry đã kích hoạt (highlight edge). */
  firedEdges: string[];
  log: CmmnSimLogEntry[];
  stepCount: number;
  done: boolean;
}

/** Đánh giá condition đơn giản: ${a}, ${!a}, ${a == 'x'}, &&, ||, so sánh số. */
export function evalCmmnCondition(
  condition: string | undefined,
  variables: Record<string, unknown>,
): boolean | null {
  if (!condition) return null;
  const body = condition.replace(/^\$\{|\}$/g, '').trim();
  if (!body) return null;
  const orParts = body.split('||');
  if (orParts.length > 1) {
    const results = orParts.map((part) => evalCmmnCondition(part, variables));
    if (results.some((r) => r === true)) return true;
    return results.every((r) => r === false) ? false : null;
  }
  const andParts = body.split('&&');
  if (andParts.length > 1) {
    const results = andParts.map((part) => evalCmmnCondition(part, variables));
    if (results.some((r) => r === false)) return false;
    return results.every((r) => r === true) ? true : null;
  }
  const compare = body.match(/^(!)?([A-Za-z_][\w.]*)\s*(==|!=|>=|<=|>|<)?\s*(.*)$/);
  if (!compare) return null;
  const [, negated, name, operator, rawValue] = compare;
  const value = name.split('.').reduce<unknown>(
    (acc, part) => (acc && typeof acc === 'object'
      ? (acc as Record<string, unknown>)[part] : undefined),
    variables,
  );
  if (!operator) {
    if (value === undefined) return null;
    const truthy = Boolean(value);
    return negated ? !truthy : truthy;
  }
  if (value === undefined) return null;
  const expectedText = rawValue.trim().replace(/^['"]|['"]$/g, '');
  const expected: unknown = expectedText === 'true' ? true
    : expectedText === 'false' ? false
      : expectedText === '' || Number.isNaN(Number(expectedText))
        ? expectedText : Number(expectedText);
  switch (operator) {
    case '==': return value === expected;
    case '!=': return value !== expected;
    case '>': return Number(value) > Number(expected);
    case '<': return Number(value) < Number(expected);
    case '>=': return Number(value) >= Number(expected);
    case '<=': return Number(value) <= Number(expected);
    default: return null;
  }
}

// Listener chờ trigger ngoài; caseFileItem chờ "create" thủ công.
const EVENT_TYPES = new Set([
  'userEventListener', 'timerEvent', 'signalEventListener',
  'variableEventListener', 'genericEventListener', 'caseFileItem',
]);

export class CmmnSimulation {
  private readonly byId: Map<string, CmmnNode>;
  private variables: Record<string, unknown>;
  state: CmmnSimState;

  constructor(
    private readonly graph: CmmnGraph,
    variables: Record<string, unknown> = {},
  ) {
    this.byId = new Map(graph.nodes.map((n) => [n.id, n]));
    this.variables = { ...variables };
    this.state = this.freshState();
    this.activateEligible();
    this.refreshDone();
  }

  setVariables(variables: Record<string, unknown>): CmmnSimState {
    this.variables = { ...variables };
    this.activateEligible();
    this.refreshDone();
    return this.state;
  }

  reset(variables?: Record<string, unknown>): CmmnSimState {
    if (variables) this.variables = { ...variables };
    this.state = this.freshState();
    this.log('', 'Case', { key: 'cmmn.startSimulation' });
    this.activateEligible();
    this.refreshDone();
    return this.state;
  }

  /**
   * Click trigger: user/timer event available|active -> completed
   * (occur); item available (manual/discretionary) -> active (plan);
   * task/milestone active -> completed thủ công.
   */
  trigger(nodeId: string): CmmnSimState {
    const node = this.byId.get(nodeId);
    if (!node) return this.state;
    const status = this.state.status[nodeId];
    if (EVENT_TYPES.has(node.type)
      && (status === 'available' || status === 'active')) {
      this.setStatus(node, 'completed',
        node.type === 'timerEvent' ? { key: 'cmmn.simTimerOccur' }
          : node.type === 'caseFileItem'
            ? { key: 'cmmn.simCaseFileCreate' }
            : { key: 'cmmn.simEventOccur' });
    } else if (status === 'available') {
      this.setStatus(node, 'active',
        node.props.discretionary ? { key: 'cmmn.simPlanDiscretionary' }
          : { key: 'cmmn.simManualStart' });
      if (isContainer(node.type)) this.activateChildren(node);
    } else if (status === 'active' && !isContainer(node.type)) {
      this.setStatus(node, 'completed', { key: 'cmmn.manualCompletion' });
    } else {
      return this.state;
    }
    this.state.stepCount += 1;
    this.afterChange();
    return this.state;
  }

  /**
   * Một bước: task/milestone active tự hoàn thành, stage xét
   * autoComplete/completionCondition, rồi sentry kích hoạt item mới.
   * Event listener không tự occur (chờ trigger).
   */
  step(): CmmnSimState {
    if (this.state.done) return this.state;
    let progressed = false;
    for (const node of this.graph.nodes) {
      if (this.state.status[node.id] !== 'active') continue;
      if (EVENT_TYPES.has(node.type) || isContainer(node.type)) continue;
      this.setStatus(node, 'completed', { key: 'common.complete' });
      progressed = true;
    }
    if (this.completeStages()) progressed = true;
    const before = JSON.stringify(this.state.status);
    this.afterChange();
    if (JSON.stringify(this.state.status) !== before) progressed = true;
    if (progressed) this.state.stepCount += 1;
    else this.log('', 'Case',
      { key: 'cmmn.noProgressWaitingForTriggerVariables' });
    this.refreshDone();
    return this.state;
  }

  private freshState(): CmmnSimState {
    const status: Record<string, CmmnSimStatus> = {};
    for (const node of this.graph.nodes) status[node.id] = 'waiting';
    return { status, triggers: [], firedEdges: [], log: [], stepCount: 0, done: false };
  }

  private log(nodeId: string, label: string, note: SimNote,
      status?: CmmnSimStatus): void {
    const entry: CmmnSimLogEntry = {
      nodeId, label, note: '', noteKey: note.key,
      noteParams: note.params, status,
    };
    entry.note = renderSimLogNote(entry);
    this.state.log.push(entry);
  }

  private setStatus(node: CmmnNode, status: CmmnSimStatus,
      note: SimNote): void {
    if (this.state.status[node.id] === status) return;
    this.state.status[node.id] = status;
    this.log(node.id, node.label, note, status);
    if (status === 'terminated') {
      for (const child of this.childrenOf(node.id)) {
        if (!['completed', 'terminated'].includes(this.state.status[child.id])) {
          this.setStatus(child, 'terminated',
            { key: 'cmmn.parentEnds', params: [node.label] });
        }
      }
    }
  }

  private childrenOf(parentId: string): CmmnNode[] {
    return this.graph.nodes.filter((n) => n.props.parentId === parentId);
  }

  private parentActive(node: CmmnNode): boolean {
    if (!node.props.parentId) return true;
    const parentStatus = this.state.status[node.props.parentId];
    return parentStatus === 'active' || parentStatus === 'available';
  }

  private entryEdges(nodeId: string) {
    return this.graph.edges.filter((e) => e.kind === 'entry' && e.target === nodeId);
  }

  /** Sentry thỏa: standardEvent khớp trạng thái source + condition true. */
  private sentrySatisfied(edgeId: string): boolean {
    const edge = this.graph.edges.find((e) => e.id === edgeId);
    if (!edge) return false;
    const sourceStatus = this.state.status[edge.source];
    const event = edge.standardEvent || 'complete';
    const eventOk = event === 'complete' || event === 'occur'
      || event === 'close' || event === 'exit'
      ? sourceStatus === 'completed' || sourceStatus === 'terminated'
      : event === 'terminate' || event === 'fault'
        ? sourceStatus === 'terminated'
        : event === 'create' || event === 'enable' || event === 'reenable'
          ? sourceStatus !== 'waiting'
          : event === 'start' || event === 'manualStart' || event === 'resume'
            ? sourceStatus === 'active' || sourceStatus === 'completed'
            : event === 'disable' || event === 'suspend' || event === 'parentSuspend'
              ? sourceStatus === 'terminated'
              : sourceStatus === 'completed';
    if (!eventOk) return false;
    if (!edge.condition) return true;
    return evalCmmnCondition(edge.condition, this.variables) === true;
  }

  private activateChildren(container: CmmnNode): void {
    for (const child of this.childrenOf(container.id)) this.maybeActivate(child);
  }

  private maybeActivate(node: CmmnNode): void {
    if (this.state.status[node.id] !== 'waiting') return;
    if (!this.parentActive(node)) return;
    const entries = this.entryEdges(node.id);
    if (entries.length > 0) {
      const fired = entries.filter((e) => this.sentrySatisfied(e.id));
      if (fired.length === 0) return;
      for (const edge of fired) {
        if (!this.state.firedEdges.includes(edge.id)) {
          this.state.firedEdges.push(edge.id);
        }
      }
    }
    if (node.props.discretionary || node.props.manualActivation) {
      this.setStatus(node, 'available',
        node.props.discretionary
          ? { key: 'cmmn.discretionaryWaitingForPlan' }
          : { key: 'cmmn.waitingForManualStart' });
    } else if (EVENT_TYPES.has(node.type)) {
      this.setStatus(node, 'available', { key: 'common.waitingForTrigger' });
    } else {
      this.setStatus(node, 'active', { key: 'common.activate' });
      if (isContainer(node.type)) this.activateChildren(node);
    }
  }

  private activateEligible(): void {
    // Lặp tới điểm cố định: stage active mở con, sentry chuỗi kích hoạt.
    for (let pass = 0; pass <= this.graph.nodes.length; pass += 1) {
      const before = JSON.stringify(this.state.status);
      for (const node of this.graph.nodes) this.maybeActivate(node);
      if (JSON.stringify(this.state.status) === before) break;
    }
  }

  private completeStages(): boolean {
    let progressed = false;
    // Stage trong trước, ngoài sau.
    const containers = this.graph.nodes.filter((n) => isContainer(n.type))
      .sort((a, b) => (b.props.parentId ? 1 : 0) - (a.props.parentId ? 1 : 0));
    for (const stage of containers) {
      if (this.state.status[stage.id] !== 'active') continue;
      const condition = stage.props.completionCondition;
      if (condition
        && evalCmmnCondition(condition, this.variables) === true) {
        this.setStatus(stage, 'completed',
          { key: 'cmmn.simCompletionCondition', params: [condition] });
        progressed = true;
        continue;
      }
      if (!stage.props.autoComplete) continue;
      const children = this.childrenOf(stage.id)
        .filter((child) => !child.props.discretionary);
      const required = children.filter((child) => child.props.required);
      const pool = required.length ? required : children;
      if (pool.length > 0 && pool.every((child) => (
        ['completed', 'terminated'].includes(this.state.status[child.id])
      ))) {
        this.setStatus(stage, 'completed', { key: 'cmmn.simAutoComplete' });
        progressed = true;
      }
    }
    return progressed;
  }

  private applyExitSentries(): void {
    for (const edge of this.graph.edges.filter((e) => e.kind === 'exit')) {
      const target = this.byId.get(edge.target);
      if (!target) continue;
      const status = this.state.status[target.id];
      if (status === 'completed' || status === 'terminated'
        || status === 'waiting') continue;
      if (!this.sentrySatisfied(edge.id)) continue;
      if (!this.state.firedEdges.includes(edge.id)) {
        this.state.firedEdges.push(edge.id);
      }
      this.setStatus(target, 'terminated', {
        key: 'cmmn.exitSentryFrom',
        params: [this.byId.get(edge.source)?.label || edge.source],
      });
    }
  }

  private afterChange(): void {
    this.applyExitSentries();
    this.completeStages();
    this.activateEligible();
    this.applyExitSentries();
    this.refreshDone();
  }

  private refreshTriggers(): void {
    this.state.triggers = this.graph.nodes
      .filter((node) => EVENT_TYPES.has(node.type)
        && ['available', 'active'].includes(this.state.status[node.id]))
      .map((node) => ({
        nodeId: node.id,
        label: node.label,
        kind: node.type === 'timerEvent' ? 'timer' as const : 'event' as const,
      }));
  }

  private refreshDone(): void {
    this.refreshTriggers();
    const roots = this.graph.nodes.filter((n) => !n.props.parentId
      && !n.props.discretionary);
    const pool = roots.length ? roots : this.graph.nodes;
    this.state.done = pool.length > 0 && pool.every((node) => (
      ['completed', 'terminated'].includes(this.state.status[node.id])
    ));
    if (this.state.done
      && !this.state.log.some(
        (entry) => entry.noteKey === 'cmmn.caseCompleted')) {
      this.log('', 'Case', { key: 'cmmn.caseCompleted' });
    }
  }
}
