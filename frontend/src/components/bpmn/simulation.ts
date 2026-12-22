// Token simulation thuần logic (test được không cần canvas): token chạy
// theo sequence/message flow, parallel fork/join, exclusive chọn path
// theo condition đơn giản hoặc chờ user chọn, subprocess vào/ra qua
// start/end bên trong. Boundary/timer/catch event không tự kích hoạt:
// user trigger thủ công (state.triggers) — interrupting boundary hủy
// token của host, non-interrupting chạy song song; event gateway
// catch đầu tiên được trigger thắng, catch còn lại bị hủy.
import { t as tr } from '../../i18n';
import {
  BPMN_NODE_TYPES, BpmnEdge, BpmnGraph, BpmnNode, isBoundary,
  isContainer, isEndEvent,
  isStartEvent, isSubProcess,
} from './model';

export interface SimLogEntry {
  nodeId: string;
  label: string;
  note: string;
}

export interface SimTrigger {
  nodeId: string;
  label: string;
  kind: 'boundary' | 'timer' | 'catch';
}

export interface SimState {
  /** Node đang giữ token (chờ step tiếp). */
  tokens: string[];
  visitedNodes: string[];
  visitedEdges: string[];
  log: SimLogEntry[];
  /** Gateway đang chờ user chọn path (edge ids). */
  awaitingChoice: { nodeId: string; edgeIds: string[] } | null;
  /** Boundary/timer/catch đang chờ user trigger. */
  triggers: SimTrigger[];
  done: boolean;
  stepCount: number;
  /** Cảnh báo mô phỏng (vd condition hỏng) — hiện rõ, không treo lặng. */
  warnings: string[];
}

export function evalCondition(
  condition: string | undefined, variables: Record<string, unknown>,
): boolean | null {
  if (!condition) return null;
  const body = condition.replace(/^\$\{|\}$/g, '').trim();
  const compare = body.match(/^!?([A-Za-z_][\w.]*)\s*(==|!=|>=|<=|>|<)?\s*(.*)$/);
  if (!compare) return null;
  const [, name, operator, rawValue] = compare;
  const value = name.split('.').reduce<unknown>(
    (acc, part) => (acc && typeof acc === 'object'
      ? (acc as Record<string, unknown>)[part] : undefined),
    variables,
  );
  if (!operator) {
    const truthy = Boolean(value);
    return body.startsWith('!') ? !truthy : truthy;
  }
  const expectedText = rawValue.trim().replace(/^['"]|['"]$/g, '');
  const expected: unknown = expectedText === 'true' ? true
    : expectedText === 'false' ? false
      : Number.isNaN(Number(expectedText)) || expectedText === ''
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

/**
 * Condition syntax the token simulation can judge broken: doubled or
 * dangling operators (amount >>== ), a bare variable with a trailing
 * or doubled dot (amount. / a..b), or an empty wrapper. A broken
 * condition evaluates to "unknown" and parks the token at path
 * choice; the simulation must warn instead of looking like a normal
 * choice (runtime-4, sổ tay §7.1).
 */
export function isInvalidCondition(condition: string | undefined): boolean {
  if (!condition || !condition.trim()) return false;
  const trimmed = condition.trim();
  if (/^[A-Za-z_]\w*(\.[A-Za-z_]\w*)*$/.test(trimmed)) return false;
  const body = trimmed.replace(/^\$\{|\}$/g, '').trim();
  if (!body) return true;
  if (/^[A-Za-z_][\w.]*$/.test(body)) {
    return !/^[A-Za-z_]\w*(\.[A-Za-z_]\w*)*$/.test(body);
  }
  return />>|<<|===|!==|&&&|\|\|\||[+\-*/%<>=!&|]{3,}/.test(body)
    || /[+\-*/%<>=!&|]$/.test(body)
    || /^[+*/%<>=&|]/.test(body);
}

const CATCH_TYPES = new Set([
  'intermediateTimer', 'intermediateMessage', 'signalCatch',
  'conditionalCatch', 'multipleCatch', 'parallelMultipleCatch',
]);

export class BpmnSimulation {
  private readonly byId: Map<string, BpmnNode>;
  private readonly outgoing: Map<string, BpmnEdge[]>;
  private readonly incomingCount: Map<string, number>;
  private joinArrivals = new Map<string, number>();
  private released = new Set<string>();
  private loggedWaiting = new Set<string>();
  state: SimState;

  constructor(
    private readonly graph: BpmnGraph,
    private readonly variables: Record<string, unknown> = {},
  ) {
    this.byId = new Map(graph.nodes.map((n) => [n.id, n]));
    this.outgoing = new Map();
    this.incomingCount = new Map();
    for (const edge of graph.edges) {
      // Association (data/annotation/group/conversation link) không mang token.
      if (edge.kind === 'association' || edge.kind === 'conversationLink') continue;
      this.outgoing.set(edge.source, [...(this.outgoing.get(edge.source) || []), edge]);
      if (edge.kind !== 'message') {
        this.incomingCount.set(edge.target,
          (this.incomingCount.get(edge.target) || 0) + 1);
      }
    }
    this.state = {
      tokens: [], visitedNodes: [], visitedEdges: [], log: [],
      awaitingChoice: null, triggers: [], done: false, stepCount: 0,
      warnings: [],
    };
    this.reset();
  }

  reset(): SimState {
    this.joinArrivals = new Map();
    this.released = new Set();
    this.loggedWaiting = new Set();
    const starts = this.graph.nodes.filter((n) => {
      const parentType = this.byId.get(n.props.parentId || '')?.type;
      return isStartEvent(n.type)
        && (parentType === undefined || !isSubProcess(parentType));
    });
    this.state = {
      tokens: starts.map((n) => n.id),
      visitedNodes: starts.map((n) => n.id),
      visitedEdges: [],
      log: starts.map((n) => ({
        nodeId: n.id, label: n.label,
        note: n.type === 'messageStart'
          ? tr('bpmn.simMessageStart', [n.props.messageName || n.label])
          : n.type === 'signalStart'
            ? tr('bpmn.simSignalStart', [n.props.signalName || n.label])
            : n.type === 'conditionalStart'
              ? tr('bpmn.simConditionalStart',
                [n.props.conditionExpression || ''])
              : tr('common.start'),
      })),
      awaitingChoice: null,
      triggers: [],
      done: starts.length === 0,
      stepCount: 0,
      warnings: [],
    };
    this.refreshTriggers();
    return this.state;
  }

  /** Chọn path tại gateway đang chờ, rồi chạy tiếp một bước. */
  choose(edgeId: string): SimState {
    const awaiting = this.state.awaitingChoice;
    if (!awaiting || !awaiting.edgeIds.includes(edgeId)) return this.state;
    const edge = this.graph.edges.find((e) => e.id === edgeId);
    this.state.awaitingChoice = null;
    this.state.tokens = this.state.tokens.filter((id) => id !== awaiting.nodeId);
    if (edge) this.moveAlong(edge);
    this.finishStep();
    return this.state;
  }

  step(): SimState {
    if (this.state.done || this.state.awaitingChoice) return this.state;
    const waiting = this.state.tokens.filter((id) => this.isWaiting(id));
    const current = this.state.tokens.filter((id) => !this.isWaiting(id));
    if (current.length === 0) {
      // Chỉ còn token chờ trigger: không tiến, không tăng step.
      this.refreshTriggers();
      return this.state;
    }
    this.state.tokens = [...waiting];
    for (const nodeId of current) this.advance(nodeId);
    this.finishStep();
    return this.state;
  }

  /**
   * Trigger boundary/timer/catch đang chờ. Boundary interrupting hủy
   * token host (kèm token trong subprocess host), non-interrupting
   * giữ host chạy tiếp. Catch của event gateway: catch còn lại hủy.
   */
  trigger(nodeId: string): SimState {
    const node = this.byId.get(nodeId);
    if (!node || !this.state.triggers.some((t) => t.nodeId === nodeId)) {
      return this.state;
    }
    if (isBoundary(node.type)) {
      const hostId = node.props.hostId as string;
      const interrupting = node.props.cancelActivity !== false;
      this.log(node, interrupting
        ? tr('bpmn.boundaryTriggerInterruptingCancels', [this.byId.get(hostId)?.label ?? hostId])
        : tr('bpmn.simBoundaryNonInterrupting'));
      if (interrupting) {
        this.state.tokens = this.state.tokens.filter(
          (id) => id !== hostId && !this.isDescendantOf(id, hostId));
      }
      this.followEdges(node);
    } else {
      this.log(node, node.type === 'intermediateTimer'
        || node.type === 'timerStart'
        ? tr('bpmn.simTimerTrigger', [node.props.timerDuration ?? ''])
        : tr('bpmn.simCatchTrigger'));
      const gateway = this.graph.edges.find((e) => e.target === nodeId
        && this.byId.get(e.source)?.type === 'eventGateway');
      const siblings = gateway
        ? this.graph.edges
          .filter((e) => e.source === gateway.source && e.target !== nodeId)
          .map((e) => e.target)
        : [];
      this.state.tokens = this.state.tokens.filter(
        (id) => id !== nodeId && !siblings.includes(id));
      this.released.add(nodeId);
      this.loggedWaiting.delete(nodeId);
      this.advance(nodeId);
      this.released.delete(nodeId);
    }
    this.finishStep();
    return this.state;
  }

  private isWaiting(nodeId: string): boolean {
    const node = this.byId.get(nodeId);
    if (!node || this.released.has(nodeId)) return false;
    return CATCH_TYPES.has(node.type) || node.type === 'timerStart';
  }

  private isDescendantOf(nodeId: string, ancestorId: string): boolean {
    let cursor = this.byId.get(nodeId);
    const seen = new Set<string>();
    while (cursor?.props.parentId && !seen.has(cursor.id)) {
      if (cursor.props.parentId === ancestorId) return true;
      seen.add(cursor.id);
      cursor = this.byId.get(cursor.props.parentId);
    }
    return false;
  }

  private refreshTriggers(): void {
    const triggers: SimTrigger[] = [];
    for (const node of this.graph.nodes) {
      if (isBoundary(node.type) && node.props.hostId) {
        const hostActive = this.state.tokens.includes(node.props.hostId)
          || this.state.tokens.some(
            (id) => this.isDescendantOf(id, node.props.hostId as string));
        if (hostActive) {
          triggers.push({ nodeId: node.id, label: node.label, kind: 'boundary' });
        }
      } else if (this.state.tokens.includes(node.id) && this.isWaiting(node.id)) {
        triggers.push({
          nodeId: node.id,
          label: node.label,
          kind: node.type === 'intermediateTimer' || node.type === 'timerStart'
            ? 'timer' : 'catch',
        });
      }
    }
    this.state.triggers = triggers;
  }

  private finishStep(): void {
    this.state.stepCount += 1;
    this.refreshTriggers();
    if (this.state.tokens.length === 0 && !this.state.awaitingChoice) {
      this.state.done = true;
    }
  }

  private log(node: BpmnNode, note: string): void {
    this.state.log.push({ nodeId: node.id, label: node.label, note });
    if (!this.state.visitedNodes.includes(node.id)) {
      this.state.visitedNodes.push(node.id);
    }
  }

  private moveAlong(edge: BpmnEdge): void {
    if (!this.state.visitedEdges.includes(edge.id)) {
      this.state.visitedEdges.push(edge.id);
    }
    const target = this.byId.get(edge.target);
    if (!target) return;
    this.arrive(target, edge);
  }

  private arrive(target: BpmnNode, via?: BpmnEdge): void {
    this.released.delete(target.id);
    this.loggedWaiting.delete(target.id);
    if ((target.type === 'parallelGateway' || target.type === 'complexGateway')
      && (this.incomingCount.get(target.id) || 0) > 1
      && (this.outgoing.get(target.id) || []).length >= 1) {
      const arrivals = (this.joinArrivals.get(target.id) || 0) + 1;
      this.joinArrivals.set(target.id, arrivals);
      const needed = this.incomingCount.get(target.id) || 1;
      this.log(target, tr('bpmn.simJoin', [arrivals, needed]));
      if (arrivals < needed) return;
      this.joinArrivals.set(target.id, 0);
    } else {
      // Note là nhãn loại phần tử theo locale, không type thô
      // (userTask/exclusiveGateway…) trộn vào log (ui-8).
      this.log(target, via?.kind === 'message'
        ? tr('bpmn.simMessage', [via.messageName || via.label || ''])
        : BPMN_NODE_TYPES[target.type]?.label ?? target.label);
    }
    if (!this.state.tokens.includes(target.id)) this.state.tokens.push(target.id);
  }

  private advance(nodeId: string): void {
    const node = this.byId.get(nodeId);
    if (!node) return;
    if (this.isWaiting(nodeId)) {
      if (!this.loggedWaiting.has(nodeId)) {
        this.loggedWaiting.add(nodeId);
        this.log(node, tr('common.waitingForTrigger'));
      }
      if (!this.state.tokens.includes(nodeId)) this.state.tokens.push(nodeId);
      return;
    }
    // Vào subprocess/ad-hoc: token chuyển tới start bên trong; ad-hoc
    // không có start thì đi tiếp flow ra (activity chạy tự do).
    if (isSubProcess(node.type)) {
      const innerStart = this.graph.nodes.find((n) => (
        n.props.parentId === node.id && isStartEvent(n.type)
      ));
      if (innerStart) {
        this.log(innerStart, tr('bpmn.enterSubprocess', [node.label]));
        this.state.tokens.push(innerStart.id);
        return;
      }
      if (node.type === 'adHocSubProcess') {
        this.log(node, tr('bpmn.adHocInnerActivitiesRunFreely'));
        this.followEdges(node);
        return;
      }
    }
    // End trong subprocess: thoát ra subprocess rồi đi tiếp flow của nó.
    const endParentType = this.byId.get(node.props.parentId || '')?.type;
    if (isEndEvent(node.type) && endParentType !== undefined
      && isSubProcess(endParentType)) {
      const sub = this.byId.get(node.props.parentId as string) as BpmnNode;
      this.log(sub, tr('bpmn.exitSubprocess', [sub.label]));
      this.followEdges(sub);
      return;
    }
    if (isEndEvent(node.type) || isContainer(node.type)
      || isBoundary(node.type)) {
      if (isEndEvent(node.type)) this.log(node, tr('bpmn.endBranch'));
      return;
    }
    // Link throw nhảy tới link catch cùng tên (không có outgoing flow).
    if (node.type === 'linkThrow') {
      const target = this.graph.nodes.find((n) => n.type === 'linkCatch'
        && n.props.linkName
        && n.props.linkName === node.props.linkName);
      if (target) {
        this.log(target, tr('bpmn.simLink', [node.props.linkName]));
        this.state.tokens.push(target.id);
      } else {
        this.log(node, tr('bpmn.linkThrowHasNoLinkCatchWithdc94'));
      }
      return;
    }
    // Signal/escalation/conditional catch/throw: pass-through.
    this.followEdges(node);
  }

  private followEdges(node: BpmnNode): void {
    const edges = (this.outgoing.get(node.id) || [])
      .filter((e) => !isBoundary(this.byId.get(e.target)?.type || 'endEvent'));
    const sequence = edges.filter((e) => e.kind !== 'message');
    for (const edge of sequence) {
      if (isInvalidCondition(edge.condition)) {
        const warning = tr('bpmn.simInvalidCondition', [edge.condition || '']);
        if (!this.state.warnings.includes(warning)) {
          this.state.warnings.push(warning);
          this.log(node, warning);
        }
      }
    }
    const message = edges.filter((e) => e.kind === 'message');
    // Message flow gửi song song, không chặn token chính.
    for (const edge of message) this.moveAlong(edge);
    if (sequence.length === 0) return;
    if (node.type === 'exclusiveGateway' && sequence.length > 1) {
      const matched = sequence.find(
        (e) => evalCondition(e.condition, this.variables) === true,
      );
      const fallback = sequence.find((e) => !e.condition);
      if (matched) { this.moveAlong(matched); return; }
      if (sequence.every((e) => evalCondition(e.condition, this.variables) !== null)
        && fallback) { this.moveAlong(fallback); return; }
      this.state.tokens.push(node.id);
      this.state.awaitingChoice = {
        nodeId: node.id, edgeIds: sequence.map((e) => e.id),
      };
      this.log(node, tr('bpmn.waitingForPathSelection'));
      return;
    }
    for (const edge of sequence) this.moveAlong(edge);
  }
}
